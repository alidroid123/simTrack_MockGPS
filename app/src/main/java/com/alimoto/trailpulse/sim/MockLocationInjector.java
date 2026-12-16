package com.alimoto.trailpulse.sim;

import android.annotation.SuppressLint;
import android.content.Context;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.SystemClock;

import com.alimoto.trailpulse.model.TrackSample;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Menyuntikkan posisi simulasi ke penyedia lokasi tiruan Android.
 *
 * Ini memakai API resmi platform: {@code LocationManager.addTestProvider} dan
 * {@code setTestProviderLocation}. Android menyediakannya justru supaya
 * pengembang bisa menguji aplikasi yang bergantung pada lokasi tanpa harus
 * benar-benar berpindah tempat.
 *
 * <p><b>Yang perlu disadari:</b> begitu aplikasi ini dipilih di
 * Opsi pengembang → "Pilih aplikasi lokasi tiruan", lokasi yang disuntikkan
 * terlihat oleh <b>semua</b> aplikasi di perangkat, bukan hanya aplikasi Anda.
 * Gunakan untuk menguji aplikasi Anda sendiri. Memakainya terhadap layanan
 * pihak ketiga (papan peringkat, telematik asuransi, absensi berbasis
 * geofence) melanggar ketentuan layanan mereka dan pada banyak kasus masuk
 * kategori penipuan. Matikan lagi setelah selesai menguji.
 *
 * <p>Prasyarat di perangkat:
 * <ol>
 *   <li>Opsi pengembang aktif.</li>
 *   <li>"Pilih aplikasi lokasi tiruan" diarahkan ke TrailPulse.</li>
 *   <li>Izin lokasi presisi diberikan ke aplikasi ini.</li>
 * </ol>
 * Tanpa langkah 2, setiap panggilan akan melempar {@link SecurityException}
 * dan itu ditangkap serta dilaporkan apa adanya, bukan didiamkan.
 */
public class MockLocationInjector {

    /** Penyedia yang dicoba didaftarkan. FUSED hanya ada sejak API 31. */
    private final List<String> providers = new ArrayList<>();

    /**
     * Selang "tahan lokasi": posisi terakhir dipancarkan ulang secepat ini
     * walau simulasi belum/tidak mengirim sampel baru.
     *
     * Sebuah penyedia tiruan yang terdaftar tapi tidak pernah diberi lokasi -
     * atau yang lokasinya sudah basi beberapa detik - membuat sebagian
     * konsumen (terutama FusedLocationProvider milik Google Play services)
     * jatuh kembali ke fix GPS asli. Itulah yang terlihat sebagai "lokasi
     * sempat balik ke titik asli beberapa kali di awal simulasi": jendela
     * antara penyedia didaftarkan dan sampel pertama tiba, ditambah jeda
     * satu detik penuh antar sampel. Memancarkan ulang posisi yang sama
     * dengan stempel waktu segar menutup jendela itu.
     */
    private static final long HOLD_INTERVAL_MS = 400;

    private LocationManager lm;
    private boolean active;
    private String lastError = "";
    private int pushCount;
    private int holdCount;

    /** Sampel terakhir yang dipegang - sumber posisi untuk pancar ulang. */
    private volatile TrackSample heldSample;
    private ScheduledExecutorService holder;

    public boolean isActive() { return active; }
    public String getLastError() { return lastError; }
    public int getPushCount() { return pushCount; }
    /** Berapa kali posisi dipancarkan ulang untuk menahan lokasi tiruan. */
    public int getHoldCount() { return holdCount; }
    public List<String> getActiveProviders() { return providers; }

    /**
     * Daftarkan penyedia tiruan.
     *
     * @return true bila setidaknya satu penyedia berhasil didaftarkan
     */
    @SuppressLint("MissingPermission")
    public synchronized boolean start(Context ctx) {
        stop();
        lastError = "";
        pushCount = 0;
        lm = (LocationManager) ctx.getApplicationContext()
                .getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) {
            lastError = "LocationManager tidak tersedia.";
            return false;
        }

        List<String> wanted = new ArrayList<>();
        wanted.add(LocationManager.GPS_PROVIDER);
        wanted.add(LocationManager.NETWORK_PROVIDER);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            wanted.add(LocationManager.FUSED_PROVIDER);
        }
        // Penyedia pasif adalah jalur lain yang dipakai sebagian aplikasi
        // untuk "menumpang" fix aplikasi lain. Kalau tidak ikut ditiru,
        // aplikasi yang mendengarkannya masih menerima posisi asli.
        // Tidak semua ROM mengizinkannya didaftarkan, jadi kegagalannya
        // tidak dianggap masalah dan tidak ikut dilaporkan sebagai error.
        wanted.add(LocationManager.PASSIVE_PROVIDER);

        StringBuilder errors = new StringBuilder();
        for (String p : wanted) {
            boolean optional = LocationManager.PASSIVE_PROVIDER.equals(p);
            try {
                // Bila sisa dari sesi sebelumnya masih terdaftar, buang dulu.
                try { lm.removeTestProvider(p); } catch (Exception ignored) { }

                lm.addTestProvider(p,
                        /* requiresNetwork */    false,
                        /* requiresSatellite */  false,
                        /* requiresCell */       false,
                        /* hasMonetaryCost */    false,
                        /* supportsAltitude */   true,
                        /* supportsSpeed */      true,
                        /* supportsBearing */    true,
                        /* powerRequirement */   android.location.Criteria.POWER_LOW,
                        /* accuracy */           android.location.Criteria.ACCURACY_FINE);
                lm.setTestProviderEnabled(p, true);
                providers.add(p);
            } catch (SecurityException e) {
                if (!optional) {
                    errors.append(p).append(": aplikasi belum dipilih sebagai aplikasi lokasi tiruan. ");
                }
            } catch (IllegalArgumentException e) {
                if (!optional) errors.append(p).append(": tidak didukung perangkat ini. ");
            } catch (Exception e) {
                if (!optional) errors.append(p).append(": ").append(e.getMessage()).append(". ");
            }
        }

        active = !providers.isEmpty();
        if (active) startHolder();
        android.util.Log.d("TrailPulseMock", "start() providers=" + providers + " errors=" + errors);
        if (!active) {
            lastError = errors.length() > 0 ? errors.toString()
                    : "Tidak ada penyedia lokasi tiruan yang bisa didaftarkan.";
        } else if (errors.length() > 0) {
            lastError = "Sebagian penyedia gagal - " + errors;
        }
        return active;
    }

    /** Kirim satu sampel ke seluruh penyedia yang aktif. */
    public synchronized void push(TrackSample s) {
        if (!active || lm == null || s == null) return;
        // Saat sinyal disimulasikan hilang, posisi TIDAK dimajukan - tapi
        // pancar ulang tetap berjalan menahan posisi terakhir. Melepasnya
        // sama sekali berarti fix GPS asli yang gantian terbaca aplikasi
        // lain, dan itu bocornya lokasi sungguhan, bukan simulasi sinyal
        // hilang.
        if (!s.gpsFix) {
            android.util.Log.d("TrailPulseMock", "dropout simulasi @ " + s.elapsedSec + "s, posisi ditahan");
            return;
        }

        heldSample = s;
        if (!deliver(s)) return;
        pushCount++;
        if (pushCount % 15 == 0) {
            android.util.Log.d("TrailPulseMock", "push #" + pushCount + " @ " + s.elapsedSec
                    + "s -> " + s.lat + "," + s.lon + " providers=" + providers);
        }
    }

    /**
     * Pasang posisi awal sebelum sampel pertama tiba.
     *
     * Tanpa ini ada jendela beberapa ratus milidetik sampai satu detik penuh
     * (penyedia sudah terdaftar, tapi belum punya lokasi) di mana aplikasi
     * lain masih membaca posisi asli - persis di detik-detik simulasi mulai.
     *
     * Tidak menimpa posisi yang sudah dipegang: melanjutkan sesi yang dijeda
     * tidak boleh melempar posisi kembali ke titik awal rute.
     */
    public synchronized void prime(TrackSample s) {
        if (!active || lm == null || s == null || heldSample != null) return;
        heldSample = s;
        deliver(s);
        android.util.Log.d("TrailPulseMock", "prime -> " + s.lat + "," + s.lon);
    }

    /** Kirim satu posisi ke semua penyedia. @return false bila izin dicabut. */
    @SuppressLint("MissingPermission")
    private boolean deliver(TrackSample s) {
        for (String p : providers) {
            try {
                lm.setTestProviderLocation(p, buildLocation(p, s));
            } catch (SecurityException e) {
                lastError = "Izin lokasi tiruan dicabut saat berjalan.";
                active = false;
                return false;
            } catch (Exception e) {
                lastError = p + ": " + e.getMessage();
            }
        }
        return true;
    }

    /**
     * Pancar ulang posisi yang sedang dipegang dengan stempel waktu segar,
     * supaya penyedia tiruan tidak pernah terlihat basi oleh konsumen.
     * Berjalan terus selama penyedia terdaftar - termasuk saat simulasi
     * dijeda atau sudah selesai, karena justru di situ lokasi asli paling
     * gampang muncul lagi.
     */
    private synchronized void republishHeld() {
        try {
            if (!active || lm == null || heldSample == null) return;
            if (deliver(heldSample)) holdCount++;
        } catch (Exception e) {
            // Task berjadwal yang melempar akan dibatalkan diam-diam oleh
            // executor - dan hilangnya penahan ini tidak akan terlihat
            // sampai lokasi asli tiba-tiba muncul lagi.
            lastError = "Penahan lokasi: " + e.getMessage();
        }
    }

    private void startHolder() {
        stopHolder();
        holder = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mock-loc-hold");
            t.setDaemon(true);
            return t;
        });
        holder.scheduleWithFixedDelay(this::republishHeld,
                HOLD_INTERVAL_MS, HOLD_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private void stopHolder() {
        if (holder != null) {
            holder.shutdownNow();
            holder = null;
        }
    }

    private Location buildLocation(String provider, TrackSample s) {
        Location loc = new Location(provider);
        loc.setLatitude(s.lat);
        loc.setLongitude(s.lon);
        loc.setAltitude(s.elevationM);
        loc.setAccuracy((float) Math.max(1.0, s.accuracyM));
        loc.setSpeed((float) Math.max(0, s.speedMs));
        loc.setBearing((float) s.bearingDeg);
        loc.setTime(System.currentTimeMillis());
        // Wajib sejak API 17; tanpa ini banyak aplikasi membuang lokasinya
        // karena dianggap basi.
        loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // FusedLocationProvider menolak lokasi tanpa akurasi turunan ini
            // pada sebagian perangkat.
            loc.setVerticalAccuracyMeters((float) Math.max(1.0, s.accuracyM * 1.5));
            loc.setSpeedAccuracyMetersPerSecond(0.35f);
            loc.setBearingAccuracyDegrees(6.0f);
        }
        return loc;
    }

    /** Lepaskan penyedia tiruan dan kembalikan lokasi ke perilaku normal. */
    public synchronized void stop() {
        if (active) android.util.Log.d("TrailPulseMock", "stop() melepas providers=" + providers);
        stopHolder();
        heldSample = null;
        if (lm != null) {
            for (String p : providers) {
                try { lm.setTestProviderEnabled(p, false); } catch (Exception ignored) { }
                try { lm.removeTestProvider(p); } catch (Exception ignored) { }
            }
        }
        providers.clear();
        active = false;
    }

    /**
     * Cek cepat apakah aplikasi ini sudah dipilih sebagai aplikasi lokasi
     * tiruan, dengan mendaftar lalu langsung melepas penyedia percobaan.
     */
    @SuppressLint("MissingPermission")
    public static String diagnose(Context ctx) {
        LocationManager lm = (LocationManager) ctx.getApplicationContext()
                .getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return "LocationManager tidak tersedia.";
        String p = LocationManager.GPS_PROVIDER;
        try {
            try { lm.removeTestProvider(p); } catch (Exception ignored) { }
            lm.addTestProvider(p, false, false, false, false, true, true, true,
                    android.location.Criteria.POWER_LOW,
                    android.location.Criteria.ACCURACY_FINE);
            lm.removeTestProvider(p);
            return "Siap: aplikasi ini sudah dipilih sebagai aplikasi lokasi tiruan.";
        } catch (SecurityException e) {
            return "Belum siap: buka Opsi pengembang > \"Pilih aplikasi lokasi tiruan\" "
                 + "lalu pilih TrailPulse.";
        } catch (Exception e) {
            return "Belum siap: " + e.getMessage();
        }
    }
}

package com.alimoto.trailpulse.sim;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.content.Context;

import com.alimoto.trailpulse.ble.HeartRateGattServer;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.model.TrackSample;

/**
 * Titik kumpul untuk "sink sistem": jalur keluar simulasi yang bukan berkas,
 * melainkan langsung ke lapisan perangkat.
 *
 * <ul>
 *   <li>{@link MockLocationInjector} - posisi masuk ke penyedia lokasi tiruan
 *       Android, sehingga aplikasi lain di HP ini membacanya seperti GPS asli.</li>
 *   <li>{@link HeartRateGattServer} - BPM disiarkan sebagai peripheral BLE
 *       Heart Rate Service standar, sehingga aplikasi kebugaran bisa
 *       memasangkannya seperti chest strap.</li>
 * </ul>
 *
 * Dipegang sebagai singleton supaya {@link SimulationService} bisa mendorong
 * data dan layar Sistem bisa membaca status yang sama tanpa keduanya saling
 * memegang referensi.
 */
public class SystemSinks {

    private static SystemSinks instance;

    public static synchronized SystemSinks get() {
        if (instance == null) instance = new SystemSinks();
        return instance;
    }

    private final MockLocationInjector location = new MockLocationInjector();
    private final HeartRateGattServer heartRate = new HeartRateGattServer();

    /**
     * true selagi lokasi tiruan aktif KARENA tab Mock Lokasi (titik statis),
     * bukan karena simulasi biasa berjalan. Kedua sumber sama-sama menulis ke
     * {@link #location} yang sama, jadi keduanya tidak boleh aktif berbarengan
     * - lihat pengecekan di SimulateFragment.playRealtime() dan
     * MockLocationFragment.togglePlayStop().
     */
    private boolean mockStandaloneActive;

    /** Siaran BLE HR sedang diminta (dinyalakan lewat start*, belum stopAll). */
    private volatile boolean bleWanted;
    private Context appCtx;
    private long lastBleRetryMs;
    /** Jeda antar percobaan menyalakan ulang siaran BLE yang mati. */
    private static final long BLE_RETRY_MS = 15_000;

    private SystemSinks() {}

    public MockLocationInjector location() { return location; }
    public HeartRateGattServer heartRate() { return heartRate; }

    public boolean isMockStandaloneActive() { return mockStandaloneActive; }
    public void setMockStandaloneActive(boolean active) { mockStandaloneActive = active; }

    public boolean anyActive() { return location.isActive() || heartRate.isRunning(); }

    /**
     * Nyalakan sink yang diaktifkan pengguna di setelan.
     * @return keterangan hasil, siap ditampilkan apa adanya
     */
    public String startEnabled(Context ctx) {
        AppPrefs prefs = new AppPrefs(ctx);
        StringBuilder sb = new StringBuilder();

        if (prefs.mockLocationEnabled()) {
            boolean ok = location.start(ctx);
            sb.append(ok
                    ? "Lokasi tiruan aktif pada " + location.getActiveProviders() + ". "
                    : "Lokasi tiruan GAGAL: " + location.getLastError() + " ");
        }

        if (prefs.bleHeartRateEnabled()) startBle(ctx, prefs, sb);

        return sb.length() == 0 ? "Tidak ada sink sistem yang diaktifkan." : sb.toString().trim();
    }

    /**
     * Seperti {@link #startEnabled}, tetapi hanya menyalakan sink yang diaktifkan
     * dan BELUM berjalan; yang sudah aktif tidak disentuh.
     *
     * Dulu service memanggil startEnabled() hanya bila tidak ada sink sama
     * sekali yang aktif. Karena lokasi tiruan sengaja dibiarkan menyala
     * sesudah simulasi selesai, sesi berikutnya (mis. workout setelah lari)
     * melewati penyalaan BLE seluruhnya - BPM tidak pernah disiarkan.
     * Lokasi tiruan yang sudah aktif tetap tidak di-restart supaya tidak ada
     * celah GPS asli.
     */
    public String startMissing(Context ctx) {
        AppPrefs prefs = new AppPrefs(ctx);
        StringBuilder sb = new StringBuilder();
        if (prefs.mockLocationEnabled() && !location.isActive()) {
            boolean ok = location.start(ctx);
            sb.append(ok
                    ? "Lokasi tiruan aktif pada " + location.getActiveProviders() + ". "
                    : "Lokasi tiruan GAGAL: " + location.getLastError() + " ");
        }
        if (prefs.bleHeartRateEnabled()) {
            if (heartRate.isRunning()) {
                bleWanted = true;
                appCtx = ctx.getApplicationContext();
            } else {
                startBle(ctx, prefs, sb);
            }
        }
        return sb.toString().trim();
    }

    private void startBle(Context ctx, AppPrefs prefs, StringBuilder sb) {
        appCtx = ctx.getApplicationContext();
        bleWanted = true;
        lastBleRetryMs = android.os.SystemClock.elapsedRealtime();
        applyBleName(ctx, prefs.bleDeviceName());
        boolean ok = heartRate.start(ctx);
        sb.append(ok
                ? "Peripheral BLE HR menyiarkan. "
                : "BLE HR GAGAL: " + heartRate.getLastError() + " ");
    }

    /**
     * Ubah nama perangkat Bluetooth agar mudah dikenali saat memindai.
     * Ini mengubah nama Bluetooth HP secara global, jadi hanya dilakukan bila
     * pengguna memang mengaktifkan siaran BLE.
     */
    @SuppressLint("MissingPermission")
    private void applyBleName(Context ctx, String name) {
        try {
            BluetoothManager bm = (BluetoothManager) ctx.getApplicationContext()
                    .getSystemService(Context.BLUETOOTH_SERVICE);
            BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
            if (adapter != null && name != null && !name.trim().isEmpty()) {
                adapter.setName(name.trim());
            }
        } catch (Exception ignored) {
            // Bukan kegagalan fatal: siaran tetap jalan dengan nama bawaan HP.
        }
    }

    /** Teruskan satu sampel simulasi ke seluruh sink yang aktif. */
    public void push(TrackSample s) {
        if (s == null) return;
        location.push(s);
        heartRate.setBpm(s.heartRate);
        healBle();
    }

    /**
     * Siaran BLE bisa mati diam-diam di tengah sesi: iklan ditolak stack
     * (kode galat asinkron), Bluetooth sempat dimatikan, dsb. Selama pengguna
     * masih memintanya, coba nyalakan lagi berkala alih-alih membiarkan BPM
     * hilang sampai sesi berakhir.
     */
    private void healBle() {
        if (!bleWanted || heartRate.isRunning() || appCtx == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastBleRetryMs < BLE_RETRY_MS) return;
        lastBleRetryMs = now;
        heartRate.start(appCtx);
    }

    public void stopAll() {
        bleWanted = false;
        location.stop();
        heartRate.stop();
    }

    /** Ringkasan status untuk layar diagnostik. */
    public String status() {
        StringBuilder sb = new StringBuilder();
        sb.append("Lokasi tiruan: ")
          .append(location.isActive()
                  ? "AKTIF pada " + location.getActiveProviders()
                    + ", " + location.getPushCount() + " posisi terkirim"
                    + ", " + location.getHoldCount() + " pancar ulang penahan"
                    // Dua jalur berbeda menulis ke sink yang sama (lihat javadoc
                    // mockStandaloneActive) - tanpa ini, layar Sistem tidak bisa
                    // membedakan "aktif karena simulasi jalan" dari "aktif karena
                    // ditinggal menyala di tab Mock Lokasi", yang justru salah satu
                    // sumber kebingungan pengguna soal dua tempat yang sama-sama
                    // mengatur lokasi tiruan.
                    + (mockStandaloneActive
                        ? " (diaktifkan manual dari Mock Lokasi titik statis)"
                        : " (diaktifkan otomatis oleh simulasi)")
                  : "tidak aktif");
        if (!location.getLastError().isEmpty()) {
            sb.append("\n  catatan: ").append(location.getLastError());
        }

        sb.append("\n\nBLE Heart Rate: ")
          .append(heartRate.isRunning()
                  ? "MENYIARKAN, " + heartRate.getSubscriberCount() + " pelanggan, "
                    + heartRate.getNotifyCount() + " notifikasi, terakhir "
                    + heartRate.getLastBpm() + " bpm"
                  : "tidak aktif");
        if (!heartRate.getLastError().isEmpty()) {
            sb.append("\n  catatan: ").append(heartRate.getLastError());
        }
        if (heartRate.isRunning() && heartRate.getSubscriberCount() > 0) {
            sb.append("\n  pelanggan: ").append(heartRate.subscriberAddresses());
        }
        return sb.toString();
    }
}

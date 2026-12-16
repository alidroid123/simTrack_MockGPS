package com.alimoto.trailpulse.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.SubPageActivity;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.sim.MockLocationInjector;
import com.alimoto.trailpulse.sim.OverlayControls;
import com.alimoto.trailpulse.sim.SimSession;
import com.alimoto.trailpulse.sim.SystemSinks;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Halaman "Perangkat" (mode Lanjutan): menyalakan jalur keluar simulasi ke
 * lapisan perangkat, plus setelan routing dan latar belakang.
 *
 * Dua sink dengan sifat yang sangat berbeda, dan perbedaannya sengaja
 * dijelaskan di layar supaya tidak dinyalakan tanpa sadar:
 *
 * <ul>
 *   <li><b>Lokasi tiruan</b> memakai API resmi Android dan memengaruhi
 *       <b>seluruh aplikasi</b> di perangkat selama menyala.</li>
 *   <li><b>BLE Heart Rate</b> hanya membuat perangkat ini terlihat sebagai
 *       chest strap standar; aplikasi lain harus memilih memasangkannya, dan
 *       biasanya perlu HP kedua.</li>
 * </ul>
 */
public class SystemFragment extends Fragment {

    private static final int REQ_PERMS = 4310;

    private AppPrefs prefs;
    private FormBuilder f;
    private MaterialSwitch swMock, swBle, swFloating;
    private EditText etBleName, etTestLat, etTestLon, etOsrm;
    private TextView statusView, readinessView, batteryView, overlayView;
    private LinearLayout statusChips;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override public void run() {
            updateStatus();
            ui.postDelayed(this, 1500);
        }
    };

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        prefs = new AppPrefs(requireContext());
        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        f.hero("📡", "Perangkat", "Lokasi tiruan, siaran detak jantung BLE, dan routing.",
                R.color.hero_device_start, R.color.hero_device_end);

        // ------------------------------------------------------------ GPS

        f.header("📍 Lokasi tiruan tingkat sistem");
        f.note("Membuat HP ini \"berbohong\" soal lokasinya ke SEMUA aplikasi lain, "
             + "seolah-olah Anda sedang bergerak mengikuti rute simulasi.");
        f.note("Memakai API resmi Android (LocationManager.addTestProvider) yang "
             + "memang disediakan untuk menguji aplikasi berbasis lokasi tanpa "
             + "harus berpindah tempat sungguhan.");
        f.calloutNote("Selama menyala, posisi yang disuntikkan terbaca oleh SEMUA "
             + "aplikasi di HP ini, bukan hanya aplikasi Anda. Pakai untuk menguji "
             + "aplikasi sendiri. Memakainya terhadap layanan pihak ketiga - papan "
             + "peringkat, telematik asuransi, absensi berbasis lokasi - melanggar "
             + "ketentuan layanan mereka. Matikan lagi setelah selesai menguji.", true);

        swMock = f.toggle("Aktifkan lokasi tiruan saat simulasi berjalan",
                prefs.mockLocationEnabled());

        f.calloutNote("Sakelar ini cuma berlaku saat simulasi diputar real-time - lokasi "
             + "tiruan otomatis mengikuti rute (atau titik diam untuk Workout). Untuk sekadar "
             + "memancarkan SATU titik statis tanpa simulasi, pakai Mock Lokasi titik statis - "
             + "keduanya memakai penyedia lokasi tiruan yang sama, dan status di bawah "
             + "(📶 Status) menyebutkan dari mana ia dinyalakan.", false);
        f.button("Buka Mock Lokasi titik statis", R.drawable.ic_pin_drop,
                FormBuilder.ButtonStyle.TONAL,
                x -> SubPageActivity.open(requireContext(), SubPageActivity.PAGE_MOCK));

        f.note("Tiga syarat di perangkat:\n"
             + "  1. Opsi pengembang aktif\n"
             + "  2. Opsi pengembang > \"Pilih aplikasi lokasi tiruan\" diarahkan ke TrailPulse\n"
             + "  3. Izin lokasi presisi diberikan ke aplikasi ini");

        f.note("Selama menyala, posisi terakhir dipancarkan ulang beberapa kali per detik "
             + "(\"penahan lokasi\") supaya tidak terlihat basi oleh aplikasi lain. Penahan "
             + "ini tetap bekerja saat simulasi dijeda, selesai, atau sedang mensimulasikan "
             + "sinyal hilang - posisi membeku di titik terakhir, bukan kembali ke lokasi asli.");

        readinessView = f.readout("Tekan \"Cek kesiapan\" untuk memeriksa.");

        f.button("Cek kesiapan lokasi tiruan", R.drawable.ic_checklist, FormBuilder.ButtonStyle.TONAL, x -> {
            readinessView.setText(MockLocationInjector.diagnose(requireContext()));
        });
        f.button("Buka Opsi pengembang", R.drawable.ic_developer, FormBuilder.ButtonStyle.OUTLINED, x -> openDeveloperOptions());
        f.button("Minta izin yang diperlukan", R.drawable.ic_shield, FormBuilder.ButtonStyle.OUTLINED, x -> requestPermissions());

        // ------------------------------------------------------------ BLE

        f.header("💓 Detak jantung sebagai perangkat BLE");
        f.note("Membuat HP ini berpura-pura jadi chest strap detak jantung Bluetooth, "
             + "supaya aplikasi kebugaran lain bisa memindai dan membacanya seperti alat "
             + "sungguhan.");
        f.note("Teknisnya: menyiarkan Heart Rate Service resmi Bluetooth SIG "
             + "(UUID 0x180D). Aplikasi kebugaran memindai, memasangkan, lalu "
             + "berlangganan notifikasi BPM (detak per menit) seperti biasa. Paket yang "
             + "dikirim juga membawa RR-Interval (jeda antar detak), jadi aplikasi yang "
             + "menghitung HRV (variasi detak jantung) tetap mendapat data.");
        f.calloutNote("Stack Bluetooth Android umumnya tidak memantulkan siaran ke "
             + "dirinya sendiri, jadi aplikasi di HP yang SAMA biasanya tidak akan "
             + "menemukannya. Jalankan TrailPulse di satu HP dan aplikasi yang diuji "
             + "di HP kedua. Sebagian chipset juga tidak mendukung mode ini sama sekali.",
             false);

        swBle = f.toggle("Siarkan BPM lewat BLE saat simulasi berjalan",
                prefs.bleHeartRateEnabled());
        etBleName = f.text("Nama perangkat saat dipindai", prefs.bleDeviceName());
        f.calloutNote("Mengubah nama ini mengubah nama Bluetooth HP Anda secara "
             + "global (terlihat di semua perangkat lain juga).", true);

        // -------------------------------------------------------- pengujian

        f.header("🧪 Uji cepat tanpa menjalankan simulasi");
        f.note("Menyalakan sink (jalur keluar ke lokasi/BLE), mengirim satu posisi "
             + "diam dan satu nilai BPM, supaya Anda bisa mengeceknya di aplikasi peta "
             + "atau pemindai BLE tanpa perlu menjalankan simulasi penuh.");
        double[] mockPoint = prefs.loadMockPoint();
        etTestLat = f.number("Lintang uji",
                mockPoint != null ? String.format(Locale.US, "%.6f", mockPoint[0]) : "-6.208800", true);
        etTestLon = f.number("Bujur uji",
                mockPoint != null ? String.format(Locale.US, "%.6f", mockPoint[1]) : "106.845600", true);
        f.button("Ambil dari titik Mock Lokasi", R.drawable.ic_pin_drop,
                FormBuilder.ButtonStyle.TONAL, x -> useMockLocationPoint());

        f.button("Nyalakan sink + kirim 1 titik uji", R.drawable.ic_send, FormBuilder.ButtonStyle.FILLED,
                x -> testPush());
        f.button("Matikan semua sink sekarang", R.drawable.ic_power_off, FormBuilder.ButtonStyle.OUTLINED, x -> {
            SystemSinks.get().stopAll();
            updateStatus();
            toast("Sink dimatikan.");
        });

        // -------------------------------------------------- latar belakang

        f.header("🔋 Berjalan saat aplikasi ditutup");
        f.note("Simulasi real-time tetap berjalan di latar belakang walau aplikasi "
             + "ditutup atau digeser dari daftar aplikasi terkini. Notifikasinya "
             + "membawa tombol Jeda/Lanjutkan/Hentikan supaya sesi tetap bisa "
             + "dikendalikan tanpa membuka aplikasi.");
        f.calloutNote("Sebagian ROM (Xiaomi, Oppo, Vivo, Samsung dengan mode hemat "
             + "baterai agresif) tetap membekukan aplikasi ini walau sedang berjalan "
             + "di latar depan resminya. Kalau simulasi berhenti sendiri saat layar "
             + "mati, kecualikan aplikasi ini dari optimasi baterai di bawah, dan kunci "
             + "aplikasi di daftar aplikasi terkini bila ROM Anda menyediakannya.", false);

        batteryView = f.readout("-");
        f.button("Kecualikan dari optimasi baterai", R.drawable.ic_battery,
                FormBuilder.ButtonStyle.TONAL, x -> requestIgnoreBatteryOptimizations());

        // ------------------------------------------- panel kendali mengambang

        f.header("🧭 Tombol mengambang saat aplikasi ditutup");
        f.note("Menampilkan panel kecil berisi tombol Putar/Jeda dan Hentikan di atas "
             + "aplikasi lain selama simulasi berjalan, lengkap dengan waktu, jarak, dan "
             + "detak terakhir. Panelnya bisa digeser ke mana saja, dan otomatis hilang "
             + "saat aplikasi ini sendiri sedang dibuka.");
        f.note("Memakai izin \"Tampilkan di atas aplikasi lain\", bukan layanan "
             + "aksesibilitas - izin aksesibilitas memberi hak membaca isi layar aplikasi "
             + "lain, jauh lebih luas dari yang dibutuhkan dua tombol ini.");

        swFloating = f.toggle("Tampilkan tombol mengambang saat simulasi berjalan",
                prefs.floatingControlsEnabled());
        swFloating.setOnCheckedChangeListener((btn, checked) -> onFloatingToggled(checked));
        overlayView = f.readout("-");
        f.button("Beri izin tampil di atas aplikasi lain", R.drawable.ic_overlay, FormBuilder.ButtonStyle.OUTLINED, x -> requestOverlayPermission());

        f.header("🗺️ Routing");
        etOsrm = f.text("Base URL OSRM (mesin pencari rute jalan)", prefs.getOsrmUrl());
        f.note("Dipakai \"Ikuti jalan\" di halaman Rute. Bawaannya server demo publik OSRM: "
             + "gratis, tanpa kunci, tapi dibatasi lajunya. Untuk pemakaian rutin, jalankan "
             + "OSRM sendiri lalu tempel URL-nya di sini. Kosongkan untuk kembali ke bawaan.");

        f.header("📶 Status");
        statusChips = f.statTiles(null, "Lokasi tiruan", "-", "BLE HR", "-");
        statusView = f.readout("-");

        f.button("Simpan setelan", R.drawable.ic_save, FormBuilder.ButtonStyle.FILLED, x -> save());
    }

    // ------------------------------------------------------------- actions

    private void save() {
        prefs.saveSystemSinks(swMock.isChecked(), swBle.isChecked(),
                etBleName.getText().toString());
        prefs.saveOsrmUrl(etOsrm.getText().toString());
        toast("Setelan perangkat disimpan.");
    }

    /** Isi lintang/bujur uji dari titik yang sedang dipilih di tab Mock Lokasi,
     *  supaya uji cepat di sini tidak perlu mengetik ulang koordinat manual. */
    private void useMockLocationPoint() {
        double[] p = prefs.loadMockPoint();
        if (p == null) {
            toast("Belum ada titik Mock Lokasi. Buka Mock Lokasi titik statis lalu ketuk peta.");
            return;
        }
        etTestLat.setText(String.format(Locale.US, "%.6f", p[0]));
        etTestLon.setText(String.format(Locale.US, "%.6f", p[1]));
        toast("Titik uji diisi dari Mock Lokasi.");
    }

    private void testPush() {
        save();
        String result = SystemSinks.get().startEnabled(requireContext());

        TrackSample s = new TrackSample();
        s.lat = FormBuilder.parseDouble(etTestLat, -6.2088);
        s.lon = FormBuilder.parseDouble(etTestLon, 106.8456);
        s.elevationM = 25;
        s.accuracyM = 5;
        s.speedMs = 0;
        s.bearingDeg = 0;
        s.heartRate = 72;
        s.gpsFix = true;
        s.timestampMs = System.currentTimeMillis();
        SystemSinks.get().push(s);

        updateStatus();
        toast(result);
    }

    /**
     * Centang panel mengambang. Izin overlay diminta saat itu juga kalau
     * belum ada - mencentang lalu tidak terjadi apa-apa saat simulasi jalan
     * adalah kegagalan diam-diam yang paling membingungkan di sini.
     */
    private void onFloatingToggled(boolean checked) {
        prefs.setFloatingControlsEnabled(checked);
        if (checked && !OverlayControls.canDraw(requireContext())) {
            toast("Izin \"Tampilkan di atas aplikasi lain\" belum diberikan - "
                + "aktifkan untuk TrailPulse di layar berikut.");
            requestOverlayPermission();
        } else if (!checked) {
            OverlayControls.get().hide();
        } else if (SimSession.get().getState() == SimSession.State.RUNNING) {
            // Sesi sudah berjalan saat dicentang: panel muncul begitu layar
            // ini ditinggalkan, tanpa perlu memulai ulang simulasi.
            OverlayControls.get().show(requireContext());
        }
        updateOverlayStatus();
    }

    private void requestOverlayPermission() {
        if (OverlayControls.canDraw(requireContext())) {
            toast("Izin tampil di atas aplikasi lain sudah diberikan.");
            updateOverlayStatus();
            return;
        }
        try {
            startActivity(OverlayControls.permissionIntent(requireContext()));
        } catch (Exception e) {
            toast("Tidak bisa membuka layar izin otomatis. Buka manual: "
                + "Setelan > Aplikasi > TrailPulse > Tampilkan di atas aplikasi lain.");
        }
    }

    private void updateOverlayStatus() {
        if (overlayView == null) return;
        boolean allowed = OverlayControls.canDraw(requireContext());
        boolean on = prefs.floatingControlsEnabled();

        // Izin sering baru diberikan SESUDAH simulasi berjalan (pengguna
        // kembali dari layar setelan). Tanpa ini, panel baru muncul di sesi
        // berikutnya - padahal yang dinanti pengguna adalah sesi ini.
        if (on && allowed && SimSession.get().getState() == SimSession.State.RUNNING) {
            OverlayControls.get().show(requireContext());
        }
        overlayView.setText(
                (allowed ? "Izin overlay: diberikan." : "Izin overlay: BELUM diberikan.")
              + (on
                    ? (allowed
                        ? "\nPanel akan muncul saat simulasi berjalan dan aplikasi ini ditinggalkan."
                        : "\nPanel tidak akan muncul sampai izinnya diberikan.")
                    : "\nPanel mengambang dimatikan."));
    }

    /**
     * Minta pengecualian optimasi baterai. Dialog langsungnya
     * (ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS) tidak ada di semua ROM,
     * jadi kalau ditolak sistem, dibuka daftar setelannya supaya pengguna
     * tetap bisa mengaturnya manual - bukan gagal diam-diam.
     */
    private void requestIgnoreBatteryOptimizations() {
        if (isIgnoringBatteryOptimizations()) {
            toast("Aplikasi ini sudah dikecualikan dari optimasi baterai.");
            updateBatteryStatus();
            return;
        }
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(android.net.Uri.parse("package:" + requireContext().getPackageName()));
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                toast("Cari TrailPulse di daftar, lalu pilih \"Jangan optimalkan\".");
            } catch (Exception e2) {
                toast("Tidak bisa membuka setelan baterai otomatis. Buka manual: "
                    + "Setelan > Aplikasi > TrailPulse > Baterai.");
            }
        }
    }

    private boolean isIgnoringBatteryOptimizations() {
        try {
            android.os.PowerManager pm = (android.os.PowerManager)
                    requireContext().getSystemService(android.content.Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(
                    requireContext().getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    private void updateBatteryStatus() {
        if (batteryView == null) return;
        boolean exempt = isIgnoringBatteryOptimizations();
        batteryView.setText(exempt
                ? "Optimasi baterai: DIKECUALIKAN.\nSimulasi aman berjalan lama walau aplikasi ditutup."
                : "Optimasi baterai: masih aktif untuk aplikasi ini.\nSesi panjang berisiko "
                + "dibekukan sistem saat layar mati.");
    }

    private void openDeveloperOptions() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_DEVICE_INFO_SETTINGS));
                toast("Ketuk \"Nomor bentukan\" 7 kali untuk membuka Opsi pengembang.");
            } catch (Exception e2) {
                toast("Tidak bisa membuka Setelan otomatis. Buka manual: "
                    + "Setelan > Sistem > Opsi pengembang.");
            }
        }
    }

    private void requestPermissions() {
        List<String> need = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(requireContext(),
                    Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.BLUETOOTH_ADVERTISE);
            }
            if (ContextCompat.checkSelfPermission(requireContext(),
                    Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                need.add(Manifest.permission.BLUETOOTH_CONNECT);
            }
        }
        if (need.isEmpty()) {
            toast("Semua izin sudah diberikan.");
            return;
        }
        ActivityCompat.requestPermissions(requireActivity(),
                need.toArray(new String[0]), REQ_PERMS);
    }

    private void updateStatus() {
        if (statusView == null) return;
        updateBatteryStatus();
        updateOverlayStatus();
        statusChips = f.statTiles(statusChips,
                "Lokasi tiruan", SystemSinks.get().location().isActive() ? "AKTIF" : "nonaktif",
                "BLE HR", SystemSinks.get().heartRate().isRunning() ? "AKTIF" : "nonaktif");
        StringBuilder sb = new StringBuilder(SystemSinks.get().status());
        sb.append("\n\nIzin:");
        sb.append("\n  Lokasi presisi: ").append(granted(Manifest.permission.ACCESS_FINE_LOCATION));
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            sb.append("\n  BLUETOOTH_ADVERTISE: ").append(granted(Manifest.permission.BLUETOOTH_ADVERTISE));
            sb.append("\n  BLUETOOTH_CONNECT: ").append(granted(Manifest.permission.BLUETOOTH_CONNECT));
        }
        sb.append(String.format(Locale.US, "%nAndroid API %d", Build.VERSION.SDK_INT));
        statusView.setText(sb.toString());
    }

    private String granted(String perm) {
        return ContextCompat.checkSelfPermission(requireContext(), perm)
                == PackageManager.PERMISSION_GRANTED ? "diberikan" : "BELUM";
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_LONG).show();
    }

    @Override public void onResume() {
        super.onResume();
        ui.post(refresher);
    }

    @Override public void onPause() {
        ui.removeCallbacks(refresher);
        if (swMock != null) {
            prefs.saveSystemSinks(swMock.isChecked(), swBle.isChecked(),
                    etBleName.getText().toString());
            prefs.saveOsrmUrl(etOsrm.getText().toString());
        }
        super.onPause();
    }
}

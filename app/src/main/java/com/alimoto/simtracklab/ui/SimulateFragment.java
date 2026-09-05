package com.alimoto.simtracklab.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.alimoto.simtracklab.R;
import com.alimoto.simtracklab.data.AppPrefs;
import com.alimoto.simtracklab.engine.PacingModel;
import com.alimoto.simtracklab.engine.Physiology;
import com.alimoto.simtracklab.engine.Rng;
import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.AthleteProfile;
import com.alimoto.simtracklab.model.EffortPreset;
import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.model.SimulationConfig;
import com.alimoto.simtracklab.model.TrackSample;
import com.alimoto.simtracklab.sim.SimSession;
import com.alimoto.simtracklab.sim.SimulationService;
import com.alimoto.simtracklab.sim.SystemSinks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Panel kendali simulasi.
 *
 * Dua mode menjalankan:
 *  - "Generate langsung" menghitung seluruh aktivitas dalam sekejap. Ini yang
 *    dipakai kalau tujuannya membuat data uji untuk backend.
 *  - "Putar real-time" menjalankan simulasi 1 sampel per detik lewat
 *    foreground service, sehingga terlihat seperti sesi yang benar-benar
 *    berjalan - berguna untuk menguji perilaku aplikasi saat merekam.
 */
public class SimulateFragment extends Fragment implements SimSession.Listener {

    private AppPrefs prefs;
    private SimulationConfig cfg;

    private FormBuilder.Dropdown spType, spEffort;
    /** Preset yang sedang ditawarkan di dropdown "Pola usaha", terfilter
     *  sesuai "Jenis" aktivitas yang sedang dipilih - lihat {@link #effortPresetsFor}.
     *  Indeks dropdown memetakan ke daftar INI, bukan ke EffortPreset.values(). */
    private List<EffortPreset> effortOptions;
    private FormBuilder.Slider slTemp, slHum, slWind, slNoise, slDropout, slPause, slPlayback;
    private EditText etLoops, etSeed, etDataset, etMaxDur, etTargetPace;
    private MaterialSwitch swAutoPause, swStamp;
    private TextView estimate, live, effortInfo;
    private ChartView chart;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Float> hrSeries = new ArrayList<>();
    private final List<Float> speedSeries = new ArrayList<>();
    private final List<Float> eleSeries = new ArrayList<>();
    /** Detik ke berapa titik TERAKHIR di atas berada - dipakai label sumbu
     *  waktu di bawah grafik (lihat ChartView.setDurationSec). Terus maju
     *  selama simulasi real-time berjalan, tetap di akhir sesi setelah
     *  generate instan atau selesai. */
    private double seriesDurationSec = 0;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_simulate, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        prefs = new AppPrefs(requireContext());
        cfg = SimSession.get().getConfig();
        if (cfg == null) {
            cfg = prefs.loadConfig();
            SimSession.get().setConfig(cfg);
        }

        LinearLayout root = v.findViewById(R.id.form_container);
        FormBuilder f = new FormBuilder(requireContext(), root);

        f.header("🏃 Aktivitas");
        List<String> types = new ArrayList<>();
        for (ActivityType t : ActivityType.values()) types.add(t.label);
        spType = f.spinner("Jenis", types, cfg.activityType.ordinal());

        effortOptions = effortPresetsFor(cfg.activityType, prefs.loadAthlete());
        int effortIdx = Math.max(0, effortOptions.indexOf(cfg.effort));
        spEffort = f.spinner("Pola usaha", effortLabels(effortOptions), effortIdx);
        effortInfo = f.note("");

        etTargetPace = f.number("Kecepatan target m/s (0 = ikut pola usaha)",
                fmt(cfg.targetSpeedMs), true);
        etLoops = f.number("Jumlah putaran rute", String.valueOf(cfg.loopCount), false);
        etMaxDur = f.number("Batas durasi detik (0 = tanpa batas)",
                String.valueOf(cfg.maxDurationSec), false);

        f.header("🌦️ Lingkungan");
        f.note("Suhu dan kelembapan menambah beban kardiovaskular pada usaha yang sama; "
             + "angin masuk ke perhitungan daya, terutama untuk sepeda.");
        slTemp = f.slider("Suhu", 0, 45, cfg.environment.temperatureC, 45, " C", 0);
        slHum = f.slider("Kelembapan udara", 20, 100, cfg.environment.humidityPct, 80, " %", 0);
        slWind = f.slider("Kecepatan angin", 0, 15, cfg.environment.windSpeedMs, 60, " m/s", 1);

        f.header("📡 Realisme perekaman");
        f.note("Jejak yang terlalu bersih justru tidak wajar. Sebaran GPS, "
             + "kehilangan sinyal, dan jeda di persimpangan adalah bagian dari data asli.");
        f.calloutNote("Saat lokasi tiruan tingkat sistem menyala (tab Sistem), \"sinyal "
             + "terputus\" cuma MEMBEKUKAN posisi di titik terakhir - bukan melepas "
             + "kendali balik ke GPS asli.", false);
        slNoise = f.slider("Sebaran GPS", 0, 15, cfg.gpsNoiseMeters, 60, " m", 1);
        f.note("Meniru goyangan alami posisi yang selalu ada pada GPS sungguhan, dalam meter.");
        slDropout = f.slider("Peluang sinyal GPS terputus sesaat", 0, 3, cfg.gpsDropoutRate * 100, 60, " %", 2);
        f.note("Peluang, tiap detik, sinyal GPS \"hilang fix\" sebentar - seperti masuk "
             + "terowongan atau gedung tinggi.");
        swAutoPause = f.toggle("Jeda otomatis (lampu merah, persimpangan)", cfg.simulateAutoPause);
        slPause = f.slider("Rata-rata jeda per km", 0, 5, cfg.pauseProbabilityPerKm, 50, " x", 1);

        f.header("🔁 Keterulangan & penandaan");
        etSeed = f.number("Seed acak (angka kunci pengulangan)", String.valueOf(cfg.seed), false);
        f.note("Seed yang sama + setelan yang sama = jejak yang sama persis, "
             + "sampai ke digit koordinatnya. Ini yang membuat pengujian bisa diulang.");
        etDataset = f.text("Label dataset", cfg.datasetLabel);
        swStamp = f.toggle("Sertakan penanda data sintetis di metadata & header", cfg.stampSyntheticMetadata);
        f.note("Penanda ini yang dibaca backend Anda untuk memisahkan data uji dari "
             + "data sungguhan. Matikan hanya bila Anda memang sedang menguji "
             + "pendeteksian tanpa petunjuk metadata.");

        f.header("▶️ Pemutaran");
        slPlayback = f.slider("Percepatan real-time", 1, 120, cfg.playbackSpeed, 119, " x", 0);
        f.note("Seberapa cepat dibanding waktu asli - 1x berarti sesuai kecepatan "
             + "sungguhan, 60x berarti satu jam aktivitas diputar dalam satu menit.");
        f.note("Bila lokasi tiruan tingkat sistem sedang aktif (tab Sistem), "
             + "percepatan otomatis dikunci ke 1x. Memancarkan posisi yang melompat "
             + "puluhan meter per detik hanya menghasilkan kecepatan mustahil di "
             + "aplikasi penerima, jadi hasil ujinya tidak berarti.");

        estimate = f.readout("");
        f.onSliderChanged = this::updateEstimate;
        FormBuilder.onSelect(spType, this::onActivityTypeChanged);
        FormBuilder.onSelect(spEffort, this::updateEstimate);

        f.note("Tombol Generate / Putar / Jeda / Hentikan ada di baris aksi paling "
             + "bawah layar. Setiap ketuk meminta konfirmasi dan menampilkan setelan "
             + "yang sedang dipakai sebelum dijalankan.\n\n"
             + "Generate = hitung seluruh aktivitas sekaligus (instan, untuk membuat "
             + "berkas uji). Putar = jalankan 1 sampel per detik seperti sesi sungguhan.");

        f.header("📊 Monitor langsung");
        live = f.readout("Belum berjalan.");
        chart = new ChartView(requireContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, f.dp(170));
        lp.topMargin = f.dp(10);
        f.addView(chart, lp);

        BottomActionBar actions = v.findViewById(R.id.sim_actions);
        actions.add(R.drawable.ic_bolt, getString(R.string.act_generate),
                BottomActionBar.Style.NORMAL, x ->
                confirmAction("Generate langsung?",
                        "Menghitung seluruh aktivitas sekaligus dengan setelan berikut:",
                        this::generateNow));
        actions.add(R.drawable.ic_play, getString(R.string.act_play_realtime),
                BottomActionBar.Style.PRIMARY, x ->
                confirmAction("Putar real-time?",
                        "Menjalankan simulasi 1 sampel/detik di latar belakang dengan setelan berikut:",
                        this::playRealtime));
        actions.add(R.drawable.ic_pause, getString(R.string.act_pause),
                BottomActionBar.Style.NORMAL, x ->
                confirmAction("Jeda simulasi?",
                        "Simulasi yang sedang berjalan akan dijeda. Setelan saat ini:",
                        () -> SimulationService.send(requireContext(), SimulationService.ACTION_PAUSE)));
        actions.add(R.drawable.ic_stop, getString(R.string.act_stop),
                BottomActionBar.Style.DANGER, x ->
                confirmAction("Hentikan simulasi?",
                        "Simulasi yang sedang berjalan akan dihentikan. Setelan saat ini:",
                        () -> SimulationService.send(requireContext(), SimulationService.ACTION_STOP)));

        updateEstimate();
    }

    // ------------------------------------------------------- konfirmasi FAB

    /** Dialog konfirmasi + ringkasan setelan yang sedang aktif, dipakai oleh
     *  keempat tombol mengambang pemutaran supaya tidak ada aksi yang
     *  langsung berjalan tanpa pengguna melihat apa yang akan dipakai. */
    private void confirmAction(String title, String message, Runnable action) {
        if (!isAdded()) return;
        collect();
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(title)
                .setMessage(message + "\n\n" + configSummary())
                .setPositiveButton("Lanjutkan", (d, w) -> action.run())
                .setNegativeButton("Batal", null)
                .show();
    }

    private String configSummary() {
        return String.format(Locale.US,
                "Jenis: %s   |   Pola usaha: %s%n"
              + "Kecepatan target: %s   |   Putaran: %d   |   Batas durasi: %s%n"
              + "Suhu %.0f C   |   Kelembapan %.0f%%   |   Angin %.1f m/s%n"
              + "Sebaran GPS %.1f m   |   Peluang sinyal terputus %.1f%%   |   Jeda otomatis: %s%n"
              + "Seed: %d   |   Dataset: %s   |   Percepatan: %dx",
                cfg.activityType.label, cfg.effort.label,
                cfg.targetSpeedMs > 0 ? fmt(cfg.targetSpeedMs) + " m/s" : "ikut pola usaha",
                cfg.loopCount, cfg.maxDurationSec > 0 ? cfg.maxDurationSec + " s" : "tanpa batas",
                cfg.environment.temperatureC, cfg.environment.humidityPct, cfg.environment.windSpeedMs,
                cfg.gpsNoiseMeters, cfg.gpsDropoutRate * 100, cfg.simulateAutoPause ? "ya" : "tidak",
                cfg.seed, cfg.datasetLabel.isEmpty() ? "-" : cfg.datasetLabel, Math.round(cfg.playbackSpeed));
    }

    // -------------------------------------------------------------- config

    private void collect() {
        cfg.activityType = ActivityType.values()[spType.getSelectedItemPosition()];
        cfg.effort = effortOptions.get(spEffort.getSelectedItemPosition());
        cfg.targetSpeedMs = Math.max(0, FormBuilder.parseDouble(etTargetPace, 0));
        cfg.loopCount = Math.max(1, FormBuilder.parseInt(etLoops, 1));
        cfg.maxDurationSec = Math.max(0, FormBuilder.parseInt(etMaxDur, 0));
        cfg.environment.temperatureC = slTemp.value();
        cfg.environment.humidityPct = slHum.value();
        cfg.environment.windSpeedMs = slWind.value();
        cfg.gpsNoiseMeters = slNoise.value();
        cfg.gpsDropoutRate = slDropout.value() / 100.0;
        cfg.simulateAutoPause = swAutoPause.isChecked();
        cfg.pauseProbabilityPerKm = slPause.value();
        cfg.seed = FormBuilder.parseLong(etSeed, cfg.seed);
        cfg.datasetLabel = etDataset.getText().toString().trim();
        cfg.stampSyntheticMetadata = swStamp.isChecked();
        cfg.playbackSpeed = Math.max(1, slPlayback.value());
        cfg.athlete = prefs.loadAthlete();
        cfg.startEpochMs = System.currentTimeMillis();
        prefs.saveConfig(cfg);
        SimSession.get().setConfig(cfg);
    }

    /**
     * Preset "Pola usaha" yang masuk akal untuk kombinasi jenis aktivitas +
     * profil atlet - lihat {@link EffortPreset#suitableFor}. Tidak pernah
     * mengembalikan daftar kosong: "Recovery" (0.56 HRR) selalu di bawah
     * batas terendah mana pun, tapi fallback tetap dipasang supaya dropdown
     * tidak mungkin kosong seandainya batasnya diubah lagi nanti.
     */
    private static List<EffortPreset> effortPresetsFor(ActivityType type, AthleteProfile athlete) {
        List<EffortPreset> list = new ArrayList<>();
        for (EffortPreset e : EffortPreset.values()) {
            if (e.suitableFor(type, athlete)) list.add(e);
        }
        if (list.isEmpty()) list.add(EffortPreset.RECOVERY);
        return list;
    }

    private static List<String> effortLabels(List<EffortPreset> presets) {
        List<String> labels = new ArrayList<>();
        for (EffortPreset e : presets) labels.add(e.label);
        return labels;
    }

    /** Dipanggil saat "Jenis" aktivitas berganti. */
    private void onActivityTypeChanged() {
        refreshEffortOptions();
        updateEstimate();
    }

    /**
     * Saring ulang isi dropdown "Pola usaha" mengikuti jenis aktivitas DAN
     * profil atlet terbaru, mempertahankan pilihan yang sedang aktif bila
     * masih masuk akal.
     *
     * Profil dibaca ulang dari penyimpanan tiap kali, bukan dari cfg.athlete:
     * profil diubah di tab Atlet yang terpisah, jadi satu-satunya cara layar
     * ini tahu levelnya berganti adalah membaca lagi saat kembali terlihat
     * (lihat pemanggilan di onResume()).
     */
    private void refreshEffortOptions() {
        if (spType == null || spEffort == null || effortOptions == null) return;
        ActivityType type = ActivityType.values()[spType.getSelectedItemPosition()];
        EffortPreset current = effortOptions.get(spEffort.getSelectedItemPosition());

        List<EffortPreset> next = effortPresetsFor(type, prefs.loadAthlete());
        if (next.equals(effortOptions)) return;

        effortOptions = next;
        spEffort.setOptions(effortLabels(next), Math.max(0, next.indexOf(current)));
    }

    /** Penjelasan parameter template "Pola usaha" yang sedang dipilih. */
    private void updateEffortInfo() {
        if (effortInfo == null || spEffort == null) return;
        EffortPreset e = effortOptions.get(spEffort.getSelectedItemPosition());
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US,
                "\"%s\": target %.0f-%.0f%% HRR (tengah %.0f%%)  |  variasi acak +-%.0f%% HRR",
                e.label, e.intensityLow * 100, e.intensityHigh * 100,
                e.midIntensity() * 100, e.variability * 100));
        if (e.isIntervallic()) {
            int rest = Math.round(e.intervalWorkSec * 0.65f);
            sb.append(String.format(Locale.US,
                    "%nPola interval: blok kerja %ds, istirahat ~%ds (siklus %ds), kedalaman %.0f%%",
                    e.intervalWorkSec, rest, e.intervalWorkSec + rest, e.intervalDepth * 100));
        } else {
            sb.append("\nUsaha kontinu, tanpa blok interval.");
        }

        // Daftar yang tiba-tiba pendek tanpa penjelasan terbaca seperti opsi
        // yang hilang/bug - sebutkan jumlah dan alasannya apa adanya.
        int hidden = EffortPreset.values().length - effortOptions.size();
        if (hidden > 0) {
            ActivityType type = ActivityType.values()[spType.getSelectedItemPosition()];
            sb.append(String.format(Locale.US,
                    "%n%n%d pola usaha lain disembunyikan karena tidak masuk akal untuk "
                  + "%s pada profil level \"%s\" - ubah jenis aktivitas atau level "
                  + "kebugaran di tab Atlet untuk memunculkannya.",
                    hidden, type.label, prefs.loadAthlete().fitness.label));
        }
        effortInfo.setText(sb.toString());
    }

    /** Perkiraan hasil sebelum dijalankan - biar tidak perlu coba-coba. */
    private void updateEstimate() {
        if (estimate == null) return;
        updateEffortInfo();
        collect();
        Route r = SimSession.get().getRoute();
        double lengthM = (r != null ? r.totalDistanceM : 0) * cfg.loopCount;

        PacingModel pm = new PacingModel(cfg.athlete, cfg.activityType, cfg.effort,
                cfg.environment, new Rng(cfg.seed), cfg.targetSpeedMs);
        double v = pm.getBaseFlatSpeed();
        double hrMid = Physiology.hrForFraction(cfg.athlete, cfg.effort.midIntensity());

        StringBuilder sb = new StringBuilder();
        if (r == null || !r.isUsable()) {
            sb.append("Belum ada jalur. Buka tab Peta, ketuk beberapa titik, lalu \"Pakai jalur ini\".\n\n");
        } else {
            double durSec = v > 0.2 ? lengthM / v : 0;
            sb.append(String.format(Locale.US,
                    "Perkiraan: %.2f km, sekitar %s, pace %s /km%n",
                    lengthM / 1000.0, hms(durSec), pace(v)));
        }
        sb.append(String.format(Locale.US,
                "Kecepatan datar acuan %.2f m/s   |   HR target sekitar %.0f bpm (%.0f-%.0f%% HRR)%n"
              + "VO2max %.1f   |   HRmax %d   |   suhu %.0f C menambah beban %.1f%% HRR",
                v, hrMid, cfg.effort.intensityLow * 100, cfg.effort.intensityHigh * 100,
                Physiology.vo2max(cfg.athlete), Physiology.hrMax(cfg.athlete),
                cfg.environment.temperatureC, cfg.environment.heatStrainFraction() * 100));
        estimate.setText(sb.toString());
    }

    // ------------------------------------------------------------- running

    private void generateNow() {
        collect();
        if (!SimSession.get().isReady()) {
            toast("Pilih jalur dulu di tab Peta.");
            return;
        }
        resetSeries();
        live.setText("Menghitung...");
        // Sesi panjang (mis. 4 jam pada 1 Hz) berarti puluhan ribu langkah.
        // Dikerjakan di luar main thread supaya UI tidak membeku.
        io.execute(() -> {
            SimulatedActivity act;
            try {
                SimSession.get().prepare();
                act = SimSession.get().runToCompletion();
            } catch (Exception e) {
                // Satu exception di sini, kalau tidak ditangkap, membunuh
                // seluruh aplikasi walau terjadi di background thread -
                // bukan cuma layar ini yang force-close.
                act = null;
            }
            SimulatedActivity finalAct = act;
            post(() -> {
                if (finalAct == null) { toast("Gagal menjalankan simulasi."); return; }
                fillSeriesFrom(finalAct.samples);
                live.setText(summaryText(finalAct));
                toast("Selesai. Buka tab Hasil untuk menyimpan / mengirim.");
            });
        });
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    private void playRealtime() {
        if (SystemSinks.get().isMockStandaloneActive()) {
            if (!isAdded()) return;
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Mock Lokasi sedang aktif")
                    .setMessage("Hentikan dulu Mock Lokasi di tabnya sebelum menjalankan "
                            + "simulasi real-time - keduanya sama-sama memakai lokasi tiruan "
                            + "sistem dan tidak boleh aktif bersamaan.")
                    .setPositiveButton("Mengerti", null)
                    .show();
            return;
        }
        collect();
        if (!SimSession.get().isReady()) {
            toast("Pilih jalur dulu di tab Peta.");
            return;
        }
        resetSeries();
        SimSession.get().prepare();
        SimulationService.send(requireContext(), SimulationService.ACTION_START);
        toast("Simulasi berjalan di latar belakang.");
    }

    private void resetSeries() {
        hrSeries.clear(); speedSeries.clear(); eleSeries.clear();
        seriesDurationSec = 0;
        if (chart != null) chart.clear();
    }

    private void fillSeriesFrom(List<TrackSample> samples) {
        resetSeries();
        int stride = Math.max(1, samples.size() / 900);
        for (int i = 0; i < samples.size(); i += stride) {
            TrackSample s = samples.get(i);
            hrSeries.add((float) s.heartRate);
            speedSeries.add((float) (s.speedMs * 3.6));
            eleSeries.add((float) s.elevationM);
        }
        // Durasi asli sampel terakhir, BUKAN sampel terakhir yang kebetulan
        // terpilih stride - kalau (samples.size()-1) tidak habis dibagi
        // stride, titik terakhir yang tergambar sedikit lebih awal dari akhir
        // sesi sungguhan, dan label ujung sumbu waktu harus tetap akurat.
        if (!samples.isEmpty()) seriesDurationSec = samples.get(samples.size() - 1).elapsedSec;
        pushChart();
    }

    private void pushChart() {
        if (chart == null) return;
        List<ChartView.Series> list = new ArrayList<>();
        ChartView.Series hr = new ChartView.Series("HR", 0xFFE5484D);
        hr.values.addAll(hrSeries); hr.unit = " bpm";
        ChartView.Series sp = new ChartView.Series("Kecepatan", 0xFF0A7AFF);
        sp.values.addAll(speedSeries); sp.unit = " km/j";
        ChartView.Series el = new ChartView.Series("Elevasi", 0xFF2E9E5B);
        el.values.addAll(eleSeries); el.unit = " m";
        list.add(el); list.add(sp); list.add(hr);
        chart.setDurationSec(seriesDurationSec);
        chart.setSeries(list);
    }

    // ------------------------------------------------------------ listener

    @Override public void onTick(TrackSample s, double progress) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            hrSeries.add((float) s.heartRate);
            speedSeries.add((float) (s.speedMs * 3.6));
            eleSeries.add((float) s.elevationM);
            seriesDurationSec = s.elapsedSec;
            if (hrSeries.size() % 5 == 0) pushChart();
            int sec = (int) s.elapsedSec;
            // Langkah kumulatif cuma berarti untuk aktivitas kaki - engine
            // tidak pernah mengisinya untuk sepeda (lihat ActivitySimulator),
            // jadi disembunyikan alih-alih menampilkan "0 langkah" terus.
            boolean bike = cfg != null && cfg.activityType.isBike();
            String steps = bike ? "" : String.format(Locale.US, "   %d langkah", s.steps);
            live.setText(String.format(Locale.US,
                    "%02d:%02d:%02d   %.2f km   %s /km%n"
                  + "HR %d bpm   cad %d   %.0f W   %.0f kcal%s%n"
                  + "grade %+.1f%%   akurasi %.0f m   %s   (%.0f%%)",
                    sec / 3600, (sec % 3600) / 60, sec % 60,
                    s.distanceM / 1000.0, pace(s.speedMs),
                    s.heartRate, s.cadence, s.powerW, s.calories, steps,
                    s.gradePct, s.accuracyM,
                    s.moving ? (s.gpsFix ? "bergerak" : "sinyal hilang") : "berhenti",
                    progress * 100));
        });
    }

    @Override public void onStateChanged(SimSession.State state) {}

    @Override public void onFinished(SimulatedActivity activity) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            pushChart();
            live.setText(summaryText(activity));
            toast("Simulasi selesai.");
        });
    }

    private String summaryText(SimulatedActivity a) {
        return String.format(Locale.US,
                "%s%n%.2f km  |  %s  |  pace %s /km%n"
              + "HR %d avg / %d maks  |  cad %d  |  %.0f W (NP %.0f)%n"
              + "%.0f kcal  |  %d langkah  |  naik %.0f m  |  decoupling %+.1f%%",
                a.summary.name,
                a.summary.distanceM / 1000.0, hms(a.summary.elapsedSec), a.summary.avgPaceString(),
                a.summary.avgHr, a.summary.maxHr, a.summary.avgCadence,
                a.summary.avgPowerW, a.summary.normalizedPowerW,
                a.summary.calories, a.summary.steps, a.summary.ascentM, a.summary.decouplingPct);
    }

    // -------------------------------------------------------------- helper

    @Override public void onResume() {
        super.onResume();
        SimSession.get().addListener(this);
        // Profil atlet bisa saja baru diubah di tab sebelah selagi layar ini
        // tidak terlihat - saring ulang dulu sebelum perkiraan dihitung, biar
        // tidak sempat memakai pola usaha yang sudah tidak masuk akal lagi.
        refreshEffortOptions();
        updateEstimate();
    }

    @Override public void onPause() {
        SimSession.get().removeListener(this);
        if (spType != null) collect();
        super.onPause();
    }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }

    static String hms(double sec) {
        int t = (int) sec;
        return String.format(Locale.US, "%02d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60);
    }

    static String pace(double speedMs) {
        if (speedMs < 0.2) return "--:--";
        int p = (int) Math.round(1000.0 / speedMs);
        return String.format(Locale.US, "%d:%02d", p / 60, p % 60);
    }

    private static String fmt(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format(Locale.US, "%.2f", v);
    }
}

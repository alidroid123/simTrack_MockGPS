package com.alimoto.trailpulse.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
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
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.engine.PacingModel;
import com.alimoto.trailpulse.engine.Physiology;
import com.alimoto.trailpulse.engine.Rng;
import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.AthleteProfile;
import com.alimoto.trailpulse.model.EffortPreset;
import com.alimoto.trailpulse.model.FitnessLevel;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.model.Sex;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.model.WorkoutConfig;
import com.alimoto.trailpulse.model.WorkoutKind;
import com.alimoto.trailpulse.sim.MockLocationInjector;
import com.alimoto.trailpulse.sim.SimSession;
import com.alimoto.trailpulse.sim.SimulationService;
import com.alimoto.trailpulse.sim.SystemSinks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Halaman Simulasi: atur sesi lalu jalankan.
 *
 * Dua cara menjalankan (baris aksi bawah):
 *  - "Generate" menghitung seluruh aktivitas dalam sekejap (membuat berkas uji);
 *  - "Putar" menjalankan 1 sampel per detik lewat foreground service, seperti
 *    sesi sungguhan (untuk menguji aplikasi lain lewat lokasi tiruan/BLE HR).
 *
 * Isi form mengikuti dua hal:
 *  - mode Sederhana / Lanjutan (lihat AppPrefs.advancedMode). Sederhana cuma
 *    memuat setelan inti + profil singkat + sakelar keluaran perangkat; nilai
 *    lanjutan lain tetap dipakai apa adanya dari penyimpanan.
 *  - jenis aktivitas: aktivitas rute (lari, sepeda, ...) vs Workout (latihan
 *    di tempat tanpa rute, dengan parameter ronde/set/beban/alat).
 * Pergantian yang mengubah kolom yang dibutuhkan (rute <-> workout, jenis
 * workout, pola interval) membangun ulang form.
 */
public class SimulateFragment extends Fragment implements SimSession.Listener {

    private AppPrefs prefs;
    private SimulationConfig cfg;
    private boolean advanced;
    private LinearLayout root;

    // ---- aktivitas
    private FormBuilder.Dropdown spType, spEffort, spWorkoutKind, spLevel;
    /** Preset yang ditawarkan di "Pola usaha" - indeks dropdown memetakan ke
     *  daftar INI, bukan ke EffortPreset.values(). */
    private List<EffortPreset> effortOptions;
    private EditText etLoops, etMaxDur, etTargetPace;
    private TextView effortInfo, routeInfo, workoutInfo, workoutLocation;
    private EditText etWorkoutEle;
    private FormBuilder.Hero hero;

    // ---- workout
    private EditText etWarmup, etCooldown, etBlocks, etRepeats, etWork, etRest, etBlockRest, etMain;
    /** olahraga permainan: durasi satu set/babak (menit) */
    private EditText etSetMin;
    private EditText etReps, etTempo, etWeight, etSpeed, etIncline, etRestSpeed, etPower, etCadence;
    private MaterialSwitch swIntervalMode;
    private FormBuilder.Slider slWorkI, slRestI, slRestPower;

    // ---- profil singkat (mode Sederhana)
    private EditText etAge, etBodyWeight;
    private FormBuilder.Dropdown spSex, spFitness;

    // ---- keluaran perangkat (mode Sederhana)
    private MaterialSwitch swMock, swBle;

    // ---- lanjutan
    private FormBuilder.Slider slTemp, slHum, slWind, slNoise, slDropout, slPause, slPlayback;
    private EditText etSeed, etDataset;
    private MaterialSwitch swAutoPause, swStamp, swLockSeed;

    private TextView estimate, live;
    private ChartView chart;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Float> seriesA = new ArrayList<>();
    private final List<Float> seriesB = new ArrayList<>();
    private final List<Float> seriesC = new ArrayList<>();
    private double seriesDurationSec = 0;
    /** Mengabaikan pemanggilan updateEstimate() selagi form dibangun. */
    private boolean building = false;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_simulate, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        prefs = new AppPrefs(requireContext());
        advanced = prefs.advancedMode();
        cfg = SimSession.get().getConfig();
        if (cfg == null) {
            cfg = prefs.loadConfig();
            SimSession.get().setConfig(cfg);
        }
        if (cfg.workout == null) cfg.workout = prefs.loadWorkout();
        root = v.findViewById(R.id.form_container);

        BottomActionBar actions = v.findViewById(R.id.sim_actions);
        actions.add(R.drawable.ic_fast_forward, getString(R.string.act_generate),
                BottomActionBar.Style.NORMAL, x -> maybeConfirm("Generate langsung?",
                        "Menghitung seluruh aktivitas sekaligus dengan setelan berikut:",
                        this::generateNow));
        actions.add(R.drawable.ic_play, getString(R.string.act_play_realtime),
                BottomActionBar.Style.PRIMARY, x -> maybeConfirm("Putar real-time?",
                        "Menjalankan simulasi 1 sampel/detik di latar belakang dengan setelan berikut:",
                        this::playRealtime));
        actions.add(R.drawable.ic_pause, getString(R.string.act_pause),
                BottomActionBar.Style.NORMAL, x -> maybeConfirm("Jeda simulasi?",
                        "Simulasi yang sedang berjalan akan dijeda. Setelan saat ini:",
                        () -> SimulationService.send(requireContext(), SimulationService.ACTION_PAUSE)));
        // Hentikan selalu dikonfirmasi, di mode apa pun: memutus sesi yang
        // sedang direkam aplikasi lain tidak bisa diurungkan.
        actions.add(R.drawable.ic_stop, getString(R.string.act_stop),
                BottomActionBar.Style.DANGER, x -> confirmAction("Hentikan simulasi?",
                        "Simulasi yang sedang berjalan akan dihentikan dan lokasi tiruan/BLE dimatikan. "
                      + "Setelan saat ini:",
                        () -> SimulationService.send(requireContext(), SimulationService.ACTION_STOP)));

        buildForm();
        restoreMonitor();
    }

    // ================================================================ form

    private void buildForm() {
        building = true;
        root.removeAllViews();
        clearRefs();
        FormBuilder f = new FormBuilder(requireContext(), root);
        boolean workout = cfg.isWorkout();

        hero = f.hero(workout ? "🏋️" : "🏃", "Simulasi", "", R.color.hero_sim_start, R.color.hero_sim_end);

        // ------------------------------------------------------- aktivitas
        f.header(workout ? "🏋️ Aktivitas" : "🏃 Aktivitas");
        List<String> types = new ArrayList<>();
        for (ActivityType t : ActivityType.values()) types.add(t.label);
        spType = f.spinner("Jenis", types, cfg.activityType.ordinal());
        FormBuilder.onSelect(spType, this::onActivityTypeChanged);

        if (workout) {
            buildWorkoutSection(f);
            buildWorkoutLocation(f);
        } else {
            buildRouteSection(f);
        }

        // ------------------------------------------------ profil (Sederhana)
        if (!advanced) {
            AthleteProfile a = prefs.loadAthlete();
            f.header("🪪 Profil singkat");
            f.note("Dipakai menghitung detak jantung & kalori. Profil rinci (HRmax, VO2max, "
                 + "karakter jantung) ada di mode Lanjutan > Atlet.");
            etAge = f.number("Umur (tahun)", String.valueOf(a.ageYears), false);
            List<String> sexes = new ArrayList<>();
            for (Sex x : Sex.values()) sexes.add(x.label);
            spSex = f.spinner("Jenis kelamin", sexes, a.sex.ordinal());
            etBodyWeight = f.number("Berat badan (kg)", trim(a.weightKg), true);
            List<String> levels = new ArrayList<>();
            for (FitnessLevel x : FitnessLevel.values()) levels.add(x.label);
            spFitness = f.spinner("Level kebugaran", levels, a.fitness.ordinal());
            FormBuilder.onSelect(spSex, this::updateEstimate);
            FormBuilder.onSelect(spFitness, this::onProfileLevelChanged);
            watch(etAge); watch(etBodyWeight);
        }

        // --------------------------------------- keluaran perangkat (Sederhana)
        if (!advanced) {
            f.header("📡 Keluaran ke perangkat");
            f.note("Berlaku saat \"Putar\" (real-time). Pengaturan rinci dan diagnosis ada di "
                 + "mode Lanjutan > Perangkat.");
            swMock = f.toggle("Kirim posisi sebagai lokasi tiruan HP", prefs.mockLocationEnabled());
            swBle = f.toggle("Siarkan detak jantung lewat Bluetooth (BLE)", prefs.bleHeartRateEnabled());
            swMock.setOnCheckedChangeListener((b, on) -> onSinkToggled());
            swBle.setOnCheckedChangeListener((b, on) -> onSinkToggled());
            f.calloutNote("Lokasi tiruan terbaca oleh SEMUA aplikasi di HP ini. Pakai untuk "
                 + "menguji aplikasi sendiri, bukan untuk layanan pihak ketiga (papan peringkat, "
                 + "absensi, asuransi).", true);
            f.button("Cek kesiapan lokasi tiruan", R.drawable.ic_checklist,
                    FormBuilder.ButtonStyle.TONAL, x -> showReadiness());
        }

        // ------------------------------------------------------ lanjutan
        if (advanced) {
            f.header(workout ? "🌡️ Lingkungan ruangan" : "🌦️ Lingkungan");
            f.note("Suhu dan kelembapan menambah beban kardiovaskular pada usaha yang sama"
                 + (workout ? "." : "; angin masuk ke perhitungan daya, terutama untuk sepeda."));
            slTemp = f.slider("Suhu", 0, 45, cfg.environment.temperatureC, 45, " C", 0);
            slHum = f.slider("Kelembapan udara", 20, 100, cfg.environment.humidityPct, 80, " %", 0);
            if (!workout) {
                slWind = f.slider("Kecepatan angin", 0, 15, cfg.environment.windSpeedMs, 60, " m/s", 1);
            }

            if (!workout) {
                f.header("📡 Realisme perekaman");
                f.note("Jejak yang terlalu bersih justru tidak wajar. Sebaran GPS, "
                     + "kehilangan sinyal, dan jeda di persimpangan adalah bagian dari data asli.");
                slNoise = f.slider("Sebaran GPS", 0, 15, cfg.gpsNoiseMeters, 60, " m", 1);
                slDropout = f.slider("Peluang sinyal GPS terputus sesaat", 0, 3,
                        cfg.gpsDropoutRate * 100, 60, " %", 2);
                f.note("Saat lokasi tiruan menyala, \"sinyal terputus\" cuma MEMBEKUKAN posisi di "
                     + "titik terakhir - bukan melepas kendali balik ke GPS asli.");
                swAutoPause = f.toggle("Jeda otomatis (lampu merah, persimpangan)", cfg.simulateAutoPause);
                slPause = f.slider("Rata-rata jeda per km", 0, 5, cfg.pauseProbabilityPerKm, 50, " x", 1);
                f.note("Jarak ke jeda berikutnya diundi acak (proses Poisson). Jenis jeda juga diacak: "
                     + "lampu merah/menyeberang (lamanya acak), minum/tali sepatu (lebih lama saat "
                     + "capek), atau ambil napas - yang baru selesai setelah HR turun. HR yang terlalu "
                     + "lama di ambang batas juga bisa memaksa berhenti sebentar.");
            }

            f.header("🔁 Keterulangan & penandaan");
            swLockSeed = f.toggle("Kunci seed (ulangi hasil yang sama persis)", cfg.lockSeed);
            etSeed = f.number("Seed acak", String.valueOf(cfg.seed), false);
            f.note("Bawaan: kunci mati - setiap Generate / Putar memakai seed baru, jadi jeda, "
                 + "durasi, reli, repetisi, dan derau HR selalu berbeda (unik) meski setelannya "
                 + "sama. Nyalakan kunci untuk mengulang aktivitas yang sama persis (pengujian).");
            etDataset = f.text("Label dataset", cfg.datasetLabel);
            swStamp = f.toggle("Sertakan penanda data sintetis di metadata berkas",
                    cfg.stampSyntheticMetadata);
            f.note("Default MATI. Hasil simulasi tetap data buatan terlepas dari penanda ini - "
                 + "jangan unggah ke layanan pihak ketiga yang mengira ini aktivitas asli.");

            f.header("▶️ Pemutaran");
            slPlayback = f.slider("Percepatan real-time", 1, 120, cfg.playbackSpeed, 119, " x", 0);
            f.note("1x = sesuai waktu asli, 60x = satu jam diputar dalam satu menit. Dikunci "
                 + "ke 1x selama lokasi tiruan aktif, supaya aplikasi penerima tidak melihat "
                 + "lompatan posisi yang mustahil.");
        }

        // --------------------------------------------- perkiraan & monitor
        f.header("📊 Perkiraan & monitor");
        estimate = f.readout("");
        live = f.readout("Belum berjalan.");
        chart = new ChartView(requireContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, f.dp(170));
        lp.topMargin = f.dp(10);
        f.addView(chart, lp);
        if (!advanced) {
            f.note("Generate = hitung seluruh sesi seketika (untuk membuat berkas). "
                 + "Putar = jalankan detik demi detik seperti sesi sungguhan.");
        }

        f.onSliderChanged = this::updateEstimate;
        building = false;
        updateEstimate();
        pushChart();
    }

    private void buildRouteSection(FormBuilder f) {
        effortOptions = effortPresetsFor(cfg.activityType, prefs.loadAthlete());
        int effortIdx = Math.max(0, effortOptions.indexOf(cfg.effort));
        spEffort = f.spinner("Pola usaha", effortLabels(effortOptions), effortIdx);
        FormBuilder.onSelect(spEffort, this::updateEstimate);
        if (advanced) effortInfo = f.note("");
        routeInfo = f.note("");

        etLoops = f.number("Jumlah putaran rute", String.valueOf(cfg.loopCount), false);
        watch(etLoops);
        if (advanced) {
            etTargetPace = f.number("Kecepatan target m/s (0 = ikut pola usaha)",
                    fmt(cfg.targetSpeedMs), true);
            etMaxDur = f.number("Batas durasi detik (0 = tanpa batas)",
                    String.valueOf(cfg.maxDurationSec), false);
            f.note("Sesi berhenti di SEKITAR batas ini (±1%, min. beberapa detik), lalu berdiri "
                 + "beberapa detik sebelum stop - tidak tepat di angka bulat. Jarak terekam juga "
                 + "sedikit berbeda dari panjang rute di peta, seperti jejak GPS sungguhan.");
            watch(etTargetPace); watch(etMaxDur);
        }
    }

    private void buildWorkoutSection(FormBuilder f) {
        WorkoutConfig w = cfg.workout;
        List<String> kinds = new ArrayList<>();
        for (WorkoutKind k : WorkoutKind.values()) kinds.add(k.pickerLabel());
        spWorkoutKind = f.spinner("Jenis workout", kinds, w.kind.ordinal());
        FormBuilder.onSelect(spWorkoutKind, this::onWorkoutKindChanged);

        List<String> levels = new ArrayList<>();
        for (WorkoutConfig.Level l : WorkoutConfig.Level.values()) levels.add(l.label);
        spLevel = f.spinner("Tingkat usaha", levels, w.level.ordinal());
        FormBuilder.onSelect(spLevel, this::onWorkoutLevelChanged);
        workoutInfo = f.note("");

        WorkoutKind k = w.kind;
        if (!advanced) {
            // Sederhana: satu angka saja - jumlah ronde/gerakan, atau durasi inti.
            if (w.usesIntervals()) {
                etBlocks = f.number("Jumlah " + k.blockNoun().toLowerCase(Locale.US),
                        String.valueOf(w.blocks), false);
                watch(etBlocks);
            } else {
                etMain = f.number("Durasi inti (menit)", String.valueOf(w.mainMin), false);
                watch(etMain);
            }
            f.note("Durasi asli diacak sedikit di sekitar angka ini, seperti sesi sungguhan - "
                 + "tidak pernah pas di menit bulat.");
            return;
        }

        // ------------------------------------------------ Lanjutan: semuanya
        f.header("⏱️ Struktur sesi");
        etWarmup = f.number("Pemanasan (menit)", String.valueOf(w.warmupMin), false);
        etCooldown = f.number("Pendinginan (menit)", String.valueOf(w.cooldownMin), false);
        watch(etWarmup); watch(etCooldown);
        if (k.isContinuous()) {
            swIntervalMode = f.toggle("Pola interval (kerja / istirahat bergantian)", w.intervalMode);
            swIntervalMode.setOnCheckedChangeListener((b, on) -> {
                if (building) return;
                collect();
                root.post(this::buildForm);
            });
        }
        if (k.isGame()) {
            String outer = k.blockNoun().toLowerCase(Locale.US);
            etBlocks = f.number("Jumlah " + outer, String.valueOf(w.blocks), false);
            etSetMin = f.number("Durasi per " + outer + " (menit)",
                    String.valueOf(Math.max(1, Math.round(w.workSec / 60f))), false);
            etBlockRest = f.number("Jeda antar " + outer + " (detik)",
                    String.valueOf(w.blockRestSec), false);
            watch(etBlocks); watch(etSetMin); watch(etBlockRest);
        } else if (w.usesIntervals()) {
            String outer = k.blockNoun().toLowerCase(Locale.US);
            String inner = k.repeatNoun().toLowerCase(Locale.US);
            etBlocks = f.number("Jumlah " + outer, String.valueOf(w.blocks), false);
            etRepeats = f.number((k.isStrength() ? "Set per gerakan" : "Interval per ronde"),
                    String.valueOf(w.repeats), false);
            if (!k.isStrength()) {
                etWork = f.number("Durasi kerja per " + inner + " (detik)", String.valueOf(w.workSec), false);
                watch(etWork);
            }
            etRest = f.number(k.isStrength() ? "Istirahat antar set (detik)"
                    : "Istirahat antar interval (detik)", String.valueOf(w.restSec), false);
            etBlockRest = f.number("Istirahat antar " + outer + " (detik)",
                    String.valueOf(w.blockRestSec), false);
            watch(etBlocks); watch(etRepeats); watch(etRest); watch(etBlockRest);
        } else {
            etMain = f.number("Durasi blok inti (menit)", String.valueOf(w.mainMin), false);
            watch(etMain);
        }
        etMaxDur = f.number("Batas durasi detik (0 = ikut jadwal)", String.valueOf(cfg.maxDurationSec), false);
        watch(etMaxDur);
        f.calloutNote("Angka di atas adalah target. Seperti sesi sungguhan, durasi tiap fase "
             + "diacak sedikit di sekitarnya (pemanasan ±12%, kerja ±3%, istirahat cenderung "
             + "molor 0-25%), repetisi tiap set bisa ±1-2, beban tiap interval ±3%, dan ada "
             + "beberapa detik sebelum stop ditekan - jadi total tidak pernah pas di menit bulat. "
             + "Istirahat antar set beban / antar ronde baru selesai setelah HR turun (molor acak "
             + "s.d. ±45%); sesi bertimer seperti HIIT hanya sesekali telat beberapa detik. Setiap sesi memakai "
             + "seed baru, jadi selalu unik - kecuali seed dikunci.", false);

        if (k.isStrength()) {
            f.header("🏋️ Repetisi & beban");
            etReps = f.number("Repetisi per set", String.valueOf(w.reps), false);
            etTempo = f.number("Tempo (detik per repetisi)", trim(w.tempoSec), true);
            etWeight = f.number("Beban (kg, 0 = beban tubuh)", trim(w.weightKg), true);
            f.note("Durasi kerja per set = repetisi x tempo. Volume angkat (repetisi x beban) "
                 + "dilaporkan di halaman Hasil.");
            watch(etReps); watch(etTempo); watch(etWeight);
        }

        switch (k.machine) {
            case TREADMILL:
                f.header("🏃 Treadmill");
                etSpeed = f.number("Kecepatan blok kerja (km/j)", trim(w.speedKmh), true);
                etIncline = f.number("Tanjakan (%)", trim(w.inclinePct), true);
                if (w.usesIntervals()) {
                    etRestSpeed = f.number("Kecepatan saat istirahat (km/j)", trim(w.restSpeedKmh), true);
                    watch(etRestSpeed);
                }
                f.note("Beban dihitung dari persamaan ACSM jalan/lari (di bawah 7,2 km/j dihitung "
                     + "jalan). Tanjakan menambah kebutuhan oksigen dan elevasi naik di Hasil.");
                watch(etSpeed); watch(etIncline);
                break;
            case BIKE:
            case ROWER:
                boolean bike = k.machine == WorkoutKind.Machine.BIKE;
                f.header(bike ? "🚴 Sepeda statis" : "🚣 Rowing machine");
                etPower = f.number("Daya blok kerja (W)", trim(w.powerW), true);
                etCadence = f.number(bike ? "Cadence (rpm)" : "Stroke rate (stroke/menit)",
                        trim(w.machineCadence), true);
                if (w.usesIntervals()) {
                    slRestPower = f.slider("Daya saat istirahat", 10, 100,
                            w.restPowerFraction * 100, 90, " % daya kerja", 0);
                }
                f.note(bike ? "Jarak dihitung dari kecepatan virtual: kecepatan di jalan datar "
                           + "yang membutuhkan daya ini, seperti aplikasi sepeda indoor."
                           : "Jarak dari rumus ergometer Concept2: pace = (2,80 / watt)^(1/3).");
                watch(etPower); watch(etCadence);
                break;
            default:
                f.header("❤️ Intensitas");
                slWorkI = f.slider(k.isGame() ? "Intensitas saat reli / bola hidup"
                                : "Intensitas blok " + (w.usesIntervals() ? "kerja" : "inti"),
                        10, 100, w.workIntensity * 100, 90, " % HRR", 0);
                if (w.usesIntervals()) {
                    slRestI = f.slider(k.isGame() ? "Intensitas di sela poin" : "Intensitas saat istirahat",
                            5, 90, w.restIntensity * 100, 85, " % HRR", 0);
                }
                if (k.isGame()) {
                    f.note(String.format(Locale.US, "Tiap %s dipecah jadi reli (%.0f-%.0f dtk, kebanyakan "
                         + "pendek) dan jeda antar poin (%.0f-%.0f dtk), sesekali jeda panjang "
                         + "(time-out / pindah sisi). Tiap reli punya intensitas, gerak, dan langkah "
                         + "sendiri, jadi HR naik-turun seperti pertandingan sungguhan. Lama tiap "
                         + "%s juga diacak ±13%% (skor ketat = lebih lama).",
                            k.blockNoun().toLowerCase(Locale.US), k.game.rallyMin, k.game.rallyMax,
                            k.game.pauseMin, k.game.pauseMax, k.blockNoun().toLowerCase(Locale.US)));
                }
                f.note("% HRR = persen cadangan detak jantung (Karvonen). 50% = setengah jalan "
                     + "dari HR istirahat ke HRmax. Mengganti \"Tingkat usaha\" menulis ulang nilai ini.");
                break;
        }
    }

    /**
     * Workout tidak memakai rute: posisinya SATU titik diam (lokasi gym /
     * rumah) - itulah yang dikirim sebagai lokasi tiruan saat diputar dan yang
     * tertulis di GPX. Dipilih lewat peta, "Lokasi saya", atau awal jalur aktif.
     */
    private void buildWorkoutLocation(FormBuilder f) {
        WorkoutConfig w = cfg.workout;
        ensureWorkoutLocation(w);
        f.header("📍 Lokasi workout");
        f.note("Workout tidak memakai rute - posisi dilaporkan diam di satu titik ini "
             + "(dipakai lokasi tiruan saat diputar).");
        workoutLocation = f.readout("");
        f.button("Pilih titik di peta", R.drawable.ic_place, FormBuilder.ButtonStyle.FILLED,
                x -> PointPickerDialog.show(requireActivity(), "Lokasi workout", w.lat, w.lon,
                        this::setWorkoutPoint));
        Route r = SimSession.get().getRoute();
        if (r != null && r.isUsable()) {
            f.button("Samakan dengan awal jalur aktif", R.drawable.ic_flag,
                    FormBuilder.ButtonStyle.OUTLINED, x -> {
                        RoutePoint p = r.geometry.get(0);
                        setWorkoutPointWithElevation(p.lat, p.lon, p.elevationM);
                    });
        }
        if (advanced) {
            etWorkoutEle = f.number("Elevasi titik (m)", trim(w.elevationM), true);
            f.note("Terisi otomatis dari data ketinggian (Copernicus 30 m, cadangan SRTM / Open-Meteo) setiap kali titik dipilih "
                 + "di peta; ubah manual bila perlu.");
        }
        updateWorkoutLocationText();
    }

    /** Selama titik belum pernah dipilih, tebak dari awal jalur / titik Mock Lokasi. */
    private void ensureWorkoutLocation(WorkoutConfig w) {
        if (w.locationSet) return;
        Route r = SimSession.get().getRoute();
        double[] mock = prefs.loadMockPoint();
        if (r != null && r.isUsable()) {
            RoutePoint p = r.geometry.get(0);
            w.lat = p.lat; w.lon = p.lon; w.elevationM = p.elevationM;
        } else if (mock != null) {
            w.lat = mock[0]; w.lon = mock[1];
        }
    }

    private void setWorkoutPointWithElevation(double lat, double lon, double ele) {
        WorkoutConfig w = cfg.workout;
        w.lat = lat; w.lon = lon; w.elevationM = ele; w.locationSet = true;
        if (etWorkoutEle != null) etWorkoutEle.setText(trim(ele));
        prefs.saveConfig(cfg);
        updateWorkoutLocationText();
        toast("Lokasi workout disimpan.");
    }

    /** Titik dari peta: simpan dulu, lalu isi elevasinya di latar belakang. */
    private void setWorkoutPoint(double lat, double lon) {
        WorkoutConfig w = cfg.workout;
        w.lat = lat; w.lon = lon; w.locationSet = true;
        prefs.saveConfig(cfg);
        updateWorkoutLocationText();
        toast("Lokasi workout disimpan.");
        io.execute(() -> {
            try {
                Route probe = new Route();
                probe.geometry.add(new RoutePoint(lat, lon));
                probe.geometry.add(new RoutePoint(lat + 0.0003, lon));
                probe.recompute();
                new com.alimoto.trailpulse.route.ElevationService().resolve(probe);
                double ele = probe.geometry.get(0).elevationM;
                post(() -> {
                    // Abaikan bila titik sudah diganti lagi selagi menunggu.
                    if (cfg.workout.lat != lat || cfg.workout.lon != lon) return;
                    cfg.workout.elevationM = Math.round(ele);
                    if (etWorkoutEle != null) etWorkoutEle.setText(trim(cfg.workout.elevationM));
                    prefs.saveConfig(cfg);
                    updateWorkoutLocationText();
                });
            } catch (Exception ignored) {
                // Tanpa jaringan: elevasi lama tetap dipakai.
            }
        });
    }

    private void updateWorkoutLocationText() {
        if (workoutLocation == null) return;
        WorkoutConfig w = cfg.workout;
        workoutLocation.setText(String.format(Locale.US, "📍 %.5f, %.5f%nElevasi %.0f m   ·   %s",
                w.lat, w.lon, w.elevationM,
                w.locationSet ? "dipilih sendiri" : "otomatis (awal jalur / Mock Lokasi) - pilih untuk menetapkan"));
    }

    /** Lepas referensi widget lama sebelum form dibangun ulang - collect()
     *  memakai null sebagai tanda "kolom ini tidak ada di form saat ini". */
    private void clearRefs() {
        spType = spEffort = spWorkoutKind = spLevel = spSex = spFitness = null;
        etLoops = etMaxDur = etTargetPace = null;
        effortInfo = routeInfo = workoutInfo = workoutLocation = null;
        etWorkoutEle = null;
        hero = null;
        etWarmup = etCooldown = etBlocks = etRepeats = etWork = etRest = etBlockRest = etMain = null;
        etSetMin = null;
        etReps = etTempo = etWeight = etSpeed = etIncline = etRestSpeed = etPower = etCadence = null;
        swIntervalMode = null;
        slWorkI = slRestI = slRestPower = null;
        etAge = etBodyWeight = null;
        swMock = swBle = null;
        slTemp = slHum = slWind = slNoise = slDropout = slPause = slPlayback = null;
        etSeed = etDataset = null;
        swAutoPause = swStamp = swLockSeed = null;
    }

    private void watch(EditText et) {
        if (et == null) return;
        et.addTextChangedListener(new SimpleTextWatcher(this::updateEstimate));
    }

    // ============================================================ config

    private void collect() {
        if (spType == null) return;
        cfg.activityType = ActivityType.values()[spType.getSelectedItemPosition()];

        if (spEffort != null && effortOptions != null && !effortOptions.isEmpty()) {
            cfg.effort = effortOptions.get(Math.min(spEffort.getSelectedItemPosition(), effortOptions.size() - 1));
        }
        if (etTargetPace != null) cfg.targetSpeedMs = Math.max(0, FormBuilder.parseDouble(etTargetPace, 0));
        if (etLoops != null) cfg.loopCount = Math.max(1, FormBuilder.parseInt(etLoops, 1));
        if (etMaxDur != null) cfg.maxDurationSec = Math.max(0, FormBuilder.parseInt(etMaxDur, 0));

        collectWorkout();

        if (slTemp != null) cfg.environment.temperatureC = slTemp.value();
        if (slHum != null) cfg.environment.humidityPct = slHum.value();
        if (slWind != null) cfg.environment.windSpeedMs = slWind.value();
        if (slNoise != null) cfg.gpsNoiseMeters = slNoise.value();
        if (slDropout != null) cfg.gpsDropoutRate = slDropout.value() / 100.0;
        if (swAutoPause != null) cfg.simulateAutoPause = swAutoPause.isChecked();
        if (slPause != null) cfg.pauseProbabilityPerKm = slPause.value();
        if (etSeed != null) cfg.seed = FormBuilder.parseLong(etSeed, cfg.seed);
        if (swLockSeed != null) cfg.lockSeed = swLockSeed.isChecked();
        if (etDataset != null) cfg.datasetLabel = etDataset.getText().toString().trim();
        if (swStamp != null) cfg.stampSyntheticMetadata = swStamp.isChecked();
        if (slPlayback != null) cfg.playbackSpeed = Math.max(1, slPlayback.value());

        // Profil singkat (Sederhana) ditulis langsung ke profil atlet tersimpan.
        AthleteProfile athlete = prefs.loadAthlete();
        if (etAge != null) {
            athlete.ageYears = Physiology.clampInt(FormBuilder.parseInt(etAge, athlete.ageYears), 10, 95);
            athlete.weightKg = Physiology.clamp(FormBuilder.parseDouble(etBodyWeight, athlete.weightKg), 30, 200);
            athlete.sex = Sex.values()[spSex.getSelectedItemPosition()];
            athlete.fitness = FitnessLevel.values()[spFitness.getSelectedItemPosition()];
            prefs.saveAthlete(athlete);
        }
        cfg.athlete = athlete;
        cfg.startEpochMs = System.currentTimeMillis();
        prefs.saveConfig(cfg);
        SimSession.get().setConfig(cfg);
    }

    private void collectWorkout() {
        WorkoutConfig w = cfg.workout;
        if (spLevel != null) w.level = WorkoutConfig.Level.values()[spLevel.getSelectedItemPosition()];
        if (etWarmup != null) w.warmupMin = clampInt(FormBuilder.parseInt(etWarmup, w.warmupMin), 0, 60);
        if (etCooldown != null) w.cooldownMin = clampInt(FormBuilder.parseInt(etCooldown, w.cooldownMin), 0, 60);
        if (swIntervalMode != null) w.intervalMode = swIntervalMode.isChecked();
        if (etBlocks != null) w.blocks = clampInt(FormBuilder.parseInt(etBlocks, w.blocks), 1, 50);
        if (etRepeats != null) w.repeats = clampInt(FormBuilder.parseInt(etRepeats, w.repeats), 1, 50);
        if (etWork != null) w.workSec = clampInt(FormBuilder.parseInt(etWork, w.workSec), 5, 3600);
        if (etRest != null) w.restSec = clampInt(FormBuilder.parseInt(etRest, w.restSec), 0, 1800);
        if (etBlockRest != null) w.blockRestSec = clampInt(FormBuilder.parseInt(etBlockRest, w.blockRestSec), 0, 1800);
        if (etMain != null) w.mainMin = clampInt(FormBuilder.parseInt(etMain, w.mainMin), 1, 600);
        if (etSetMin != null) w.workSec = clampInt(FormBuilder.parseInt(etSetMin, Math.round(w.workSec / 60f)), 1, 120) * 60;
        if (etReps != null) w.reps = clampInt(FormBuilder.parseInt(etReps, w.reps), 1, 200);
        if (etTempo != null) w.tempoSec = Physiology.clamp(FormBuilder.parseDouble(etTempo, w.tempoSec), 0.5, 15);
        if (etWeight != null) w.weightKg = Physiology.clamp(FormBuilder.parseDouble(etWeight, w.weightKg), 0, 500);
        if (etSpeed != null) w.speedKmh = Physiology.clamp(FormBuilder.parseDouble(etSpeed, w.speedKmh), 1, 25);
        if (etIncline != null) w.inclinePct = Physiology.clamp(FormBuilder.parseDouble(etIncline, w.inclinePct), 0, 15);
        if (etRestSpeed != null) w.restSpeedKmh = Physiology.clamp(FormBuilder.parseDouble(etRestSpeed, w.restSpeedKmh), 1, 25);
        if (etPower != null) w.powerW = Physiology.clamp(FormBuilder.parseDouble(etPower, w.powerW), 10, 1500);
        if (etCadence != null) w.machineCadence = Physiology.clamp(FormBuilder.parseDouble(etCadence, w.machineCadence), 10, 160);
        if (slRestPower != null) w.restPowerFraction = slRestPower.value() / 100.0;
        if (slWorkI != null) w.workIntensity = slWorkI.value() / 100.0;
        if (slRestI != null) w.restIntensity = Math.min(w.workIntensity, slRestI.value() / 100.0);

        if (etWorkoutEle != null) {
            double ele = Physiology.clamp(FormBuilder.parseDouble(etWorkoutEle, w.elevationM), -400, 8000);
            if (Math.abs(ele - w.elevationM) > 0.051) { w.elevationM = ele; w.locationSet = true; }
        }
        // Titik diam workout: yang dipilih pengguna dipakai apa adanya; selama
        // belum pernah dipilih, ikut awal jalur aktif / titik Mock Lokasi.
        ensureWorkoutLocation(w);
    }

    // ----------------------------------------------------- perubahan pilihan

    private void onActivityTypeChanged() {
        boolean wasWorkout = cfg.isWorkout();
        collect();
        if (cfg.isWorkout() != wasWorkout) {
            root.post(this::buildForm);
            return;
        }
        refreshEffortOptions();
        updateEstimate();
    }

    private void onWorkoutKindChanged() {
        collect();
        WorkoutKind k = WorkoutKind.values()[spWorkoutKind.getSelectedItemPosition()];
        if (k != cfg.workout.kind) {
            cfg.workout.applyDefaults(k);
            prefs.saveConfig(cfg);
            root.post(this::buildForm);
        }
    }

    private void onWorkoutLevelChanged() {
        collect();
        cfg.workout.applyLevel(cfg.workout.level);
        prefs.saveConfig(cfg);
        // Di mode Lanjutan angka intensitas/beban di form ikut berubah.
        if (advanced) root.post(this::buildForm);
        else updateEstimate();
    }

    private void onProfileLevelChanged() {
        collect();
        refreshEffortOptions();
        updateEstimate();
    }

    private void onSinkToggled() {
        if (building || swMock == null) return;
        prefs.saveSystemSinks(swMock.isChecked(), swBle.isChecked(), prefs.bleDeviceName());
        List<String> need = new ArrayList<>();
        if (swMock.isChecked() && ContextCompat.checkSelfPermission(requireContext(),
                Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (swBle.isChecked() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (String p : new String[]{Manifest.permission.BLUETOOTH_ADVERTISE,
                    Manifest.permission.BLUETOOTH_CONNECT}) {
                if (ContextCompat.checkSelfPermission(requireContext(), p)
                        != PackageManager.PERMISSION_GRANTED) need.add(p);
            }
        }
        if (!need.isEmpty()) {
            ActivityCompat.requestPermissions(requireActivity(), need.toArray(new String[0]), 4311);
        }
    }

    private void showReadiness() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Kesiapan lokasi tiruan")
                .setMessage(MockLocationInjector.diagnose(requireContext())
                        + "\n\nSyarat: Opsi pengembang aktif, \"Pilih aplikasi lokasi tiruan\" "
                        + "diarahkan ke TrailPulse, dan izin lokasi presisi diberikan.")
                .setPositiveButton("Tutup", null)
                .show();
    }

    /**
     * Preset "Pola usaha" yang masuk akal untuk kombinasi jenis aktivitas +
     * profil atlet - lihat {@link EffortPreset#suitableFor}. Tidak pernah kosong.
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

    /** Saring ulang "Pola usaha" mengikuti jenis aktivitas DAN profil terbaru,
     *  mempertahankan pilihan yang sedang aktif bila masih masuk akal. */
    private void refreshEffortOptions() {
        if (spType == null || spEffort == null || effortOptions == null) return;
        ActivityType type = ActivityType.values()[spType.getSelectedItemPosition()];
        EffortPreset current = effortOptions.get(Math.min(spEffort.getSelectedItemPosition(),
                effortOptions.size() - 1));
        List<EffortPreset> next = effortPresetsFor(type, prefs.loadAthlete());
        if (next.equals(effortOptions)) return;
        effortOptions = next;
        spEffort.setOptions(effortLabels(next), Math.max(0, next.indexOf(current)));
    }

    // ========================================================== perkiraan

    private void updateEstimate() {
        if (building || estimate == null) return;
        collect();
        if (cfg.isWorkout()) updateWorkoutEstimate();
        else updateRouteEstimate();
    }

    private void updateRouteEstimate() {
        if (effortInfo != null) {
            EffortPreset e = cfg.effort;
            StringBuilder sb = new StringBuilder(String.format(Locale.US,
                    "\"%s\": target %.0f-%.0f%% HRR  |  variasi acak +-%.0f%% HRR",
                    e.label, e.intensityLow * 100, e.intensityHigh * 100, e.variability * 100));
            if (e.isIntervallic()) {
                int rest = Math.round(e.intervalWorkSec * 0.65f);
                sb.append(String.format(Locale.US, "%nPola interval: kerja %ds, istirahat ~%ds",
                        e.intervalWorkSec, rest));
            }
            int hidden = EffortPreset.values().length - effortOptions.size();
            if (hidden > 0) {
                sb.append(String.format(Locale.US, "%n%d pola lain disembunyikan karena tidak "
                        + "masuk akal untuk %s pada level \"%s\".",
                        hidden, cfg.activityType.label, cfg.athlete.fitness.label));
            }
            effortInfo.setText(sb.toString());
        }

        Route r = SimSession.get().getRoute();
        if (routeInfo != null) {
            routeInfo.setText(r != null && r.isUsable()
                    ? String.format(Locale.US, "Jalur aktif: %s, %.2f km, naik %.0f m.",
                        r.name, r.totalDistanceM / 1000.0, r.ascentM)
                    : "Belum ada jalur - buka halaman Rute, ketuk beberapa titik, lalu \"Pakai jalur\".");
        }

        double lengthM = (r != null ? r.totalDistanceM : 0) * cfg.loopCount;
        if (hero != null) {
            hero.setTitle(cfg.activityType.label);
            hero.setSubtitle(r != null && r.isUsable()
                    ? String.format(Locale.US, "%s  ·  %.2f km%s", r.name, lengthM / 1000.0,
                        cfg.loopCount > 1 ? "  ·  " + cfg.loopCount + " putaran" : "")
                    : "Belum ada jalur - pilih di halaman Rute");
        }
        PacingModel pm = new PacingModel(cfg.athlete, cfg.activityType, cfg.effort,
                cfg.environment, new Rng(cfg.seed), cfg.targetSpeedMs);
        double v = pm.getBaseFlatSpeed();
        double hrMid = Physiology.hrForFraction(cfg.athlete, cfg.effort.midIntensity());

        StringBuilder sb = new StringBuilder();
        if (r == null || !r.isUsable()) {
            sb.append("Belum ada jalur untuk disimulasikan.\n");
        } else {
            double durSec = v > 0.2 ? lengthM / v : 0;
            sb.append(String.format(Locale.US, "Perkiraan: %.2f km, sekitar %s, pace %s /km%n",
                    lengthM / 1000.0, hms(durSec), pace(v)));
        }
        sb.append(String.format(Locale.US, "HR target sekitar %.0f bpm   |   HRmax %d",
                hrMid, Physiology.hrMax(cfg.athlete)));
        if (advanced) {
            sb.append(String.format(Locale.US,
                    "%nKecepatan datar acuan %.2f m/s   |   VO2max %.1f   |   panas +%.1f%% HRR",
                    v, Physiology.vo2max(cfg.athlete), cfg.environment.heatStrainFraction() * 100));
        }
        estimate.setText(sb.toString());
    }

    private void updateWorkoutEstimate() {
        WorkoutConfig w = cfg.workout;
        if (workoutInfo != null) workoutInfo.setText(w.describe());

        double total = w.totalSec();
        if (cfg.maxDurationSec > 0) total = Math.min(total, cfg.maxDurationSec);
        if (hero != null) {
            hero.setTitle(w.kind.label);
            hero.setSubtitle(String.format(Locale.US, "Workout  ·  %s  ·  ±%d menit",
                    w.level.label, Math.round(total / 60.0)));
        }
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "Perkiraan durasi: sekitar %s", hms(total)));
        if (w.usesIntervals()) {
            sb.append(w.kind.isGame()
                    ? String.format(Locale.US, "   |   %d %s", w.totalWorkIntervals(),
                        w.kind.blockNoun().toLowerCase(Locale.US))
                    : String.format(Locale.US, "   |   %d blok kerja", w.totalWorkIntervals()));
        }
        double workFrac = workFraction(w, true);
        double restFrac = workFraction(w, false);
        sb.append(String.format(Locale.US, "%nHR target %s sekitar %.0f bpm",
                w.kind.isGame() ? "saat reli" : w.usesIntervals() ? "saat kerja" : "blok inti",
                Physiology.hrForFraction(cfg.athlete, Math.min(1.0, workFrac))));
        if (w.usesIntervals()) {
            sb.append(String.format(Locale.US, ", istirahat %.0f bpm",
                    Physiology.hrForFraction(cfg.athlete, Math.min(1.0, restFrac))));
        }
        sb.append(String.format(Locale.US, "   |   HRmax %d", Physiology.hrMax(cfg.athlete)));
        if (w.kind.isStrength()) {
            int reps = w.totalWorkIntervals() * w.reps;
            sb.append(String.format(Locale.US, "%n%d repetisi total", reps));
            if (w.weightKg > 0) sb.append(String.format(Locale.US, ", volume %.0f kg", reps * w.weightKg));
        }
        if (workFrac > 1.0) {
            sb.append("\nBeban blok kerja melebihi kapasitas aerobik profil ini - HR akan mentok di HRmax.");
        }
        estimate.setText(sb.toString());
    }

    /** Perkiraan fraksi HRR blok kerja / istirahat (alat kardio dari beban fisiknya). */
    private double workFraction(WorkoutConfig w, boolean work) {
        double vo2max = Physiology.vo2max(cfg.athlete);
        double vo2;
        switch (w.kind.machine) {
            case TREADMILL: {
                double v = (work ? w.speedKmh : w.restSpeedKmh) / 3.6;
                double g = (work ? w.inclinePct : Math.min(w.inclinePct, 1.0)) / 100.0;
                vo2 = v < 2.0 ? Physiology.vo2Walking(v, g) : Physiology.vo2Running(v, g);
                break;
            }
            case BIKE:
                vo2 = Physiology.vo2Cycling(w.powerW * (work ? 1 : w.restPowerFraction), cfg.athlete.weightKg);
                break;
            case ROWER: {
                double p = w.powerW * (work ? 1 : w.restPowerFraction);
                vo2 = Physiology.VO2_REST + p / 0.20 * 60.0 / 20900.0 * 1000.0 / Math.max(30, cfg.athlete.weightKg);
                break;
            }
            default:
                return work ? w.workIntensity : w.restIntensity;
        }
        return (vo2 - Physiology.VO2_REST) / Math.max(5, vo2max - Physiology.VO2_REST);
    }

    // ============================================================ running

    /** Mode Sederhana menjalankan langsung; Lanjutan meminta konfirmasi
     *  berisi ringkasan setelan (banyak parameter yang tidak terlihat sekilas). */
    private void maybeConfirm(String title, String message, Runnable action) {
        if (!advanced) { collect(); action.run(); return; }
        confirmAction(title, message, action);
    }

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
        if (cfg.isWorkout()) {
            WorkoutConfig w = cfg.workout;
            return String.format(Locale.US, "Workout: %s (%s)%n%s%nTotal sekitar %s   |   Seed %d",
                    w.kind.label, w.level.label, w.describe(), hms(w.totalSec()), cfg.seed);
        }
        return String.format(Locale.US,
                "Jenis: %s   |   Pola usaha: %s%n"
              + "Kecepatan target: %s   |   Putaran: %d   |   Batas durasi: %s%n"
              + "Suhu %.0f C   |   Kelembapan %.0f%%   |   Angin %.1f m/s%n"
              + "Sebaran GPS %.1f m   |   Sinyal terputus %.1f%%   |   Jeda otomatis: %s%n"
              + "Seed: %d   |   Dataset: %s   |   Percepatan: %dx",
                cfg.activityType.label, cfg.effort.label,
                cfg.targetSpeedMs > 0 ? fmt(cfg.targetSpeedMs) + " m/s" : "ikut pola usaha",
                cfg.loopCount, cfg.maxDurationSec > 0 ? cfg.maxDurationSec + " s" : "tanpa batas",
                cfg.environment.temperatureC, cfg.environment.humidityPct, cfg.environment.windSpeedMs,
                cfg.gpsNoiseMeters, cfg.gpsDropoutRate * 100, cfg.simulateAutoPause ? "ya" : "tidak",
                cfg.seed, cfg.datasetLabel.isEmpty() ? "-" : cfg.datasetLabel, Math.round(cfg.playbackSpeed));
    }

    private boolean checkReady() {
        if (SimSession.get().isReady()) return true;
        if (!isAdded()) return false;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Belum ada jalur")
                .setMessage("Aktivitas " + cfg.activityType.label + " butuh jalur. Buka halaman Rute, "
                        + "ketuk beberapa titik di peta, lalu tekan \"Pakai jalur\". "
                        + "Atau pilih jenis \"" + ActivityType.WORKOUT.label + "\" untuk latihan tanpa rute.")
                .setPositiveButton("Mengerti", null)
                .show();
        return false;
    }

    private boolean isBusy() {
        SimSession.State st = SimSession.get().getState();
        if (st != SimSession.State.RUNNING && st != SimSession.State.PAUSED) return false;
        toast("Simulasi masih berjalan/dijeda - hentikan dulu sebelum memulai yang baru.");
        return true;
    }

    /** Seed baru untuk setiap sesi (kecuali dikunci) - setiap aktivitas unik. */
    private void freshSeed() {
        if (cfg.lockSeed) return;
        cfg.seed = new java.security.SecureRandom().nextLong() & 0x7FFFFFFFFFFFL;
        prefs.saveConfig(cfg);
        SimSession.get().setConfig(cfg);
        if (etSeed != null) etSeed.setText(String.valueOf(cfg.seed));
    }

    private void generateNow() {
        collect();
        if (isBusy() || !checkReady()) return;
        freshSeed();
        resetSeries();
        live.setText("Menghitung...");
        // Sesi panjang = puluhan ribu langkah; dikerjakan di luar main thread.
        io.execute(() -> {
            SimulatedActivity act;
            try {
                SimSession.get().prepare();
                act = SimSession.get().runToCompletion();
            } catch (Exception e) {
                // Exception tak tertangkap di thread latar membunuh seluruh aplikasi.
                act = null;
            }
            SimulatedActivity finalAct = act;
            post(() -> {
                if (finalAct == null) { toast("Gagal menjalankan simulasi."); return; }
                fillSeriesFrom(finalAct.samples);
                live.setText(summaryText(finalAct));
                toast("Selesai. Buka halaman Hasil untuk menyimpan.");
            });
        });
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    private void playRealtime() {
        SimSession.State st = SimSession.get().getState();
        if (st == SimSession.State.PAUSED && SimSession.get().getSimulator() != null) {
            // Lanjutkan sesi yang dijeda, bukan memulai ulang dari nol.
            SimulationService.send(requireContext(), SimulationService.ACTION_START);
            toast("Simulasi dilanjutkan.");
            return;
        }
        if (st == SimSession.State.RUNNING) {
            toast("Simulasi sudah berjalan.");
            return;
        }
        if (SystemSinks.get().isMockStandaloneActive()) {
            if (!isAdded()) return;
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Mock Lokasi sedang aktif")
                    .setMessage("Hentikan dulu Mock Lokasi titik statis sebelum menjalankan "
                            + "simulasi real-time - keduanya memakai lokasi tiruan sistem dan "
                            + "tidak boleh aktif bersamaan.")
                    .setPositiveButton("Mengerti", null)
                    .show();
            return;
        }
        collect();
        if (!checkReady()) return;
        freshSeed();
        resetSeries();
        SimSession.get().prepare();
        SimulationService.send(requireContext(), SimulationService.ACTION_START);
        toast("Simulasi berjalan di latar belakang.");
    }

    // ============================================================ monitor

    /** Isi ulang grafik & ringkasan saat halaman dibangun ulang (mis. ganti mode)
     *  - sesi yang sedang berjalan atau hasil terakhir tidak boleh "hilang". */
    private void restoreMonitor() {
        SimSession.State st = SimSession.get().getState();
        if (st == SimSession.State.RUNNING || st == SimSession.State.PAUSED) {
            List<TrackSample> ss = SimSession.get().snapshotSamples();
            if (!ss.isEmpty()) {
                fillSeriesFrom(ss);
                live.setText(liveText(ss.get(ss.size() - 1), SimSession.get().getSimulator() != null
                        ? SimSession.get().getSimulator().progress() : 0));
            }
        } else if (SimSession.get().getResult() != null) {
            SimulatedActivity a = SimSession.get().getResult();
            if (a.samples != null && !a.samples.isEmpty()) {
                fillSeriesFrom(a.samples);
                live.setText(summaryText(a));
            }
        }
    }

    private void resetSeries() {
        seriesA.clear(); seriesB.clear(); seriesC.clear();
        seriesDurationSec = 0;
        if (chart != null) chart.clear();
    }

    private void addPoint(TrackSample s) {
        seriesA.add((float) s.heartRate);
        if (isWorkoutSession()) {
            WorkoutKind.Machine m = cfg.workout.kind.machine;
            seriesB.add((float) (m == WorkoutKind.Machine.NONE ? s.calories
                    : m == WorkoutKind.Machine.TREADMILL ? s.speedMs * 3.6 : s.powerW));
        } else {
            seriesB.add((float) (s.speedMs * 3.6));
            seriesC.add((float) s.elevationM);
        }
        seriesDurationSec = s.elapsedSec;
    }

    private void fillSeriesFrom(List<TrackSample> samples) {
        resetSeries();
        int stride = Math.max(1, samples.size() / 900);
        for (int i = 0; i < samples.size(); i += stride) addPoint(samples.get(i));
        if (!samples.isEmpty()) seriesDurationSec = samples.get(samples.size() - 1).elapsedSec;
        pushChart();
    }

    private boolean isWorkoutSession() {
        SimulationConfig c = SimSession.get().getConfig();
        return c != null && c.isWorkout();
    }

    private void pushChart() {
        if (chart == null) return;
        List<ChartView.Series> list = new ArrayList<>();
        ChartView.Series hr = new ChartView.Series("HR", 0xFFE5484D);
        hr.values.addAll(seriesA); hr.unit = " bpm";
        if (isWorkoutSession()) {
            WorkoutKind.Machine m = cfg.workout.kind.machine;
            ChartView.Series b = m == WorkoutKind.Machine.NONE
                    ? new ChartView.Series("Kalori", 0xFFF59E0B)
                    : m == WorkoutKind.Machine.TREADMILL
                        ? new ChartView.Series("Kecepatan", 0xFF0A7AFF)
                        : new ChartView.Series("Daya", 0xFF8B5CF6);
            b.unit = m == WorkoutKind.Machine.NONE ? " kkal"
                    : m == WorkoutKind.Machine.TREADMILL ? " km/j" : " W";
            b.values.addAll(seriesB);
            list.add(b);
        } else {
            ChartView.Series el = new ChartView.Series("Elevasi", 0xFF2E9E5B);
            el.values.addAll(seriesC); el.unit = " m";
            ChartView.Series sp = new ChartView.Series("Kecepatan", 0xFF0A7AFF);
            sp.values.addAll(seriesB); sp.unit = " km/j";
            list.add(el); list.add(sp);
        }
        list.add(hr);
        chart.setDurationSec(seriesDurationSec);
        chart.setSeries(list);
    }

    @Override public void onTick(TrackSample s, double progress) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            if (live == null) return;
            addPoint(s);
            if (seriesA.size() % 5 == 0) pushChart();
            live.setText(liveText(s, progress));
        });
    }

    private String liveText(TrackSample s, double progress) {
        int sec = (int) s.elapsedSec;
        String clock = String.format(Locale.US, "%02d:%02d:%02d", sec / 3600, (sec % 3600) / 60, sec % 60);
        SimulationConfig c = SimSession.get().getConfig();
        if (c != null && c.isWorkout()) {
            StringBuilder sb = new StringBuilder(String.format(Locale.US, "%s   %s   (%.0f%%)%n",
                    clock, s.phaseLabel(c.workout), progress * 100));
            sb.append(String.format(Locale.US, "HR %d bpm   %.0f kkal", s.heartRate, s.calories));
            if (s.powerW > 0) sb.append(String.format(Locale.US, "   %.0f W", s.powerW));
            if (s.cadence > 0) sb.append(String.format(Locale.US, "   cad %d", s.cadence));
            if (s.distanceM > 0) sb.append(String.format(Locale.US, "   %.2f km", s.distanceM / 1000.0));
            if (s.reps > 0) sb.append(String.format(Locale.US, "   %d repetisi", s.reps));
            if (s.steps > 0) sb.append(String.format(Locale.US, "   %d langkah", s.steps));
            return sb.toString();
        }
        boolean bike = c != null && c.activityType.isBike();
        String steps = bike ? "" : String.format(Locale.US, "   %d langkah", s.steps);
        return String.format(Locale.US,
                "%s   %.2f km   %s /km%n"
              + "HR %d bpm   cad %d   %.0f W   %.0f kcal%s%n"
              + "grade %+.1f%%   akurasi %.0f m   %s   (%.0f%%)",
                clock, s.distanceM / 1000.0, pace(s.speedMs),
                s.heartRate, s.cadence, s.powerW, s.calories, steps,
                s.gradePct, s.accuracyM,
                s.moving ? (s.gpsFix ? "bergerak" : "sinyal hilang") : "berhenti",
                progress * 100);
    }

    @Override public void onStateChanged(SimSession.State state) {}

    @Override public void onFinished(SimulatedActivity activity) {
        if (!isAdded()) return;
        requireActivity().runOnUiThread(() -> {
            if (live == null) return;
            pushChart();
            live.setText(summaryText(activity));
            toast("Simulasi selesai. Buka halaman Hasil untuk menyimpan.");
        });
    }

    private String summaryText(SimulatedActivity a) {
        if (a.summary.workoutLabel != null) {
            StringBuilder sb = new StringBuilder(String.format(Locale.US,
                    "%s%n%s   |   HR %d avg / %d maks   |   %.0f kkal",
                    a.summary.name, hms(a.summary.elapsedSec), a.summary.avgHr, a.summary.maxHr,
                    a.summary.calories));
            if (a.summary.workIntervals > 0) {
                sb.append(String.format(Locale.US, "%n%d blok kerja, total kerja %s",
                        a.summary.workIntervals, hms(a.summary.workSec)));
            }
            if (a.summary.totalReps > 0) {
                sb.append(String.format(Locale.US, "%n%d repetisi", a.summary.totalReps));
                if (a.summary.volumeKg > 0) sb.append(String.format(Locale.US, ", volume %.0f kg", a.summary.volumeKg));
            }
            if (a.summary.distanceM > 0) {
                sb.append(String.format(Locale.US, "%n%.2f km   |   %.0f W rata-rata",
                        a.summary.distanceM / 1000.0, a.summary.avgPowerW));
            }
            return sb.toString();
        }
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

    // ============================================================= helper

    @Override public void onResume() {
        super.onResume();
        SimSession.get().addListener(this);
        // Profil atau jalur bisa baru diubah di halaman lain selagi halaman ini
        // tersembunyi - saring ulang dan hitung ulang perkiraannya.
        if (swMock != null) {
            building = true;
            swMock.setChecked(prefs.mockLocationEnabled());
            swBle.setChecked(prefs.bleHeartRateEnabled());
            building = false;
        }
        refreshEffortOptions();
        updateEstimate();
    }

    @Override public void onPause() {
        SimSession.get().removeListener(this);
        collect();
        super.onPause();
    }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }

    private static int clampInt(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }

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

    private static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format(Locale.US, "%.1f", v);
    }
}

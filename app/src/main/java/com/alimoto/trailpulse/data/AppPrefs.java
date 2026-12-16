package com.alimoto.trailpulse.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.AthleteProfile;
import com.alimoto.trailpulse.model.EffortPreset;
import com.alimoto.trailpulse.model.EnvironmentConfig;
import com.alimoto.trailpulse.model.FitnessLevel;
import com.alimoto.trailpulse.model.MapViewMode;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.Sex;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.WorkoutConfig;
import com.alimoto.trailpulse.model.WorkoutKind;

import org.json.JSONObject;

/** Penyimpanan sederhana untuk profil atlet, setelan simulasi, dan perangkat. */
public class AppPrefs {

    private static final String FILE = "trailpulse.prefs";
    private final SharedPreferences sp;

    public AppPrefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    // ------------------------------------------------------------- athlete

    public AthleteProfile loadAthlete() {
        AthleteProfile p = new AthleteProfile();
        p.name = sp.getString("ath.name", p.name);
        p.ageYears = sp.getInt("ath.age", p.ageYears);
        p.sex = Sex.valueOf(sp.getString("ath.sex", p.sex.name()));
        p.weightKg = getDouble("ath.weight", p.weightKg);
        p.heightCm = getDouble("ath.height", p.heightCm);
        p.fitness = FitnessLevel.valueOf(sp.getString("ath.fitness", p.fitness.name()));
        p.restingHrOverride = sp.getInt("ath.rhr", p.restingHrOverride);
        p.hrMaxFormula = AthleteProfile.HrMaxFormula.valueOf(
                sp.getString("ath.hrformula", p.hrMaxFormula.name()));
        p.hrMaxManual = sp.getInt("ath.hrmanual", p.hrMaxManual);
        p.vo2maxOverride = getDouble("ath.vo2", p.vo2maxOverride);
        p.hrResponsivenessTau = getDouble("ath.tau", p.hrResponsivenessTau);
        p.hrNoiseBpm = getDouble("ath.hrnoise", p.hrNoiseBpm);
        p.cardiacDriftBpmPerHour = getDouble("ath.drift", p.cardiacDriftBpmPerHour);
        return p;
    }

    public void saveAthlete(AthleteProfile p) {
        sp.edit()
          .putString("ath.name", p.name)
          .putInt("ath.age", p.ageYears)
          .putString("ath.sex", p.sex.name())
          .putString("ath.weight", String.valueOf(p.weightKg))
          .putString("ath.height", String.valueOf(p.heightCm))
          .putString("ath.fitness", p.fitness.name())
          .putInt("ath.rhr", p.restingHrOverride)
          .putString("ath.hrformula", p.hrMaxFormula.name())
          .putInt("ath.hrmanual", p.hrMaxManual)
          .putString("ath.vo2", String.valueOf(p.vo2maxOverride))
          .putString("ath.tau", String.valueOf(p.hrResponsivenessTau))
          .putString("ath.hrnoise", String.valueOf(p.hrNoiseBpm))
          .putString("ath.drift", String.valueOf(p.cardiacDriftBpmPerHour))
          .apply();
    }

    // -------------------------------------------------------------- config

    public SimulationConfig loadConfig() {
        SimulationConfig c = new SimulationConfig();
        c.athlete = loadAthlete();
        c.activityType = ActivityType.valueOf(sp.getString("cfg.type", c.activityType.name()));
        c.effort = EffortPreset.valueOf(sp.getString("cfg.effort", c.effort.name()));
        c.targetSpeedMs = getDouble("cfg.targetSpeed", c.targetSpeedMs);
        c.seed = sp.getLong("cfg.seed", c.seed);
        c.lockSeed = sp.getBoolean("cfg.lockSeed", c.lockSeed);
        c.gpsNoiseMeters = getDouble("cfg.gpsNoise", c.gpsNoiseMeters);
        c.gpsDropoutRate = getDouble("cfg.dropout", c.gpsDropoutRate);
        c.simulateAutoPause = sp.getBoolean("cfg.autopause", c.simulateAutoPause);
        c.pauseProbabilityPerKm = getDouble("cfg.pausePerKm", c.pauseProbabilityPerKm);
        c.loopCount = sp.getInt("cfg.loops", c.loopCount);
        c.maxDurationSec = sp.getInt("cfg.maxDur", c.maxDurationSec);
        c.playbackSpeed = getDouble("cfg.playback", c.playbackSpeed);
        c.datasetLabel = sp.getString("cfg.dataset", c.datasetLabel);
        c.stampSyntheticMetadata = sp.getBoolean("cfg.stamp", c.stampSyntheticMetadata);

        EnvironmentConfig e = new EnvironmentConfig();
        e.temperatureC = getDouble("env.temp", e.temperatureC);
        e.humidityPct = getDouble("env.hum", e.humidityPct);
        e.windSpeedMs = getDouble("env.wind", e.windSpeedMs);
        e.windBearingDeg = getDouble("env.windbrg", e.windBearingDeg);
        c.environment = e;
        c.workout = loadWorkout();
        return c;
    }

    public WorkoutConfig loadWorkout() {
        WorkoutConfig w = new WorkoutConfig();
        try {
            w.kind = WorkoutKind.valueOf(sp.getString("wo.kind", w.kind.name()));
            w.level = WorkoutConfig.Level.valueOf(sp.getString("wo.level", w.level.name()));
        } catch (Exception ignored) {
            // nilai enum lama/rusak - pakai bawaan
        }
        if (!sp.contains("wo.blocks")) {
            // belum pernah disimpan: mulai dari nilai bawaan jenisnya
            w.applyDefaults(w.kind);
            return w;
        }
        w.warmupMin = sp.getInt("wo.warmup", w.warmupMin);
        w.cooldownMin = sp.getInt("wo.cooldown", w.cooldownMin);
        w.blocks = sp.getInt("wo.blocks", w.blocks);
        w.repeats = sp.getInt("wo.repeats", w.repeats);
        w.workSec = sp.getInt("wo.work", w.workSec);
        w.restSec = sp.getInt("wo.rest", w.restSec);
        w.blockRestSec = sp.getInt("wo.blockRest", w.blockRestSec);
        w.mainMin = sp.getInt("wo.main", w.mainMin);
        w.intervalMode = sp.getBoolean("wo.intervalMode", w.intervalMode);
        w.workIntensity = getDouble("wo.workI", w.workIntensity);
        w.restIntensity = getDouble("wo.restI", w.restIntensity);
        w.reps = sp.getInt("wo.reps", w.reps);
        w.tempoSec = getDouble("wo.tempo", w.tempoSec);
        w.weightKg = getDouble("wo.weight", w.weightKg);
        w.speedKmh = getDouble("wo.speed", w.speedKmh);
        w.inclinePct = getDouble("wo.incline", w.inclinePct);
        w.restSpeedKmh = getDouble("wo.restSpeed", w.restSpeedKmh);
        w.powerW = getDouble("wo.power", w.powerW);
        w.restPowerFraction = getDouble("wo.restPower", w.restPowerFraction);
        w.machineCadence = getDouble("wo.cadence", w.machineCadence);
        if (sp.contains("wo.lat")) {
            w.lat = getDouble("wo.lat", w.lat);
            w.lon = getDouble("wo.lon", w.lon);
            w.elevationM = getDouble("wo.ele", w.elevationM);
            w.locationSet = true;
        }
        return w;
    }

    public void saveWorkout(WorkoutConfig w) {
        if (w == null) return;
        sp.edit()
          .putString("wo.kind", w.kind.name())
          .putString("wo.level", w.level.name())
          .putInt("wo.warmup", w.warmupMin)
          .putInt("wo.cooldown", w.cooldownMin)
          .putInt("wo.blocks", w.blocks)
          .putInt("wo.repeats", w.repeats)
          .putInt("wo.work", w.workSec)
          .putInt("wo.rest", w.restSec)
          .putInt("wo.blockRest", w.blockRestSec)
          .putInt("wo.main", w.mainMin)
          .putBoolean("wo.intervalMode", w.intervalMode)
          .putString("wo.workI", String.valueOf(w.workIntensity))
          .putString("wo.restI", String.valueOf(w.restIntensity))
          .putInt("wo.reps", w.reps)
          .putString("wo.tempo", String.valueOf(w.tempoSec))
          .putString("wo.weight", String.valueOf(w.weightKg))
          .putString("wo.speed", String.valueOf(w.speedKmh))
          .putString("wo.incline", String.valueOf(w.inclinePct))
          .putString("wo.restSpeed", String.valueOf(w.restSpeedKmh))
          .putString("wo.power", String.valueOf(w.powerW))
          .putString("wo.restPower", String.valueOf(w.restPowerFraction))
          .putString("wo.cadence", String.valueOf(w.machineCadence))
          .apply();
        if (w.locationSet) {
            sp.edit()
              .putString("wo.lat", String.valueOf(w.lat))
              .putString("wo.lon", String.valueOf(w.lon))
              .putString("wo.ele", String.valueOf(w.elevationM))
              .apply();
        }
    }

    public void saveConfig(SimulationConfig c) {
        saveAthlete(c.athlete);
        saveWorkout(c.workout);
        sp.edit()
          .putString("cfg.type", c.activityType.name())
          .putString("cfg.effort", c.effort.name())
          .putString("cfg.targetSpeed", String.valueOf(c.targetSpeedMs))
          .putLong("cfg.seed", c.seed)
          .putBoolean("cfg.lockSeed", c.lockSeed)
          .putString("cfg.gpsNoise", String.valueOf(c.gpsNoiseMeters))
          .putString("cfg.dropout", String.valueOf(c.gpsDropoutRate))
          .putBoolean("cfg.autopause", c.simulateAutoPause)
          .putString("cfg.pausePerKm", String.valueOf(c.pauseProbabilityPerKm))
          .putInt("cfg.loops", c.loopCount)
          .putInt("cfg.maxDur", c.maxDurationSec)
          .putString("cfg.playback", String.valueOf(c.playbackSpeed))
          .putString("cfg.dataset", c.datasetLabel)
          .putBoolean("cfg.stamp", c.stampSyntheticMetadata)
          .putString("env.temp", String.valueOf(c.environment.temperatureC))
          .putString("env.hum", String.valueOf(c.environment.humidityPct))
          .putString("env.wind", String.valueOf(c.environment.windSpeedMs))
          .putString("env.windbrg", String.valueOf(c.environment.windBearingDeg))
          .apply();
    }

    // -------------------------------------------------------------------- ui

    /**
     * Mode Lanjutan: menampilkan semua parameter (lingkungan, realisme GPS,
     * seed, profil jantung rinci) dan halaman Atlet/Perangkat. Mode
     * Sederhana (bawaan) cuma memperlihatkan yang dibutuhkan untuk menjalankan
     * sesi - nilai lanjutan tetap dipakai apa adanya dari penyimpanan.
     */
    public boolean advancedMode() { return sp.getBoolean("ui.advanced", false); }

    public void setAdvancedMode(boolean on) { sp.edit().putBoolean("ui.advanced", on).apply(); }

    /**
     * Tema tampilan, dalam nilai AppCompatDelegate.MODE_NIGHT_*:
     * -1 ikuti sistem (bawaan), 1 terang, 2 gelap. Diterapkan oleh
     * {@link com.alimoto.trailpulse.ui.ThemeController}.
     */
    public int themeMode() { return sp.getInt("ui.theme", -1); }

    public void setThemeMode(int mode) { sp.edit().putInt("ui.theme", mode).apply(); }


    /** Panel kendali mengambang di atas aplikasi lain selama simulasi berjalan. */
    public boolean floatingControlsEnabled() { return sp.getBoolean("ui.floatingControls", false); }

    public void setFloatingControlsEnabled(boolean on) {
        sp.edit().putBoolean("ui.floatingControls", on).apply();
    }

    // ------------------------------------------------------------- routing

    public static final String DEFAULT_OSRM_URL = "https://router.project-osrm.org";

    /** Mesin routing untuk "Ikuti jalan" di halaman Rute. Kunci "srv.osrm"
     *  dipertahankan supaya URL yang pernah diisi tidak hilang. */
    public String getOsrmUrl() { return sp.getString("srv.osrm", DEFAULT_OSRM_URL); }

    public void saveOsrmUrl(String osrm) {
        sp.edit().putString("srv.osrm", osrm == null || osrm.trim().isEmpty()
                ? DEFAULT_OSRM_URL : osrm.trim()).apply();
    }

    /** Bersihkan sisa setelan backend lama (fitur kirim ke server sudah dihapus),
     *  termasuk token/kunci HMAC yang tidak boleh tertinggal di penyimpanan. */
    public void purgeLegacyServerSettings() {
        if (!sp.contains("srv.endpoint") && !sp.contains("srv.token") && !sp.contains("srv.hmac")
                && !sp.contains("srv.autoUpload") && !sp.contains("ui.tabLocked")) return;
        sp.edit().remove("srv.endpoint").remove("srv.token").remove("srv.hmac")
          .remove("srv.autoUpload").remove("ui.tabLocked").apply();
    }

    // ---------------------------------------------------------- sink sistem

    /** Suntikkan posisi ke penyedia lokasi tiruan Android (memengaruhi semua aplikasi). */
    public boolean mockLocationEnabled() { return sp.getBoolean("sys.mockLocation", false); }

    /** Siarkan BPM sebagai peripheral BLE Heart Rate Service standar. */
    public boolean bleHeartRateEnabled() { return sp.getBoolean("sys.bleHr", false); }

    /** Nama yang disiarkan peripheral BLE. */
    public String bleDeviceName() { return sp.getString("sys.bleName", "TrailPulse HRM"); }

    public void saveSystemSinks(boolean mockLocation, boolean bleHr, String bleName) {
        sp.edit()
          .putBoolean("sys.mockLocation", mockLocation)
          .putBoolean("sys.bleHr", bleHr)
          .putString("sys.bleName", bleName == null || bleName.trim().isEmpty()
                  ? "TrailPulse HRM" : bleName.trim())
          .apply();
    }

    // ----------------------------------------------------------- mock lokasi

    /** Titik tunggal halaman Mock Lokasi. Null berarti belum pernah ditaruh. */
    public double[] loadMockPoint() {
        if (!sp.contains("mock.lat")) return null;
        return new double[]{ getDouble("mock.lat", 0), getDouble("mock.lon", 0) };
    }

    public void saveMockPoint(double lat, double lon) {
        sp.edit()
          .putString("mock.lat", String.valueOf(lat))
          .putString("mock.lon", String.valueOf(lon))
          .apply();
    }

    // ------------------------------------------------------------- peta

    /** Mode tampilan peta - satu setelan dipakai bersama tab Peta & Mock
     *  Lokasi supaya keduanya konsisten, bukan diingat terpisah per tab. */
    public MapViewMode loadMapViewMode() {
        try {
            return MapViewMode.valueOf(sp.getString("ui.mapViewMode", MapViewMode.STANDARD.name()));
        } catch (Exception e) {
            return MapViewMode.STANDARD;
        }
    }

    public void saveMapViewMode(MapViewMode mode) {
        sp.edit().putString("ui.mapViewMode", mode.name()).apply();
    }

    /**
     * Rute terakhir yang dipakai ("Pakai jalur ini" di tab Peta) - dipulihkan
     * otomatis saat aplikasi dibuka lagi (lihat MainActivity.onCreate) supaya
     * pengguna tidak perlu menggambar ulang jalur yang sama tiap kali proses
     * aplikasi sempat mati. SimSession sendiri cuma menyimpannya di memori
     * dan hilang begitu proses berhenti - ini yang membuatnya bertahan lebih
     * lama dari itu.
     *
     * Beda dari rute FAVORIT bernama ({@link RouteStore}, dipilih lewat
     * spinner) - ini cuma SATU rute tanpa nama, ditulis ulang otomatis
     * setiap kali "Pakai jalur ini" ditekan, bukan koleksi yang dikelola
     * pengguna.
     */
    public Route loadLastRoute() {
        String json = sp.getString("route.last", null);
        if (json == null) return null;
        try {
            return RouteStore.jsonToRoute(new JSONObject(json));
        } catch (Exception e) {
            return null;
        }
    }

    public void saveLastRoute(Route r) {
        if (r == null) return;
        try {
            sp.edit().putString("route.last",
                    RouteStore.routeToJson(r, r.name).toString()).apply();
        } catch (Exception ignored) {
            // Semestinya tidak pernah gagal untuk rute yang sudah ada di
            // memori - kalaupun terjadi, pemulihan otomatis lain kali cukup
            // gagal senyap (loadLastRoute mengembalikan null), bukan
            // melempar exception ke alur "Pakai jalur ini" di UI.
        }
    }

    // ------------------------------------------------------------------ akun

    /**
     * "Ingat saya" - simpan kredensial dan login senyap ulang ke server tiap
     * aplikasi benar-benar dibuka dari awal (lihat LoginActivity.autoLogin
     * dan AuthSession). Skrip Apps Script di sisi server tidak mengenal token
     * sesi - setiap login tetap mencocokkan username/password/MAC langsung
     * ke sheet, jadi ini bukan sesi yang bertahan tanpa jaringan, hanya
     * kredensial yang tidak perlu diketik ulang.
     */
    public boolean rememberMe() { return sp.getBoolean("auth.remember", false); }

    public String rememberedUsername() { return sp.getString("auth.username", ""); }

    public String rememberedPassword() { return sp.getString("auth.password", ""); }

    public void saveRemembered(String username, String password, boolean remember) {
        SharedPreferences.Editor e = sp.edit().putBoolean("auth.remember", remember);
        if (remember) {
            e.putString("auth.username", username == null ? "" : username.trim())
             .putString("auth.password", password == null ? "" : password);
        } else {
            e.remove("auth.username").remove("auth.password");
        }
        e.apply();
    }

    public void clearRemembered() {
        sp.edit().putBoolean("auth.remember", false)
          .remove("auth.username").remove("auth.password").apply();
    }

    // -------------------------------------------------------------- helper

    private double getDouble(String key, double def) {
        try { return Double.parseDouble(sp.getString(key, String.valueOf(def))); }
        catch (Exception e) { return def; }
    }
}

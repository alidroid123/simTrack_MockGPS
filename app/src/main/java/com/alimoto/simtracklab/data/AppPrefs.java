package com.alimoto.simtracklab.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.AthleteProfile;
import com.alimoto.simtracklab.model.EffortPreset;
import com.alimoto.simtracklab.model.EnvironmentConfig;
import com.alimoto.simtracklab.model.FitnessLevel;
import com.alimoto.simtracklab.model.MapViewMode;
import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.Sex;
import com.alimoto.simtracklab.model.SimulationConfig;

import org.json.JSONObject;

/** Penyimpanan sederhana untuk profil atlet, setelan simulasi, dan server. */
public class AppPrefs {

    private static final String FILE = "simtracklab.prefs";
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
        c.gpsNoiseMeters = getDouble("cfg.gpsNoise", c.gpsNoiseMeters);
        c.gpsDropoutRate = getDouble("cfg.dropout", c.gpsDropoutRate);
        c.simulateAutoPause = sp.getBoolean("cfg.autopause", c.simulateAutoPause);
        c.pauseProbabilityPerKm = getDouble("cfg.pausePerKm", c.pauseProbabilityPerKm);
        c.loopCount = sp.getInt("cfg.loops", c.loopCount);
        c.maxDurationSec = sp.getInt("cfg.maxDur", c.maxDurationSec);
        c.playbackSpeed = getDouble("cfg.playback", c.playbackSpeed);
        c.datasetLabel = sp.getString("cfg.dataset", c.datasetLabel);
        c.stampSyntheticMetadata = sp.getBoolean("cfg.stamp", true);

        EnvironmentConfig e = new EnvironmentConfig();
        e.temperatureC = getDouble("env.temp", e.temperatureC);
        e.humidityPct = getDouble("env.hum", e.humidityPct);
        e.windSpeedMs = getDouble("env.wind", e.windSpeedMs);
        e.windBearingDeg = getDouble("env.windbrg", e.windBearingDeg);
        c.environment = e;
        return c;
    }

    public void saveConfig(SimulationConfig c) {
        saveAthlete(c.athlete);
        sp.edit()
          .putString("cfg.type", c.activityType.name())
          .putString("cfg.effort", c.effort.name())
          .putString("cfg.targetSpeed", String.valueOf(c.targetSpeedMs))
          .putLong("cfg.seed", c.seed)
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

    /** Kalau aktif, ViewPager2 tidak menanggapi geser jari - hanya ketuk tab
     *  yang bisa pindah halaman. Mencegah geser peta/slider yang lebar dari
     *  disalahartikan sebagai perintah pindah tab. */
    public boolean tabLocked() { return sp.getBoolean("ui.tabLocked", false); }

    public void setTabLocked(boolean locked) { sp.edit().putBoolean("ui.tabLocked", locked).apply(); }

    /** Panel kendali mengambang di atas aplikasi lain selama simulasi berjalan. */
    public boolean floatingControlsEnabled() { return sp.getBoolean("ui.floatingControls", false); }

    public void setFloatingControlsEnabled(boolean on) {
        sp.edit().putBoolean("ui.floatingControls", on).apply();
    }

    // -------------------------------------------------------------- server

    public String getEndpoint()   { return sp.getString("srv.endpoint", ""); }
    public String getToken()      { return sp.getString("srv.token", ""); }
    public String getHmacSecret() { return sp.getString("srv.hmac", ""); }
    public String getOsrmUrl()    { return sp.getString("srv.osrm", "https://router.project-osrm.org"); }
    public boolean autoUpload()   { return sp.getBoolean("srv.autoUpload", false); }

    public void saveServer(String endpoint, String token, String hmac, String osrm, boolean autoUpload) {
        sp.edit()
          .putString("srv.endpoint", endpoint == null ? "" : endpoint.trim())
          .putString("srv.token", token == null ? "" : token.trim())
          .putString("srv.hmac", hmac == null ? "" : hmac.trim())
          .putString("srv.osrm", osrm == null || osrm.trim().isEmpty()
                  ? "https://router.project-osrm.org" : osrm.trim())
          .putBoolean("srv.autoUpload", autoUpload)
          .apply();
    }

    // ---------------------------------------------------------- sink sistem

    /** Suntikkan posisi ke penyedia lokasi tiruan Android (memengaruhi semua aplikasi). */
    public boolean mockLocationEnabled() { return sp.getBoolean("sys.mockLocation", false); }

    /** Siarkan BPM sebagai peripheral BLE Heart Rate Service standar. */
    public boolean bleHeartRateEnabled() { return sp.getBoolean("sys.bleHr", false); }

    /** Nama yang disiarkan peripheral BLE. */
    public String bleDeviceName() { return sp.getString("sys.bleName", "SimTrack HRM"); }

    public void saveSystemSinks(boolean mockLocation, boolean bleHr, String bleName) {
        sp.edit()
          .putBoolean("sys.mockLocation", mockLocation)
          .putBoolean("sys.bleHr", bleHr)
          .putString("sys.bleName", bleName == null || bleName.trim().isEmpty()
                  ? "SimTrack HRM" : bleName.trim())
          .apply();
    }

    // ----------------------------------------------------------- mock lokasi

    /** Titik tunggal tab Mock Lokasi. Null berarti belum pernah ditaruh. */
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

    // -------------------------------------------------------------- helper

    private double getDouble(String key, double def) {
        try { return Double.parseDouble(sp.getString(key, String.valueOf(def))); }
        catch (Exception e) { return def; }
    }
}

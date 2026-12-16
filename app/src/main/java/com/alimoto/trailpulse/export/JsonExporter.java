package com.alimoto.trailpulse.export;

import com.alimoto.trailpulse.engine.Physiology;
import com.alimoto.trailpulse.model.ActivitySummary;
import com.alimoto.trailpulse.model.AthleteProfile;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.model.WorkoutConfig;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;
import java.util.Locale;

/**
 * Berkas JSON lengkap (konfigurasi + ringkasan + stream) untuk dianalisis
 * di alat lain, mis. pandas/numpy.
 *
 * Bentuknya sengaja meniru gaya "streams" Strava: satu larik per kanal,
 * semuanya sepanjang jumlah sampel dan sejajar indeksnya. Ini jauh lebih
 * hemat daripada larik objek dan mudah dimuat langsung ke pandas/numpy di
 * sisi server.
 *
 * Blok <code>provenance</code> memuat penanda bahwa data ini sintetis
 * beserta seed dan hash isi stream, sehingga pipeline penerima bisa
 * memisahkan data uji dari data sungguhan tanpa menebak.
 */
public final class JsonExporter {

    public static final int SCHEMA_VERSION = 1;

    private JsonExporter() {}

    public static String toJson(SimulatedActivity act) {
        SimulationConfig cfg = act.config;
        ActivitySummary sum = act.summary;
        AthleteProfile ath = cfg.athlete;
        List<TrackSample> ss = act.samples;

        StringBuilder sb = new StringBuilder(ss.size() * 90 + 4096);
        sb.append('{');
        kv(sb, "schemaVersion", SCHEMA_VERSION); sb.append(',');
        kvs(sb, "generator", act.generatorVersion); sb.append(',');

        // ---- provenance
        sb.append("\"provenance\":{");
        kv(sb, "synthetic", cfg.stampSyntheticMetadata); sb.append(',');
        kvs(sb, "integrityNote", act.integrityNote); sb.append(',');
        kvs(sb, "datasetLabel", cfg.datasetLabel); sb.append(',');
        kv(sb, "seed", cfg.seed); sb.append(',');
        kvs(sb, "engine", "TrailPulse-physio-v1"); sb.append(',');
        kvs(sb, "streamHash", sha256(streamFingerprint(ss)));
        sb.append("},");

        // ---- athlete
        sb.append("\"athlete\":{");
        kvs(sb, "name", ath.name); sb.append(',');
        kv(sb, "ageYears", ath.ageYears); sb.append(',');
        kvs(sb, "sex", ath.sex.name()); sb.append(',');
        kv(sb, "weightKg", ath.weightKg); sb.append(',');
        kv(sb, "heightCm", ath.heightCm); sb.append(',');
        kvs(sb, "fitnessLevel", ath.fitness.name()); sb.append(',');
        kvs(sb, "hrMaxFormula", ath.hrMaxFormula.name()); sb.append(',');
        kv(sb, "hrMax", Physiology.hrMax(ath)); sb.append(',');
        kv(sb, "hrRest", Physiology.restingHr(ath)); sb.append(',');
        kv(sb, "hrReserve", Physiology.heartRateReserve(ath)); sb.append(',');
        kv(sb, "vo2max", round(Physiology.vo2max(ath), 1));
        sb.append("},");

        // ---- environment
        sb.append("\"environment\":{");
        kv(sb, "temperatureC", cfg.environment.temperatureC); sb.append(',');
        kv(sb, "humidityPct", cfg.environment.humidityPct); sb.append(',');
        kv(sb, "windSpeedMs", cfg.environment.windSpeedMs); sb.append(',');
        kv(sb, "windBearingDeg", cfg.environment.windBearingDeg); sb.append(',');
        kv(sb, "airDensity", round(cfg.environment.airDensity(), 4));
        sb.append("},");

        // ---- session settings
        sb.append("\"session\":{");
        kvs(sb, "activityType", cfg.activityType.name()); sb.append(',');
        kvs(sb, "effortPreset", cfg.effort.name()); sb.append(',');
        kv(sb, "sampleHz", cfg.sampleHz); sb.append(',');
        kv(sb, "gpsNoiseMeters", cfg.gpsNoiseMeters); sb.append(',');
        kv(sb, "gpsDropoutRate", cfg.gpsDropoutRate); sb.append(',');
        kv(sb, "autoPause", cfg.simulateAutoPause); sb.append(',');
        kv(sb, "loopCount", cfg.loopCount); sb.append(',');
        kv(sb, "startEpochMs", cfg.startEpochMs);
        if (cfg.isWorkout() && cfg.workout != null) {
            WorkoutConfig w = cfg.workout;
            sb.append(",\"workout\":{");
            kvs(sb, "kind", w.kind.name()); sb.append(',');
            kvs(sb, "label", w.kind.label); sb.append(',');
            kvs(sb, "level", w.level.name()); sb.append(',');
            kv(sb, "warmupMin", w.warmupMin); sb.append(',');
            kv(sb, "cooldownMin", w.cooldownMin); sb.append(',');
            kv(sb, "intervals", w.usesIntervals()); sb.append(',');
            kv(sb, "blocks", w.blocks); sb.append(',');
            kv(sb, "repeats", w.repeats); sb.append(',');
            kv(sb, "workSec", round(w.effectiveWorkSec(), 1)); sb.append(',');
            kv(sb, "restSec", w.restSec); sb.append(',');
            kv(sb, "blockRestSec", w.blockRestSec); sb.append(',');
            kv(sb, "mainMin", w.mainMin); sb.append(',');
            kv(sb, "workIntensityHrr", round(w.workIntensity, 3)); sb.append(',');
            kv(sb, "restIntensityHrr", round(w.restIntensity, 3)); sb.append(',');
            kv(sb, "reps", w.reps); sb.append(',');
            kv(sb, "tempoSec", w.tempoSec); sb.append(',');
            kv(sb, "weightKg", w.weightKg); sb.append(',');
            kv(sb, "speedKmh", w.speedKmh); sb.append(',');
            kv(sb, "inclinePct", w.inclinePct); sb.append(',');
            kv(sb, "restSpeedKmh", w.restSpeedKmh); sb.append(',');
            kv(sb, "powerW", w.powerW); sb.append(',');
            kv(sb, "restPowerFraction", w.restPowerFraction); sb.append(',');
            kv(sb, "machineCadence", w.machineCadence); sb.append(',');
            kv(sb, "plannedSec", round(w.totalSec(), 1));
            sb.append('}');
        }
        sb.append("},");

        // ---- route
        sb.append("\"route\":{");
        kvs(sb, "name", act.route != null ? act.route.name : ""); sb.append(',');
        kv(sb, "snappedToRoads", act.route != null && act.route.snappedToRoads); sb.append(',');
        kv(sb, "elevationResolved", act.route != null && act.route.elevationResolved); sb.append(',');
        kv(sb, "lengthM", act.route != null ? round(act.route.totalDistanceM, 1) : 0); sb.append(',');
        kv(sb, "waypointCount", act.route != null ? act.route.waypoints.size() : 0);
        sb.append("},");

        // ---- summary
        sb.append("\"summary\":{");
        kvs(sb, "activityId", sum.activityId); sb.append(',');
        kvs(sb, "name", sum.name); sb.append(',');
        kv(sb, "distanceM", round(sum.distanceM, 1)); sb.append(',');
        kv(sb, "elapsedSec", round(sum.elapsedSec, 1)); sb.append(',');
        kv(sb, "movingSec", round(sum.movingSec, 1)); sb.append(',');
        kv(sb, "avgSpeedMs", round(sum.avgSpeedMs, 3)); sb.append(',');
        kv(sb, "maxSpeedMs", round(sum.maxSpeedMs, 3)); sb.append(',');
        kv(sb, "ascentM", round(sum.ascentM, 1)); sb.append(',');
        kv(sb, "descentM", round(sum.descentM, 1)); sb.append(',');
        kv(sb, "avgHr", sum.avgHr); sb.append(',');
        kv(sb, "maxHr", sum.maxHr); sb.append(',');
        kv(sb, "avgCadence", sum.avgCadence); sb.append(',');
        kv(sb, "avgPowerW", round(sum.avgPowerW, 1)); sb.append(',');
        kv(sb, "normalizedPowerW", round(sum.normalizedPowerW, 1)); sb.append(',');
        kv(sb, "calories", round(sum.calories, 1)); sb.append(',');
        kv(sb, "steps", sum.steps); sb.append(',');
        kv(sb, "trainingLoad", round(sum.trainingLoad, 1)); sb.append(',');
        kv(sb, "decouplingPct", round(sum.decouplingPct, 2)); sb.append(',');
        if (sum.workoutLabel != null) {
            kvs(sb, "workoutLabel", sum.workoutLabel); sb.append(',');
            kv(sb, "workSec", round(sum.workSec, 1)); sb.append(',');
            kv(sb, "workIntervals", sum.workIntervals); sb.append(',');
            kv(sb, "totalReps", sum.totalReps); sb.append(',');
            kv(sb, "rallies", sum.rallies); sb.append(',');
            kv(sb, "volumeKg", round(sum.volumeKg, 1)); sb.append(',');
        }
        sb.append("\"hrZoneSeconds\":[");
        for (int i = 0; i < sum.hrZoneSeconds.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(fmt(round(sum.hrZoneSeconds[i], 1)));
        }
        sb.append("]},");

        // ---- streams
        sb.append("\"streams\":{");
        kv(sb, "n", ss.size()); sb.append(',');
        arr(sb, "time", ss, s -> round(s.elapsedSec, 1)); sb.append(',');
        arr(sb, "lat", ss, s -> round(s.lat, 7)); sb.append(',');
        arr(sb, "lng", ss, s -> round(s.lon, 7)); sb.append(',');
        arr(sb, "altitude", ss, s -> round(s.elevationM, 1)); sb.append(',');
        arr(sb, "distance", ss, s -> round(s.distanceM, 1)); sb.append(',');
        arr(sb, "velocity", ss, s -> round(s.speedMs, 3)); sb.append(',');
        arr(sb, "grade", ss, s -> round(s.gradePct, 2)); sb.append(',');
        arr(sb, "heartrate", ss, s -> (double) s.heartRate); sb.append(',');
        arr(sb, "cadence", ss, s -> (double) s.cadence); sb.append(',');
        arr(sb, "watts", ss, s -> round(s.powerW, 1)); sb.append(',');
        arr(sb, "steps", ss, s -> (double) s.steps); sb.append(',');
        arr(sb, "accuracy", ss, s -> round(s.accuracyM, 1)); sb.append(',');
        arr(sb, "moving", ss, s -> s.moving ? 1.0 : 0.0);
        if (cfg.isWorkout()) {
            sb.append(',');
            arr(sb, "phase", ss, s -> (double) s.phase); sb.append(',');
            arr(sb, "reps", ss, s -> (double) s.reps);
        }
        sb.append('}');

        sb.append('}');
        return sb.toString();
    }

    // ------------------------------------------------------------ helpers

    private interface Field { double get(TrackSample s); }

    private static void arr(StringBuilder sb, String name, List<TrackSample> ss, Field f) {
        sb.append('"').append(name).append("\":[");
        for (int i = 0; i < ss.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(fmt(f.get(ss.get(i))));
        }
        sb.append(']');
    }

    private static void kv(StringBuilder sb, String k, double v) {
        sb.append('"').append(k).append("\":").append(fmt(v));
    }

    private static void kv(StringBuilder sb, String k, long v) {
        sb.append('"').append(k).append("\":").append(v);
    }

    private static void kv(StringBuilder sb, String k, boolean v) {
        sb.append('"').append(k).append("\":").append(v);
    }

    private static void kvs(StringBuilder sb, String k, String v) {
        sb.append('"').append(k).append("\":\"").append(escape(v)).append('"');
    }

    private static String fmt(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return String.valueOf((long) v);
        String s = String.format(Locale.US, "%.7f", v);
        s = s.replaceAll("0+$", "");
        if (s.endsWith(".")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static double round(double v, int decimals) {
        double f = Math.pow(10, decimals);
        return Math.round(v * f) / f;
    }

    private static String escape(String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"':  out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n");  break;
                case '\r': out.append("\\r");  break;
                case '\t': out.append("\\t");  break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        return out.toString();
    }

    private static String streamFingerprint(List<TrackSample> ss) {
        StringBuilder sb = new StringBuilder(ss.size() * 24);
        for (TrackSample s : ss) {
            sb.append((long) (s.lat * 1e6)).append(',')
              .append((long) (s.lon * 1e6)).append(',')
              .append(s.heartRate).append(';');
        }
        return sb.toString();
    }

    static String sha256(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}

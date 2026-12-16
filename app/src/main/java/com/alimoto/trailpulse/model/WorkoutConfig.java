package com.alimoto.trailpulse.model;

import java.io.Serializable;

/**
 * Semua parameter satu sesi workout (ActivityType.WORKOUT).
 *
 * Struktur sesi selalu: pemanasan -> blok inti -> pendinginan. Blok inti:
 *  - interval/strength : {@link #blocks} x {@link #repeats} blok kerja,
 *                        diselingi {@link #restSec}, dan {@link #blockRestSec}
 *                        di antara blok luar;
 *  - kontinu           : satu blok {@link #mainMin} menit (atau pola interval
 *                        bila {@link #intervalMode} dinyalakan).
 */
public class WorkoutConfig implements Serializable {

    /** Tingkat usaha untuk mode Sederhana - pengali atas nilai bawaan jenis. */
    public enum Level {
        LIGHT  ("Ringan", 0.85),
        MEDIUM ("Sedang", 1.00),
        HARD   ("Berat",  1.10);

        public final String label;
        public final double factor;
        Level(String label, double factor) { this.label = label; this.factor = factor; }
    }

    public WorkoutKind kind = WorkoutKind.HIIT;
    public Level level = Level.MEDIUM;

    public int warmupMin = 5;
    public int cooldownMin = 5;

    public int blocks = WorkoutKind.HIIT.blocks;
    public int repeats = WorkoutKind.HIIT.repeats;
    public int workSec = WorkoutKind.HIIT.workSec;
    public int restSec = WorkoutKind.HIIT.restSec;
    public int blockRestSec = WorkoutKind.HIIT.blockRestSec;
    /** durasi blok inti untuk jenis kontinu tanpa interval (menit) */
    public int mainMin = WorkoutKind.HIIT.mainMin;
    /** jenis kontinu (treadmill, sepeda statis, aerobik, ...) dijalankan
     *  sebagai interval kerja/istirahat, bukan satu blok rata */
    public boolean intervalMode = false;

    /** intensitas target (fraksi HRR) - dipakai jenis tanpa alat */
    public double workIntensity = WorkoutKind.HIIT.workIntensity;
    public double restIntensity = WorkoutKind.HIIT.restIntensity;

    // ---- strength
    public int reps = 10;
    /** detik per repetisi (eksentrik + konsentrik) */
    public double tempoSec = 3.0;
    /** beban per repetisi (kg); 0 = beban tubuh */
    public double weightKg = 40;

    // ---- alat kardio
    /** treadmill: kecepatan blok kerja (km/j) & tanjakan (%) */
    public double speedKmh = 8.0;
    public double inclinePct = 1.0;
    /** treadmill: kecepatan blok istirahat (km/j) */
    public double restSpeedKmh = 5.0;
    /** sepeda statis / rowing: daya blok kerja (W) */
    public double powerW = 160;
    /** daya blok istirahat sebagai fraksi daya kerja */
    public double restPowerFraction = 0.45;
    /** sepeda statis: rpm; rowing: stroke per menit */
    public double machineCadence = 90;

    /** SATU titik diam yang dilaporkan sebagai posisi selama workout (lokasi
     *  gym/rumah). Dipilih pengguna di halaman Simulasi; selama belum dipilih,
     *  UI mengisinya dari awal jalur aktif / titik Mock Lokasi / bawaan. */
    public double lat = -6.2088;
    public double lon = 106.8456;
    public double elevationM = 20;
    /** true bila titik workout sudah dipilih pengguna (peta / lokasi saya /
     *  awal jalur) - titiknya lalu dipakai apa adanya, tidak ditimpa otomatis. */
    public boolean locationSet = false;

    public WorkoutConfig() {}

    /** Isi ulang semua parameter yang bergantung jenis dari nilai bawaannya,
     *  lalu terapkan {@link #level}. Dipanggil setiap kali jenis diganti. */
    public void applyDefaults(WorkoutKind k) {
        kind = k;
        blocks = k.blocks;
        repeats = k.repeats;
        workSec = k.workSec;
        restSec = k.restSec;
        blockRestSec = k.blockRestSec;
        mainMin = k.mainMin;
        intervalMode = false;
        workIntensity = k.workIntensity;
        restIntensity = k.restIntensity;
        warmupMin = k == WorkoutKind.YOGA || k == WorkoutKind.PILATES ? 3 : k.isGame() ? 10 : 5;
        cooldownMin = k == WorkoutKind.TABATA ? 4 : 5;
        switch (k) {
            case STRENGTH:     reps = 10; tempoSec = 3.0; weightKg = 40; break;
            case CALISTHENICS: reps = 15; tempoSec = 2.0; weightKg = 0;  break;
            default: break;
        }
        switch (k.machine) {
            case TREADMILL: speedKmh = 8.0; inclinePct = 1.0; restSpeedKmh = 5.0; break;
            case BIKE:      powerW = 160; machineCadence = 90; restPowerFraction = 0.45; break;
            case ROWER:     powerW = 150; machineCadence = 26; restPowerFraction = 0.40; break;
            default: break;
        }
        applyLevel(level);
    }

    /** Skala intensitas/beban dari nilai bawaan jenis sesuai tingkat usaha. */
    public void applyLevel(Level l) {
        level = l;
        double f = l.factor;
        workIntensity = clamp(kind.workIntensity * f, 0.10, 1.0);
        restIntensity = clamp(kind.restIntensity * (0.5 + 0.5 * f), 0.05, workIntensity);
        switch (kind.machine) {
            case TREADMILL: speedKmh = round1(8.0 * f); break;
            case BIKE:      powerW = Math.round(160 * f); break;
            case ROWER:     powerW = Math.round(150 * f); break;
            default: break;
        }
    }

    /** Sesi ini memakai pola interval (blok kerja berulang)? */
    public boolean usesIntervals() {
        return !kind.isContinuous() || intervalMode;
    }

    /** Panjang satu blok kerja (detik) - untuk strength dari repetisi x tempo. */
    public double effectiveWorkSec() {
        if (kind.isStrength()) return Math.max(5, reps * tempoSec);
        return Math.max(5, workSec);
    }

    /** Durasi blok inti saja (detik), tanpa pemanasan/pendinginan. */
    public double mainSec() {
        if (!usesIntervals()) return Math.max(1, mainMin) * 60.0;
        if (kind.isGame()) {
            int b = Math.max(1, blocks);
            return b * effectiveWorkSec() + (b - 1) * Math.max(0, blockRestSec);
        }
        int b = Math.max(1, blocks), r = Math.max(1, repeats);
        double perBlock = r * effectiveWorkSec() + (r - 1) * Math.max(0, restSec);
        return b * perBlock + (b - 1) * Math.max(0, blockRestSec);
    }

    /** Durasi total sesi (detik). */
    public double totalSec() {
        return Math.max(0, warmupMin) * 60.0 + mainSec() + Math.max(0, cooldownMin) * 60.0;
    }

    /** Total blok kerja dalam sesi (0 untuk kontinu tanpa interval). */
    public int totalWorkIntervals() {
        if (kind.isGame()) return Math.max(1, blocks);
        return usesIntervals() ? Math.max(1, blocks) * Math.max(1, repeats) : 0;
    }

    /** Ringkasan struktur sesi satu kalimat, untuk ditampilkan sebelum dijalankan. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        if (warmupMin > 0) sb.append("Pemanasan ").append(warmupMin).append(" mnt → ");
        if (!usesIntervals()) {
            sb.append("blok inti ").append(Math.max(1, mainMin)).append(" mnt");
        } else if (kind.isGame()) {
            sb.append(Math.max(1, blocks)).append(' ').append(kind.blockNoun().toLowerCase(java.util.Locale.US))
              .append(" × ±").append(Math.round(workSec / 60.0)).append(" mnt (reli ")
              .append(Math.round(kind.game.rallyMin)).append('-').append(Math.round(kind.game.rallyMax))
              .append(" dtk, jeda antar poin ").append(Math.round(kind.game.pauseMin)).append('-')
              .append(Math.round(kind.game.pauseMax)).append(" dtk)");
        } else if (kind.isStrength()) {
            sb.append(Math.max(1, blocks)).append(" gerakan × ").append(Math.max(1, repeats))
              .append(" set × ").append(reps).append(" repetisi (")
              .append(Math.round(effectiveWorkSec())).append(" dtk/set, istirahat ")
              .append(restSec).append(" dtk")
              .append(weightKg > 0 ? ", beban " + trim(weightKg) + " kg" : ", beban tubuh")
              .append(')');
        } else {
            sb.append(Math.max(1, blocks)).append(" ronde × ").append(Math.max(1, repeats))
              .append(" interval (").append(workSec).append(" dtk kerja / ")
              .append(restSec).append(" dtk istirahat)");
        }
        if (usesIntervals() && blocks > 1 && blockRestSec > 0) {
            sb.append(", jeda antar ").append(kind.blockNoun().toLowerCase(java.util.Locale.US))
              .append(' ').append(blockRestSec).append(" dtk");
        }
        if (cooldownMin > 0) sb.append(" → pendinginan ").append(cooldownMin).append(" mnt");
        return sb.toString();
    }

    private static String trim(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(round1(v));
    }

    public WorkoutConfig copy() {
        WorkoutConfig c = new WorkoutConfig();
        c.kind = kind; c.level = level;
        c.warmupMin = warmupMin; c.cooldownMin = cooldownMin;
        c.blocks = blocks; c.repeats = repeats;
        c.workSec = workSec; c.restSec = restSec; c.blockRestSec = blockRestSec;
        c.mainMin = mainMin; c.intervalMode = intervalMode;
        c.workIntensity = workIntensity; c.restIntensity = restIntensity;
        c.reps = reps; c.tempoSec = tempoSec; c.weightKg = weightKg;
        c.speedKmh = speedKmh; c.inclinePct = inclinePct; c.restSpeedKmh = restSpeedKmh;
        c.powerW = powerW; c.restPowerFraction = restPowerFraction; c.machineCadence = machineCadence;
        c.lat = lat; c.lon = lon; c.elevationM = elevationM; c.locationSet = locationSet;
        return c;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static double round1(double v) { return Math.round(v * 10) / 10.0; }
}

package com.alimoto.simtracklab.model;

/**
 * Template usaha. Intensitas dinyatakan sebagai fraksi Heart Rate Reserve
 * (Karvonen), bukan bpm mutlak, sehingga otomatis menyesuaikan umur & HR istirahat.
 * Kombinasi preset x profil x rute menghasilkan ratusan pola berbeda.
 */
public enum EffortPreset {
    RECOVERY      ("Recovery",        0.48, 0.56, 0.030, 0.0,  0,   false),
    EASY          ("Easy / Zone 2",   0.58, 0.68, 0.045, 0.0,  0,   false),
    LONG_SLOW     ("Long slow",       0.60, 0.70, 0.040, 0.0,  0,   false),
    STEADY        ("Steady",          0.70, 0.78, 0.050, 0.0,  0,   false),
    TEMPO         ("Tempo",           0.78, 0.85, 0.045, 0.0,  0,   false),
    THRESHOLD     ("Threshold",       0.84, 0.90, 0.040, 0.0,  0,   false),
    // Nama-nama ini pinjaman istilah lari lintasan/jalan - tidak masuk akal
    // ditampilkan untuk jenis aktivitas sepeda (RIDE/MTB), lihat footOnly.
    FARTLEK       ("Fartlek",         0.62, 0.90, 0.090, 0.35, 90,  true),
    INTERVAL_400  ("Interval 400 m",  0.60, 0.94, 0.070, 0.85, 75,  true),
    INTERVAL_1K   ("Interval 1 km",   0.62, 0.92, 0.060, 0.80, 240, false),
    HILL_REPEATS  ("Hill repeats",    0.64, 0.93, 0.075, 0.70, 150, false),
    PROGRESSION   ("Progression run", 0.58, 0.88, 0.045, 0.0,  0,   true),
    RACE          ("Race effort",     0.82, 0.94, 0.035, 0.0,  0,   false),
    COMMUTE       ("Commute santai",  0.50, 0.66, 0.070, 0.0,  0,   false);

    public final String label;
    /** batas bawah/atas intensitas target dalam fraksi HRR */
    public final double intensityLow;
    public final double intensityHigh;
    /** amplitudo variasi acak halus (fraksi HRR) */
    public final double variability;
    /** 0 = usaha kontinu, >0 = pola interval dengan kedalaman segini */
    public final double intervalDepth;
    /** panjang satu blok kerja (detik); 0 bila kontinu */
    public final int intervalWorkSec;
    /** true bila preset ini istilah khusus lokomosi kaki (lari/jalan) dan
     *  tidak relevan ditawarkan untuk jenis aktivitas sepeda. */
    public final boolean footOnly;

    EffortPreset(String label, double lo, double hi, double variability,
                 double intervalDepth, int intervalWorkSec, boolean footOnly) {
        this.label = label;
        this.intensityLow = lo;
        this.intensityHigh = hi;
        this.variability = variability;
        this.intervalDepth = intervalDepth;
        this.intervalWorkSec = intervalWorkSec;
        this.footOnly = footOnly;
    }

    public boolean isIntervallic() { return intervalDepth > 0 && intervalWorkSec > 0; }

    public double midIntensity() { return (intensityLow + intensityHigh) / 2.0; }

    /** Apakah preset ini relevan ditawarkan untuk jenis aktivitas tersebut. */
    public boolean appliesTo(ActivityType type) {
        return !footOnly || type.isFoot();
    }

    /** Toleransi perbandingan pecahan - supaya batas yang nilainya persis sama
     *  (mis. Interval 1 km 0.92 vs level Rekreasional 0.92) tetap lolos. */
    private static final double EPS = 1e-9;

    /**
     * Apakah preset ini masuk akal dijalankan oleh profil tersebut pada jenis
     * aktivitas tersebut - dipakai menyaring dropdown "Pola usaha".
     *
     * Tiga saringan, semuanya soal apakah sesinya mungkin terjadi di dunia
     * nyata, bukan soal selera:
     *  - istilah khusus lokomosi kaki tidak ditawarkan untuk sepeda ({@link #footOnly})
     *  - intensitas di atas yang bisa dicapai gaya gerak itu ({@link ActivityType#maxEffortIntensity})
     *  - intensitas / kerja interval di atas yang dijalani level kebugaran itu
     *    ({@link FitnessLevel#maxEffortIntensity}, {@link FitnessLevel#doesIntervalWork})
     *
     * {@code athlete} boleh null - saringan profil dilewati bila profilnya
     * belum ada, jenis aktivitas tetap disaring.
     */
    public boolean suitableFor(ActivityType type, AthleteProfile athlete) {
        if (!appliesTo(type)) return false;
        if (intensityHigh > type.maxEffortIntensity + EPS) return false;
        if (athlete == null || athlete.fitness == null) return true;
        if (intensityHigh > athlete.fitness.maxEffortIntensity + EPS) return false;
        return !isIntervallic() || athlete.fitness.doesIntervalWork;
    }
}

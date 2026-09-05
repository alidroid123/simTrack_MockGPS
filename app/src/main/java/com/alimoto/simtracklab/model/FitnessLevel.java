package com.alimoto.simtracklab.model;

/**
 * Level kebugaran menggeser VO2max prediksi, resting HR, dan ketahanan
 * (seberapa cepat decoupling / cardiac drift muncul).
 */
public enum FitnessLevel {
    SEDENTARY ("Jarang olahraga", 0.78, 72, 1.55, 0.82, false),
    RECREATIONAL("Rekreasional",  0.92, 64, 1.20, 0.92, true),
    TRAINED   ("Terlatih",        1.08, 55, 0.85, 1.00, true),
    COMPETITIVE("Kompetitif",     1.22, 48, 0.60, 1.00, true),
    ELITE     ("Elit",            1.40, 42, 0.42, 1.00, true);

    public final String label;
    /** pengali terhadap VO2max prediksi umur/HR */
    public final double vo2Factor;
    /** resting HR tipikal (bpm) bila pengguna tidak mengisi manual */
    public final int typicalRestingHr;
    /** pengali laju cardiac drift */
    public final double driftFactor;
    /**
     * Batas atas intensitas sesi (fraksi HRR) yang wajar dijalani orang di
     * level ini - dipakai menyaring pilihan "Pola usaha" di tab Simulasi.
     * Orang yang jarang berolahraga tidak menjalankan sesi ambang laktat atau
     * balapan; menawarkannya cuma menghasilkan sesi yang secara fisiologis
     * tidak akan pernah terjadi pada profil itu.
     */
    public final double maxEffortIntensity;
    /**
     * Apakah level ini menjalankan latihan interval terstruktur. Blok kerja
     * keras berulang (Fartlek, Interval, Hill repeats) adalah menu latihan
     * orang yang memang berlatih - bukan orang yang jarang berolahraga.
     */
    public final boolean doesIntervalWork;

    FitnessLevel(String label, double vo2Factor, int typicalRestingHr, double driftFactor,
                 double maxEffortIntensity, boolean doesIntervalWork) {
        this.label = label;
        this.vo2Factor = vo2Factor;
        this.typicalRestingHr = typicalRestingHr;
        this.driftFactor = driftFactor;
        this.maxEffortIntensity = maxEffortIntensity;
        this.doesIntervalWork = doesIntervalWork;
    }
}

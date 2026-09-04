package com.alimoto.simtracklab.model;

/**
 * Level kebugaran menggeser VO2max prediksi, resting HR, dan ketahanan
 * (seberapa cepat decoupling / cardiac drift muncul).
 */
public enum FitnessLevel {
    SEDENTARY ("Jarang olahraga", 0.78, 72, 1.55),
    RECREATIONAL("Rekreasional",  0.92, 64, 1.20),
    TRAINED   ("Terlatih",        1.08, 55, 0.85),
    COMPETITIVE("Kompetitif",     1.22, 48, 0.60),
    ELITE     ("Elit",            1.40, 42, 0.42);

    public final String label;
    /** pengali terhadap VO2max prediksi umur/HR */
    public final double vo2Factor;
    /** resting HR tipikal (bpm) bila pengguna tidak mengisi manual */
    public final int typicalRestingHr;
    /** pengali laju cardiac drift */
    public final double driftFactor;

    FitnessLevel(String label, double vo2Factor, int typicalRestingHr, double driftFactor) {
        this.label = label;
        this.vo2Factor = vo2Factor;
        this.typicalRestingHr = typicalRestingHr;
        this.driftFactor = driftFactor;
    }
}

package com.alimoto.trailpulse.model;

/**
 * Jenis aktivitas. Setiap jenis membawa parameter dasar yang dipakai engine:
 * rentang kecepatan wajar, biaya energi, dan model cadence/power.
 */
public enum ActivityType {
    WALK      ("Jalan kaki",   0.7,  1.85, Locomotion.FOOT,  1.00, 100, 128, 0.80),
    HIKE      ("Hiking",       0.5,  1.60, Locomotion.FOOT,  1.10,  92, 118, 0.86),
    RUN       ("Lari (road)",  2.2,  5.6,  Locomotion.FOOT,  1.00, 155, 190, 1.00),
    TRAIL_RUN ("Trail run",    1.8,  4.6,  Locomotion.FOOT,  1.06, 150, 182, 1.00),
    RIDE      ("Sepeda (road)",3.5, 14.0,  Locomotion.BIKE,  1.00,  70, 105, 1.00),
    MTB       ("Sepeda (MTB)", 2.5,  9.0,  Locomotion.BIKE,  1.00,  60,  95, 1.00),
    /** Latihan di tempat (gym, HIIT, beban, treadmill, dst.) - tanpa rute.
     *  Parameternya ada di {@link WorkoutConfig}, mesinnya
     *  {@link com.alimoto.trailpulse.engine.WorkoutSimulator}. Angka kecepatan
     *  di sini sengaja 0: tidak dipakai engine rute sama sekali. */
    WORKOUT   ("Workout / gym",0.0,  0.0,  Locomotion.STATIONARY, 1.00, 0, 0, 1.00);

    public enum Locomotion { FOOT, BIKE, STATIONARY }

    public final String label;
    /** m/s */
    public final double minSpeed;
    /** m/s */
    public final double maxSpeed;
    public final Locomotion locomotion;
    /** pengali biaya energi relatif terhadap permukaan aspal */
    public final double terrainCostFactor;
    /** cadence (spm untuk kaki, rpm untuk sepeda) pada usaha ringan .. keras */
    public final double cadenceLow;
    public final double cadenceHigh;
    /**
     * Batas atas intensitas (fraksi HRR) yang masih masuk akal dicapai dengan
     * gaya gerak ini - dipakai menyaring pilihan "Pola usaha" di tab Simulasi.
     *
     * Jalan kaki datar praktis tidak bisa menahan usaha di atas ~80% HRR:
     * kecepatannya mentok jauh sebelum itu (lihat maxSpeed), jadi menawarkan
     * "Threshold" atau "Interval 400 m" untuk jalan kaki cuma menghasilkan
     * angka yang tidak mungkin terjadi di dunia nyata. Hiking sedikit lebih
     * tinggi karena tanjakan bisa mendorong HR naik tanpa menambah kecepatan.
     * Lari dan sepeda tidak dibatasi (1.00).
     */
    public final double maxEffortIntensity;

    ActivityType(String label, double minSpeed, double maxSpeed, Locomotion loc,
                 double terrainCostFactor, double cadenceLow, double cadenceHigh,
                 double maxEffortIntensity) {
        this.label = label;
        this.minSpeed = minSpeed;
        this.maxSpeed = maxSpeed;
        this.locomotion = loc;
        this.terrainCostFactor = terrainCostFactor;
        this.cadenceLow = cadenceLow;
        this.cadenceHigh = cadenceHigh;
        this.maxEffortIntensity = maxEffortIntensity;
    }

    public boolean isFoot() { return locomotion == Locomotion.FOOT; }
    public boolean isBike() { return locomotion == Locomotion.BIKE; }
    /** Latihan di tempat - tidak butuh rute, dijalankan WorkoutSimulator. */
    public boolean isWorkout() { return locomotion == Locomotion.STATIONARY; }
}

package com.alimoto.simtracklab.model;

/**
 * Jenis aktivitas. Setiap jenis membawa parameter dasar yang dipakai engine:
 * rentang kecepatan wajar, biaya energi, dan model cadence/power.
 */
public enum ActivityType {
    WALK      ("Jalan kaki",   0.7,  1.85, Locomotion.FOOT,  1.00, 100, 128),
    HIKE      ("Hiking",       0.5,  1.60, Locomotion.FOOT,  1.10,  92, 118),
    RUN       ("Lari (road)",  2.2,  5.6,  Locomotion.FOOT,  1.00, 155, 190),
    TRAIL_RUN ("Trail run",    1.8,  4.6,  Locomotion.FOOT,  1.06, 150, 182),
    RIDE      ("Sepeda (road)",3.5, 14.0,  Locomotion.BIKE,  1.00,  70, 105),
    MTB       ("Sepeda (MTB)", 2.5,  9.0,  Locomotion.BIKE,  1.00,  60,  95);

    public enum Locomotion { FOOT, BIKE }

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

    ActivityType(String label, double minSpeed, double maxSpeed, Locomotion loc,
                 double terrainCostFactor, double cadenceLow, double cadenceHigh) {
        this.label = label;
        this.minSpeed = minSpeed;
        this.maxSpeed = maxSpeed;
        this.locomotion = loc;
        this.terrainCostFactor = terrainCostFactor;
        this.cadenceLow = cadenceLow;
        this.cadenceHigh = cadenceHigh;
    }

    public boolean isFoot() { return locomotion == Locomotion.FOOT; }
    public boolean isBike() { return locomotion == Locomotion.BIKE; }
}

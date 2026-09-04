package com.alimoto.simtracklab.model;

import java.io.Serializable;

/** Kondisi lingkungan yang ikut menggeser HR, kecepatan, dan power. */
public class EnvironmentConfig implements Serializable {
    public double temperatureC = 28.0;    // Jakarta-ish default
    public double humidityPct  = 75.0;
    public double windSpeedMs  = 1.5;     // kecepatan angin
    public double windBearingDeg = 90;    // arah datangnya angin
    public double altitudeM    = 20;      // altitude dasar rute
    public double airPressureHpa = 1013;

    /** Kerapatan udara untuk model aerodinamis sepeda. */
    public double airDensity() {
        double tempK = temperatureC + 273.15;
        double p = airPressureHpa * 100.0 * Math.exp(-altitudeM / 8434.0);
        return p / (287.058 * tempK);
    }

    /**
     * Heat strain: di atas ~20 C setiap derajat menambah beban kardiovaskular.
     * Dikembalikan sebagai tambahan fraksi HRR.
     */
    public double heatStrainFraction() {
        double excess = Math.max(0, temperatureC - 20.0);
        double humidityWeight = 0.6 + 0.4 * (humidityPct / 100.0);
        return Math.min(0.10, excess * 0.0055 * humidityWeight);
    }
}

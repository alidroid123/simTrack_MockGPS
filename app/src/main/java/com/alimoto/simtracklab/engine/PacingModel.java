package com.alimoto.simtracklab.engine;

import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.AthleteProfile;
import com.alimoto.simtracklab.model.EffortPreset;
import com.alimoto.simtracklab.model.EnvironmentConfig;

/**
 * Menentukan kecepatan target tiap detik.
 *
 * Manusia tidak berlari pada kecepatan konstan. Yang konstan (kalau memang
 * niat konstan) adalah <b>usaha</b>. Jadi model bekerja terbalik: preset
 * menentukan intensitas target, intensitas diubah jadi kebutuhan VO2, lalu
 * ACSM dibalik untuk mendapat kecepatan pada gradien saat itu. Hasilnya
 * otomatis melambat di tanjakan dan mempercepat di turunan - persis seperti
 * data asli.
 */
public class PacingModel {

    private final AthleteProfile athlete;
    private final ActivityType type;
    private final EffortPreset effort;
    private final EnvironmentConfig env;
    private final Rng rng;
    private final double vo2max;
    private final double thresholdFrac;

    /** kecepatan datar acuan pada intensitas tengah preset (m/s) */
    private final double baseFlatSpeed;

    /** kelelahan 0..1, menurunkan kecepatan yang bisa dipertahankan */
    private double fatigue = 0;

    public PacingModel(AthleteProfile athlete, ActivityType type, EffortPreset effort,
                       EnvironmentConfig env, Rng rng, double targetSpeedOverride) {
        this.athlete = athlete;
        this.type = type;
        this.effort = effort;
        this.env = env;
        this.rng = rng;
        this.vo2max = Physiology.vo2max(athlete);
        this.thresholdFrac = Physiology.thresholdFraction(athlete.fitness);
        this.baseFlatSpeed = targetSpeedOverride > 0
                ? targetSpeedOverride
                : speedForIntensity(effort.midIntensity(), 0.0);
    }

    public double getBaseFlatSpeed() { return baseFlatSpeed; }

    /** Intensitas yang diinginkan pada detik ke-t, termasuk pola interval. */
    public double intensityAt(double tSec, double progress) {
        double lo = effort.intensityLow, hi = effort.intensityHigh;
        double base;

        if (effort.isIntervallic()) {
            int work = effort.intervalWorkSec;
            int rest = (int) Math.round(work * 0.65);
            double cycle = work + rest;
            double phase = (tSec % cycle) / cycle;
            double workFrac = work / cycle;
            if (phase < workFrac) {
                // ramp cepat ke intensitas kerja lalu tahan
                double r = Math.min(1.0, (phase / workFrac) * 4.0);
                base = lo + (hi - lo) * (0.25 + 0.75 * r);
            } else {
                double r = (phase - workFrac) / (1 - workFrac);
                base = hi - (hi - lo) * Math.min(1.0, r * 1.6);
            }
        } else if (effort == EffortPreset.PROGRESSION) {
            base = lo + (hi - lo) * progress;
        } else if (effort == EffortPreset.RACE) {
            // positive split ringan: keluar cepat, sedikit turun, sprint akhir
            double shape = 0.92 + 0.10 * Math.exp(-progress * 6) + 0.14 * Math.pow(progress, 8);
            base = Physiology.clamp(effort.midIntensity() * shape, lo, hi);
        } else {
            base = effort.midIntensity();
        }

        // pemanasan: 4 menit pertama selalu di bawah target
        double warmup = 1.0 - 0.30 * Math.exp(-tSec / 110.0);

        // variasi alami
        double drift = rng.fractalNoise(23, tSec, 130, 3) * effort.variability;

        return Physiology.clamp(base * warmup + drift, 0.30, 1.02);
    }

    /**
     * Balikkan persamaan ACSM: dari kebutuhan VO2 dan gradien, dapatkan kecepatan.
     */
    public double speedForIntensity(double intensityFracHrr, double grade) {
        double vo2Target = Physiology.VO2_REST
                + intensityFracHrr * (vo2max - Physiology.VO2_REST);
        double speed;

        switch (type.locomotion) {
            case BIKE: {
                // Cari kecepatan yang membuat power = power aerobik yang tersedia
                double powerAvail = availableCyclingPower(vo2Target);
                speed = solveCyclingSpeed(powerAvail, grade);
                break;
            }
            case FOOT:
            default: {
                if (type == ActivityType.WALK || type == ActivityType.HIKE) {
                    // ACSM walking: VO2 = 0.1*S + 1.8*S*G + 3.5   (S dalam m/min)
                    double denom = 0.1 + 1.8 * grade;
                    if (denom < 0.02) denom = 0.02;
                    speed = ((vo2Target - Physiology.VO2_REST) / denom) / 60.0;
                } else {
                    // ACSM running: VO2 = 0.2*S + 0.9*S*G + 3.5
                    double denom = 0.2 + 0.9 * grade;
                    if (denom < 0.05) denom = 0.05;
                    speed = ((vo2Target - Physiology.VO2_REST) / denom) / 60.0;
                }
                speed /= type.terrainCostFactor;
                break;
            }
        }

        // Panas & kelelahan memangkas kecepatan yang bisa dipertahankan
        speed *= (1.0 - env.heatStrainFraction() * 0.9);
        speed *= (1.0 - fatigue * 0.14);

        double cap = Physiology.capabilitySpeedCap(type, athlete.fitness);
        return Physiology.clamp(speed, type.minSpeed * 0.55, cap);
    }

    /** Daya sepeda (watt) yang bisa disuplai pada kebutuhan VO2 tersebut. */
    private double availableCyclingPower(double vo2Target) {
        double vo2AbsLmin = vo2Target * athlete.weightKg / 1000.0;
        // ~ 21.1 kJ per L O2, efisiensi kotor bersepeda ~ 22-24%
        double metabolicW = vo2AbsLmin * 21100.0 / 60.0;
        return metabolicW * 0.235;
    }

    /** Selesaikan v dari P(v) secara numerik (bisection, monoton naik). */
    private double solveCyclingSpeed(double powerW, double grade) {
        double totalMass = athlete.weightKg + (type == ActivityType.MTB ? 13.0 : 9.0);
        double crr = (type == ActivityType.MTB) ? 0.012 : 0.005;
        double cdA = (type == ActivityType.MTB) ? 0.42 : 0.32;
        double rho = env.airDensity();
        double lo = 0.3, hi = 25.0;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            double p = Physiology.cyclingPower(mid, grade, totalMass, rho, crr, cdA, 0, 0.97);
            if (p < powerW) lo = mid; else hi = mid;
        }
        return (lo + hi) / 2;
    }

    /** Tambah kelelahan sesuai intensitas relatif terhadap ambang. */
    public void accumulateFatigue(double intensityFrac, double dt) {
        double over = intensityFrac - thresholdFrac;
        double rate = over > 0 ? over * 0.0016 : 0.00016;
        fatigue = Physiology.clamp(fatigue + rate * dt, 0, 1);
    }

    public double getFatigue() { return fatigue; }
}

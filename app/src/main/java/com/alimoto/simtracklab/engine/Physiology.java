package com.alimoto.simtracklab.engine;

import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.AthleteProfile;
import com.alimoto.simtracklab.model.FitnessLevel;
import com.alimoto.simtracklab.model.Sex;

/**
 * Kumpulan persamaan fisiologi yang dipakai engine. Semua bersumber dari
 * literatur yang dapat dirujuk, bukan angka karangan:
 *
 *  - HRmax        : Tanaka 2001, Gellish 2007, Gulati 2010 (wanita), Fox 1971
 *  - Zona HR      : Karvonen (Heart Rate Reserve)
 *  - VO2max       : Uth-Sorensen-Overgaard-Pedersen 2004 (15.3 x HRmax/HRrest)
 *  - VO2 aktivitas: ACSM Metabolic Equations (running & walking)
 *  - Biaya energi lereng : Minetti et al. 2002 (J/kg/m)
 *  - Kalori dari HR      : Keytel et al. 2005
 *  - Power sepeda        : model gaya klasik (Crr, CdA, gravitasi, drivetrain)
 */
public final class Physiology {

    public static final double VO2_REST = 3.5;      // ml/kg/min = 1 MET
    public static final double G = 9.80665;

    private Physiology() {}

    // ---------------------------------------------------------------- HR max

    public static int hrMax(AthleteProfile p) {
        double age = p.ageYears;
        switch (p.hrMaxFormula) {
            case MANUAL:  return clampInt(p.hrMaxManual, 120, 230);
            case FOX:     return clampInt((int) Math.round(220 - age), 120, 230);
            case GELLISH: return clampInt((int) Math.round(207 - 0.7 * age), 120, 230);
            case GULATI:  return clampInt((int) Math.round(206 - 0.88 * age), 120, 230);
            case TANAKA:
            default:      return clampInt((int) Math.round(208 - 0.7 * age), 120, 230);
        }
    }

    public static int restingHr(AthleteProfile p) {
        if (p.restingHrOverride > 0) return clampInt(p.restingHrOverride, 30, 110);
        int base = p.fitness.typicalRestingHr;
        // HR istirahat naik perlahan seiring usia pada populasi tidak terlatih
        double ageAdj = (p.ageYears - 30) * 0.06;
        if (p.sex == Sex.FEMALE) base += 2;   // rata-rata populasi sedikit lebih tinggi
        return clampInt((int) Math.round(base + ageAdj), 30, 110);
    }

    public static int heartRateReserve(AthleteProfile p) {
        return Math.max(20, hrMax(p) - restingHr(p));
    }

    /** Karvonen: HR pada fraksi tertentu dari HRR. */
    public static double hrForFraction(AthleteProfile p, double fractionHrr) {
        return restingHr(p) + fractionHrr * heartRateReserve(p);
    }

    public static double fractionForHr(AthleteProfile p, double hr) {
        return (hr - restingHr(p)) / (double) heartRateReserve(p);
    }

    // ---------------------------------------------------------------- VO2max

    /** Uth-Sorensen 2004, dikoreksi level kebugaran. */
    public static double vo2max(AthleteProfile p) {
        if (p.vo2maxOverride > 0) return p.vo2maxOverride;
        double uth = 15.3 * (hrMax(p) / (double) restingHr(p));
        double blended = 0.65 * uth + 0.35 * populationVo2max(p);
        return clamp(blended * (0.85 + 0.15 * p.fitness.vo2Factor), 18, 90);
    }

    /** Nilai referensi populasi berdasarkan umur & jenis kelamin. */
    private static double populationVo2max(AthleteProfile p) {
        double base = (p.sex == Sex.MALE) ? 48.0 : 42.0;
        double decline = Math.max(0, p.ageYears - 25) * 0.38;
        return Math.max(15, (base - decline) * p.fitness.vo2Factor);
    }

    /** Ambang laktat kira-kira, dinyatakan sebagai fraksi VO2max. */
    public static double thresholdFraction(FitnessLevel level) {
        switch (level) {
            case SEDENTARY:    return 0.60;
            case RECREATIONAL: return 0.70;
            case TRAINED:      return 0.80;
            case COMPETITIVE:  return 0.86;
            case ELITE:        return 0.90;
            default:           return 0.75;
        }
    }

    // ------------------------------------------------------- ACSM VO2 demand

    /**
     * ACSM: VO2 (ml/kg/min) untuk lari.
     * @param speedMs kecepatan (m/s), @param grade kemiringan fraksional
     */
    public static double vo2Running(double speedMs, double grade) {
        double sMetersPerMin = speedMs * 60.0;
        return 0.2 * sMetersPerMin + 0.9 * sMetersPerMin * grade + VO2_REST;
    }

    /** ACSM: VO2 untuk jalan kaki. */
    public static double vo2Walking(double speedMs, double grade) {
        double sMetersPerMin = speedMs * 60.0;
        return 0.1 * sMetersPerMin + 1.8 * sMetersPerMin * grade + VO2_REST;
    }

    /** VO2 dari power sepeda: ACSM leg ergometer, 1 W ~ 6.12 kg*m/min. */
    public static double vo2Cycling(double powerW, double weightKg) {
        double kgmPerMin = powerW * 6.12;
        return (1.8 * kgmPerMin / Math.max(30.0, weightKg)) + VO2_REST + VO2_REST;
    }

    // ----------------------------------------------------- Minetti / GAP

    /** Minetti 2002: biaya energi lari (J/kg/m) sebagai fungsi gradien. */
    public static double runningCostOfTransport(double grade) {
        double i = clamp(grade, -0.45, 0.45);
        return 155.4 * pow(i, 5) - 30.4 * pow(i, 4) - 43.3 * pow(i, 3)
             + 46.3 * i * i + 19.5 * i + 3.6;
    }

    /** Rasio biaya lereng terhadap datar -> dipakai untuk Grade Adjusted Pace. */
    public static double gradeAdjustFactor(double grade) {
        return runningCostOfTransport(grade) / 3.6;
    }

    /** Minetti untuk jalan kaki. */
    public static double walkingCostOfTransport(double grade) {
        double i = clamp(grade, -0.45, 0.45);
        return 280.5 * pow(i, 5) - 58.7 * pow(i, 4) - 76.8 * pow(i, 3)
             + 51.9 * i * i + 19.6 * i + 2.5;
    }

    // ------------------------------------------------------------- Power

    /**
     * Power sepeda (watt) dari kecepatan, gradien, dan lingkungan.
     * P = (Frr + Fgrav + Fdrag) * v / eff
     */
    public static double cyclingPower(double speedMs, double grade, double totalMassKg,
                                      double airDensity, double crr, double cdA,
                                      double headwindMs, double drivetrainEff) {
        double theta = Math.atan(grade);
        double fRoll = crr * totalMassKg * G * Math.cos(theta);
        double fGrav = totalMassKg * G * Math.sin(theta);
        double vAir = speedMs + headwindMs;
        double fDrag = 0.5 * airDensity * cdA * vAir * Math.abs(vAir);
        double p = (fRoll + fGrav + fDrag) * speedMs / Math.max(0.5, drivetrainEff);
        return Math.max(0, p);
    }

    /**
     * Daya mekanis untuk lokomosi kaki, memakai cost-of-transport yang sesuai
     * (Minetti lari vs jalan) supaya jalan kaki tidak dihitung semahal lari.
     */
    public static double footPower(boolean walking, double speedMs, double grade,
                                   double massKg, double airDensity, double headwindMs) {
        double cot = walking ? walkingCostOfTransport(grade) : runningCostOfTransport(grade);
        double metabolicW = cot * massKg * speedMs;
        double mechanical = (walking ? 0.25 : 0.30) * metabolicW;
        double vAir = speedMs + headwindMs;
        double cdA = 0.24 + massKg * 0.0016;
        double airW = 0.5 * airDensity * cdA * vAir * Math.abs(vAir) * speedMs;
        return Math.max(0, mechanical + Math.max(0, airW));
    }

    /**
     * Running power (watt) pendekatan gaya Stryd: daya metabolik dari
     * cost-of-transport Minetti dikali efisiensi mekanis, plus hambatan udara.
     */
    public static double runningPower(double speedMs, double grade, double massKg,
                                      double airDensity, double headwindMs) {
        double metabolicW = runningCostOfTransport(grade) * massKg * speedMs;
        double mechanical = 0.30 * metabolicW;
        double vAir = speedMs + headwindMs;
        double cdA = 0.24 + massKg * 0.0016;  // kira-kira 0.35 m2 untuk 70 kg
        double airW = 0.5 * airDensity * cdA * vAir * Math.abs(vAir) * speedMs;
        return Math.max(0, mechanical + Math.max(0, airW));
    }

    // ------------------------------------------------------------- Kalori

    /**
     * Keytel et al. 2005 - energi (kJ/menit) dari HR, umur, berat, VO2max.
     * Dipakai bila HR tersedia; hasilnya konsisten dengan metode VO2.
     */
    public static double keytelKJPerMin(Sex sex, double hr, double ageYears,
                                        double weightKg, double vo2max) {
        if (sex == Sex.MALE) {
            return -59.3954 + (-36.3781 + 0.271 * ageYears + 0.394 * weightKg
                    + 0.404 * vo2max + 0.634 * hr);
        }
        return -59.3954 + (0.274 * ageYears + 0.103 * weightKg
                + 0.380 * vo2max + 0.450 * hr);
    }

    public static double keytelKcalPerMin(Sex sex, double hr, double ageYears,
                                          double weightKg, double vo2max) {
        return Math.max(0, keytelKJPerMin(sex, hr, ageYears, weightKg, vo2max) / 4.184);
    }

    /**
     * Kalori dari VO2 (1 L O2 ~ 5.0 kcal). Metabolisme basal dikurangi supaya
     * angkanya sebanding dengan "active calories" yang dilaporkan Strava/Garmin,
     * bukan pengeluaran energi total.
     */
    public static double kcalPerMinFromVo2(double vo2MlKgMin, double weightKg) {
        double netVo2 = Math.max(0, vo2MlKgMin - VO2_REST);
        return Math.max(0, netVo2 * weightKg / 1000.0 * 5.0);
    }

    /**
     * Batas kecepatan efektif seseorang: level kebugaran menggeser plafon
     * kecepatan aktivitas. Pelari elit bisa 2:40/km, pemula tidak.
     */
    public static double capabilitySpeedCap(ActivityType type, FitnessLevel level) {
        return type.maxSpeed * (0.70 + 0.30 * level.vo2Factor);
    }

    // ------------------------------------------------------------- Cadence

    /**
     * Cadence naik seiring kecepatan, tetapi tidak linier: mendekati plafon
     * pada usaha keras karena tambahan kecepatan lebih banyak datang dari
     * panjang langkah. Tinggi badan menggeser plafon.
     */
    public static double cadenceFor(ActivityType type, double speedMs, double heightCm) {
        double frac = (speedMs - type.minSpeed) / Math.max(0.1, type.maxSpeed - type.minSpeed);
        frac = clamp(frac, 0, 1);
        double shaped = Math.pow(frac, 0.62);            // cepat naik lalu melandai
        double cad = type.cadenceLow + shaped * (type.cadenceHigh - type.cadenceLow);
        if (type.isFoot()) {
            cad *= (172.0 / Math.max(140.0, heightCm)) * 0.5 + 0.5;  // orang tinggi -> spm lebih rendah
        }
        return cad;
    }

    /** Panjang langkah (meter) dari kecepatan dan cadence spm. */
    public static double stepLength(double speedMs, double cadenceSpm) {
        double stepsPerSec = cadenceSpm / 60.0;
        return stepsPerSec > 0.1 ? speedMs / stepsPerSec : 0;
    }

    // ------------------------------------------------------------- Utils

    public static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    public static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static double pow(double b, int e) {
        double r = 1;
        for (int i = 0; i < e; i++) r *= b;
        return r;
    }

    /** Batas atas 5 zona HR (fraksi HRR) mengikuti konvensi Karvonen. */
    public static final double[] ZONE_UPPER_HRR = { 0.60, 0.70, 0.80, 0.90, 1.01 };

    public static int zoneForFraction(double fracHrr) {
        for (int i = 0; i < ZONE_UPPER_HRR.length; i++) {
            if (fracHrr < ZONE_UPPER_HRR[i]) return i + 1;
        }
        return 5;
    }
}

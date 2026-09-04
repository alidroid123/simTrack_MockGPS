package com.alimoto.simtracklab.engine;

import com.alimoto.simtracklab.model.AthleteProfile;
import com.alimoto.simtracklab.model.EnvironmentConfig;

/**
 * Model detak jantung dinamis.
 *
 * Yang membuat HR terlihat asli bukan angkanya, tapi <b>perilakunya</b>:
 *
 *  1. Lag  - jantung tidak langsung menyusul beban. Respon didekati sebagai
 *            sistem orde satu dengan konstanta waktu ~20-40 detik, dan
 *            pemulihan lebih lambat daripada kenaikan (asimetris).
 *  2. Drift- cardiac drift / decoupling: pada usaha sama, HR merambat naik
 *            beberapa bpm per jam karena dehidrasi dan beban panas.
 *  3. Panas - suhu & kelembapan menambah beban kardiovaskular.
 *  4. Onset - beberapa menit pertama HR "malas" naik (kinetika VO2 lambat).
 *  5. Derau - variasi 1-3 bpm khas sensor optik pergelangan tangan.
 *
 * Semuanya deterministik terhadap seed, jadi satu konfigurasi selalu
 * menghasilkan trace yang sama - penting untuk pengujian yang berulang.
 */
public class HeartRateModel {

    private final AthleteProfile athlete;
    private final EnvironmentConfig env;
    private final Rng rng;

    private final int hrRest;
    private final int hrMax;
    private final int hrReserve;
    private final double vo2max;
    private final double driftPerHour;

    private double hr;            // nilai internal (kontinu)
    private double elapsedSec;
    /** akumulasi beban untuk drift: hanya usaha di atas easy yang berkontribusi */
    private double strainIntegral;

    public HeartRateModel(AthleteProfile athlete, EnvironmentConfig env, Rng rng) {
        this.athlete = athlete;
        this.env = env;
        this.rng = rng;
        this.hrRest = Physiology.restingHr(athlete);
        this.hrMax = Physiology.hrMax(athlete);
        this.hrReserve = Physiology.heartRateReserve(athlete);
        this.vo2max = Physiology.vo2max(athlete);
        this.driftPerHour = athlete.cardiacDriftBpmPerHour * athlete.fitness.driftFactor;
        // sedikit di atas istirahat: sudah berdiri, sudah pemanasan ringan
        this.hr = hrRest + 0.10 * hrReserve;
    }

    public int getHrRest() { return hrRest; }
    public int getHrMax()  { return hrMax; }
    public double getVo2max() { return vo2max; }

    /**
     * Majukan model satu langkah waktu.
     *
     * @param vo2Demand kebutuhan VO2 sesaat (ml/kg/min) dari kecepatan & gradien
     * @param dt        langkah waktu (detik)
     * @return HR terkini (bpm, sudah dibulatkan saat diambil)
     */
    public double step(double vo2Demand, double dt) {
        elapsedSec += dt;

        // 1. Kebutuhan -> fraksi HRR. %HRR ~ %VO2R (VO2 reserve) secara empiris.
        double vo2Reserve = Math.max(5.0, vo2max - Physiology.VO2_REST);
        double fracDemand = (vo2Demand - Physiology.VO2_REST) / vo2Reserve;
        fracDemand = Physiology.clamp(fracDemand, 0, 1.08);

        // 2. Beban panas menambah fraksi HRR pada usaha yang sama
        double heat = env.heatStrainFraction() * Math.min(1.0, fracDemand / 0.6);

        // 3. Cardiac drift: proporsional terhadap akumulasi beban, bukan waktu murni
        if (fracDemand > 0.45) strainIntegral += (fracDemand - 0.45) * dt;
        double driftBpm = driftPerHour * (strainIntegral / 3600.0) * 2.2;
        driftBpm = Math.min(driftBpm, 0.10 * hrReserve);   // ada plafonnya

        // 4. Kelambatan onset di 3 menit pertama
        double onsetPenalty = Math.exp(-elapsedSec / 150.0) * 0.10;

        double targetFrac = Physiology.clamp(fracDemand + heat - onsetPenalty, 0, 1.05);
        double targetHr = hrRest + targetFrac * hrReserve + driftBpm;
        targetHr = Physiology.clamp(targetHr, hrRest, hrMax + 3);

        // 5. Respon orde satu, asimetris: naik lebih cepat daripada turun
        double tau = (targetHr > hr) ? athlete.hrResponsivenessTau
                                     : athlete.hrResponsivenessTau * 1.75;
        // pada intensitas tinggi jantung merespons lebih cepat
        tau *= (1.25 - 0.35 * Physiology.clamp(targetFrac, 0, 1));
        hr += (targetHr - hr) * (1 - Math.exp(-dt / Math.max(3.0, tau)));

        // 6. Derau: gelombang halus (variabilitas denyut) + derau sensor
        double wander = rng.fractalNoise(11, elapsedSec, 45, 3) * 1.6;
        double sensor = rng.gaussian() * athlete.hrNoiseBpm;
        double out = hr + wander + sensor;

        return Physiology.clamp(out, hrRest - 4, hrMax + 5);
    }

    /** HR internal tanpa derau - dipakai untuk perhitungan energi. */
    public double smoothHr() { return hr; }

    public double fractionHrr() {
        return (hr - hrRest) / (double) hrReserve;
    }
}

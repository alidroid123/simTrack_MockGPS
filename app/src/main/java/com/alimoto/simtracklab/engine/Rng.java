package com.alimoto.simtracklab.engine;

import java.util.Random;

/**
 * RNG deterministik + value-noise 1 dimensi.
 *
 * Derau putih terlihat "palsu" pada grafik HR/pace: nilainya melompat tiap
 * detik. Fisiologi manusia bergerak halus, jadi variasi dibuat dari value
 * noise multi-oktaf yang berkorelasi antar waktu.
 */
public class Rng {

    private final Random random;
    private final long seed;

    public Rng(long seed) {
        this.seed = seed;
        this.random = new Random(seed);
    }

    public double nextDouble() { return random.nextDouble(); }

    public double gaussian() { return random.nextGaussian(); }

    public double range(double lo, double hi) { return lo + (hi - lo) * random.nextDouble(); }

    public int rangeInt(int lo, int hi) { return lo + random.nextInt(Math.max(1, hi - lo + 1)); }

    public boolean chance(double p) { return random.nextDouble() < p; }

    /** Hash deterministik -> [-1, 1] */
    private double hash(long channel, long i) {
        long h = seed * 0x9E3779B97F4A7C15L + channel * 0xBF58476D1CE4E5B9L + i * 0x94D049BB133111EBL;
        h ^= (h >>> 30); h *= 0xBF58476D1CE4E5B9L;
        h ^= (h >>> 27); h *= 0x94D049BB133111EBL;
        h ^= (h >>> 31);
        return ((h >>> 11) / (double) (1L << 53)) * 2.0 - 1.0;
    }

    private static double smoothstep(double t) { return t * t * (3 - 2 * t); }

    /**
     * Value noise halus pada sumbu x, satu oktaf.
     * @param channel pemisah aliran noise (HR, pace, cadence, ... beda channel)
     * @param x       posisi (mis. detik)
     * @param period  panjang gelombang dalam satuan x
     */
    public double smoothNoise(int channel, double x, double period) {
        double p = x / Math.max(1e-6, period);
        long i = (long) Math.floor(p);
        double f = p - i;
        double a = hash(channel, i);
        double b = hash(channel, i + 1);
        return a + (b - a) * smoothstep(f);
    }

    /** Noise multi-oktaf: gerakan besar yang lambat + riak kecil yang cepat. */
    public double fractalNoise(int channel, double x, double basePeriod, int octaves) {
        double sum = 0, amp = 1, norm = 0, period = basePeriod;
        for (int o = 0; o < octaves; o++) {
            sum += amp * smoothNoise(channel + o * 101, x, period);
            norm += amp;
            amp *= 0.5;
            period *= 0.45;
        }
        return norm > 0 ? sum / norm : 0;
    }
}

package com.alimoto.trailpulse.model;

import java.io.Serializable;

/** Ringkasan aktivitas gaya Strava. */
public class ActivitySummary implements Serializable {
    public String activityId;
    public String name;
    public ActivityType type;
    public EffortPreset effort;
    public long startEpochMs;

    public double distanceM;
    public double elapsedSec;
    public double movingSec;
    public double ascentM;
    public double descentM;

    public double avgSpeedMs;
    public double maxSpeedMs;
    public int avgHr;
    public int maxHr;
    public int avgCadence;
    public double avgPowerW;
    public double normalizedPowerW;
    public double calories;
    public int steps;

    /** menit x fraksi HRR, proxy TRIMP/Training Load */
    public double trainingLoad;
    /** waktu (detik) di setiap zona HR 1..5 */
    public double[] hrZoneSeconds = new double[5];
    /** rasio HR:pace paruh pertama vs kedua; > 5% menandakan decoupling nyata */
    public double decouplingPct;

    // ---- khusus workout
    /** label jenis workout, mis. "HIIT" - null untuk aktivitas rute */
    public String workoutLabel;
    /** total waktu blok kerja (detik) */
    public double workSec;
    /** jumlah blok kerja yang selesai */
    public int workIntervals;
    /** repetisi total & volume angkat (repetisi x beban, kg) */
    public int totalReps;
    /** olahraga permainan: jumlah reli / bola hidup */
    public int rallies;
    public double volumeKg;

    public String avgPaceString() {
        if (avgSpeedMs <= 0.1) return "--:--";
        int secPerKm = (int) Math.round(1000.0 / avgSpeedMs);
        return String.format(java.util.Locale.US, "%d:%02d", secPerKm / 60, secPerKm % 60);
    }
}

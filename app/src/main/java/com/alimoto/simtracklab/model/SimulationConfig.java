package com.alimoto.simtracklab.model;

import java.io.Serializable;

/** Seluruh knob yang menentukan satu sesi simulasi. */
public class SimulationConfig implements Serializable {

    public AthleteProfile athlete = new AthleteProfile();
    public EnvironmentConfig environment = new EnvironmentConfig();
    public ActivityType activityType = ActivityType.RUN;
    public EffortPreset effort = EffortPreset.EASY;

    /** Kecepatan target rata-rata (m/s). <=0 = biarkan engine memilih dari intensitas. */
    public double targetSpeedMs = 0;

    /** Seed RNG. Seed sama + config sama = hasil identik (repeatable test). */
    public long seed = 20260901L;

    /** Sampling rate keluaran (Hz). 1 Hz = seperti jam olahraga umumnya. */
    public double sampleHz = 1.0;

    /** Realisme GPS */
    public double gpsNoiseMeters = 3.0;      // sd sebaran horizontal
    public double gpsDropoutRate = 0.004;    // probabilitas per sampel kehilangan fix
    public boolean simulateAutoPause = true; // berhenti di persimpangan/lampu merah
    public double pauseProbabilityPerKm = 0.8;

    /** Berapa kali rute diputar (1 = sekali lewat). */
    public int loopCount = 1;

    /** Batas durasi keras (detik); <=0 = sampai rute habis. */
    public int maxDurationSec = 0;

    /** Waktu mulai aktivitas (epoch millis). */
    public long startEpochMs = System.currentTimeMillis();

    /** Percepatan pemutaran: 1.0 = real time, 60 = 1 menit sim per detik. */
    public double playbackSpeed = 1.0;

    /** Ditulis ke metadata keluaran supaya server bisa mengenali data sintetis. */
    public boolean stampSyntheticMetadata = true;
    public String datasetLabel = "sim-default";

    public SimulationConfig copy() {
        SimulationConfig c = new SimulationConfig();
        c.athlete = athlete.copy();
        c.environment = environment;
        c.activityType = activityType;
        c.effort = effort;
        c.targetSpeedMs = targetSpeedMs;
        c.seed = seed;
        c.sampleHz = sampleHz;
        c.gpsNoiseMeters = gpsNoiseMeters;
        c.gpsDropoutRate = gpsDropoutRate;
        c.simulateAutoPause = simulateAutoPause;
        c.pauseProbabilityPerKm = pauseProbabilityPerKm;
        c.loopCount = loopCount;
        c.maxDurationSec = maxDurationSec;
        c.startEpochMs = startEpochMs;
        c.playbackSpeed = playbackSpeed;
        c.stampSyntheticMetadata = stampSyntheticMetadata;
        c.datasetLabel = datasetLabel;
        return c;
    }
}

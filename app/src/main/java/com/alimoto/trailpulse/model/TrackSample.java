package com.alimoto.trailpulse.model;

import java.io.Serializable;

/** Satu sampel per detik, meniru keluaran jam olahraga. */
public class TrackSample implements Serializable {

    public long timestampMs;
    public double elapsedSec;

    public double lat;
    public double lon;
    public double elevationM;
    /** akurasi horizontal yang dilaporkan (meter) */
    public double accuracyM;
    public boolean gpsFix = true;

    public double distanceM;      // kumulatif
    public double speedMs;        // kecepatan sesaat
    public double gradePct;       // kemiringan lokal dalam persen
    public double bearingDeg;

    public int heartRate;         // bpm
    public int cadence;           // spm (kaki) / rpm (sepeda)
    public int steps;             // kumulatif, hanya aktivitas kaki
    public double powerW;
    public double calories;       // kumulatif kcal
    public double vo2;            // ml/kg/min sesaat
    public boolean moving = true;

    // ---- khusus workout (ActivityType.WORKOUT); 0 untuk aktivitas rute
    public static final int PHASE_NONE = 0, PHASE_WARMUP = 1, PHASE_WORK = 2,
            PHASE_REST = 3, PHASE_BLOCK_REST = 4, PHASE_COOLDOWN = 5, PHASE_MAIN = 6;
    /** fase sesi workout, lihat konstanta PHASE_* */
    public int phase = PHASE_NONE;
    /** nomor ronde/gerakan (1..) dan interval/set (1..) yang sedang berjalan */
    public int block;
    public int repeat;
    /** repetisi kumulatif (strength/kalistenik) */
    public int reps;

    /** Label fase untuk UI, mis. "Kerja · Ronde 1/2 · Interval 3/8". */
    public String phaseLabel(WorkoutConfig w) {
        String outer = w != null ? w.kind.blockNoun() : "Ronde";
        String inner = w != null ? w.kind.repeatNoun() : "Interval";
        int nb = w != null ? Math.max(1, w.blocks) : 0;
        int nr = w != null ? Math.max(1, w.repeats) : 0;
        switch (phase) {
            case PHASE_WARMUP:   return "Pemanasan";
            case PHASE_COOLDOWN: return "Pendinginan";
            case PHASE_MAIN:     return "Blok inti";
            case PHASE_WORK:
                if (w != null && w.kind.isGame()) return "Main · " + outer + " " + block + "/" + nb;
                return "Kerja · " + outer + " " + block + "/" + nb + " · " + inner + " " + repeat + "/" + nr;
            case PHASE_REST:     return "Istirahat · " + outer + " " + block + "/" + nb;
            case PHASE_BLOCK_REST: return "Istirahat antar " + outer.toLowerCase(java.util.Locale.US);
            default: return "";
        }
    }

    public double paceSecPerKm() {
        return speedMs > 0.2 ? 1000.0 / speedMs : 0;
    }
}

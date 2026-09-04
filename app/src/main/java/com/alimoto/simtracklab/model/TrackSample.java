package com.alimoto.simtracklab.model;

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

    public double paceSecPerKm() {
        return speedMs > 0.2 ? 1000.0 / speedMs : 0;
    }
}

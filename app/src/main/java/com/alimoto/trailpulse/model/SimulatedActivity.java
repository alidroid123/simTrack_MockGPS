package com.alimoto.trailpulse.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Hasil lengkap satu simulasi: config + rute + stream + ringkasan. */
public class SimulatedActivity implements Serializable {
    public SimulationConfig config;
    public Route route;
    public List<TrackSample> samples = new ArrayList<>();
    public ActivitySummary summary = new ActivitySummary();
    /** Nilai awal {@link #generatorVersion}; diisi versi aplikasi saat start
     *  (MainActivity) - kelas model ini tanpa dependensi Android. */
    public static volatile String defaultGenerator = "TrailPulse";

    /** metadata provenance yang sengaja dibawa supaya backend bisa memfilter */
    public String generatorVersion = defaultGenerator;
    public String integrityNote = "SYNTHETIC_DATA";

    /**
     * Geser waktu mulai aktivitas ke {@code newStartEpochMs}, dipakai saat
     * pengguna memilih tanggal/jam sendiri sebelum menyimpan berkas.
     *
     * Menimpa {@code config.startEpochMs} saja TIDAK CUKUP: tiap
     * {@link TrackSample#timestampMs} sudah final dihitung saat simulasi
     * berjalan ({@code cfg.startEpochMs + elapsedSec*1000} - lihat
     * ActivitySimulator), dan GpxWriter/TcxWriter membaca timestamp itu
     * per titik, bukan menghitung ulang dari config. Jadi jarak antar
     * sampel (delta) dipertahankan - yang bergeser cuma titik nolnya.
     */
    public void shiftStartTo(long newStartEpochMs) {
        long delta = newStartEpochMs - summary.startEpochMs;
        if (delta == 0) return;
        for (TrackSample s : samples) s.timestampMs += delta;
        summary.startEpochMs = newStartEpochMs;
        if (config != null) config.startEpochMs = newStartEpochMs;
    }
}

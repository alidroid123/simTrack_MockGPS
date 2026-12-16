package com.alimoto.trailpulse.engine;

import com.alimoto.trailpulse.model.ActivitySummary;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.TrackSample;

import java.util.List;

/**
 * Kontrak bersama mesin simulasi - dipakai SimSession/SimulationService
 * tanpa perlu tahu apakah yang berjalan aktivitas rute
 * ({@link ActivitySimulator}) atau latihan di tempat ({@link WorkoutSimulator}).
 */
public interface Simulator {
    /** Majukan satu langkah waktu. Null bila sudah selesai. */
    TrackSample tick();

    boolean isFinished();

    double getElapsed();

    /** Kemajuan sesi 0..1 (jarak untuk rute, waktu untuk workout). */
    double progress();

    /** Jarak target (m); 0 bila sesi tidak berbasis jarak. */
    double getTargetDistance();

    List<TrackSample> getEmitted();

    ActivitySummary summarize(List<TrackSample> samples);

    /** Jalankan sampai selesai dan bangun objek aktivitas lengkap. */
    SimulatedActivity runAll();
}

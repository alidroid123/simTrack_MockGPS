package com.alimoto.trailpulse.sim;

import com.alimoto.trailpulse.engine.ActivitySimulator;
import com.alimoto.trailpulse.engine.Simulator;
import com.alimoto.trailpulse.engine.WorkoutSimulator;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Wadah state simulasi yang dipakai bersama oleh UI dan service.
 *
 * Sengaja singleton sederhana: aplikasi ini satu proses, satu sesi aktif, dan
 * memakai Room/ViewModel penuh untuk kasus ini hanya menambah lapisan tanpa
 * manfaat nyata.
 */
public class SimSession {

    public enum State { IDLE, RUNNING, PAUSED, FINISHED }

    public interface Listener {
        void onTick(TrackSample sample, double progress);
        void onStateChanged(State state);
        void onFinished(SimulatedActivity activity);
    }

    private static SimSession instance;

    public static synchronized SimSession get() {
        if (instance == null) instance = new SimSession();
        return instance;
    }

    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();

    private Route route;
    private SimulationConfig config;
    private Simulator simulator;
    private SimulatedActivity result;
    private State state = State.IDLE;

    /**
     * Titik-titik hasil impor (mis. dibagikan dari Google Maps) yang belum
     * sempat diproses MapFragment - lihat {@link com.alimoto.trailpulse.MainActivity#handleShareIntent}.
     * Sengaja bukan lewat referensi Fragment langsung: Activity tidak selalu
     * tahu apakah MapFragment sedang hidup/terlihat saat share diterima,
     * sedangkan MapFragment selalu sempat mengecek ini sendiri di
     * onViewCreated()/onResume() begitu ia (kembali) terlihat.
     */
    private List<RoutePoint> pendingImportedWaypoints;

    private SimSession() {}

    // ------------------------------------------------------------ listeners

    public void addListener(Listener l) { if (l != null && !listeners.contains(l)) listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    private void emitTick(TrackSample s, double progress) {
        for (Listener l : listeners) l.onTick(s, progress);
    }

    private void emitState() {
        for (Listener l : listeners) l.onStateChanged(state);
    }

    private void emitFinished(SimulatedActivity a) {
        for (Listener l : listeners) l.onFinished(a);
    }

    // ---------------------------------------------------------------- route

    public Route getRoute() { return route; }

    public void setRoute(Route r) {
        this.route = r;
        if (state == State.FINISHED || state == State.IDLE) reset();
    }

    public SimulationConfig getConfig() { return config; }
    public void setConfig(SimulationConfig c) { this.config = c; }

    public State getState() { return state; }
    public SimulatedActivity getResult() { return result; }
    public Simulator getSimulator() { return simulator; }

    /** Workout tidak butuh rute - cukup konfigurasinya. Aktivitas rute butuh
     *  jalur yang bisa dipakai dari tab Rute. */
    public boolean isReady() {
        if (config == null) return false;
        if (config.isWorkout()) return true;
        return route != null && route.isUsable();
    }

    /** Sesi yang sedang/terakhir disiapkan adalah workout? */
    public boolean isWorkout() { return config != null && config.isWorkout(); }

    /** Simpan titik impor menunggu dikonsumsi MapFragment. */
    public void setPendingImportedWaypoints(List<RoutePoint> pts) { pendingImportedWaypoints = pts; }

    /** Ambil sekali lalu kosongkan - dipanggil dari MapFragment, memastikan
     *  titik yang sama tidak pernah diimpor dua kali walau onViewCreated()
     *  dan onResume() sama-sama mengeceknya untuk peristiwa yang sama. */
    public synchronized List<RoutePoint> takePendingImportedWaypoints() {
        List<RoutePoint> p = pendingImportedWaypoints;
        pendingImportedWaypoints = null;
        return p;
    }

    // ------------------------------------------------------------- lifecycle

    /** Siapkan simulator baru. Mengembalikan false bila rute/konfigurasi belum ada. */
    public synchronized boolean prepare() {
        if (!isReady()) return false;
        simulator = config.isWorkout()
                ? new WorkoutSimulator(config)
                : new ActivitySimulator(config, route);
        result = null;
        state = State.PAUSED;
        emitState();
        return true;
    }

    public synchronized void start() {
        if (simulator == null && !prepare()) return;
        state = State.RUNNING;
        emitState();
    }

    public synchronized void pause() {
        if (state == State.RUNNING) {
            state = State.PAUSED;
            emitState();
        }
    }

    /**
     * Pulihkan hasil dari sesi sebelumnya (lihat
     * {@link com.alimoto.trailpulse.data.ResultStore}) saat aplikasi baru
     * dibuka - beda dari {@link #finish()}, yang menandai sesi BARU SAJA
     * selesai lewat listener onFinished() (dipakai antara lain untuk
     * mempersist hasil). Ini cuma menaruh data lama supaya halaman Hasil
     * tidak kosong, TANPA memicu efek samping listener itu.
     */
    public synchronized void restoreResult(SimulatedActivity a) {
        if (a == null || result != null) return; // jangan timpa hasil yang sudah ada
        result = a;
        state = State.FINISHED;
    }

    public synchronized void reset() {
        simulator = null;
        result = null;
        state = State.IDLE;
        emitState();
    }

    /**
     * Majukan simulasi satu langkah. Dipanggil oleh {@link SimulationService}.
     * @return true bila masih berjalan
     */
    public synchronized boolean advance() {
        if (state != State.RUNNING || simulator == null) return false;
        TrackSample s = simulator.tick();
        if (s == null) { finish(); return false; }
        double progress = simulator.progress();
        emitTick(s, progress);
        if (simulator.isFinished()) { finish(); return false; }
        return true;
    }

    private void finish() {
        if (simulator == null) return;
        SimulatedActivity a = new SimulatedActivity();
        a.config = config;
        a.route = config.isWorkout() ? null : route;
        a.samples = new ArrayList<>(simulator.getEmitted());
        a.summary = simulator.summarize(a.samples);
        result = a;
        state = State.FINISHED;
        emitState();
        emitFinished(a);
    }

    /** Jalankan sisa simulasi secepat mungkin tanpa menunggu real time. */
    public synchronized SimulatedActivity runToCompletion() {
        if (simulator == null && !prepare()) return null;
        state = State.RUNNING;
        int guard = 0;
        while (simulator != null && !simulator.isFinished() && guard++ < 86400) {
            simulator.tick();
        }
        finish();
        return result;
    }

    /** Salinan aman sampel yang sudah keluar - aman dibaca dari thread UI
     *  walau ticker service sedang menambah sampel (advance() juga synchronized). */
    public synchronized List<TrackSample> snapshotSamples() {
        return simulator != null ? new ArrayList<>(simulator.getEmitted()) : new ArrayList<>();
    }

    public List<TrackSample> emittedSamples() {
        return simulator != null ? simulator.getEmitted() : new ArrayList<>();
    }
}

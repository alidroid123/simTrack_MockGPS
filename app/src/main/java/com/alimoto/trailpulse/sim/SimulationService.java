package com.alimoto.trailpulse.sim;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.PowerManager;

import androidx.core.app.NotificationCompat;

import com.alimoto.trailpulse.MainActivity;
import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;

import java.util.Locale;

/**
 * Foreground service yang memutar simulasi secara real time dan mendorong tiap
 * sampel ke sink sistem ({@link SystemSinks}).
 *
 * Kenapa foreground service dan bukan sekadar Handler di Activity: sesi
 * simulasi bisa berjalan satu jam lebih. Begitu layar mati atau pengguna
 * pindah aplikasi, Activity bisa dihentikan sistem dan simulasi ikut mati.
 * Foreground service dengan notifikasi menjaga proses tetap hidup dan
 * memperlihatkan status berjalan ke pengguna - sesuai aturan Android 8+.
 *
 * Service ini sengaja dibuat mandiri dari UI: menutup aplikasi (termasuk
 * menggeser dari daftar aplikasi terkini) tidak menghentikan simulasi -
 * lihat {@link #onTaskRemoved(Intent)} dan {@code android:stopWithTask="false"}
 * di manifest. Kendali Jeda/Lanjutkan/Hentikan tersedia langsung di
 * notifikasi supaya sesi tetap bisa dikendalikan tanpa membuka aplikasi.
 */
public class SimulationService extends Service implements SimSession.Listener {

    public static final String CHANNEL_ID = "trailpulse_sim";
    public static final String ACTION_START = "com.alimoto.trailpulse.START";
    public static final String ACTION_PAUSE = "com.alimoto.trailpulse.PAUSE";
    public static final String ACTION_STOP  = "com.alimoto.trailpulse.STOP";

    /**
     * Menyala/matikan pelindung latar belakang untuk tab "Mock Lokasi" (titik
     * statis, lihat {@link com.alimoto.trailpulse.ui.MockLocationFragment}).
     *
     * Tab itu memanggil {@code MockLocationInjector.start()} langsung dari
     * Fragment, tanpa lewat foreground service - beda dari simulasi real-time
     * yang lewat {@link #ACTION_START}. Tanpa foreground service, begitu
     * pengguna pindah ke aplikasi lain (mis. membuka Strava untuk mengetes)
     * proses aplikasi ini masuk status "cached" dan Android 12+ membekukan
     * SELURUH thread-nya - termasuk thread penahan lokasi tiruan di
     * {@code MockLocationInjector} yang seharusnya memancar ulang tiap 400ms.
     * Selama beku, provider tiruan basi dan konsumen (FusedLocationProvider
     * dkk.) jatuh balik ke fix GPS asli - lalu begitu proses dibuka bekunya
     * sesaat oleh sistem, penahan sempat jalan lagi dan lokasi "lompat" balik
     * ke titik mock. Ini persis kasus yang sama dengan yang dicegah
     * {@link #ACTION_START} lewat wakeLock + notifikasi, hanya belum dipasang
     * di jalur titik statis ini.
     */
    public static final String ACTION_START_STATIC = "com.alimoto.trailpulse.START_STATIC";
    public static final String ACTION_STOP_STATIC  = "com.alimoto.trailpulse.STOP_STATIC";

    private static final int NOTIF_ID = 4201;

    private HandlerThread thread;
    private Handler handler;
    private NotificationManager notifManager;
    private AppPrefs prefs;
    private PowerManager.WakeLock wakeLock;
    private long tickIntervalMs = 1000;
    private long lastNotifUpdate = 0;
    private String sinkStatus = "";

    private long lastTickWallClock = 0;

    /** Sampel terakhir yang dipancarkan - sumber angka untuk notifikasi dan
     *  panel mengambang. Ditulis dari HandlerThread ticker, dibaca dari main
     *  thread; statis karena panel mengambang hidup di luar instance service. */
    private static volatile TrackSample lastSample;
    private static volatile double lastProgress;

    /** Sampel terakhir untuk pembaca di luar service (panel mengambang). */
    public static TrackSample lastSampleSnapshot() { return lastSample; }

    // Indikator ikon-teks untuk notifikasi: satu ikon per besaran, dipakai
    // konsisten di baris ringkas maupun bentangan, supaya sekali lihat
    // ketahuan angka mana yang sedang dibaca tanpa perlu label kata penuh.
    // Berkas ini UTF-8 dan build.gradle mengunci encoding javac ke UTF-8 -
    // tanpa itu, karakter di bawah rusak saat dikompilasi di Windows.
    private static final String I_TIME  = "⏱";              // stopwatch
    private static final String I_DIST  = "📍";        // pin lokasi
    private static final String I_PROG  = "📈";        // grafik naik
    private static final String I_RUN   = "🏃";        // pelari
    private static final String I_BIKE  = "🚴";        // pesepeda
    private static final String I_CAD   = "🔁";        // putaran (cadence)
    private static final String I_PWR   = "⚡";              // petir (daya)
    private static final String I_HR    = "❤";              // hati (detak)
    private static final String I_KCAL  = "🔥";        // api (kalori)
    private static final String I_GRADE = "⛰";              // gunung (gradien)
    private static final String I_STEP  = "👟";        // sepatu (langkah)
    private static final String I_GPS   = "🛰";        // satelit (akurasi)
    private static final String I_MOVE  = "▶";              // bergerak
    private static final String I_HALT  = "⏸";              // berhenti
    private static final String I_WARN  = "⚠";              // peringatan
    private static final String I_BLE   = "💓";        // detak (siaran BLE)

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            // Ticker ini jalan di HandlerThread milik service, berulang
            // setiap detik selama sesi berjalan (bisa berjam-jam). Exception
            // yang tidak tertangkap di sini - dari engine simulasi maupun
            // dari listener UI yang dipanggil synchronous lewat advance() -
            // mematikan SELURUH proses aplikasi, bukan cuma service ini.
            // Sesi yang panjang berarti lebih banyak kesempatan kena kasus
            // tepi numerik, jadi jaring pengaman di sini jauh lebih penting
            // daripada di jalur UI yang berumur pendek.
            //
            // Log peringatan ringan kalau jeda antar-tick jauh melebihi yang
            // dijadwalkan - itu tanda OS/manajemen daya sempat membekukan
            // thread ini, jendela persis di mana lokasi tiruan bisa "bocor"
            // ke GPS asli di aplikasi lain. Satu baris log per kejadian,
            // bukan per tick, jadi tidak membanjiri logcat.
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastTickWallClock != 0) {
                long gap = now - lastTickWallClock;
                if (gap > tickIntervalMs * 3) {
                    android.util.Log.w("TrailPulseTicker", "Ticker macet " + gap
                            + "ms (dijadwalkan " + tickIntervalMs + "ms) - kemungkinan dibekukan OS.");
                }
            }
            lastTickWallClock = now;
            try {
                boolean stillRunning = SimSession.get().advance();
                if (stillRunning) {
                    maybeUpdateNotification();
                    handler.postDelayed(this, tickIntervalMs);
                    return;
                }
            } catch (Exception e) {
                SimSession.get().pause();
            }
            // SENGAJA tidak memanggil SystemSinks.stopAll() di sini.
            //
            // Kalau lokasi tiruan langsung dilepas begitu simulasi selesai,
            // Android SEKETIKA mengembalikan fix GPS asli ke semua aplikasi
            // yang masih mendengarkan - termasuk aplikasi perekam target yang
            // mungkin belum sempat dihentikan penggunanya. Itu terlihat
            // sebagai lompatan mendadak ke lokasi sungguhan di ekor aktivitas
            // yang terekam. Membiarkan provider tiruan tetap terdaftar &
            // aktif (beku di posisi terakhir, karena tidak ada push baru)
            // membuat GPS asli tetap "tidak terlihat" oleh aplikasi lain
            // sampai pengguna sendiri yang mematikannya - lewat tombol
            // "Hentikan" di notifikasi ini (ACTION_STOP, yang memang
            // memanggil stopAll()), lewat toggle di tab Sistem, atau saat
            // aplikasi ini benar-benar ditutup (jaring pengaman di
            // MainActivity.onDestroy).
            updateNotification("Simulasi selesai",
                    SystemSinks.get().anyActive()
                            ? I_WARN + " Lokasi tiruan/BLE masih aktif. Tekan Hentikan atau matikan "
                            + "di halaman Perangkat setelah selesai merekam di aplikasi lain."
                            : "Buka aplikasi untuk menyimpan hasilnya.");
            OverlayControls.get().hide();
            if (wakeLock.isHeld()) wakeLock.release();
            stopForegroundCompat(false);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        notifManager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        prefs = new AppPrefs(this);
        createChannel();
        thread = new HandlerThread("sim-ticker");
        thread.start();
        handler = new Handler(thread.getLooper());
        SimSession.get().addListener(this);

        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TrailPulse:simTicker");
        wakeLock.setReferenceCounted(false);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // intent null = sistem menghidupkan ulang service ini sendiri
        // (START_STICKY) setelah proses sempat dimatikan. State simulasi
        // hidup di memori proses, jadi sesudah proses mati tidak ada yang
        // bisa dilanjutkan - berhenti bersih daripada menyalakan foreground
        // service kosong yang cuma menampilkan notifikasi menyesatkan.
        if (intent == null) {
            if (!SimSession.get().isReady() || SimSession.get().getSimulator() == null) {
                stopSelf();
                return START_NOT_STICKY;
            }
        }
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_STOP.equals(action)) {
            handler.removeCallbacks(ticker);
            // reset(), bukan pause(): STOP harus melepas sesi sepenuhnya ke
            // IDLE. Kalau dibiarkan PAUSED, MockLocationFragment.togglePlayStop()
            // - yang menganggap RUNNING maupun PAUSED sebagai "simulasi masih
            // aktif" - akan terus menolak Mock Lokasi walau sink sudah
            // dimatikan barusan lewat stopAll() di bawah ini.
            SimSession.get().reset();
            SystemSinks.get().stopAll();
            OverlayControls.get().hide();
            if (wakeLock.isHeld()) wakeLock.release();
            stopForegroundCompat(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            handler.removeCallbacks(ticker);
            SimSession.get().pause();
            if (wakeLock.isHeld()) wakeLock.release();
            updateNotification("Simulasi dijeda", null);
            OverlayControls.get().onTick();
            return START_STICKY;
        }
        if (ACTION_STOP_STATIC.equals(action)) {
            // Tombol notifikasi bisa memicu ini langsung (lewat servicePi),
            // jadi hentikan sink di sini juga - bukan cuma mengandalkan
            // MockLocationFragment.stopMock() yang memanggilnya lewat tombol
            // di dalam aplikasi.
            SystemSinks.get().location().stop();
            SystemSinks.get().setMockStandaloneActive(false);
            if (wakeLock.isHeld()) wakeLock.release();
            stopForegroundCompat(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ACTION_START_STATIC.equals(action)) {
            // Sengaja tidak menyentuh ticker/SimSession sama sekali - tab
            // Mock Lokasi sudah menyalakan dan memegang MockLocationInjector
            // sendiri lewat SystemSinks. Service ini cuma menahan proses tetap
            // foreground + wakelock supaya thread penahannya tidak dibekukan
            // sistem saat aplikasi dipindah ke latar belakang.
            startForeground(NOTIF_ID, buildStaticNotification());
            wakeLock.acquire(2 * 60 * 60 * 1000L);
            return START_STICKY;
        }

        SimSession session = SimSession.get();
        SimulationConfig cfg = session.getConfig();
        double sampleHz = cfg != null ? Math.max(0.1, cfg.sampleHz) : 1.0;
        double playback = cfg != null ? Math.max(0.1, cfg.playbackSpeed) : 1.0;

        // Saat lokasi tiruan aktif, pemutaran dipaksa 1x. Mempercepatnya berarti
        // memancarkan lompatan posisi puluhan meter per detik - aplikasi
        // penerima akan menolaknya atau menghasilkan kecepatan yang mustahil,
        // jadi hasil ujinya tidak berarti apa-apa.
        if (prefs.mockLocationEnabled() && playback > 1.0) playback = 1.0;

        tickIntervalMs = Math.max(16, Math.round(1000.0 / sampleHz / playback));

        startForeground(NOTIF_ID, buildNotification("Simulasi berjalan", null));

        // Hanya sink yang belum aktif yang dinyalakan. Memanggil
        // startEnabled() lagi saat melanjutkan sesi yang dijeda berarti
        // provider lokasi tiruan dilepas-daftar sesaat, dan celah itulah yang
        // terbaca sebagai "GPS asli muncul lagi" oleh aplikasi yang merekam.
        // Tapi pengecekannya per sink: lokasi tiruan yang masih menyala dari
        // sesi sebelumnya tidak boleh membuat siaran BLE HR ikut terlewat.
        String started = SystemSinks.get().startMissing(this);
        if (!started.isEmpty()) sinkStatus = started;
        // Isi posisi tiruan sejak detik ini juga. Sampel sungguhan baru tiba
        // pada tick pertama, dan jendela kosong sebelum itu adalah salah satu
        // celah di mana aplikasi lain masih membaca fix GPS asli.
        SystemSinks.get().location().prime(seedSample());

        // Panel kendali mengambang - hanya bila pengguna mencentangnya di tab
        // Sistem DAN izin overlay sudah diberikan. Keduanya diperiksa di dalam
        // show(); tanpa izin, panel diam saja dan simulasi tetap jalan.
        if (prefs.floatingControlsEnabled()) {
            OverlayControls.get().show(this);
        }

        // Sebagian perangkat (manajemen daya OEM yang agresif) tetap
        // membekukan/menahan thread background milik foreground service
        // walau statusnya sudah foreground - beberapa detik macet di sana
        // berarti lokasi tiruan berhenti ter-update, dan celah itu bisa
        // ditangkap sebagai "GPS asli bocor kembali" oleh aplikasi lain yang
        // sedang merekam. WakeLock parsial menjaga CPU tetap menyala selama
        // sesi real-time berjalan supaya ticker tidak macet.
        wakeLock.acquire(2 * 60 * 60 * 1000L);

        session.start();
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_STICKY;
    }

    /**
     * Dipanggil saat pengguna menggeser aplikasi dari daftar aplikasi terkini.
     *
     * Sengaja TIDAK memanggil stopSelf(): simulasi real-time justru sering
     * dijalankan sambil aplikasi ditutup, karena yang diuji adalah aplikasi
     * lain yang sedang merekam. Service tetap hidup sebagai foreground service
     * (manifest memakai stopWithTask="false"), dan notifikasinya diperbarui
     * supaya jelas bahwa sesi masih berjalan di latar belakang.
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (SimSession.get().getState() == SimSession.State.RUNNING) {
            updateNotification("Simulasi berjalan", "Aplikasi ditutup - sesi tetap berjalan "
                    + "di latar belakang. Kendalikan dari notifikasi ini.");
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        SimSession.get().removeListener(this);
        OverlayControls.get().hide();
        if (handler != null) handler.removeCallbacks(ticker);
        if (thread != null) thread.quitSafely();
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        SystemSinks.get().stopAll();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    // ------------------------------------------------------- sink forwarding

    @Override
    public void onTick(TrackSample sample, double progress) {
        // Dipanggil dari HandlerThread milik service, di dalam advance().
        lastSample = sample;
        lastProgress = progress;
        SystemSinks.get().push(sample);
        OverlayControls.get().onTick();
    }

    @Override public void onStateChanged(SimSession.State state) { }

    @Override public void onFinished(SimulatedActivity activity) { }

    // ------------------------------------------------------- notifications

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID,
                    "Simulasi aktivitas", NotificationManager.IMPORTANCE_LOW);
            ch.setDescription("Menampilkan status simulasi yang sedang berjalan");
            ch.setShowBadge(false);
            notifManager.createNotificationChannel(ch);
        }
    }

    /**
     * Notifikasi pemantauan: baris ringkas saat terlipat, papan angka lengkap
     * saat dibentangkan - isinya sama dengan "Monitor langsung" di tab
     * Simulasi, ditambah status sink sistem. Tombol aksi menyesuaikan state
     * supaya sesi bisa dikendalikan penuh tanpa membuka aplikasi.
     *
     * @param footer baris tambahan opsional di bagian bawah teks bentangan
     */
    private Notification buildNotification(String title, String footer) {
        SimSession.State state = SimSession.get().getState();
        boolean running = state == SimSession.State.RUNNING;

        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        StringBuilder big = new StringBuilder(detailLines());
        String sinks = sinkLines();
        if (!sinks.isEmpty()) big.append('\n').append(sinks);
        if (footer != null && !footer.isEmpty()) big.append('\n').append(footer);

        int pct = (int) Math.round(Math.max(0, Math.min(1, lastProgress)) * 100);
        NotificationCompat.Builder b = new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(running && lastSample != null ? title + "  -  " + pct + "%" : title)
                .setContentText(compactLine())
                .setStyle(new NotificationCompat.BigTextStyle().bigText(big.toString()))
                .setSmallIcon(R.drawable.ic_stat_sim)
                .setContentIntent(pi)
                .setOngoing(running)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);

        if (lastSample != null && state != SimSession.State.FINISHED) {
            b.setProgress(100, pct, false);
        }

        if (running) {
            b.addAction(R.drawable.ic_pause, "Jeda", servicePi(2, ACTION_PAUSE, flags));
        } else if (state == SimSession.State.PAUSED) {
            b.addAction(R.drawable.ic_play, "Lanjutkan", servicePi(3, ACTION_START, flags));
        }
        b.addAction(R.drawable.ic_stop, "Hentikan", servicePi(1, ACTION_STOP, flags));
        return b.build();
    }

    /**
     * Notifikasi untuk tab Mock Lokasi (titik statis) - jauh lebih sederhana
     * dari {@link #buildNotification}, yang isinya bergantung pada state
     * SimSession/ticker yang tidak dipakai jalur ini sama sekali. Tombol
     * "Hentikan" memakai {@link #ACTION_STOP_STATIC}, bukan {@link #ACTION_STOP},
     * supaya tidak ikut memanggil {@code SystemSinks.stopAll()} yang juga
     * mematikan siaran BLE HR bila itu sedang dipakai fitur lain.
     */
    private Notification buildStaticNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT
                | (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle("Mock Lokasi aktif")
                .setContentText(I_GPS + " Lokasi tiruan AKTIF pada satu titik untuk seluruh perangkat")
                .setSmallIcon(R.drawable.ic_stat_sim)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .addAction(R.drawable.ic_stop, "Hentikan", servicePi(1, ACTION_STOP_STATIC, flags))
                .build();
    }

    /**
     * Sampel semu di titik awal rute, dipakai menahan lokasi tiruan sebelum
     * ticker mengeluarkan sampel sungguhan. Diabaikan bila penyedia sudah
     * memegang posisi (mis. sesi yang dijeda lalu dilanjutkan).
     */
    private TrackSample seedSample() {
        SimulationConfig cfg = SimSession.get().getConfig();
        TrackSample s = new TrackSample();
        if (cfg != null && cfg.isWorkout()) {
            // Workout diam di satu titik (lokasi gym) sepanjang sesi.
            s.lat = cfg.workout.lat;
            s.lon = cfg.workout.lon;
            s.elevationM = cfg.workout.elevationM;
        } else {
            Route r = SimSession.get().getRoute();
            if (r == null || r.geometry == null || r.geometry.isEmpty()) return null;
            RoutePoint p = r.geometry.get(0);
            s.lat = p.lat;
            s.lon = p.lon;
            s.elevationM = p.elevationM;
        }
        s.accuracyM = cfg != null ? Math.max(3.0, cfg.gpsNoiseMeters) : 5.0;
        s.speedMs = 0;
        s.bearingDeg = 0;
        s.moving = false;
        s.gpsFix = true;
        s.timestampMs = System.currentTimeMillis();
        return s;
    }

    private PendingIntent servicePi(int requestCode, String action, int flags) {
        Intent i = new Intent(this, SimulationService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, i, flags);
    }

    /** Satu baris untuk notifikasi yang belum dibentangkan. */
    private String compactLine() {
        TrackSample s = lastSample;
        if (s == null) return sinkStatus.isEmpty() ? "Menyiapkan..." : sinkStatus;
        SimulationConfig cfg = SimSession.get().getConfig();
        if (cfg != null && cfg.isWorkout()) {
            return String.format(Locale.US, "%s %s   %s %d bpm   %s %.0f kkal   %s",
                    I_TIME, hms(s.elapsedSec), I_HR, s.heartRate, I_KCAL, s.calories,
                    s.phaseLabel(cfg.workout));
        }
        return String.format(Locale.US, "%s %s   %s %.2f km   %s %s /km   %s %d bpm",
                I_TIME, hms(s.elapsedSec),
                I_DIST, s.distanceM / 1000.0,
                moveIcon(), pace(s.speedMs),
                I_HR, s.heartRate);
    }

    /** Papan angka lengkap untuk notifikasi yang dibentangkan. */
    private String detailLines() {
        TrackSample s = lastSample;
        if (s == null) return sinkStatus.isEmpty() ? "Menyiapkan..." : sinkStatus;

        SimulationConfig cfg = SimSession.get().getConfig();
        if (cfg != null && cfg.isWorkout()) return workoutDetailLines(s, cfg);
        boolean bike = cfg != null && cfg.activityType.isBike();
        double targetKm = SimSession.get().getSimulator() != null
                ? SimSession.get().getSimulator().getTargetDistance() / 1000.0 : 0;

        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "%s %s   %s %.2f / %.2f km   %s %.0f%%",
                I_TIME, hms(s.elapsedSec),
                I_DIST, s.distanceM / 1000.0, targetKm,
                I_PROG, Math.max(0, Math.min(1, lastProgress)) * 100));
        sb.append(String.format(Locale.US, "%n%s %s /km   %s %d %s   %s %.0f W",
                bike ? I_BIKE : I_RUN, pace(s.speedMs),
                I_CAD, s.cadence, bike ? "rpm" : "spm",
                I_PWR, s.powerW));
        sb.append(String.format(Locale.US, "%n%s %d bpm   %s %.0f kkal   %s %+.1f%%",
                I_HR, s.heartRate,
                I_KCAL, s.calories,
                I_GRADE, s.gradePct));
        // Langkah kumulatif cuma berarti untuk aktivitas kaki - lihat catatan
        // yang sama di SimulateFragment.onTick(), yang notifikasi ini tiru.
        if (!bike) sb.append(String.format(Locale.US, "   %s %d", I_STEP, s.steps));
        sb.append(String.format(Locale.US, "%n%s %s   %s %s",
                I_GPS, s.gpsFix ? String.format(Locale.US, "akurasi %.0f m", s.accuracyM)
                                : "sinyal hilang",
                s.moving ? I_MOVE : I_HALT, s.moving ? "bergerak" : "berhenti"));
        return sb.toString();
    }

    /** Papan angka notifikasi untuk sesi workout - tanpa jarak/pace rute. */
    private String workoutDetailLines(TrackSample s, SimulationConfig cfg) {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.US, "%s %s   %s %.0f%%   %s",
                I_TIME, hms(s.elapsedSec),
                I_PROG, Math.max(0, Math.min(1, lastProgress)) * 100,
                cfg.workout.kind.label));
        sb.append('\n').append(s.moving ? I_MOVE : I_HALT).append(' ').append(s.phaseLabel(cfg.workout));
        sb.append(String.format(Locale.US, "%n%s %d bpm   %s %.0f kkal", I_HR, s.heartRate, I_KCAL, s.calories));
        if (s.powerW > 0) sb.append(String.format(Locale.US, "   %s %.0f W", I_PWR, s.powerW));
        if (s.cadence > 0) sb.append(String.format(Locale.US, "   %s %d", I_CAD, s.cadence));
        if (s.distanceM > 0) sb.append(String.format(Locale.US, "   %s %.2f km", I_DIST, s.distanceM / 1000.0));
        if (s.reps > 0) sb.append(String.format(Locale.US, "   %d repetisi", s.reps));
        if (s.steps > 0) sb.append(String.format(Locale.US, "   %s %d", I_STEP, s.steps));
        return sb.toString();
    }

    /** Baris status sink sistem - hanya muncul saat memang ada yang menyala. */
    private String sinkLines() {
        StringBuilder sb = new StringBuilder();
        if (SystemSinks.get().location().isActive()) {
            // Saat lokasi tiruan menyala, seluruh perangkat terpengaruh.
            // Notifikasi harus menyebutkannya, bukan menyembunyikannya.
            sb.append(I_GPS).append(" Lokasi tiruan AKTIF untuk seluruh perangkat (")
              .append(SystemSinks.get().location().getPushCount()).append(" posisi terkirim)");
        }
        if (SystemSinks.get().heartRate().isRunning()) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(I_BLE).append(" BLE HR menyiarkan ")
              .append(SystemSinks.get().heartRate().getLastBpm()).append(" bpm, ")
              .append(SystemSinks.get().heartRate().getSubscriberCount()).append(" pelanggan");
        }
        return sb.toString();
    }

    private void updateNotification(String title, String footer) {
        if (notifManager != null) {
            notifManager.notify(NOTIF_ID, buildNotification(title, footer));
        }
    }

    private void maybeUpdateNotification() {
        long now = System.currentTimeMillis();
        if (now - lastNotifUpdate < 2000) return;
        lastNotifUpdate = now;
        updateNotification("Simulasi berjalan", null);
    }

    private static String hms(double sec) {
        int t = (int) sec;
        return String.format(Locale.US, "%02d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60);
    }

    private static String pace(double speedMs) {
        if (speedMs < 0.2) return "--:--";
        int p = (int) Math.round(1000.0 / speedMs);
        return String.format(Locale.US, "%d:%02d", p / 60, p % 60);
    }

    private String moveIcon() {
        SimulationConfig cfg = SimSession.get().getConfig();
        return cfg != null && cfg.activityType.isBike() ? I_BIKE : I_RUN;
    }

    private void stopForegroundCompat(boolean removeNotification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(removeNotification
                    ? Service.STOP_FOREGROUND_REMOVE : Service.STOP_FOREGROUND_DETACH);
        } else {
            //noinspection deprecation
            stopForeground(removeNotification);
        }
    }

    // --------------------------------------------------------------- helper

    public static void send(Context ctx, String action) {
        Intent i = new Intent(ctx, SimulationService.class).setAction(action);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && (ACTION_START.equals(action) || ACTION_START_STATIC.equals(action))) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }
}

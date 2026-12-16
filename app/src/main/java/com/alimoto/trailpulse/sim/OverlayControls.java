package com.alimoto.trailpulse.sim;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.alimoto.trailpulse.MainActivity;
import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.model.TrackSample;

import java.util.Locale;

/**
 * Panel kendali mengambang di atas aplikasi lain.
 *
 * Simulasi real-time justru dipakai sambil aplikasi ini ditutup - yang diamati
 * adalah aplikasi lain yang sedang merekam. Notifikasi sudah membawa tombol
 * Jeda/Lanjutkan/Hentikan, tapi menariknya turun berarti menutupi aplikasi
 * yang sedang diuji. Panel kecil yang mengambang ini memberi kendali yang sama
 * tanpa berpindah layar, dan bisa digeser ke mana saja bila menghalangi.
 *
 * Memakai jendela overlay biasa ({@code SYSTEM_ALERT_WINDOW} - "Tampilkan di
 * atas aplikasi lain"), bukan layanan aksesibilitas: izin aksesibilitas
 * memberi hak membaca isi layar aplikasi lain, jauh melebihi yang dibutuhkan
 * untuk dua tombol, dan Play Store memperlakukannya sebagai izin sensitif.
 *
 * Semua operasi jendela dijalankan di main thread - WindowManager menolak
 * dipanggil dari thread ticker milik service.
 */
public class OverlayControls {

    private static OverlayControls instance;

    public static synchronized OverlayControls get() {
        if (instance == null) instance = new OverlayControls();
        return instance;
    }

    private final Handler ui = new Handler(Looper.getMainLooper());

    private Context appCtx;
    private WindowManager wm;
    private View root;
    private ImageView btnPlayPause;
    private TextView readout;

    /** true selama layar aplikasi ini sendiri terlihat - panel disembunyikan
     *  supaya tidak menutupi UI-nya sendiri, lalu muncul lagi saat ditinggal. */
    private boolean hostVisible;
    private boolean wanted;

    private OverlayControls() {}

    /** Apakah izin "tampilkan di atas aplikasi lain" sudah diberikan. */
    public static boolean canDraw(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx);
    }

    /** Intent ke layar izin overlay untuk aplikasi ini. */
    public static Intent permissionIntent(Context ctx) {
        return new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                android.net.Uri.parse("package:" + ctx.getPackageName()));
    }

    // ------------------------------------------------------------ lifecycle

    /** Minta panel tampil (dipanggil service saat sesi mulai). */
    public void show(Context ctx) {
        appCtx = ctx.getApplicationContext();
        wanted = true;
        ui.post(this::sync);
    }

    /** Sembunyikan dan lepaskan panel (sesi berhenti / service mati). */
    public void hide() {
        wanted = false;
        ui.post(this::sync);
    }

    /**
     * Dipanggil {@link MainActivity} saat layar aplikasi ini muncul/hilang.
     * Panel hanya berguna saat aplikasi lain yang ada di depan.
     */
    public void setHostVisible(boolean visible) {
        hostVisible = visible;
        ui.post(this::sync);
    }

    private void sync() {
        boolean shouldShow = wanted && !hostVisible && appCtx != null && canDraw(appCtx);
        if (shouldShow && root == null) attach();
        else if (!shouldShow && root != null) detach();
        else if (root != null) refresh();
    }

    @SuppressLint("ClickableViewAccessibility")
    private void attach() {
        try {
            wm = (WindowManager) appCtx.getSystemService(Context.WINDOW_SERVICE);
            if (wm == null) return;

            root = buildPanel();

            int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                    : WindowManager.LayoutParams.TYPE_PHONE;
            WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    type,
                    // NOT_FOCUSABLE: panel tidak boleh mencuri fokus keyboard
                    // dari aplikasi yang sedang diuji di belakangnya. Tanpa
                    // FLAG_LAYOUT_NO_LIMITS, sistem menahan panel tetap di
                    // dalam layar - digeser terlalu jauh tidak membuatnya
                    // hilang di balik tepi.
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = Gravity.TOP | Gravity.START;
            lp.x = dp(12);
            lp.y = dp(120);
            makeDraggable(root, lp);
            // Teks angka jadi pegangan geser kedua: area kosong panel terlalu
            // sempit untuk dipegang, dan tombolnya sendiri harus tetap bisa
            // diketuk.
            if (readout != null) makeDraggable(readout, lp);

            wm.addView(root, lp);
            refresh();
        } catch (Exception e) {
            // Izin dicabut di tengah jalan, atau ROM menolak overlay.
            // Simulasi sendiri tidak boleh ikut gagal karenanya.
            root = null;
        }
    }

    private void detach() {
        try {
            if (wm != null && root != null) wm.removeView(root);
        } catch (Exception ignored) {
        } finally {
            root = null;
            btnPlayPause = null;
            readout = null;
        }
    }

    // --------------------------------------------------------------- tampilan

    private View buildPanel() {
        LinearLayout box = new LinearLayout(appCtx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setPadding(dp(10), dp(8), dp(12), dp(8));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6101418);          // gelap semi-transparan, terbaca di atas apa pun
        bg.setCornerRadius(dp(22));
        bg.setStroke(dp(1), 0x33FFFFFF);
        box.setBackground(bg);
        box.setElevation(dp(6));

        btnPlayPause = circleButton(R.drawable.ic_pause, 0xFF0A7AFF);
        btnPlayPause.setOnClickListener(v -> togglePlayPause());
        box.addView(btnPlayPause);

        ImageView stop = circleButton(R.drawable.ic_stop, 0xFFE5484D);
        stop.setOnClickListener(v -> {
            SimulationService.send(appCtx, SimulationService.ACTION_STOP);
            hide();
        });
        LinearLayout.LayoutParams stopLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        stopLp.setMarginStart(dp(8));
        box.addView(stop, stopLp);

        readout = new TextView(appCtx);
        readout.setTextColor(Color.WHITE);
        readout.setTextSize(12f);
        readout.setLineSpacing(0, 1.05f);
        LinearLayout.LayoutParams txtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        txtLp.setMarginStart(dp(10));
        box.addView(readout, txtLp);

        // Ketuk angkanya untuk kembali ke aplikasi - jalan pintas yang wajar
        // saat ingin melihat grafik penuh.
        readout.setOnClickListener(v -> {
            Intent open = new Intent(appCtx, MainActivity.class);
            open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                    | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            try { appCtx.startActivity(open); } catch (Exception ignored) { }
        });
        return box;
    }

    private ImageView circleButton(int iconRes, int tint) {
        ImageView iv = new ImageView(appCtx);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        iv.setPadding(dp(8), dp(8), dp(8), dp(8));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(tint);
        bg.setShape(GradientDrawable.OVAL);
        iv.setBackground(bg);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        return iv;
    }

    /**
     * Panel bisa digeser ke mana saja - posisinya sering menghalangi tombol
     * aplikasi yang sedang diuji, dan itu berbeda-beda tiap aplikasi.
     *
     * {@code handle} boleh view anak; yang dipindahkan selalu jendela root,
     * karena itu yang dikenal WindowManager.
     */
    @SuppressLint("ClickableViewAccessibility")
    private void makeDraggable(View handle, WindowManager.LayoutParams lp) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            private int startX, startY;
            private float touchX, touchY;
            private boolean dragging;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = lp.x; startY = lp.y;
                        touchX = e.getRawX(); touchY = e.getRawY();
                        dragging = false;
                        return false;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - touchX, dy = e.getRawY() - touchY;
                        // Ambang kecil supaya ketukan tombol tidak terbaca
                        // sebagai geseran dan sebaliknya.
                        if (!dragging && Math.hypot(dx, dy) < dp(6)) return false;
                        dragging = true;
                        lp.x = startX + (int) dx;
                        lp.y = startY + (int) dy;
                        try {
                            if (root != null) wm.updateViewLayout(root, lp);
                        } catch (Exception ignored) { }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        return dragging;
                }
                return false;
            }
        });
    }

    // ------------------------------------------------------------- isi panel

    private void togglePlayPause() {
        SimSession.State state = SimSession.get().getState();
        SimulationService.send(appCtx, state == SimSession.State.RUNNING
                ? SimulationService.ACTION_PAUSE : SimulationService.ACTION_START);
        ui.postDelayed(this::sync, 150);
    }

    /** Perbarui angka di panel. Dipanggil service tiap tick. */
    public void onTick() {
        if (root != null) ui.post(this::refresh);
    }

    private void refresh() {
        if (root == null) return;
        boolean running = SimSession.get().getState() == SimSession.State.RUNNING;
        if (btnPlayPause != null) {
            btnPlayPause.setImageResource(running ? R.drawable.ic_pause : R.drawable.ic_play);
        }
        if (readout == null) return;

        TrackSample s = SimulationService.lastSampleSnapshot();
        if (s == null) {
            readout.setText(running ? "Menyiapkan..." : "Dijeda");
            return;
        }
        int sec = (int) s.elapsedSec;
        com.alimoto.trailpulse.model.SimulationConfig cfg = SimSession.get().getConfig();
        if (cfg != null && cfg.isWorkout()) {
            readout.setText(String.format(Locale.US, "%02d:%02d:%02d  %d bpm%n%.0f kkal%n%s",
                    sec / 3600, (sec % 3600) / 60, sec % 60, s.heartRate, s.calories,
                    running ? s.phaseLabel(cfg.workout) : "dijeda"));
            return;
        }
        readout.setText(String.format(Locale.US, "%02d:%02d:%02d  %.2f km%n%s /km  %d langkah%n%d bpm  %s",
                sec / 3600, (sec % 3600) / 60, sec % 60,
                s.distanceM / 1000.0,
                pace(s.speedMs), s.steps,
                s.heartRate,
                running ? (s.moving ? "berjalan" : "berhenti") : "dijeda"));
    }

    /** Pace mm:ss/km - sama seperti yang dipakai layar Simulasi & Hasil. */
    private static String pace(double speedMs) {
        if (speedMs < 0.2) return "--:--";
        int p = (int) Math.round(1000.0 / speedMs);
        return String.format(Locale.US, "%d:%02d", p / 60, p % 60);
    }

    private int dp(float v) {
        float d = appCtx != null
                ? appCtx.getResources().getDisplayMetrics().density
                : 3f;
        return Math.round(v * d);
    }
}

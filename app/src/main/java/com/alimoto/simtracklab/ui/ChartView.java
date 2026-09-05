package com.alimoto.simtracklab.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Grafik garis multi-seri sederhana, digambar sendiri.
 *
 * Cukup untuk melihat bentuk data (HR, pace, elevasi) tanpa menambah
 * dependensi charting yang berat. Setiap seri punya sumbu-y sendiri yang
 * dinormalisasi, jadi tiga besaran dengan satuan berbeda tetap bisa
 * ditumpuk dan dibandingkan bentuknya.
 *
 * Seret jari di area grafik untuk "scrub": garis panduan vertikal muncul di
 * posisi sentuh, dan baris legenda di atas berganti dari rentang nilai
 * menjadi nilai persis di titik itu untuk tiap seri.
 */
public class ChartView extends View {

    public static class Series {
        public final String label;
        public final int color;
        public final List<Float> values = new ArrayList<>();
        public String unit = "";

        public Series(String label, int color) {
            this.label = label;
            this.color = color;
        }
    }

    private final List<Series> series = new ArrayList<>();
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint scrubPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    /** Latar balon waktu yang mengikuti jari saat scrub - lihat drawTimeBubble(). */
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    private int maxPoints = 900;
    private int gridColor = Color.parseColor("#22000000");
    private int labelColor = Color.parseColor("#99000000");

    /** Posisi seret jari, 0..1 sepanjang sumbu-x; null = tidak sedang di-scrub. */
    private Float scrubFraction = null;

    /** Rentang waktu yang diwakili seluruh seri saat ini (detik), dari titik
     *  pertama sampai titik terakhir - dipakai menggambar label jam:menit:detik
     *  di bawah grafik. 0 = jangan gambar sumbu waktu (mis. belum ada data). */
    private double durationSec = 0;

    public ChartView(Context c) { this(c, null); }

    public ChartView(Context c, @Nullable AttributeSet a) {
        super(c, a);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        gridPaint.setStrokeWidth(dp(1f));
        textPaint.setTextSize(dp(11f));
        fillPaint.setStyle(Paint.Style.FILL);
        bubblePaint.setStyle(Paint.Style.FILL);
        scrubPaint.setStyle(Paint.Style.STROKE);
        scrubPaint.setStrokeWidth(dp(1.5f));
        scrubPaint.setPathEffect(new DashPathEffect(new float[]{dp(6f), dp(4f)}, 0));
    }

    public void setThemeColors(int grid, int label) {
        this.gridColor = grid;
        this.labelColor = label;
        invalidate();
    }

    public void setSeries(List<Series> s) {
        series.clear();
        if (s != null) series.addAll(s);
        scrubFraction = null;
        invalidate();
    }

    /** Total durasi (detik) yang diwakili seri saat ini - panggil sebelum
     *  atau sesudah {@link #setSeries}, sebelum digambar keduanya sudah
     *  disatukan. Dipanggil ulang tiap kali seri bertambah panjang saat
     *  simulasi masih berjalan real-time, supaya label ujung kanan ikut maju. */
    public void setDurationSec(double sec) {
        this.durationSec = Math.max(0, sec);
        invalidate();
    }

    public void clear() {
        series.clear();
        scrubFraction = null;
        durationSec = 0;
        invalidate();
    }

    /** Batas jumlah titik yang digambar; data lebih panjang akan di-downsample. */
    public void setMaxPoints(int n) { this.maxPoints = Math.max(50, n); }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        boolean hasData = false;
        for (Series s : series) if (s.values.size() >= 2) { hasData = true; break; }
        if (!hasData) return false;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                updateScrub(event.getX());
                return true;
            case MotionEvent.ACTION_MOVE:
                updateScrub(event.getX());
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                scrubFraction = null;
                invalidate();
                return true;
            default:
                return false;
        }
    }

    private void updateScrub(float x) {
        float padL = dp(6), padR = dp(6);
        float w = getWidth() - padL - padR;
        if (w <= 0) return;
        scrubFraction = Math.max(0f, Math.min(1f, (x - padL) / w));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float padL = dp(6), padR = dp(6), padT = dp(18), padB = dp(20);
        float w = getWidth() - padL - padR;
        float h = getHeight() - padT - padB;
        if (w <= 0 || h <= 0) return;

        // textPaint dipakai ulang untuk legenda (rata kiri) DAN label sumbu
        // waktu di bawah (rata beda-beda per titik) - tanpa reset ini,
        // alignment sisa dari label waktu frame sebelumnya bikin legenda
        // frame berikutnya salah posisi.
        textPaint.setTextAlign(Paint.Align.LEFT);
        gridPaint.setColor(gridColor);
        for (int i = 0; i <= 4; i++) {
            float y = padT + h * i / 4f;
            canvas.drawLine(padL, y, padL + w, y, gridPaint);
        }

        if (series.isEmpty()) {
            textPaint.setColor(labelColor);
            canvas.drawText("Belum ada data", padL + dp(8), padT + h / 2, textPaint);
            return;
        }

        float legendX = padL + dp(2);
        for (Series s : series) {
            if (s.values.size() < 2) continue;

            float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
            for (float v : s.values) { if (v < min) min = v; if (v > max) max = v; }
            if (max - min < 1e-3f) { max = min + 1f; }
            float range = max - min;

            int n = s.values.size();
            int stride = Math.max(1, n / maxPoints);
            path.reset();
            boolean first = true;
            float xFirst = padL, xLast = padL;
            for (int i = 0; i < n; i += stride) {
                float x = padL + w * (i / (float) (n - 1));
                float y = padT + h - h * ((s.values.get(i) - min) / range);
                if (first) { path.moveTo(x, y); xFirst = x; first = false; }
                else path.lineTo(x, y);
                xLast = x;
            }

            Path fillPath = new Path(path);
            fillPath.lineTo(xLast, padT + h);
            fillPath.lineTo(xFirst, padT + h);
            fillPath.close();
            fillPaint.setShader(new LinearGradient(0, padT, 0, padT + h,
                    (s.color & 0x00FFFFFF) | 0x40000000,
                    (s.color & 0x00FFFFFF) | 0x00000000,
                    Shader.TileMode.CLAMP));
            canvas.drawPath(fillPath, fillPaint);

            linePaint.setColor(s.color);
            canvas.drawPath(path, linePaint);

            textPaint.setColor(s.color);
            String txt;
            if (scrubFraction != null) {
                int idx = Math.round(scrubFraction * (n - 1));
                idx = Math.max(0, Math.min(n - 1, idx));
                txt = String.format(Locale.US, "%s %.0f%s", s.label, s.values.get(idx), s.unit);
            } else {
                txt = String.format(Locale.US, "%s %.0f-%.0f%s", s.label, min, max, s.unit);
            }
            canvas.drawText(txt, legendX, dp(13), textPaint);
            legendX += textPaint.measureText(txt) + dp(12);

            if (scrubFraction != null) {
                int idx = Math.round(scrubFraction * (n - 1));
                idx = Math.max(0, Math.min(n - 1, idx));
                float dotX = padL + w * (idx / (float) (n - 1));
                float dotY = padT + h - h * ((s.values.get(idx) - min) / range);
                canvas.drawCircle(dotX, dotY, dp(3f), linePaint);
            }
        }

        if (scrubFraction != null) {
            scrubPaint.setColor(labelColor);
            float gx = padL + w * scrubFraction;
            canvas.drawLine(gx, padT, gx, padT + h, scrubPaint);
        }

        drawTimeAxis(canvas, padL, padT, w, h);
    }

    /**
     * Tanpa scrub: empat label jam:menit:detik tetap di bawah grafik (awal,
     * 1/3, 2/3, akhir) - gambaran umum rentang waktu sesi.
     *
     * Sedang di-scrub: diganti SATU popup yang mengikuti posisi jari persis
     * di bawah garis panduan vertikal, menunjukkan waktu TEPAT di titik yang
     * sedang disentuh - sinkron dengan legenda di atas yang juga berganti
     * dari rentang ke nilai persis saat scrub aktif.
     */
    private void drawTimeAxis(Canvas canvas, float padL, float padT, float w, float h) {
        if (durationSec <= 0) return;
        float y = padT + h + dp(14);

        if (scrubFraction != null) {
            float x = padL + w * scrubFraction;
            String label = hms(durationSec * scrubFraction);
            String pace = paceAtScrub();
            if (pace != null) label += "   " + pace + "/km";
            drawTimeBubble(canvas, x, y, label, padL, padL + w);
            return;
        }

        textPaint.setColor(labelColor);
        int ticks = 4;
        for (int i = 0; i < ticks; i++) {
            float frac = i / (float) (ticks - 1);
            float x = padL + w * frac;
            if (i == 0) textPaint.setTextAlign(Paint.Align.LEFT);
            else if (i == ticks - 1) textPaint.setTextAlign(Paint.Align.RIGHT);
            else textPaint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(hms(durationSec * frac), x, y, textPaint);
        }
        textPaint.setTextAlign(Paint.Align.LEFT);
    }

    /** Balon kecil berisi teks waktu, rata tengah ke {@code x} tapi dijepit
     *  supaya tidak terpotong keluar batas kiri/kanan area grafik saat jari
     *  mendekati salah satu ujung. */
    private void drawTimeBubble(Canvas canvas, float x, float y, String label, float minX, float maxX) {
        textPaint.setTextAlign(Paint.Align.LEFT);
        float textW = textPaint.measureText(label);
        float padX = dp(6), radius = dp(4);
        float bubbleW = textW + padX * 2;
        float left = Math.max(minX, Math.min(maxX - bubbleW, x - bubbleW / 2));
        float top = y - dp(12);
        float bottom = y + dp(3);

        bubblePaint.setColor(labelColor | 0xFF000000); // alpha dipaksa penuh - solid, bukan transparan
        canvas.drawRoundRect(left, top, left + bubbleW, bottom, radius, radius, bubblePaint);

        textPaint.setColor(Color.WHITE);
        canvas.drawText(label, left + padX, y, textPaint);
    }

    /**
     * Pace (menit:detik per km) di titik yang sedang di-scrub, dihitung dari
     * nilai seri "Kecepatan" (km/j) pada indeks yang sama - rumus sama
     * dengan {@code SimulateFragment.pace(speedMs)}, cuma sumbernya km/j
     * bukan m/s (3600/kmh setara 1000/speedMs untuk speedMs = kmh/3.6).
     *
     * ChartView murni generik (kumpulan seri label+angka), tapi kedua
     * pemanggil (SimulateFragment, ResultFragment) selalu memberi nama seri
     * kecepatan persis "Kecepatan" - dicari lewat nama itu apa adanya,
     * bukan menambah API baru cuma untuk satu turunan nilai.
     *
     * @return null bila seri "Kecepatan" tidak ada (bukan berarti diam)
     */
    private String paceAtScrub() {
        if (scrubFraction == null) return null;
        Series sp = null;
        for (Series s : series) if ("Kecepatan".equals(s.label)) { sp = s; break; }
        if (sp == null || sp.values.size() < 2) return null;

        int idx = Math.round(scrubFraction * (sp.values.size() - 1));
        idx = Math.max(0, Math.min(sp.values.size() - 1, idx));
        double kmh = sp.values.get(idx);
        if (kmh < 0.72) return "--:--"; // setara speedMs < 0.2, ambang "diam" yang sama dipakai di seluruh app

        int paceSec = (int) Math.round(3600.0 / kmh);
        return String.format(Locale.US, "%d:%02d", paceSec / 60, paceSec % 60);
    }

    private static String hms(double sec) {
        int t = (int) Math.round(sec);
        return String.format(Locale.US, "%02d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}

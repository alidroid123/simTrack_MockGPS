package com.alimoto.trailpulse.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.alimoto.trailpulse.model.Geo;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;

import java.util.Locale;

/**
 * Profil elevasi jalur: sumbu-x jarak tempuh (meter kumulatif), sumbu-y
 * ketinggian. Dipasang melayang di atas peta, jadi latarnya sengaja putih
 * semi-transparan supaya angkanya tetap terbaca di atas ubin peta apa pun.
 *
 * Beda dari {@link ChartView} yang menyebar titik rata per indeks: di sini
 * jarak antar titik geometri OSRM TIDAK seragam (satu segmen jalan lurus
 * bisa cuma dua titik untuk 300 m, sementara tikungan padat titik), jadi
 * posisi-x dihitung dari jarak haversine kumulatif. Kalau dipetakan per
 * indeks, tanjakan panjang akan terlihat sependek tikungan pendek.
 */
public class ElevationProfileView extends View {

    /** Warna yang sama dengan seri "Elevasi" di ChartView, biar satu bahasa. */
    private static final int LINE_COLOR = 0xFF2E9E5B;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF bgRect = new RectF();

    private float[] dist;      // meter kumulatif dari titik awal
    private float[] elev;      // meter di atas permukaan laut
    private float minEle, maxEle, totalDist, ascentM;

    public ElevationProfileView(Context c) { this(c, null); }

    public ElevationProfileView(Context c, @Nullable AttributeSet a) {
        super(c, a);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
        linePaint.setColor(LINE_COLOR);
        fillPaint.setStyle(Paint.Style.FILL);
        bgPaint.setStyle(Paint.Style.FILL);
        // Latar kartu & teks mengikuti tema terang/gelap.
        int surface = attrColor(c, com.google.android.material.R.attr.colorSurface);
        int onSurface = attrColor(c, com.google.android.material.R.attr.colorOnSurface);
        bgPaint.setColor((surface & 0x00FFFFFF) | 0xF2000000);
        gridPaint.setStrokeWidth(dp(1f));
        gridPaint.setColor((onSurface & 0x00FFFFFF) | 0x1A000000);
        textPaint.setTextSize(dp(10.5f));
        textPaint.setColor((onSurface & 0x00FFFFFF) | 0xCC000000);
        setVisibility(GONE);
    }

    private static int attrColor(Context c, int attr) {
        android.util.TypedValue tv = new android.util.TypedValue();
        c.getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    /** Isi profil dari geometri rute. Rute kosong/pendek menyembunyikan view. */
    public void setRoute(Route r) {
        if (r == null || r.geometry == null || r.geometry.size() < 2) {
            clear();
            return;
        }
        int n = r.geometry.size();
        dist = new float[n];
        elev = new float[n];
        double acc = 0;
        minEle = Float.MAX_VALUE;
        maxEle = -Float.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            RoutePoint p = r.geometry.get(i);
            if (i > 0) {
                RoutePoint q = r.geometry.get(i - 1);
                acc += Geo.haversineMeters(q.lat, q.lon, p.lat, p.lon);
            }
            dist[i] = (float) acc;
            elev[i] = (float) p.elevationM;
            if (elev[i] < minEle) minEle = elev[i];
            if (elev[i] > maxEle) maxEle = elev[i];
        }
        totalDist = dist[n - 1];
        ascentM = (float) r.ascentM;
        if (totalDist <= 0) { clear(); return; }
        setVisibility(VISIBLE);
        invalidate();
    }

    public void clear() {
        dist = null;
        elev = null;
        setVisibility(GONE);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (dist == null || elev == null || dist.length < 2) return;

        float radius = dp(12);
        bgRect.set(0, 0, getWidth(), getHeight());
        canvas.drawRoundRect(bgRect, radius, radius, bgPaint);

        float padL = dp(10), padR = dp(10), padT = dp(16), padB = dp(8);
        float w = getWidth() - padL - padR;
        float h = getHeight() - padT - padB;
        if (w <= 0 || h <= 0) return;

        float range = maxEle - minEle;
        if (range < 1f) range = 1f;   // jalur datar tetap perlu garis di tengah

        for (int i = 0; i <= 2; i++) {
            float y = padT + h * i / 2f;
            canvas.drawLine(padL, y, padL + w, y, gridPaint);
        }

        // Jalur bisa berisi ribuan titik; menggambar semuanya tidak menambah
        // detail yang terlihat pada lebar layar sekitar 1000 px.
        int n = dist.length;
        int stride = Math.max(1, n / 600);
        path.reset();
        float xFirst = padL, xLast = padL;
        boolean first = true;
        for (int i = 0; i < n; i += stride) {
            float x = padL + w * (dist[i] / totalDist);
            float y = padT + h - h * ((elev[i] - minEle) / range);
            if (first) { path.moveTo(x, y); xFirst = x; first = false; }
            else path.lineTo(x, y);
            xLast = x;
        }
        // Titik terakhir selalu ikut, supaya profil benar-benar penuh selebar view.
        float xEnd = padL + w;
        float yEnd = padT + h - h * ((elev[n - 1] - minEle) / range);
        path.lineTo(xEnd, yEnd);
        xLast = xEnd;

        Path fill = new Path(path);
        fill.lineTo(xLast, padT + h);
        fill.lineTo(xFirst, padT + h);
        fill.close();
        fillPaint.setShader(new LinearGradient(0, padT, 0, padT + h,
                (LINE_COLOR & 0x00FFFFFF) | 0x59000000,
                (LINE_COLOR & 0x00FFFFFF) | 0x0D000000,
                Shader.TileMode.CLAMP));
        canvas.drawPath(fill, fillPaint);
        canvas.drawPath(path, linePaint);

        String left = String.format(Locale.US, "Elevasi %.0f-%.0f m", minEle, maxEle);
        String right = String.format(Locale.US, "%.2f km   naik %.0f m", totalDist / 1000.0, ascentM);
        canvas.drawText(left, padL, dp(11.5f), textPaint);
        canvas.drawText(right, getWidth() - padR - textPaint.measureText(right), dp(11.5f), textPaint);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }
}

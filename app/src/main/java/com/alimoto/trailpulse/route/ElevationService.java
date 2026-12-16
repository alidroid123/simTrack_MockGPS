package com.alimoto.trailpulse.route;

import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Elevasi asli rute dari DEM, dicoba berurutan dari yang paling akurat:
 *
 *  1. Copernicus GLO-30 (~30 m, akurasi vertikal terbaik di antara DEM global
 *     gratis) - dibaca langsung dari berkas resminya di AWS Open Data
 *     ({@link CopernicusDem}). Tanpa key, tanpa kuota.
 *  2. Cadangan 1: OpenTopoData publik, SRTM 30 m (titik kosong diisi
 *     Mapzen ~30 m). Tanpa key; maks. 100 titik/permintaan, 1 permintaan/dtk,
 *     1000 permintaan/hari.
 *  3. Cadangan 2: Open-Meteo, Copernicus GLO-90 (90 m). Tanpa key.
 *
 * Dipanggil HANYA saat "Pakai jalur ini" ditekan (bukan tiap jalur berubah),
 * supaya hemat panggilan. Hasilnya dihaluskan sedikit: DEM adalah permukaan
 * (atap, pohon) dan kasar untuk jalanan kota - tanpa penghalusan gradien per
 * titik bisa melonjak ke puluhan persen.
 */
public class ElevationService {

    private static final int BATCH = 100;
    private static final String OPEN_TOPO = "https://api.opentopodata.org/v1/srtm30m,mapzen";
    private static final String OPEN_METEO = "https://api.open-meteo.com/v1/elevation";
    private static final int TIMEOUT_MS = 15000;
    /**
     * Batas waktu TOTAL langkah Copernicus. Satu ubin internal ~3 MB, dan
     * S3 us-west dari Indonesia kadang cuma ~7 KB/dtk - tanpa batas ini
     * langkah pertama bisa berjalan belasan menit dan cadangan (yang menjawab
     * dalam ~1 dtk) tidak pernah dicoba. Lewat batas -> pindah ke SRTM 30 m;
     * unduhan ubin yang sudah setengah jalan disimpan dan dilanjutkan di
     * percobaan berikutnya.
     */
    private static final long COPERNICUS_BUDGET_MS = 20000;
    /** jarak antar titik geometri setelah dipadatkan (untuk GLO-30) */
    private static final double DENSE_SPACING_M = 20;
    private static long lastOpenTopoCallMs = 0;

    /** Sumber yang dipakai pada pemanggilan {@link #resolve} terakhir. */
    private String source = "";

    public String getSource() { return source; }

    /** Pesan status singkat selama {@link #resolve} berjalan (dipanggil dari thread latar). */
    public interface StatusListener { void onStatus(String message); }

    private StatusListener listener;

    public ElevationService setStatusListener(StatusListener l) {
        this.listener = l;
        return this;
    }

    private long lastStatusMs = 0;

    private void status(String msg, boolean throttle) {
        if (listener == null) return;
        long now = System.currentTimeMillis();
        if (throttle && now - lastStatusMs < 300) return;
        lastStatusMs = now;
        listener.onStatus(msg);
    }

    /**
     * Isi elevasi seluruh geometri rute dari sumber paling akurat yang
     * berhasil dihubungi. Gagal semua -> IOException (elevasi lama tetap).
     */
    public void resolve(Route route) throws IOException {
        if (route == null || route.geometry.size() < 2) return;
        IOException last = null;
        try {
            status("Mengambil elevasi asli (Copernicus 30 m)...", false);
            resolveCopernicus30(route, System.currentTimeMillis() + COPERNICUS_BUDGET_MS);
            source = "Copernicus GLO-30 (30 m)";
            return;
        } catch (IOException e) { last = e; }
        try {
            status("Copernicus lambat/gagal (" + last.getMessage() + ").\nMencoba SRTM 30 m (OpenTopoData)...", false);
            resolveSampled(route, true);
            source = "SRTM 30 m (OpenTopoData)";
            return;
        } catch (IOException e) { last = e; }
        try {
            status("SRTM gagal (" + last.getMessage() + ").\nMencoba Copernicus 90 m (Open-Meteo)...", false);
            resolveSampled(route, false);
            source = "Copernicus GLO-90 (Open-Meteo)";
            return;
        } catch (IOException e) { last = e; }
        throw new IOException("Semua sumber elevasi gagal: " + last.getMessage(), last);
    }

    // -------------------------------------------------- 1. Copernicus GLO-30

    private void resolveCopernicus30(Route route, long deadlineMs) throws IOException {
        List<RoutePoint> dense = densify(route.geometry, DENSE_SPACING_M);
        double[] ele = new double[dense.size()];
        CopernicusDem.Progress progress = (done, total) -> status(String.format(Locale.US,
                "Mengunduh data elevasi Copernicus 30 m: %.1f / %.1f MB...",
                done / 1048576.0, total / 1048576.0), true);
        for (int i = 0; i < dense.size(); i++) {
            RoutePoint p = dense.get(i);
            double e = CopernicusDem.elevation(p.lat, p.lon, deadlineMs, progress);
            ele[i] = Double.isNaN(e) ? 0 : e;            // ubin laut tidak diterbitkan
        }
        // Simpan ke salinan dulu: kalau ada yang gagal di tengah, rute asli utuh.
        for (int i = 0; i < dense.size(); i++) dense.get(i).elevationM = ele[i];
        route.geometry.clear();
        route.geometry.addAll(dense);
        route.recompute();
        smoothByDistance(route.geometry, 25);
        route.elevationResolved = true;
        route.recompute();
    }

    /** Sisipkan titik antara supaya bukit di antara dua titik jauh tidak hilang. */
    private static List<RoutePoint> densify(List<RoutePoint> geo, double spacingM) {
        List<RoutePoint> out = new ArrayList<>(geo.size() * 2);
        for (int i = 0; i < geo.size(); i++) {
            RoutePoint a = geo.get(i);
            out.add(new RoutePoint(a.lat, a.lon, a.elevationM));
            if (i == geo.size() - 1) break;
            RoutePoint b = geo.get(i + 1);
            double d = com.alimoto.trailpulse.model.Geo.haversineMeters(a.lat, a.lon, b.lat, b.lon);
            int n = (int) Math.floor(d / spacingM);
            for (int k = 1; k < n; k++) {
                double t = k / (double) n;
                out.add(new RoutePoint(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t,
                        a.elevationM + (b.elevationM - a.elevationM) * t));
            }
        }
        return out;
    }

    // ---------------------------------- 2 & 3. API titik (OpenTopo / Open-Meteo)

    private void resolveSampled(Route route, boolean openTopo) throws IOException {
        List<RoutePoint> geo = route.geometry;
        // titik sampel setiap ~30-60 m, maksimal 300 titik (= 3 permintaan)
        double spacing = Math.max(openTopo ? 30.0 : 60.0, route.totalDistanceM / 300.0);
        List<Integer> idx = new ArrayList<>();
        double nextAt = 0;
        for (int i = 0; i < geo.size(); i++) {
            if (geo.get(i).cumulativeM >= nextAt || i == geo.size() - 1) {
                idx.add(i);
                nextAt = geo.get(i).cumulativeM + spacing;
            }
        }
        if (idx.isEmpty()) return;

        double[] sampled = new double[idx.size()];
        for (int start = 0; start < idx.size(); start += BATCH) {
            int end = Math.min(idx.size(), start + BATCH);
            double[] part = openTopo ? fetchOpenTopo(geo, idx, start, end)
                                     : fetchOpenMeteo(geo, idx, start, end);
            System.arraycopy(part, 0, sampled, start, end - start);
        }

        // interpolasi kembali ke seluruh geometri
        for (int s = 0; s < idx.size(); s++) geo.get(idx.get(s)).elevationM = sampled[s];
        for (int s = 0; s < idx.size() - 1; s++) {
            int a = idx.get(s), b = idx.get(s + 1);
            double ea = sampled[s], eb = sampled[s + 1];
            for (int i = a + 1; i < b; i++) {
                double t = (i - a) / (double) (b - a);
                geo.get(i).elevationM = ea + (eb - ea) * t;
            }
        }
        for (int i = idx.get(idx.size() - 1) + 1; i < geo.size(); i++) {
            geo.get(i).elevationM = sampled[idx.size() - 1];
        }
        smoothByDistance(geo, openTopo ? 40 : 90);
        route.elevationResolved = true;
        route.recompute();
    }

    private double[] fetchOpenTopo(List<RoutePoint> geo, List<Integer> idx, int start, int end)
            throws IOException {
        StringBuilder loc = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) loc.append('|');
            RoutePoint p = geo.get(idx.get(i));
            loc.append(String.format(Locale.US, "%.6f,%.6f", p.lat, p.lon));
        }
        // batas API publik: 1 permintaan per detik
        synchronized (ElevationService.class) {
            long wait = lastOpenTopoCallMs + 1100 - System.currentTimeMillis();
            if (wait > 0) {
                try { Thread.sleep(wait); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Dibatalkan.");
                }
            }
            lastOpenTopoCallMs = System.currentTimeMillis();
        }
        String body = Http.get(OPEN_TOPO + "?locations=" + loc + "&interpolation=bilinear", TIMEOUT_MS);
        double[] out = new double[end - start];
        try {
            JSONObject root = new JSONObject(body);
            if (!"OK".equals(root.optString("status"))) {
                throw new IOException("OpenTopoData: " + root.optString("error", root.optString("status")));
            }
            JSONArray res = root.getJSONArray("results");
            for (int i = 0; i < out.length; i++) {
                JSONObject r = res.getJSONObject(i);
                out[i] = r.isNull("elevation") ? 0 : r.getDouble("elevation");
            }
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("Balasan OpenTopoData tidak valid.", e);
        }
        return out;
    }

    private double[] fetchOpenMeteo(List<RoutePoint> geo, List<Integer> idx, int start, int end)
            throws IOException {
        StringBuilder lats = new StringBuilder(), lons = new StringBuilder();
        for (int i = start; i < end; i++) {
            if (i > start) { lats.append(','); lons.append(','); }
            RoutePoint p = geo.get(idx.get(i));
            lats.append(String.format(Locale.US, "%.5f", p.lat));
            lons.append(String.format(Locale.US, "%.5f", p.lon));
        }
        String body = Http.get(OPEN_METEO + "?latitude=" + lats + "&longitude=" + lons, TIMEOUT_MS);
        JSONArray arr;
        try {
            arr = new JSONObject(body).optJSONArray("elevation");
        } catch (Exception e) {
            throw new IOException("Balasan elevasi tidak valid.", e);
        }
        if (arr == null) throw new IOException("Balasan elevasi tidak berisi field 'elevation'.");
        double[] out = new double[end - start];
        for (int i = 0; i < out.length && i < arr.length(); i++) out[i] = arr.optDouble(i, 0);
        return out;
    }

    /** Rata-rata bergerak dalam jendela ±halfWindowM sepanjang jalur. */
    private static void smoothByDistance(List<RoutePoint> geo, double halfWindowM) {
        int n = geo.size();
        if (n < 3) return;
        double[] out = new double[n];
        int a = 0, b = 0;
        double sum = 0;
        for (int i = 0; i < n; i++) {
            double c = geo.get(i).cumulativeM;
            while (b < n && geo.get(b).cumulativeM <= c + halfWindowM) sum += geo.get(b++).elevationM;
            while (geo.get(a).cumulativeM < c - halfWindowM) sum -= geo.get(a++).elevationM;
            out[i] = sum / (b - a);
        }
        for (int i = 0; i < n; i++) geo.get(i).elevationM = out[i];
    }

    /**
     * Bila jaringan tidak tersedia: profil elevasi sintetis yang tetap masuk
     * akal.
     *
     * Dulu rumus ini memakai jarak KUMULATIF SEPANJANG JALUR
     * ({@code p.cumulativeM}) sebagai masukan gelombangnya. Titik pertama
     * rute mana pun selalu punya cumulativeM = 0, dan karena {@code seed}
     * selalu dikirim nilai tetap (42) dari semua pemanggil, fasenya juga
     * selalu sama persis - jadi titik awal jalur APA PUN, DI MANA PUN,
     * selalu mendarat di angka yang sama (~14 m, kebetulan dekat titik
     * terendah gelombangnya). Ganti/tempel-ulang jalur sama sekali tidak
     * mengubahnya karena elevasi tidak pernah benar-benar terikat ke lokasi
     * geografisnya.
     *
     * Sekarang masukannya koordinat GEOGRAFIS ABSOLUT (lat/lon, diproyeksi
     * ke meter secara ekuirektangular) - titik yang sama di peta selalu
     * mendapat elevasi yang sama (konsisten walau jalur ke sana diubah),
     * dan lokasi berbeda wajar mendapat elevasi awal yang berbeda pula.
     */
    public static void synthesizeElevation(Route route, double baseM, double amplitudeM, long seed) {
        java.util.Random r = new java.util.Random(seed);
        double phase1 = r.nextDouble() * Math.PI * 2;
        double phase2 = r.nextDouble() * Math.PI * 2;
        for (RoutePoint p : route.geometry) {
            // Proyeksi ekuirektangular ke meter absolut (bukan relatif ke
            // rute) - lon perlu dikoreksi cos(lat) karena jarak 1 derajat
            // bujur menyempit mendekati kutub.
            double x = p.lon * 111320.0 * Math.cos(Math.toRadians(p.lat));
            double y = p.lat * 111320.0;
            double u = (x + y) * 0.70710678;
            double v = (x - y) * 0.70710678;
            p.elevationM = baseM
                    + amplitudeM * Math.sin(u / 800.0 + phase1)
                    + amplitudeM * 0.35 * Math.sin(v / 210.0 + phase2);
        }
        smooth(route.geometry, 3);
        route.elevationResolved = false;
        route.recompute();
    }

    /** Rata-rata bergerak sederhana pada elevasi. */
    private static void smooth(List<RoutePoint> geo, int window) {
        if (geo.size() < window * 2 + 1) return;
        double[] out = new double[geo.size()];
        for (int i = 0; i < geo.size(); i++) {
            int a = Math.max(0, i - window), b = Math.min(geo.size() - 1, i + window);
            double sum = 0;
            for (int k = a; k <= b; k++) sum += geo.get(k).elevationM;
            out[i] = sum / (b - a + 1);
        }
        for (int i = 0; i < geo.size(); i++) geo.get(i).elevationM = out[i];
    }
}

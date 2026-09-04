package com.alimoto.simtracklab.route;

import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.RoutePoint;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Ambil elevasi dari Open-Meteo Elevation API (gratis, tanpa API key, berbasis
 * DEM Copernicus 90 m). Batas ~100 koordinat per permintaan.
 *
 * Elevasi mentah DEM kasar untuk jalanan kota, jadi hasilnya dihaluskan dulu.
 * Tanpa itu, gradien per titik bisa melonjak ke puluhan persen dan pace hasil
 * simulasi akan terlihat aneh.
 */
public class ElevationService {

    private static final int BATCH = 100;
    private String baseUrl = "https://api.open-meteo.com/v1/elevation";
    private int timeoutMs = 20000;

    public void setBaseUrl(String url) {
        if (url != null && !url.trim().isEmpty()) baseUrl = url.trim();
    }

    /**
     * Isi elevasi seluruh geometri rute. Untuk hemat kuota, hanya sebagian
     * titik yang di-query lalu sisanya diinterpolasi.
     */
    public void resolve(Route route) throws IOException {
        if (route == null || route.geometry.size() < 2) return;
        List<RoutePoint> geo = route.geometry;

        // pilih titik sampel setiap ~60 m, maksimal 300 titik
        double spacing = Math.max(60.0, route.totalDistanceM / 300.0);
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
            StringBuilder lats = new StringBuilder(), lons = new StringBuilder();
            for (int i = start; i < end; i++) {
                if (i > start) { lats.append(','); lons.append(','); }
                RoutePoint p = geo.get(idx.get(i));
                lats.append(String.format(Locale.US, "%.5f", p.lat));
                lons.append(String.format(Locale.US, "%.5f", p.lon));
            }
            String url = baseUrl + "?latitude=" + lats + "&longitude=" + lons;
            String body = Http.get(url, timeoutMs);
            JSONArray arr;
            try {
                arr = new JSONObject(body).optJSONArray("elevation");
            } catch (Exception e) {
                throw new IOException("Balasan elevasi tidak valid.", e);
            }
            if (arr == null) throw new IOException("Balasan elevasi tidak berisi field 'elevation'.");
            for (int i = start; i < end && (i - start) < arr.length(); i++) {
                sampled[i] = arr.optDouble(i - start, 0);
            }
        }

        // interpolasi kembali ke seluruh geometri
        for (int s = 0; s < idx.size(); s++) {
            int gi = idx.get(s);
            geo.get(gi).elevationM = sampled[s];
        }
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

        smooth(geo, 5);
        route.elevationResolved = true;
        route.recompute();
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

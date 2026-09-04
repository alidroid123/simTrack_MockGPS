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
 * Snap-to-road memakai OSRM (Open Source Routing Machine).
 *
 * Server demo publik router.project-osrm.org gratis tanpa API key, tetapi
 * dibatasi rate-nya dan tidak untuk produksi. Untuk pemakaian serius,
 * jalankan OSRM sendiri lalu ganti {@link #baseUrl}.
 */
public class OsrmRouteService {

    public enum Profile {
        FOOT("foot"), BIKE("bike"), CAR("driving");
        public final String slug;
        Profile(String slug) { this.slug = slug; }
    }

    private String baseUrl = "https://router.project-osrm.org";
    private int timeoutMs = 20000;

    public void setBaseUrl(String url) {
        if (url != null && !url.trim().isEmpty()) this.baseUrl = url.trim().replaceAll("/+$", "");
    }

    public String getBaseUrl() { return baseUrl; }

    public void setTimeoutMs(int ms) { this.timeoutMs = ms; }

    /**
     * Sambungkan waypoint mengikuti jaringan jalan.
     *
     * @throws IOException bila jaringan gagal atau OSRM tidak menemukan rute
     */
    public Route buildRoute(List<RoutePoint> waypoints, Profile profile) throws IOException {
        if (waypoints == null || waypoints.size() < 2) {
            throw new IOException("Butuh minimal 2 titik untuk membuat rute.");
        }
        StringBuilder coords = new StringBuilder();
        for (int i = 0; i < waypoints.size(); i++) {
            RoutePoint p = waypoints.get(i);
            if (i > 0) coords.append(';');
            coords.append(String.format(Locale.US, "%.6f,%.6f", p.lon, p.lat));
        }

        String url = baseUrl + "/route/v1/" + profile.slug + "/" + coords
                + "?overview=full&geometries=polyline6&steps=false&annotations=false";

        String body = Http.get(url, timeoutMs);
        JSONObject root = toJson(body);
        String code = root.optString("code", "");
        if (!"Ok".equalsIgnoreCase(code)) {
            throw new IOException("OSRM menolak permintaan: " + code
                    + " - " + root.optString("message", "tanpa keterangan"));
        }
        JSONArray routes = root.optJSONArray("routes");
        if (routes == null || routes.length() == 0) throw new IOException("OSRM tidak mengembalikan rute.");

        JSONObject first = routes.optJSONObject(0);
        String geometry = first != null ? first.optString("geometry", "") : "";
        List<RoutePoint> pts = PolylineDecoder.decode(geometry, 6);
        if (pts.size() < 2) throw new IOException("Geometri rute kosong.");

        Route route = new Route();
        route.name = "Rute snap-to-road";
        route.snappedToRoads = true;
        route.waypoints = new ArrayList<>(waypoints);
        route.geometry = densify(pts, 12.0);
        route.recompute();
        return route;
    }

    /** Rute cadangan bila OSRM tak terjangkau: sambung lurus antar waypoint. */
    public static Route straightLineRoute(List<RoutePoint> waypoints) {
        Route route = new Route();
        route.name = "Rute garis lurus";
        route.snappedToRoads = false;
        route.waypoints = new ArrayList<>(waypoints);
        route.geometry = densify(waypoints, 12.0);
        route.recompute();
        return route;
    }

    /**
     * Tempelkan sebuah coretan bebas (titik-titik yang diikuti jari di layar)
     * ke jaringan jalan lewat OSRM Map Matching API.
     *
     * Berbeda dari {@link #buildRoute}, yang mencari rute terpendek antar
     * waypoint, endpoint /match ini mencocokkan *bentuk* jalur yang diberikan
     * ke jalan terdekat - itu sebabnya coretan tangan yang berkelok tetap
     * mengikuti kelokannya, bukan dipotong jadi jalur terpendek.
     *
     * @throws IOException bila jaringan gagal atau tak ada jalan yang cocok
     *         dengan coretannya (mis. coretan di tengah area tanpa jalan)
     */
    public Route matchToRoads(List<RoutePoint> tracePoints, Profile profile) throws IOException {
        if (tracePoints == null || tracePoints.size() < 2) {
            throw new IOException("Butuh minimal 2 titik untuk menempelkan coretan ke jalan.");
        }
        return matchToRoads(tracePoints, profile, MAX_MATCH_POINTS);
    }

    /**
     * Server demo publik membatasi jumlah titik per permintaan /match lebih
     * ketat daripada MAX_MATCH_POINTS (kode "TooBig"/"TooManyCoordinates"
     * tergantung versi OSRM) - terutama untuk coretan panjang yang sekarang
     * bisa digambar utuh tanpa terganggu peta ikut bergeser. Alih-alih
     * langsung menyerah ke garis lurus, coba lagi dengan titik yang
     * dipangkas separuh sampai server menerima atau batas bawah tercapai.
     */
    private Route matchToRoads(List<RoutePoint> tracePoints, Profile profile, int maxPoints) throws IOException {
        List<RoutePoint> pts = decimateForMatch(tracePoints, maxPoints);

        StringBuilder coords = new StringBuilder();
        StringBuilder radiuses = new StringBuilder();
        for (int i = 0; i < pts.size(); i++) {
            RoutePoint p = pts.get(i);
            if (i > 0) { coords.append(';'); radiuses.append(';'); }
            coords.append(String.format(Locale.US, "%.6f,%.6f", p.lon, p.lat));
            // Radius toleransi per titik: coretan jari tidak setepat GPS asli,
            // jadi longgar dibanding radius default OSRM.
            radiuses.append(MATCH_RADIUS_M);
        }

        String url = baseUrl + "/match/v1/" + profile.slug + "/" + coords
                + "?geometries=polyline6&overview=full&radiuses=" + radiuses;

        String body = Http.get(url, timeoutMs);
        JSONObject root = toJson(body);
        String code = root.optString("code", "");
        if (!"Ok".equalsIgnoreCase(code)) {
            if (code.toLowerCase(Locale.US).contains("too") && maxPoints > MIN_MATCH_POINTS) {
                return matchToRoads(tracePoints, profile, Math.max(MIN_MATCH_POINTS, maxPoints / 2));
            }
            throw new IOException("OSRM map-matching menolak permintaan: " + code
                    + " - " + root.optString("message", "tanpa keterangan"));
        }
        JSONArray matchings = root.optJSONArray("matchings");
        if (matchings == null || matchings.length() == 0) {
            throw new IOException("Tidak ada jalan yang cocok dengan coretan ini.");
        }

        JSONObject best = null;
        double bestConf = -1;
        for (int i = 0; i < matchings.length(); i++) {
            JSONObject m = matchings.optJSONObject(i);
            double c = m != null ? m.optDouble("confidence", 0) : 0;
            if (m != null && c > bestConf) { best = m; bestConf = c; }
        }
        String geometry = best != null ? best.optString("geometry", "") : "";
        List<RoutePoint> geo = PolylineDecoder.decode(geometry, 6);
        if (geo.size() < 2) throw new IOException("Geometri hasil map-matching kosong.");

        Route route = new Route();
        route.name = "Rute gambar bebas";
        route.snappedToRoads = true;
        route.waypoints = new ArrayList<>(pts);
        route.geometry = densify(geo, 12.0);
        route.recompute();
        return route;
    }

    private static final int MAX_MATCH_POINTS = 100;
    private static final int MIN_MATCH_POINTS = 15;
    private static final int MATCH_RADIUS_M = 25;

    /** Ambil sample seragam supaya jumlah titik tidak melebihi batas praktis OSRM /match. */
    private static List<RoutePoint> decimateForMatch(List<RoutePoint> src, int maxPoints) {
        if (src.size() <= maxPoints) return src;
        List<RoutePoint> out = new ArrayList<>(maxPoints);
        double step = (src.size() - 1) / (double) (maxPoints - 1);
        for (int i = 0; i < maxPoints; i++) {
            out.add(src.get((int) Math.round(i * step)));
        }
        return out;
    }

    /**
     * Sisipkan titik antara supaya jarak antar simpul rapat & seragam.
     * Simulasi butuh geometri padat agar interpolasi posisi tidak "melompat".
     */
    public static List<RoutePoint> densify(List<RoutePoint> src, double spacingM) {
        List<RoutePoint> out = new ArrayList<>();
        if (src == null || src.isEmpty()) return out;
        out.add(new RoutePoint(src.get(0).lat, src.get(0).lon, src.get(0).elevationM));
        for (int i = 1; i < src.size(); i++) {
            RoutePoint a = src.get(i - 1), b = src.get(i);
            double d = com.alimoto.simtracklab.model.Geo.haversineMeters(a.lat, a.lon, b.lat, b.lon);
            int steps = (int) Math.max(1, Math.floor(d / spacingM));
            for (int k = 1; k <= steps; k++) {
                double t = k / (double) steps;
                double[] ll = com.alimoto.simtracklab.model.Geo.interpolate(a.lat, a.lon, b.lat, b.lon, t);
                double ele = a.elevationM + (b.elevationM - a.elevationM) * t;
                out.add(new RoutePoint(ll[0], ll[1], ele));
            }
        }
        return out;
    }

    private static JSONObject toJson(String body) throws IOException {
        try {
            return new JSONObject(body);
        } catch (Exception e) {
            throw new IOException("Balasan OSRM bukan JSON yang valid.", e);
        }
    }
}

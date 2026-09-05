package com.alimoto.simtracklab.route;

import android.net.Uri;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Mengekstrak titik lat/lon dari teks yang dibagikan lewat tombol "Bagikan"
 * Google Maps (atau aplikasi peta lain dengan format URL serupa).
 *
 * Tiga bentuk URL yang ditangani, sesuai urutan pengecekan:
 *  1. Format modern {@code /maps/dir/?api=1&origin=..&destination=..&waypoints=..}
 *  2. Format lama {@code /maps/dir/<segmen>/<segmen>/.../@lat,lng,zoom} - tiap
 *     segmen di antara "/dir/" adalah "lat,lng" ATAU nama tempat; nama tempat
 *     dilewati (belum ada geocoding di aplikasi ini).
 *  3. Format sangat lama {@code ?saddr=..&daddr=..}
 *
 * Tautan pendek (maps.app.goo.gl, goo.gl/maps) tidak memuat koordinat sama
 * sekali - cuma header Location dari respons redirect-nya yang memuat URL
 * panjang di atas, jadi diresolusi dulu lewat {@link Http#resolveRedirect}.
 */
public final class GoogleMapsRouteParser {

    private GoogleMapsRouteParser() {}

    private static final Pattern URL_PATTERN = Pattern.compile("https?://\\S+");
    /** Persis "lat,lon" - dua angka desimal, tidak lebih tidak kurang, supaya
     *  segmen kamera "@lat,lng,zoom" (tiga bagian) tidak ikut kepetik. */
    private static final Pattern COORD_PATTERN = Pattern.compile("^-?\\d{1,3}(?:\\.\\d+)?,-?\\d{1,3}(?:\\.\\d+)?$");
    private static final int REDIRECT_TIMEOUT_MS = 8000;

    /**
     * @param sharedText isi EXTRA_TEXT dari intent ACTION_SEND
     * @return titik-titik yang berhasil diekstrak, berurutan sesuai rute
     *         (kosong bila tidak ada URL atau tidak ada koordinat yang cocok)
     * @throws IOException hanya bila tautan pendek gagal diresolusi
     *         (mis. tidak ada koneksi internet) - beda dari "tidak ketemu
     *         koordinat", yang bukan kegagalan jaringan sehingga cukup
     *         kembalikan daftar kosong.
     */
    public static List<double[]> extractPoints(String sharedText) throws IOException {
        String url = firstUrl(sharedText);
        if (url == null) return new ArrayList<>();

        String resolved = url;
        String host = hostOf(url);
        if (isShortHost(host)) {
            resolved = Http.resolveRedirect(url, 5, REDIRECT_TIMEOUT_MS);
        }
        return pointsFromUrl(resolved);
    }

    private static String firstUrl(String text) {
        if (text == null) return null;
        Matcher m = URL_PATTERN.matcher(text);
        return m.find() ? m.group() : null;
    }

    private static String hostOf(String url) {
        try {
            return Uri.parse(url).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    private static boolean isShortHost(String host) {
        return "maps.app.goo.gl".equalsIgnoreCase(host) || "goo.gl".equalsIgnoreCase(host);
    }

    private static List<double[]> pointsFromUrl(String url) {
        Uri u;
        try {
            u = Uri.parse(url);
        } catch (Exception e) {
            return new ArrayList<>();
        }

        List<double[]> pts = new ArrayList<>();

        // 1) /maps/dir/?api=1&origin=..&destination=..&waypoints=lat,lng|lat,lng
        String origin = safeQueryParam(u, "origin");
        String destination = safeQueryParam(u, "destination");
        String waypoints = safeQueryParam(u, "waypoints");
        if (origin != null || destination != null) {
            addIfCoord(pts, origin);
            if (waypoints != null) {
                for (String w : waypoints.split("\\|")) addIfCoord(pts, w);
            }
            addIfCoord(pts, destination);
            if (!pts.isEmpty()) return pts;
        }

        // 2) /maps/dir/<segmen>/.../@lat,lng,zoom - segmen nama tempat dilewati.
        String path = u.getPath();
        if (path != null) {
            int dirIdx = path.indexOf("/dir/");
            if (dirIdx >= 0) {
                String after = path.substring(dirIdx + 5);
                for (String seg : after.split("/")) {
                    addIfCoord(pts, urlDecode(seg));
                }
                if (!pts.isEmpty()) return pts;
            }
        }

        // 3) ?saddr=..&daddr=.. (format Maps sangat lama)
        addIfCoord(pts, safeQueryParam(u, "saddr"));
        addIfCoord(pts, safeQueryParam(u, "daddr"));
        return pts;
    }

    private static String safeQueryParam(Uri u, String key) {
        try {
            return u.getQueryParameter(key);
        } catch (Exception e) {
            return null;
        }
    }

    private static String urlDecode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static void addIfCoord(List<double[]> pts, String s) {
        if (s == null) return;
        s = s.trim();
        if (!COORD_PATTERN.matcher(s).matches()) return;
        String[] parts = s.split(",");
        try {
            double lat = Double.parseDouble(parts[0]);
            double lon = Double.parseDouble(parts[1]);
            if (Math.abs(lat) > 90 || Math.abs(lon) > 180) return;
            pts.add(new double[]{lat, lon});
        } catch (Exception ignored) {
            // Segmen kebetulan berbentuk "angka,angka" tapi bukan koordinat -
            // dilewati diam-diam, bukan kegagalan.
        }
    }
}

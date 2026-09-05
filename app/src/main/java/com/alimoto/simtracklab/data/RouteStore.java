package com.alimoto.simtracklab.data;

import android.content.Context;

import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.RoutePoint;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * Rute favorit yang disimpan pengguna dengan nama sendiri - beda dari "rute
 * terakhir dipakai" (satu-satunya, tanpa nama, dipulihkan otomatis lewat
 * {@link AppPrefs#loadLastRoute()}). Rute di sini sengaja satu berkas JSON
 * per rute (bukan satu berkas gabungan) supaya menghapus satu rute tidak
 * perlu menulis ulang seluruhnya, sama seperti pola {@link ActivityStore}.
 *
 * org.json dipakai apa adanya - bagian dari platform Android sejak API 1,
 * bukan dependensi tambahan - untuk baca/tulis, bukan cuma tulis seperti
 * {@link com.alimoto.simtracklab.export.JsonExporter}.
 */
public class RouteStore {

    private final File dir;

    public RouteStore(Context ctx) {
        dir = new File(ctx.getFilesDir(), "routes");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    /** Info ringkas satu rute tersimpan - cukup untuk mengisi spinner tanpa
     *  mem-parsing seluruh geometri tiap entri saat sekadar menampilkan daftar. */
    public static class Entry {
        public final File file;
        public final String name;
        public final double distanceM;
        public final long savedAtMs;

        Entry(File file, String name, double distanceM, long savedAtMs) {
            this.file = file;
            this.name = name;
            this.distanceM = distanceM;
            this.savedAtMs = savedAtMs;
        }
    }

    public File save(String name, Route route) throws IOException {
        try {
            JSONObject root = routeToJson(route, name);
            String fileName = "route-" + System.currentTimeMillis() + ".json";
            File f = new File(dir, fileName);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            return f;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Daftar ringkas, terbaru dulu. Berkas yang rusak/tidak terbaca dilewati
     *  diam-diam - satu berkas cacat tidak boleh membuat seluruh daftar
     *  gagal ditampilkan. */
    public List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        List<File> sorted = new ArrayList<>(Arrays.asList(files));
        sorted.sort(Comparator.comparingLong(File::lastModified).reversed());
        for (File f : sorted) {
            try {
                JSONObject root = readJson(f);
                out.add(new Entry(f, root.getString("name"),
                        root.optDouble("totalDistanceM", 0),
                        root.optLong("savedAtMs", f.lastModified())));
            } catch (Exception ignored) { }
        }
        return out;
    }

    public Route load(File f) throws IOException {
        try {
            return jsonToRoute(readJson(f));
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    public boolean delete(File f) {
        return f != null && f.exists() && f.delete();
    }

    // ------------------------------------------------------ konversi JSON

    /** Dipakai bersama {@link AppPrefs} untuk menyimpan "rute terakhir" -
     *  skemanya sama persis, cuma bedanya rute terakhir ditulis sebagai satu
     *  String di SharedPreferences, bukan berkas terpisah. */
    public static JSONObject routeToJson(Route route, String name) throws JSONException {
        JSONObject root = new JSONObject();
        root.put("name", name);
        root.put("savedAtMs", System.currentTimeMillis());
        root.put("snappedToRoads", route.snappedToRoads);
        root.put("elevationResolved", route.elevationResolved);
        root.put("totalDistanceM", route.totalDistanceM);
        root.put("ascentM", route.ascentM);
        root.put("descentM", route.descentM);
        root.put("waypoints", pointsToJson(route.waypoints));
        root.put("geometry", pointsToJson(route.geometry));
        return root;
    }

    public static Route jsonToRoute(JSONObject root) throws JSONException {
        Route r = new Route();
        r.name = root.optString("name", r.name);
        r.snappedToRoads = root.optBoolean("snappedToRoads", false);
        r.elevationResolved = root.optBoolean("elevationResolved", false);
        r.waypoints = pointsFromJson(root.getJSONArray("waypoints"));
        r.geometry = pointsFromJson(root.getJSONArray("geometry"));
        r.recompute();
        return r;
    }

    private static JSONArray pointsToJson(List<RoutePoint> pts) throws JSONException {
        JSONArray arr = new JSONArray();
        for (RoutePoint p : pts) {
            JSONArray one = new JSONArray();
            one.put(p.lat).put(p.lon).put(p.elevationM);
            arr.put(one);
        }
        return arr;
    }

    private static List<RoutePoint> pointsFromJson(JSONArray arr) throws JSONException {
        List<RoutePoint> out = new ArrayList<>(arr.length());
        for (int i = 0; i < arr.length(); i++) {
            JSONArray one = arr.getJSONArray(i);
            out.add(new RoutePoint(one.getDouble(0), one.getDouble(1), one.optDouble(2, 0)));
        }
        return out;
    }

    private JSONObject readJson(File f) throws IOException, JSONException {
        return new JSONObject(readAll(f));
    }

    static String readAll(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

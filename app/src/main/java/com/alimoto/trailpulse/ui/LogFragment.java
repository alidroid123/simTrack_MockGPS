package com.alimoto.trailpulse.ui;

import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.ActivityStore;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Riwayat semua aktivitas yang pernah disimpan ({@link ActivityStore}),
 * dipindah keluar dari tab Hasil supaya punya tempat sendiri - tab Hasil
 * fokus ke aktivitas yang baru saja dihasilkan, tab ini ke semua yang
 * pernah ditulis ke penyimpanan.
 */
public class LogFragment extends Fragment {

    private static final int REQ_SAVE_COPY = 6301;

    private FormBuilder f;
    private LinearLayout historyBox;
    private TextView logView;
    private ActivityStore store;

    /** Berkas sumber untuk permintaan SAF yang sedang menunggu hasil pemilihan folder. */
    private File pendingSaveSource;
    /** Berkas lain yang masih menunggu giliran - satu ACTION_CREATE_DOCUMENT
     *  cuma bisa menyimpan satu berkas, jadi menyimpan beberapa format
     *  sekaligus (lihat offerSaveFormats) berarti memunculkan pemilih lokasi
     *  berkali-kali berurutan, satu per berkas yang dicentang. */
    private final ArrayDeque<File> pendingSaveQueue = new ArrayDeque<>();

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        store = new ActivityStore(requireContext());
        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        f.hero("🗂️", "Riwayat", "Semua aktivitas yang pernah disimpan, terbaru dulu.",
                R.color.hero_history_start, R.color.hero_history_end);
        f.header("🗂️ Log aktivitas");
        f.note("Semua aktivitas yang pernah disimpan dari halaman Hasil, terbaru dulu. "
             + "Bagikan mengirim TCX ke aplikasi lain; Simpan menulis salinan ke folder "
             + "pilihan Anda (mis. Downloads) supaya tetap ada walau aplikasi ini dihapus; "
             + "Hapus membuang berkasnya dari aplikasi ini secara permanen.");

        historyBox = new LinearLayout(requireContext());
        historyBox.setOrientation(LinearLayout.VERTICAL);
        f.addView(historyBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        f.button("Hapus semua berkas", R.drawable.ic_delete_sweep, FormBuilder.ButtonStyle.OUTLINED, x -> {
            int n = store.clearAll();
            log("Menghapus " + n + " aktivitas.");
            renderHistory();
        });

        f.header("🗒️ Log");
        logView = f.readout("-");

        renderHistory();
    }

    @Override public void onResume() {
        super.onResume();
        renderHistory();
    }

    // ------------------------------------------------------------- riwayat

    private void renderHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        List<File> files = store.list();
        if (files.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("Belum ada aktivitas tersimpan. Simpan dari halaman Hasil dulu.");
            empty.setTextSize(12.5f);
            empty.setAlpha(0.7f);
            empty.setPadding(0, f.dp(4), 0, f.dp(4));
            historyBox.addView(empty);
            return;
        }
        for (File tcx : files) historyBox.addView(historyRow(stripExt(tcx.getName()), tcx));
    }

    private View historyRow(String baseName, File tcx) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, f.dp(8), 0, f.dp(8));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackground(resolveSelectableBackground());
        row.setOnClickListener(x -> showSummary(baseName));

        LinearLayout info = new LinearLayout(requireContext());
        info.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(requireContext());
        name.setText(baseName);
        name.setTextSize(13f);
        TextView date = new TextView(requireContext());
        long modified = tcx.lastModified();
        date.setText(DateFormat.format("d MMM yyyy, HH:mm", modified));
        date.setTextSize(11f);
        date.setAlpha(0.65f);
        info.addView(name);
        info.addView(date);
        row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        row.addView(labeledIconButton(R.drawable.ic_share, "Bagikan", false, x -> shareFile(tcx)));
        row.addView(labeledIconButton(R.drawable.ic_download, "Simpan", false,
                x -> saveCopyOf(java.util.Collections.singletonList(tcx))));
        row.addView(labeledIconButton(R.drawable.ic_delete, "Hapus", true, x -> {
            store.deleteActivity(baseName);
            log("Menghapus " + baseName);
            renderHistory();
        }));
        return row;
    }

    private Drawable resolveSelectableBackground() {
        android.util.TypedValue tv = new android.util.TypedValue();
        requireContext().getTheme().resolveAttribute(
                android.R.attr.selectableItemBackground, tv, true);
        return ContextCompat.getDrawable(requireContext(), tv.resourceId);
    }

    /** Ikon + label kecil di bawahnya - fungsinya terbaca tanpa harus menebak
     *  dari ikon saja. {@code danger} mewarnai aksi yang menghapus. */
    private View labeledIconButton(int iconRes, String label, boolean danger, View.OnClickListener onClick) {
        int color = resolveColor(danger ? com.google.android.material.R.attr.colorError
                : com.google.android.material.R.attr.colorPrimary);
        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(android.view.Gravity.CENTER);
        box.setPadding(f.dp(6), f.dp(4), f.dp(6), f.dp(4));
        box.setMinimumWidth(f.dp(52));
        box.setBackground(resolveSelectableBackground());
        box.setClickable(true);
        box.setFocusable(true);
        box.setContentDescription(label);
        box.setOnClickListener(onClick);
        android.widget.ImageView iv = new android.widget.ImageView(requireContext());
        iv.setImageResource(iconRes);
        iv.setColorFilter(color);
        box.addView(iv, new LinearLayout.LayoutParams(f.dp(22), f.dp(22)));
        TextView tv = new TextView(requireContext());
        tv.setText(label);
        tv.setTextSize(10.5f);
        tv.setTextColor(color);
        box.addView(tv);
        return box;
    }

    private int resolveColor(int attr) {
        android.util.TypedValue tv = new android.util.TypedValue();
        requireContext().getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    /** Tombol ikon saja (tanpa teks) - baris log makin ramai kalau tiap
     *  aksi masih berupa tombol teks penuh, apalagi ada tiga per baris. */
    private ImageButton smallIconButton(int iconRes, String contentDescription, View.OnClickListener onClick) {
        ImageButton b = new ImageButton(requireContext());
        b.setImageResource(iconRes);
        b.setContentDescription(contentDescription);
        androidx.appcompat.widget.TooltipCompat.setTooltipText(b, contentDescription);
        b.setBackground(resolveSelectableBackground());
        b.setPadding(f.dp(8), f.dp(8), f.dp(8), f.dp(8));
        int size = f.dp(40);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(size, size);
        lp.setMarginStart(f.dp(2));
        b.setLayoutParams(lp);
        b.setOnClickListener(onClick);
        return b;
    }

    /** Buka dialog rangkuman hasil aktivitas ini, dibaca balik dari ringkasan
     *  privat yang ditulis bersamaan dengan TCX (lihat ActivityStore.save). */
    private void showSummary(String baseName) {
        File json = store.metaFor(baseName);
        if (json == null) {
            toast("Ringkasan aktivitas ini tidak tersedia.");
            return;
        }
        JSONObject summary;
        JSONObject route;
        JSONObject session;
        JSONObject streams;
        try {
            JSONObject root = new JSONObject(readText(json));
            summary = root.getJSONObject("summary");
            route = root.optJSONObject("route");
            session = root.optJSONObject("session");
            streams = root.optJSONObject("streams");
        } catch (Exception e) {
            toast("Gagal membaca ringkasan: " + e.getMessage());
            return;
        }

        double distanceKm = summary.optDouble("distanceM", 0) / 1000.0;
        double elapsedSec = summary.optDouble("elapsedSec", 0);
        double avgSpeedMs = summary.optDouble("avgSpeedMs", 0);
        String pace = avgSpeedMs > 0.05
                ? paceString(1000.0 / avgSpeedMs)
                : "-";

        LinearLayout box = new LinearLayout(requireContext());
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(f.dp(4), f.dp(4), f.dp(4), f.dp(4));
        FormBuilder dialogForm = new FormBuilder(requireContext(), box);

        long startEpochMs = session != null ? session.optLong("startEpochMs", 0) : 0;
        if (startEpochMs > 0) {
            long endEpochMs = startEpochMs + Math.round(elapsedSec * 1000);
            TextView when = new TextView(requireContext());
            when.setText(String.format(Locale.US, "%s   |   %s - %s",
                    DateFormat.format("d MMM yyyy", startEpochMs),
                    DateFormat.format("HH:mm", startEpochMs),
                    DateFormat.format("HH:mm", endEpochMs)));
            when.setTextSize(11.5f);
            when.setAlpha(0.7f);
            when.setPadding(0, 0, 0, f.dp(4));
            box.addView(when);
        }

        String workoutLabel = summary.optString("workoutLabel", "");
        if (!workoutLabel.isEmpty()) {
            List<String> t = new ArrayList<>();
            t.add("Workout"); t.add(workoutLabel);
            t.add("Durasi"); t.add(SimulateFragment.hms(elapsedSec));
            t.add("Kalori"); t.add(String.format(Locale.US, "%.0f kcal", summary.optDouble("calories", 0)));
            t.add("HR rata2"); t.add(summary.optInt("avgHr", 0) + " bpm");
            t.add("HR maks"); t.add(summary.optInt("maxHr", 0) + " bpm");
            t.add("Waktu kerja"); t.add(SimulateFragment.hms(summary.optDouble("workSec", 0)));
            if (summary.optInt("rallies", 0) > 0) {
                t.add("Set / babak"); t.add(String.valueOf(summary.optInt("workIntervals", 0)));
                t.add("Reli / poin"); t.add(String.valueOf(summary.optInt("rallies", 0)));
            } else if (summary.optInt("workIntervals", 0) > 0) { t.add("Blok kerja"); t.add(String.valueOf(summary.optInt("workIntervals", 0))); }
            if (summary.optInt("totalReps", 0) > 0) { t.add("Repetisi"); t.add(String.valueOf(summary.optInt("totalReps", 0))); }
            if (summary.optDouble("volumeKg", 0) > 0) { t.add("Volume"); t.add(String.format(Locale.US, "%.0f kg", summary.optDouble("volumeKg", 0))); }
            if (distanceKm > 0) { t.add("Jarak"); t.add(String.format(Locale.US, "%.2f km", distanceKm)); }
            if (summary.optDouble("avgPowerW", 0) > 0) { t.add("Power"); t.add(String.format(Locale.US, "%.0f W", summary.optDouble("avgPowerW", 0))); }
            if (summary.optInt("steps", 0) > 0) { t.add("Langkah"); t.add(String.valueOf(summary.optInt("steps", 0))); }
            dialogForm.statTiles(null, t.toArray(new String[0]));
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle(baseName)
                    .setView(box)
                    .setPositiveButton("Tutup", null)
                    .show();
            return;
        }

        dialogForm.statTiles(null,
                "Jarak", String.format(Locale.US, "%.2f km", distanceKm),
                "Durasi", SimulateFragment.hms(elapsedSec),
                "Pace", pace + "/km",
                "HR rata2", summary.optInt("avgHr", 0) + " bpm",
                "HR maks", summary.optInt("maxHr", 0) + " bpm",
                "Cadence", String.valueOf(summary.optInt("avgCadence", 0)),
                "Power", String.format(Locale.US, "%.0f W", summary.optDouble("avgPowerW", 0)),
                "Kalori", String.format(Locale.US, "%.0f kcal", summary.optDouble("calories", 0)),
                "Langkah", String.valueOf(summary.optInt("steps", 0)),
                "Naik", String.format(Locale.US, "%.0f m", summary.optDouble("ascentM", 0)),
                "Turun", String.format(Locale.US, "%.0f m", summary.optDouble("descentM", 0)));

        Route elevationRoute = routeFromStreams(streams);
        if (elevationRoute != null) {
            ElevationProfileView chart = new ElevationProfileView(requireContext());
            chart.setRoute(elevationRoute);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, f.dp(110));
            lp.topMargin = f.dp(10);
            box.addView(chart, lp);
        }

        String routeName = route != null ? route.optString("name", "") : "";
        String title = !routeName.isEmpty() ? routeName : baseName;

        LinearLayout titleRow = new LinearLayout(requireContext());
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        titleRow.setPadding(f.dp(20), f.dp(16), f.dp(8), f.dp(8));
        TextView titleView = new TextView(requireContext());
        titleView.setText(title);
        titleView.setTextSize(18f);
        titleView.setTypeface(titleView.getTypeface(), android.graphics.Typeface.BOLD);
        titleRow.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (elevationRoute != null) {
            ImageButton mapBtn = smallIconButton(R.drawable.ic_open_in_map, "Buka di Google Maps",
                    x -> openInGoogleMaps(elevationRoute));
            titleRow.addView(mapBtn);
        }

        new MaterialAlertDialogBuilder(requireContext())
                .setCustomTitle(titleRow)
                .setView(box)
                .setPositiveButton("Tutup", null)
                .show();
    }

    /** Buka rute ini sebagai petunjuk arah Google Maps, jalan kaki, dari
     *  titik awal ke titik akhir lewat titik-titik antara yang disampel -
     *  Maps membatasi jumlah waypoint di URL, jadi geometri padat OSRM
     *  (bisa ribuan titik) disaring dulu ke paling banyak 10 titik antara. */
    private void openInGoogleMaps(Route route) {
        List<RoutePoint> pts = route.geometry;
        if (pts == null || pts.size() < 2) {
            toast("Rute tidak tersedia untuk dibuka di peta.");
            return;
        }
        RoutePoint start = pts.get(0);
        RoutePoint end = pts.get(pts.size() - 1);

        StringBuilder waypoints = new StringBuilder();
        int maxWaypoints = 10;
        int innerCount = pts.size() - 2;
        if (innerCount > 0) {
            int step = Math.max(1, innerCount / maxWaypoints);
            for (int i = 1; i < pts.size() - 1; i += step) {
                if (waypoints.length() > 0) waypoints.append('|');
                RoutePoint p = pts.get(i);
                waypoints.append(String.format(Locale.US, "%.6f,%.6f", p.lat, p.lon));
            }
        }

        String url = String.format(Locale.US,
                "https://www.google.com/maps/dir/?api=1&travelmode=walking"
                        + "&origin=%.6f,%.6f&destination=%.6f,%.6f",
                start.lat, start.lon, end.lat, end.lon)
                + (waypoints.length() > 0 ? "&waypoints=" + waypoints : "");

        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            toast("Tidak bisa membuka Google Maps: " + e.getMessage());
        }
    }

    /** Bangun ulang rute semu dari stream lat/lng/altitude JSON, cuma untuk
     *  digambar ElevationProfileView - bukan rute yang bisa dipakai simulasi. */
    private static Route routeFromStreams(JSONObject streams) {
        if (streams == null) return null;
        JSONArray lat = streams.optJSONArray("lat");
        JSONArray lng = streams.optJSONArray("lng");
        JSONArray alt = streams.optJSONArray("altitude");
        if (lat == null || lng == null || alt == null || lat.length() < 2) return null;

        Route r = new Route();
        for (int i = 0; i < lat.length(); i++) {
            r.geometry.add(new RoutePoint(lat.optDouble(i, 0), lng.optDouble(i, 0), alt.optDouble(i, 0)));
        }
        r.recompute();
        return r;
    }

    private static String paceString(double secPerKm) {
        int m = (int) (secPerKm / 60);
        int s = (int) Math.round(secPerKm - m * 60);
        if (s == 60) { s = 0; m++; }
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String readText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void shareFile(File file) {
        try {
            Uri uri = FileProvider.getUriForFile(requireContext(),
                    requireContext().getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/vnd.garmin.tcx+xml");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Bagikan " + file.getName()));
        } catch (Exception e) {
            log("Gagal membagikan: " + e.getMessage());
        }
    }

    // ------------------------------------------------------------ simpan

    /**
     * Salin berkas ke lokasi pilihan pengguna lewat Storage Access
     * Framework - tidak perlu izin runtime apa pun, dan hasilnya benar-benar
     * terlihat di aplikasi Berkas/file manager, beda dari "Bagikan" yang
     * cuma mengirim ke satu aplikasi lain lewat Intent.
     *
     * ACTION_CREATE_DOCUMENT cuma menangani SATU berkas per panggilan - lebih
     * dari satu format dicentang berarti pemilih lokasi muncul berkali-kali
     * berurutan, satu per berkas dalam antrean (lihat launchNextSave()).
     */
    private void saveCopyOf(List<File> files) {
        pendingSaveQueue.clear();
        pendingSaveQueue.addAll(files);
        launchNextSave();
    }

    private void launchNextSave() {
        File source = pendingSaveQueue.pollFirst();
        if (source == null) return;
        pendingSaveSource = source;
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(mimeTypeFor(source));
            i.putExtra(Intent.EXTRA_TITLE, source.getName());
            startActivityForResult(i, REQ_SAVE_COPY);
        } catch (Exception e) {
            log("Tidak bisa membuka pemilih lokasi simpan: " + e.getMessage());
            pendingSaveQueue.clear();
        }
    }

    private static String mimeTypeFor(File f) {
        return "application/vnd.garmin.tcx+xml";
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE_COPY) return;
        File source = pendingSaveSource;
        pendingSaveSource = null;

        if (data == null || data.getData() == null || source == null) {
            // Dibatalkan - hentikan sisa antrean juga, bukan terus memaksa
            // munculkan pemilih berikutnya seolah pengguna tidak baru saja
            // menekan Batal pada dialog sistemnya.
            pendingSaveQueue.clear();
            return;
        }

        try (InputStream in = new FileInputStream(source);
             OutputStream out = requireContext().getContentResolver().openOutputStream(data.getData())) {
            if (out == null) throw new IOException("Tidak bisa membuka tujuan.");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            log("Tersimpan ke lokasi pilihan Anda: " + source.getName());
            toast("Disimpan: " + source.getName());
        } catch (IOException e) {
            log("Gagal menyimpan salinan: " + e.getMessage());
        }

        launchNextSave(); // lanjut ke berkas berikutnya dalam antrean, kalau ada
    }

    private void log(String s) {
        if (logView != null) logView.setText(s);
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }
}

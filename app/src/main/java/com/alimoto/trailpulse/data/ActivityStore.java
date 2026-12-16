package com.alimoto.trailpulse.data;

import android.content.Context;

import com.alimoto.trailpulse.export.JsonExporter;
import com.alimoto.trailpulse.export.TcxWriter;
import com.alimoto.trailpulse.model.SimulatedActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Menyimpan hasil simulasi ke penyimpanan internal aplikasi. Satu-satunya
 * format ekspor adalah TCX (dibagikan lewat FileProvider / disalin ke
 * Download). Di samping itu ada ringkasan JSON PRIVAT di folder terpisah -
 * bukan ekspor, hanya dipakai halaman Riwayat untuk menampilkan ringkasan
 * dan profil elevasi tanpa harus mengurai ulang TCX.
 */
public class ActivityStore {

    private final File dir;
    private final File metaDir;

    public ActivityStore(Context ctx) {
        dir = new File(ctx.getFilesDir(), "activities");
        metaDir = new File(ctx.getFilesDir(), "activities-meta");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        //noinspection ResultOfMethodCallIgnored
        metaDir.mkdirs();
    }

    public File getDir() { return dir; }

    public static class Saved {
        public File tcx;
        /** ringkasan privat untuk Riwayat (bukan ekspor) */
        public File meta;
        public String baseName;
    }

    public Saved save(SimulatedActivity act) throws IOException {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new Date(act.summary.startEpochMs));
        String type = act.summary.type != null ? act.summary.type.name().toLowerCase(Locale.US) : "act";
        String base = "trailpulse-" + type + "-" + stamp;

        Saved s = new Saved();
        s.baseName = base;
        s.tcx = write(new File(dir, base + ".tcx"), TcxWriter.write(act));
        s.meta = write(new File(metaDir, base + ".json"), JsonExporter.toJson(act));
        return s;
    }

    private File write(File f, String content) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    /** Berkas TCX tersimpan (satu per aktivitas), terbaru dulu. Berkas GPX /
     *  JSON dari versi lama tidak lagi ditampilkan. */
    public List<File> list() {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".tcx"));
        if (files == null) return new ArrayList<>();
        List<File> out = new ArrayList<>(Arrays.asList(files));
        out.sort(Comparator.comparingLong(File::lastModified).reversed());
        return out;
    }

    /** Ringkasan JSON privat sebuah aktivitas (atau JSON versi lama); null bila tidak ada. */
    public File metaFor(String baseName) {
        File meta = new File(metaDir, baseName + ".json");
        if (meta.exists()) return meta;
        File legacy = new File(dir, baseName + ".json");
        return legacy.exists() ? legacy : null;
    }

    /** Hapus satu aktivitas: TCX, ringkasan privat, dan sisa GPX/JSON versi lama. */
    public void deleteActivity(String baseName) {
        for (File f : new File[]{ new File(dir, baseName + ".tcx"), new File(dir, baseName + ".gpx"),
                new File(dir, baseName + ".json"), new File(metaDir, baseName + ".json") }) {
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }

    /** Hapus semua aktivitas; mengembalikan jumlah aktivitas (TCX) yang terhapus. */
    public int clearAll() {
        int n = list().size();
        for (File d : new File[]{ dir, metaDir }) {
            File[] files = d.listFiles();
            if (files == null) continue;
            //noinspection ResultOfMethodCallIgnored
            for (File f : files) f.delete();
        }
        return n;
    }
}

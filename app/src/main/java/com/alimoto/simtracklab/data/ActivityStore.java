package com.alimoto.simtracklab.data;

import android.content.Context;

import com.alimoto.simtracklab.export.GpxWriter;
import com.alimoto.simtracklab.export.JsonExporter;
import com.alimoto.simtracklab.export.TcxWriter;
import com.alimoto.simtracklab.model.SimulatedActivity;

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
 * Menyimpan hasil simulasi ke penyimpanan internal aplikasi sebagai berkas
 * GPX / TCX / JSON, lalu bisa dibagikan lewat FileProvider.
 */
public class ActivityStore {

    private final File dir;

    public ActivityStore(Context ctx) {
        dir = new File(ctx.getFilesDir(), "activities");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
    }

    public File getDir() { return dir; }

    public static class Saved {
        public File gpx, tcx, json;
        public String baseName;
    }

    public Saved save(SimulatedActivity act) throws IOException {
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US)
                .format(new Date(act.summary.startEpochMs));
        String type = act.summary.type != null ? act.summary.type.name().toLowerCase(Locale.US) : "act";
        String base = "simtrack-" + type + "-" + stamp;

        Saved s = new Saved();
        s.baseName = base;
        s.gpx = write(new File(dir, base + ".gpx"), GpxWriter.write(act));
        s.tcx = write(new File(dir, base + ".tcx"), TcxWriter.write(act));
        s.json = write(new File(dir, base + ".json"), JsonExporter.toJson(act));
        return s;
    }

    private File write(File f, String content) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    /** Daftar berkas tersimpan, terbaru dulu. */
    public List<File> list() {
        File[] files = dir.listFiles();
        if (files == null) return new ArrayList<>();
        List<File> out = new ArrayList<>(Arrays.asList(files));
        out.sort(Comparator.comparingLong(File::lastModified).reversed());
        return out;
    }

    public boolean delete(File f) {
        return f != null && f.exists() && f.delete();
    }

    public int clearAll() {
        int n = 0;
        for (File f : list()) if (f.delete()) n++;
        return n;
    }
}

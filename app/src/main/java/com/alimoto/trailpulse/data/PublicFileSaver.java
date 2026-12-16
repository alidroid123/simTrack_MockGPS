package com.alimoto.trailpulse.data;

import android.Manifest;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.core.content.ContextCompat;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Menyalin berkas hasil (GPX/TCX/JSON) dari penyimpanan internal aplikasi ke
 * folder publik Download/TrailPulse - langsung terlihat di aplikasi Berkas dan
 * tetap ada walau aplikasi dihapus.
 *
 * Android 10+ memakai MediaStore.Downloads (tanpa izin apa pun). Android 7-9
 * menulis langsung ke folder Download dan butuh WRITE_EXTERNAL_STORAGE
 * (dideklarasikan dengan maxSdkVersion 28 di manifest).
 */
public final class PublicFileSaver {

    public static final String FOLDER = "TrailPulse";

    private PublicFileSaver() {}

    public static boolean needsLegacyPermission(Context ctx) {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                   != PackageManager.PERMISSION_GRANTED;
    }

    /** @return lokasi yang bisa ditunjukkan ke pengguna, mis. "Download/TrailPulse/x.gpx" */
    public static String saveToDownloads(Context ctx, File src) throws IOException {
        String name = src.getName();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ContentResolver cr = ctx.getContentResolver();
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
            // GPX/TCX tidak punya tipe MIME yang dikenal sistem; octet-stream
            // membuat MediaStore mempertahankan ekstensi aslinya.
            v.put(MediaStore.MediaColumns.MIME_TYPE,
                    name.endsWith(".json") ? "application/json" : "application/octet-stream");
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("MediaStore menolak membuat berkas.");
            try (InputStream in = new FileInputStream(src); OutputStream out = cr.openOutputStream(uri)) {
                if (out == null) throw new IOException("Tidak bisa membuka tujuan.");
                copy(in, out);
            } catch (IOException e) {
                cr.delete(uri, null, null);
                throw e;
            }
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            return Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/" + name;
        }

        File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), FOLDER);
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File dst = new File(dir, name);
        int n = 1;
        while (dst.exists()) {
            int dot = name.lastIndexOf('.');
            dst = new File(dir, (dot > 0 ? name.substring(0, dot) : name) + " (" + n++ + ")"
                    + (dot > 0 ? name.substring(dot) : ""));
        }
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            copy(in, out);
        }
        MediaScannerConnection.scanFile(ctx, new String[]{ dst.getAbsolutePath() }, null, null);
        return Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER + "/" + dst.getName();
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[16 * 1024];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
    }
}

package com.alimoto.trailpulse.route;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** Pembungkus HTTP minimal supaya tidak perlu menambah dependensi jaringan. */
public final class Http {

    public static final String USER_AGENT = "TrailPulse/1.0 (simulator riset; kontak: dev)";

    private Http() {}

    public static String get(String urlStr, int timeoutMs) throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Accept", "application/json");
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = readAll(in);
            if (code >= 400) throw new IOException("HTTP " + code + ": " + trim(body));
            return body;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    public static String postJson(String urlStr, String json, String[][] headers, int timeoutMs)
            throws IOException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(timeoutMs);
            c.setReadTimeout(timeoutMs);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("User-Agent", USER_AGENT);
            if (headers != null) {
                for (String[] h : headers) {
                    if (h != null && h.length == 2 && h[0] != null && h[1] != null) {
                        c.setRequestProperty(h[0], h[1]);
                    }
                }
            }
            byte[] payload = json.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(payload.length);
            try (OutputStream os = c.getOutputStream()) { os.write(payload); }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            String body = readAll(in);
            if (code >= 400) throw new IOException("HTTP " + code + ": " + trim(body));
            return body;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /**
     * Ambil sebagian berkas biner (HTTP Range, inklusif) - dipakai membaca
     * potongan GeoTIFF DEM tanpa mengunduh seluruh berkasnya.
     *
     * @return null bila berkasnya tidak ada (404, atau 403 dari bucket S3 publik)
     */
    public static byte[] getRange(String urlStr, long from, long to, int timeoutMs) throws IOException {
        return getRange(urlStr, from, to, timeoutMs, Long.MAX_VALUE);
    }

    /** {@link #getRange} dengan tenggat absolut untuk seluruh permintaan. */
    public static byte[] getRange(String urlStr, long from, long to, int timeoutMs, long deadlineMs)
            throws IOException {
        int t = boundedTimeout(timeoutMs, deadlineMs);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(t);
            c.setReadTimeout(t);
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Range", "bytes=" + from + "-" + to);
            int code = c.getResponseCode();
            if (code == 404 || code == 403) return null;
            if (code >= 400) throw new IOException("HTTP " + code);
            ByteArrayOutputStream bos = new ByteArrayOutputStream((int) Math.min(to - from + 1, 8 << 20));
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    bos.write(buf, 0, n);
                    if (System.currentTimeMillis() > deadlineMs) {
                        throw new IOException("Waktu unduhan habis.");
                    }
                }
            }
            byte[] all = bos.toByteArray();
            if (code == 200 && from > 0) {
                // Server mengabaikan Range dan mengirim seluruh berkas.
                int len = (int) Math.min(all.length - from, to - from + 1);
                if (len <= 0) return new byte[0];
                byte[] part = new byte[len];
                System.arraycopy(all, (int) from, part, 0, len);
                return part;
            }
            return all;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Laporan kemajuan unduhan: byte yang sudah diterima pada permintaan ini. */
    public interface ByteProgress { void onBytes(long received); }

    /**
     * Seperti {@link #getRange} tapi byte dialirkan langsung ke {@code out}
     * dan seluruh permintaan dibatasi tenggat ABSOLUT {@code deadlineMs}
     * (System.currentTimeMillis). readTimeout saja tidak cukup: dari koneksi
     * lambat (S3 us-west dari Asia bisa cuma beberapa KB/dtk) data terus
     * menetes sehingga timeout per-baca tidak pernah terpicu dan unduhan 3 MB
     * bisa makan belasan menit. Byte yang sudah tertulis ke {@code out} tetap
     * di sana walau tenggat habis - pemanggil bisa melanjutkannya nanti.
     *
     * @return jumlah byte yang ditulis, atau -1 bila berkasnya tidak ada
     * @throws IOException termasuk saat tenggat habis
     */
    public static long getRangeTo(String urlStr, long from, long to, OutputStream out,
                                  int timeoutMs, long deadlineMs, ByteProgress progress)
            throws IOException {
        int t = boundedTimeout(timeoutMs, deadlineMs);
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(urlStr).openConnection();
            c.setRequestMethod("GET");
            c.setConnectTimeout(t);
            c.setReadTimeout(t);
            c.setRequestProperty("User-Agent", USER_AGENT);
            c.setRequestProperty("Range", "bytes=" + from + "-" + to);
            int code = c.getResponseCode();
            if (code == 404 || code == 403) return -1;
            if (code >= 400) throw new IOException("HTTP " + code);
            if (code != 206) throw new IOException("Server tidak mendukung unduhan sebagian.");
            long written = 0;
            try (InputStream in = c.getInputStream()) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    written += n;
                    if (progress != null) progress.onBytes(written);
                    if (System.currentTimeMillis() > deadlineMs) {
                        throw new IOException("Waktu unduhan habis.");
                    }
                }
            }
            return written;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Timeout koneksi/baca yang tidak melewati sisa waktu sampai tenggat. */
    static int boundedTimeout(int timeoutMs, long deadlineMs) throws IOException {
        long left = deadlineMs - System.currentTimeMillis();
        if (left <= 0) throw new IOException("Waktu unduhan habis.");
        return (int) Math.max(1000, Math.min(timeoutMs, left));
    }

    /**
     * Ikuti rantai redirect HTTP secara manual, mengembalikan URL akhir.
     *
     * Dipakai untuk tautan pendek (mis. maps.app.goo.gl) yang dibagikan dari
     * Google Maps - tautan itu sendiri tidak memuat koordinat, cuma header
     * Location dari respons redirect-nya yang memuat URL panjang dengan
     * koordinat rute. HEAD dipakai supaya tidak perlu mengunduh body HTML
     * yang tidak dipakai sama sekali.
     */
    public static String resolveRedirect(String urlStr, int maxHops, int timeoutMs) throws IOException {
        String current = urlStr;
        for (int i = 0; i < maxHops; i++) {
            HttpURLConnection c = null;
            try {
                c = (HttpURLConnection) new URL(current).openConnection();
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("HEAD");
                c.setConnectTimeout(timeoutMs);
                c.setReadTimeout(timeoutMs);
                c.setRequestProperty("User-Agent", USER_AGENT);
                int code = c.getResponseCode();
                if (code < 300 || code >= 400) return current;
                String loc = c.getHeaderField("Location");
                if (loc == null || loc.isEmpty()) return current;
                current = loc.startsWith("http") ? loc : new URL(new URL(current), loc).toString();
            } finally {
                if (c != null) c.disconnect();
            }
        }
        return current;
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String trim(String s) {
        if (s == null) return "";
        return s.length() > 400 ? s.substring(0, 400) + "..." : s;
    }

    @SuppressWarnings("unused")
    private static String readLines(InputStream in) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) sb.append(line).append('\n');
        }
        return sb.toString();
    }
}

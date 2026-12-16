package com.alimoto.trailpulse.route;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * Elevasi dari Copernicus DEM GLO-30 (resolusi 1 detik busur, ~30 m) - DEM
 * global gratis yang paling akurat saat ini - dibaca LANGSUNG dari berkas
 * Cloud-Optimized GeoTIFF resminya di AWS Open Data
 * (s3://copernicus-dem-30m, lisensi bebas Copernicus). Tanpa API key, tanpa
 * kuota harian.
 *
 * Satu berkas = satu ubin 1° x 1° (3600 x 3600 float32 di sekitar ekuator),
 * dipecah jadi ubin internal 1024 x 1024 yang terkompresi Deflate dengan
 * prediktor floating-point (TIFF predictor 3). Yang diunduh hanya header dan
 * ubin internal yang benar-benar dilewati (HTTP Range, ~1-3 MB per ubin);
 * ubin mentah disimpan di cache disk supaya rute di area yang sama tidak
 * mengunduh ulang.
 *
 * Catatan: Copernicus adalah DSM (permukaan, termasuk atap & tajuk pohon) -
 * di tengah kota atau hutan lebat nilainya bisa sedikit di atas tanah.
 */
public final class CopernicusDem {

    private static final String BASE = "https://copernicus-dem-30m.s3.amazonaws.com/";
    private static final int TIMEOUT_MS = 30000;
    private static final int MAX_DECODED_TILES = 6;     // 4 MB per ubin terurai

    private static volatile File cacheDir;

    /** Folder cache ubin (mis. getCacheDir()/dem). Boleh tidak dipanggil. */
    public static void setCacheDir(File dir) {
        if (dir != null) {
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            cacheDir = dir;
        }
    }

    private static final class Header {
        int width, height, tileW, tileH, tilesAcross, predictor;
        long[] offsets, counts;
        double scaleX, scaleY, tieLon, tieLat;
        boolean pixelIsPoint;
        boolean little;
    }

    private static final Map<String, Header> headers = new HashMap<>();
    /** Ubin 1° yang tidak ada (laut) - tidak dicoba ulang. */
    private static final Set<String> missing = new HashSet<>();
    private static final LinkedHashMap<String, float[]> decoded =
            new LinkedHashMap<String, float[]>(16, 0.75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<String, float[]> e) {
                    return size() > MAX_DECODED_TILES;
                }
            };

    private CopernicusDem() {}

    /**
     * Elevasi (meter di atas EGM2008) dengan interpolasi bilinear, atau NaN
     * bila titik ada di laut (ubinnya memang tidak diterbitkan).
     */
    public static synchronized double elevation(double lat, double lon) throws IOException {
        String name = fileName(lat, lon);
        if (missing.contains(name)) return Double.NaN;
        Header h = headers.get(name);
        if (h == null) {
            h = readHeader(name);
            if (h == null) { missing.add(name); return Double.NaN; }
            headers.put(name, h);
        }
        double fx = (lon - h.tieLon) / h.scaleX;
        double fy = (h.tieLat - lat) / h.scaleY;
        if (!h.pixelIsPoint) { fx -= 0.5; fy -= 0.5; }
        fx = clamp(fx, 0, h.width - 1);
        fy = clamp(fy, 0, h.height - 1);
        int x0 = (int) Math.floor(fx), y0 = (int) Math.floor(fy);
        int x1 = Math.min(h.width - 1, x0 + 1), y1 = Math.min(h.height - 1, y0 + 1);
        double tx = fx - x0, ty = fy - y0;
        double a = pixel(name, h, x0, y0), b = pixel(name, h, x1, y0);
        double c = pixel(name, h, x0, y1), d = pixel(name, h, x1, y1);
        return (a * (1 - tx) + b * tx) * (1 - ty) + (c * (1 - tx) + d * tx) * ty;
    }

    static String fileName(double lat, double lon) {
        int la = (int) Math.floor(lat), lo = (int) Math.floor(lon);
        String ns = (la < 0 ? "S" : "N") + String.format(Locale.US, "%02d", Math.abs(la));
        String ew = (lo < 0 ? "W" : "E") + String.format(Locale.US, "%03d", Math.abs(lo));
        return "Copernicus_DSM_COG_10_" + ns + "_00_" + ew + "_00_DEM";
    }

    // ------------------------------------------------------------ piksel

    private static double pixel(String name, Header h, int x, int y) throws IOException {
        int tx = x / h.tileW, ty = y / h.tileH;
        int idx = ty * h.tilesAcross + tx;
        String key = name + "#" + idx;
        float[] tile = decoded.get(key);
        if (tile == null) {
            tile = decodeTile(h, loadTileBytes(name, h, idx));
            decoded.put(key, tile);
        }
        float v = tile[(y - ty * h.tileH) * h.tileW + (x - tx * h.tileW)];
        return Float.isNaN(v) || v < -1000 ? 0 : v;
    }

    private static byte[] loadTileBytes(String name, Header h, int idx) throws IOException {
        File cached = cacheDir != null ? new File(cacheDir, name + "_" + idx + ".bin") : null;
        if (cached != null && cached.length() == h.counts[idx]) return readFile(cached);
        byte[] raw = Http.getRange(BASE + name + "/" + name + ".tif",
                h.offsets[idx], h.offsets[idx] + h.counts[idx] - 1, TIMEOUT_MS);
        if (raw == null || raw.length != h.counts[idx]) throw new IOException("Ubin DEM tidak lengkap.");
        if (cached != null) {
            try (FileOutputStream out = new FileOutputStream(cached)) { out.write(raw); }
            catch (IOException ignored) { /* cache opsional */ }
        }
        return raw;
    }

    /** Deflate -> buang prediktor -> float32. */
    static float[] decodeTile(Header h, byte[] compressed) throws IOException {
        int rowBytes = h.tileW * 4;
        byte[] raw = new byte[rowBytes * h.tileH];
        Inflater inf = new Inflater();
        try {
            inf.setInput(compressed);
            int n = 0;
            while (n < raw.length && !inf.finished()) {
                int r = inf.inflate(raw, n, raw.length - n);
                if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                n += r;
            }
        } catch (DataFormatException e) {
            throw new IOException("Ubin DEM rusak.", e);
        } finally {
            inf.end();
        }
        float[] out = new float[h.tileW * h.tileH];
        if (h.predictor == 3) {
            // TIFF Technical Note 3: tiap baris = selisih horizontal per byte,
            // lalu byte disusun per "bidang" (semua MSB dulu ... semua LSB).
            for (int row = 0; row < h.tileH; row++) {
                int base = row * rowBytes;
                for (int i = 1; i < rowBytes; i++) raw[base + i] += raw[base + i - 1];
                int w = h.tileW;
                for (int c = 0; c < w; c++) {
                    int bits = ((raw[base + c] & 0xFF) << 24)
                            | ((raw[base + w + c] & 0xFF) << 16)
                            | ((raw[base + 2 * w + c] & 0xFF) << 8)
                            | (raw[base + 3 * w + c] & 0xFF);
                    out[row * w + c] = Float.intBitsToFloat(bits);
                }
            }
        } else if (h.predictor == 1) {
            for (int i = 0; i < out.length; i++) {
                int p = i * 4;
                int bits = h.little
                        ? (raw[p] & 0xFF) | (raw[p + 1] & 0xFF) << 8 | (raw[p + 2] & 0xFF) << 16 | (raw[p + 3] & 0xFF) << 24
                        : (raw[p] & 0xFF) << 24 | (raw[p + 1] & 0xFF) << 16 | (raw[p + 2] & 0xFF) << 8 | (raw[p + 3] & 0xFF);
                out[i] = Float.intBitsToFloat(bits);
            }
        } else {
            throw new IOException("Prediktor TIFF " + h.predictor + " tidak didukung.");
        }
        return out;
    }

    // ------------------------------------------------------------ header

    /** @return null bila berkasnya tidak ada (ubin laut). */
    private static Header readHeader(String name) throws IOException {
        String url = BASE + name + "/" + name + ".tif";
        byte[] b = Http.getRange(url, 0, 32767, TIMEOUT_MS);
        if (b == null) return null;
        Tiff t = new Tiff(b, url);
        if (t.u16(0) != 0x4949 && t.u16(0) != 0x4D4D) throw new IOException("Bukan GeoTIFF.");
        Header h = new Header();
        h.little = t.little;
        long ifd = t.u32(4);
        int count = t.u16(ifd);
        double[] scale = null, tie = null;
        int[] geoKeys = null;
        h.predictor = 1;
        for (int i = 0; i < count; i++) {
            long e = ifd + 2 + 12L * i;
            int tag = t.u16(e), type = t.u16(e + 2);
            long n = t.u32(e + 4);
            switch (tag) {
                case 256: h.width = (int) t.scalar(e, type); break;
                case 257: h.height = (int) t.scalar(e, type); break;
                case 259: if (t.scalar(e, type) != 8) throw new IOException("Kompresi DEM tidak dikenal."); break;
                case 317: h.predictor = (int) t.scalar(e, type); break;
                case 322: h.tileW = (int) t.scalar(e, type); break;
                case 323: h.tileH = (int) t.scalar(e, type); break;
                case 324: h.offsets = t.longs(e, type, n); break;
                case 325: h.counts = t.longs(e, type, n); break;
                case 33550: scale = t.doubles(e, n); break;
                case 33922: tie = t.doubles(e, n); break;
                case 34735: geoKeys = t.shorts(e, n); break;
                default: break;
            }
        }
        if (h.width <= 0 || h.tileW <= 0 || h.offsets == null || h.counts == null
                || scale == null || tie == null) {
            throw new IOException("Header GeoTIFF tidak lengkap.");
        }
        h.tilesAcross = (h.width + h.tileW - 1) / h.tileW;
        h.scaleX = scale[0];
        h.scaleY = scale[1];
        // tiepoint: (i, j, k, X, Y, Z) - piksel (i, j) ada di (X, Y)
        h.tieLon = tie[3] - tie[0] * h.scaleX;
        h.tieLat = tie[4] + tie[1] * h.scaleY;
        h.pixelIsPoint = false;
        if (geoKeys != null) {
            for (int k = 4; k + 3 < geoKeys.length; k += 4) {
                if (geoKeys[k] == 1025) h.pixelIsPoint = geoKeys[k + 3] == 2;   // GTRasterTypeGeoKey
            }
        }
        return h;
    }

    /** Pembaca TIFF kecil di atas buffer awal berkas; data di luar buffer diambil lewat Range. */
    private static final class Tiff {
        final byte[] b;
        final boolean little;
        final String url;

        Tiff(byte[] b, String url) {
            this.b = b;
            this.url = url;
            this.little = b.length > 1 && b[0] == 'I';
        }

        int u16(long p) { return u16(b, (int) p); }
        long u32(long p) { return u32(b, (int) p); }

        int u16(byte[] a, int p) {
            int x = a[p] & 0xFF, y = a[p + 1] & 0xFF;
            return little ? x | y << 8 : x << 8 | y;
        }

        long u32(byte[] a, int p) {
            long v = little
                    ? (a[p] & 0xFFL) | (a[p + 1] & 0xFFL) << 8 | (a[p + 2] & 0xFFL) << 16 | (a[p + 3] & 0xFFL) << 24
                    : (a[p] & 0xFFL) << 24 | (a[p + 1] & 0xFFL) << 16 | (a[p + 2] & 0xFFL) << 8 | (a[p + 3] & 0xFFL);
            return v;
        }

        long scalar(long e, int type) { return type == 3 ? u16(e + 8) : u32(e + 8); }

        /** Data entri; inline bila <= 4 byte, selain itu dari offset (diambil bila di luar buffer). */
        byte[] data(long e, int bytes) throws IOException {
            if (bytes <= 4) {
                byte[] out = new byte[bytes];
                System.arraycopy(b, (int) e + 8, out, 0, bytes);
                return out;
            }
            long off = u32(e + 8);
            if (off + bytes <= b.length) {
                byte[] out = new byte[bytes];
                System.arraycopy(b, (int) off, out, 0, bytes);
                return out;
            }
            byte[] more = Http.getRange(url, off, off + bytes - 1, TIMEOUT_MS);
            if (more == null || more.length < bytes) throw new IOException("Header GeoTIFF terpotong.");
            return more;
        }

        long[] longs(long e, int type, long n) throws IOException {
            int size = type == 3 ? 2 : type == 16 ? 8 : 4;
            byte[] d = data(e, (int) (n * size));
            long[] out = new long[(int) n];
            for (int i = 0; i < n; i++) {
                out[i] = size == 2 ? u16(d, i * 2) : size == 4 ? u32(d, i * 4)
                        : (u32(d, i * 8 + (little ? 0 : 4)) | u32(d, i * 8 + (little ? 4 : 0)) << 32);
            }
            return out;
        }

        int[] shorts(long e, long n) throws IOException {
            byte[] d = data(e, (int) (n * 2));
            int[] out = new int[(int) n];
            for (int i = 0; i < n; i++) out[i] = u16(d, i * 2);
            return out;
        }

        double[] doubles(long e, long n) throws IOException {
            byte[] d = data(e, (int) (n * 8));
            double[] out = new double[(int) n];
            for (int i = 0; i < n; i++) {
                long lo = u32(d, i * 8 + (little ? 0 : 4)), hi = u32(d, i * 8 + (little ? 4 : 0));
                out[i] = Double.longBitsToDouble(hi << 32 | lo);
            }
            return out;
        }
    }

    // ------------------------------------------------------------ util

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static byte[] readFile(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream((int) f.length());
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}

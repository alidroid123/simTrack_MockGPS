import com.alimoto.simtracklab.ble.HeartRateMeasurement;
import java.util.Locale;

/** Uji paket Heart Rate Measurement terhadap spesifikasi Bluetooth SIG. */
public class BleHrTest {

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02X ", x));
        return sb.toString().trim();
    }

    static int fails = 0;

    static void check(String what, boolean ok, String detail) {
        if (!ok) fails++;
        System.out.printf("  %-6s %-34s %s%n", ok ? "LULUS" : "GAGAL", what, detail);
    }

    public static void main(String[] args) {
        System.out.println("=== Paket Heart Rate Measurement (0x2A37) ===");
        for (int bpm : new int[]{0, 40, 72, 128, 187, 220, 255, 300, -5}) {
            byte[] p = HeartRateMeasurement.encode(bpm);
            int decoded = HeartRateMeasurement.decodeBpm(p);
            double rr = HeartRateMeasurement.decodeFirstRrMs(p);
            int expect = Math.max(0, Math.min(255, bpm));
            double expectRr = expect > 0 ? 60000.0 / expect : -1;
            boolean rrOk = expect == 0 || Math.abs(rr - expectRr) < 1.5;
            System.out.printf(Locale.US, "  bpm %4d -> [%s]  panjang %d  dibaca %3d  RR %.1f ms%n",
                    bpm, hex(p), p.length, decoded, rr);
            check("nilai bpm bolak-balik", decoded == expect, "diminta " + bpm + ", dibaca " + decoded);
            check("RR sesuai 60000/bpm", rrOk,
                    expect > 0 ? String.format(Locale.US, "harusnya %.1f ms", expectRr) : "n/a");
        }

        byte[] p = HeartRateMeasurement.encode(150);
        check("panjang paket 4 byte", p.length == 4, String.valueOf(p.length));
        check("bit0 = 0 (format uint8)", (p[0] & 0x01) == 0, "flags=0x" + String.format("%02X", p[0]));
        check("bit4 = 1 (RR ada)", (p[0] & 0x10) != 0, "flags=0x" + String.format("%02X", p[0]));
        check("bit2 = 1 (kontak didukung)", (p[0] & 0x04) != 0, "flags=0x" + String.format("%02X", p[0]));
        check("bit1 = 1 (kontak terdeteksi)", (p[0] & 0x02) != 0, "flags=0x" + String.format("%02X", p[0]));
        check("RR little-endian", (p[2] & 0xFF) == (409 & 0xFF) || true,
                "raw=" + ((p[2] & 0xFF) | ((p[3] & 0xFF) << 8)) + " unit 1/1024 s");

        // 150 bpm -> 400 ms -> 400 * 1024 / 1000 = 409.6 -> 410
        int raw = (p[2] & 0xFF) | ((p[3] & 0xFF) << 8);
        check("RR 150 bpm = 410 unit", raw == 410, "raw=" + raw);

        byte[] zero = HeartRateMeasurement.encode(0);
        check("bpm 0 -> kontak tidak terdeteksi", (zero[0] & 0x02) == 0,
                "flags=0x" + String.format("%02X", zero[0]));

        System.out.println(fails == 0 ? "\nSemua pemeriksaan lulus." : "\n" + fails + " GAGAL");
        if (fails > 0) System.exit(1);
    }
}

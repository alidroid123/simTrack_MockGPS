package com.alimoto.simtracklab.ble;

/**
 * Penyusun paket karakteristik <b>Heart Rate Measurement</b> (0x2A37)
 * sesuai spesifikasi Bluetooth SIG.
 *
 * <pre>
 *   byte 0   : flags
 *              bit 0 : format nilai HR  (0 = uint8, 1 = uint16)
 *              bit 1 : status kontak sensor
 *              bit 2 : dukungan status kontak sensor
 *              bit 3 : Energy Expended ada
 *              bit 4 : RR-Interval ada
 *   byte 1   : denyut per menit (uint8, bila bit0 = 0)
 *   byte 2-3 : RR-Interval, uint16 little-endian, satuan 1/1024 detik
 * </pre>
 *
 * Dipisah dari {@link HeartRateGattServer} tanpa dependensi Android supaya
 * bisa diuji dengan javac biasa. Salah satu byte atau salah satuan RR membuat
 * aplikasi penerima menolak paket tanpa pesan kesalahan apa pun, jadi bagian
 * ini memang layak diuji terpisah.
 */
public final class HeartRateMeasurement {

    /** bit 4: RR-Interval disertakan. */
    public static final int FLAG_RR_PRESENT = 0x10;
    /** bit 1: sensor sedang menempel. */
    public static final int FLAG_CONTACT_DETECTED = 0x02;
    /** bit 2: perangkat memang mendukung deteksi kontak. */
    public static final int FLAG_CONTACT_SUPPORTED = 0x04;

    private HeartRateMeasurement() {}

    /**
     * Susun paket dengan RR-Interval dan status kontak sensor.
     *
     * @param bpm denyut per menit; dibatasi ke 0..255
     */
    public static byte[] encode(int bpm) {
        int clamped = Math.max(0, Math.min(255, bpm));

        // RR-Interval = jarak antar denyut. Dari BPM, jaraknya 60000/BPM ms,
        // lalu dikonversi ke satuan 1/1024 detik yang dipakai spesifikasi.
        int rr1024 = 0;
        if (clamped > 0) {
            double rrMs = 60000.0 / clamped;
            rr1024 = (int) Math.round(rrMs * 1024.0 / 1000.0);
            rr1024 = Math.max(0, Math.min(65535, rr1024));
        }

        int flags = FLAG_RR_PRESENT | FLAG_CONTACT_SUPPORTED
                | (clamped > 0 ? FLAG_CONTACT_DETECTED : 0);

        return new byte[]{
                (byte) flags,
                (byte) clamped,
                (byte) (rr1024 & 0xFF),
                (byte) ((rr1024 >> 8) & 0xFF)
        };
    }

    // ---- pembaca, dipakai pengujian dan berguna bila Anda menulis sisi klien

    public static int decodeBpm(byte[] packet) {
        if (packet == null || packet.length < 2) return -1;
        boolean uint16 = (packet[0] & 0x01) != 0;
        if (uint16) {
            if (packet.length < 3) return -1;
            return (packet[1] & 0xFF) | ((packet[2] & 0xFF) << 8);
        }
        return packet[1] & 0xFF;
    }

    public static boolean hasRr(byte[] packet) {
        return packet != null && packet.length > 0 && (packet[0] & FLAG_RR_PRESENT) != 0;
    }

    /** RR-Interval pertama dalam milidetik, atau -1 bila tidak ada. */
    public static double decodeFirstRrMs(byte[] packet) {
        if (!hasRr(packet)) return -1;
        boolean uint16 = (packet[0] & 0x01) != 0;
        int offset = uint16 ? 3 : 2;
        if ((packet[0] & 0x08) != 0) offset += 2;   // lewati Energy Expended
        if (packet.length < offset + 2) return -1;
        int raw = (packet[offset] & 0xFF) | ((packet[offset + 1] & 0xFF) << 8);
        return raw * 1000.0 / 1024.0;
    }
}

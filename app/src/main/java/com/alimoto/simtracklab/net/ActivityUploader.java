package com.alimoto.simtracklab.net;

import com.alimoto.simtracklab.export.JsonExporter;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.route.Http;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Mengirim hasil simulasi ke backend Anda sendiri.
 *
 * Yang dikirim adalah JSON dari {@link JsonExporter}, ditambah header:
 *
 *   X-SimTrack-Synthetic : true          - penanda eksplisit data sintetis
 *   X-SimTrack-Dataset   : <label>       - untuk memisahkan batch percobaan
 *   X-SimTrack-Signature : HMAC-SHA256   - agar server bisa memverifikasi
 *                                          bahwa payload benar dari alat ini
 *                                          dan tidak berubah di jalan
 *
 * Sisi server cukup menghitung HMAC yang sama dengan shared secret untuk
 * memastikan asal payload.
 */
public class ActivityUploader {

    private String endpointUrl = "";
    private String bearerToken = "";
    private String hmacSecret = "";
    private int timeoutMs = 30000;

    public void setEndpointUrl(String url) { this.endpointUrl = url == null ? "" : url.trim(); }
    public void setBearerToken(String t)   { this.bearerToken = t == null ? "" : t.trim(); }
    public void setHmacSecret(String s)    { this.hmacSecret = s == null ? "" : s.trim(); }
    public void setTimeoutMs(int ms)       { this.timeoutMs = ms; }

    public String getEndpointUrl() { return endpointUrl; }

    public UploadResult upload(SimulatedActivity act) {
        if (endpointUrl.isEmpty()) {
            return UploadResult.failure("Endpoint server belum diisi (Pengaturan > Server).");
        }
        if (!endpointUrl.startsWith("http://") && !endpointUrl.startsWith("https://")) {
            return UploadResult.failure("Endpoint harus diawali http:// atau https://");
        }
        try {
            String json = JsonExporter.toJson(act);
            List<String[]> headers = new ArrayList<>();
            headers.add(new String[]{"X-SimTrack-Synthetic", "true"});
            headers.add(new String[]{"X-SimTrack-Dataset",
                    act.config != null ? act.config.datasetLabel : "unlabeled"});
            headers.add(new String[]{"X-SimTrack-Generator", act.generatorVersion});
            if (!bearerToken.isEmpty()) {
                headers.add(new String[]{"Authorization", "Bearer " + bearerToken});
            }
            if (!hmacSecret.isEmpty()) {
                headers.add(new String[]{"X-SimTrack-Signature", hmacSha256(hmacSecret, json)});
            }
            String body = Http.postJson(endpointUrl, json,
                    headers.toArray(new String[0][]), timeoutMs);
            return UploadResult.success(body);
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            return UploadResult.failure("Gagal mengirim: " + m);
        }
    }

    public static String hmacSha256(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        byte[] raw = mac.doFinal(message.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder(64);
        for (byte b : raw) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}

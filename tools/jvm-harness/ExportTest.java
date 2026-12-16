import com.alimoto.trailpulse.model.*;
import com.alimoto.trailpulse.engine.*;
import com.alimoto.trailpulse.export.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class ExportTest {
    static Route route(double lengthM, double hillAmp) {
        Route r = new Route();
        r.name = "Uji ekspor";
        int n = (int) (lengthM / 10);
        for (int i = 0; i <= n; i++) {
            double d = i * 10.0;
            double[] ll = Geo.offsetMeters(-6.2088, 106.8456, d * 0.8, d * 0.6);
            r.geometry.add(new RoutePoint(ll[0], ll[1], 25 + hillAmp * Math.sin(d / 500.0)));
        }
        r.waypoints.add(r.geometry.get(0));
        r.waypoints.add(r.geometry.get(r.geometry.size() - 1));
        r.recompute();
        return r;
    }

    static void write(String path, String content) throws IOException {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(path), StandardCharsets.UTF_8)) {
            w.write(content);
        }
    }

    /** Tanda tangan HMAC-SHA256 atas JSON (pemeriksaan determinisme). */
    static String hmac(String secret, String message) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder sb = new StringBuilder(64);
        for (byte b : mac.doFinal(message.getBytes(StandardCharsets.UTF_8))) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    public static void main(String[] args) throws Exception {
        SimulationConfig cfg = new SimulationConfig();
        cfg.effort = EffortPreset.TEMPO;
        cfg.datasetLabel = "uji-ekspor";
        SimulatedActivity act = new ActivitySimulator(cfg, route(3000, 30)).runAll();

        String gpx = GpxWriter.write(act);
        String tcx = TcxWriter.write(act);
        String json = JsonExporter.toJson(act);
        write("/tmp/out.gpx", gpx);
        write("/tmp/out.tcx", tcx);
        write("/tmp/out.json", json);

        System.out.println("samples=" + act.samples.size());
        System.out.println("gpx bytes=" + gpx.length() + "  tcx=" + tcx.length() + "  json=" + json.length());
        System.out.println("hmac=" + hmac("rahasia", json).substring(0, 24) + "...");
        System.out.println("json head: " + json.substring(0, Math.min(360, json.length())));

        // determinisme ekspor
        SimulatedActivity act2 = new ActivitySimulator(new SimulationConfig() {{
            effort = EffortPreset.TEMPO; datasetLabel = "uji-ekspor";
        }}, route(3000, 30)).runAll();
        String j2 = JsonExporter.toJson(act2);
        // activityId acak per run, jadi bandingkan blok streams saja
        String s1 = json.substring(json.indexOf("\"streams\""));
        String s2 = j2.substring(j2.indexOf("\"streams\""));
        System.out.println("streams identik antar run dengan seed sama: " + s1.equals(s2));

        // cek nilai NaN / Infinity yang akan merusak JSON
        System.out.println("mengandung NaN/Infinity: " + (json.contains("NaN") || json.contains("Infinity")));
    }
}

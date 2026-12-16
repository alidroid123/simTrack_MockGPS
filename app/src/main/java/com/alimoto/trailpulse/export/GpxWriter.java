package com.alimoto.trailpulse.export;

import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.TrackSample;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * GPX 1.1 dengan Garmin TrackPointExtension (hr, cad, atemp) - format yang
 * diterima Strava, Garmin Connect, Golden Cheetah, dan sebagian besar
 * perangkat lunak analisis.
 */
public final class GpxWriter {

    private GpxWriter() {}

    public static String write(SimulatedActivity act) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));

        StringBuilder sb = new StringBuilder(act.samples.size() * 220 + 2048);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        sb.append("<gpx version=\"1.1\" creator=\"").append(esc(act.generatorVersion)).append("\"\n")
          .append("     xmlns=\"http://www.topografix.com/GPX/1/1\"\n")
          .append("     xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v1\"\n")
          .append("     xmlns:trailpulse=\"https://trailpulse.local/ns/1\">\n");

        sb.append("  <metadata>\n")
          .append("    <name>").append(esc(act.summary.name)).append("</name>\n")
          .append("    <time>").append(iso.format(new Date(act.summary.startEpochMs))).append("</time>\n");
        if (act.config != null && act.config.stampSyntheticMetadata) {
            sb.append("    <extensions>\n")
              .append("      <trailpulse:synthetic>true</trailpulse:synthetic>\n")
              .append("      <trailpulse:generator>").append(esc(act.generatorVersion)).append("</trailpulse:generator>\n")
              .append("      <trailpulse:dataset>").append(esc(act.config.datasetLabel)).append("</trailpulse:dataset>\n")
              .append("      <trailpulse:seed>").append(act.config.seed).append("</trailpulse:seed>\n")
              .append("    </extensions>\n");
        }
        sb.append("  </metadata>\n");

        sb.append("  <trk>\n    <name>").append(esc(act.summary.name)).append("</name>\n");
        String type = act.summary.type != null ? act.summary.type.name() : "RUN";
        if (act.summary.type != null && act.summary.type.isWorkout() && act.config != null
                && act.config.workout != null) {
            type = "WORKOUT_" + act.config.workout.kind.name();
        }
        sb.append("    <type>").append(type).append("</type>\n");
        sb.append("    <trkseg>\n");

        for (TrackSample s : act.samples) {
            if (!s.gpsFix) continue;
            sb.append(String.format(Locale.US,
                    "      <trkpt lat=\"%.7f\" lon=\"%.7f\">\n        <ele>%.1f</ele>\n        <time>%s</time>\n",
                    s.lat, s.lon, s.elevationM, iso.format(new Date(s.timestampMs))));
            sb.append("        <extensions><gpxtpx:TrackPointExtension>");
            if (s.heartRate > 0) sb.append("<gpxtpx:hr>").append(s.heartRate).append("</gpxtpx:hr>");
            if (s.cadence > 0)   sb.append("<gpxtpx:cad>").append(cadForGpx(s)).append("</gpxtpx:cad>");
            sb.append("<gpxtpx:atemp>")
              .append(String.format(Locale.US, "%.1f",
                      act.config != null ? act.config.environment.temperatureC : 25.0))
              .append("</gpxtpx:atemp>");
            sb.append("</gpxtpx:TrackPointExtension>");
            // gpxtpx:TrackPointExtension resmi cuma menerima hr/cad/speed/temp -
            // langkah kumulatif ditaruh sebagai sibling namespace sendiri
            // (trailpulse), bukan dipaksa masuk ke dalamnya, supaya parser yang
            // strict terhadap skema Garmin itu tidak menolak/mengabaikan
            // seluruh blok cuma karena satu child yang tidak dikenal.
            if (s.steps > 0) sb.append("<trailpulse:steps>").append(s.steps).append("</trailpulse:steps>");
            sb.append("</extensions>\n");
            sb.append("      </trkpt>\n");
        }

        sb.append("    </trkseg>\n  </trk>\n</gpx>\n");
        return sb.toString();
    }

    /** GPX cad untuk lari lazimnya dilaporkan per kaki (setengah spm). */
    private static int cadForGpx(TrackSample s) {
        return Math.min(254, Math.max(0, s.cadence));
    }

    static String esc(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }
}

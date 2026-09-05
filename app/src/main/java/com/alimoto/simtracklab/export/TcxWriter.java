package com.alimoto.simtracklab.export;

import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.model.TrackSample;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * TCX (Garmin Training Center). Lebih kaya daripada GPX: membawa jarak
 * kumulatif, kalori, kecepatan, watt, dan cadence secara eksplisit - berguna
 * kalau backend Anda mau membandingkan jarak yang dilaporkan perangkat
 * dengan jarak hasil hitung ulang dari koordinat.
 */
public final class TcxWriter {

    private TcxWriter() {}

    public static String write(SimulatedActivity act) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));

        String sport = act.summary.type != null && act.summary.type.isBike() ? "Biking" : "Running";

        StringBuilder sb = new StringBuilder(act.samples.size() * 320 + 2048);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
          .append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\"\n")
          .append("  xmlns:ns3=\"http://www.garmin.com/xmlschemas/ActivityExtension/v2\"\n")
          .append("  xmlns:simlab=\"https://simtracklab.local/ns/1\">\n")
          .append("  <Activities>\n    <Activity Sport=\"").append(sport).append("\">\n")
          .append("      <Id>").append(iso.format(new Date(act.summary.startEpochMs))).append("</Id>\n")
          .append("      <Lap StartTime=\"").append(iso.format(new Date(act.summary.startEpochMs))).append("\">\n")
          .append(String.format(Locale.US, "        <TotalTimeSeconds>%.1f</TotalTimeSeconds>%n", act.summary.elapsedSec))
          .append(String.format(Locale.US, "        <DistanceMeters>%.1f</DistanceMeters>%n", act.summary.distanceM))
          .append(String.format(Locale.US, "        <MaximumSpeed>%.3f</MaximumSpeed>%n", act.summary.maxSpeedMs))
          .append(String.format(Locale.US, "        <Calories>%d</Calories>%n", Math.round(act.summary.calories)))
          .append("        <AverageHeartRateBpm><Value>").append(act.summary.avgHr).append("</Value></AverageHeartRateBpm>\n")
          .append("        <MaximumHeartRateBpm><Value>").append(act.summary.maxHr).append("</Value></MaximumHeartRateBpm>\n")
          .append("        <Intensity>Active</Intensity>\n        <TriggerMethod>Manual</TriggerMethod>\n")
          .append("        <Track>\n");

        boolean bike = act.summary.type == ActivityType.RIDE || act.summary.type == ActivityType.MTB;

        for (TrackSample s : act.samples) {
            sb.append("          <Trackpoint>\n")
              .append("            <Time>").append(iso.format(new Date(s.timestampMs))).append("</Time>\n");
            if (s.gpsFix) {
                sb.append(String.format(Locale.US,
                        "            <Position><LatitudeDegrees>%.7f</LatitudeDegrees>"
                      + "<LongitudeDegrees>%.7f</LongitudeDegrees></Position>%n", s.lat, s.lon));
            }
            sb.append(String.format(Locale.US, "            <AltitudeMeters>%.1f</AltitudeMeters>%n", s.elevationM));
            sb.append(String.format(Locale.US, "            <DistanceMeters>%.1f</DistanceMeters>%n", s.distanceM));
            if (s.heartRate > 0) {
                sb.append("            <HeartRateBpm><Value>").append(s.heartRate).append("</Value></HeartRateBpm>\n");
            }
            if (bike && s.cadence > 0) {
                sb.append("            <Cadence>").append(Math.min(254, s.cadence)).append("</Cadence>\n");
            }
            sb.append("            <Extensions><ns3:TPX>")
              .append(String.format(Locale.US, "<ns3:Speed>%.3f</ns3:Speed>", s.speedMs));
            if (!bike && s.cadence > 0) sb.append("<ns3:RunCadence>").append(Math.min(254, s.cadence)).append("</ns3:RunCadence>");
            if (s.powerW > 0) sb.append("<ns3:Watts>").append(Math.round(s.powerW)).append("</ns3:Watts>");
            sb.append("</ns3:TPX>");
            // ns3:TPX (ActivityExtension v2) resmi cuma menerima Speed/Watts/
            // RunCadence - langkah kumulatif ditaruh sebagai sibling
            // namespace sendiri (simlab) di dalam Extensions yang sama,
            // bukan dipaksa jadi child ns3:TPX yang tidak dikenalinya.
            if (s.steps > 0) sb.append("<simlab:Steps>").append(s.steps).append("</simlab:Steps>");
            sb.append("</Extensions>\n")
              .append("          </Trackpoint>\n");
        }

        sb.append("        </Track>\n      </Lap>\n");
        // Skema TCX v2 (ActivityT): Notes lalu Extensions WAJIB di antara Lap
        // terakhir dan Creator, urutan lain ditolak validator schema-strict.
        // Notes = teks polos yang ditampilkan apa adanya oleh banyak alat
        // analisis (beda dari Extensions, yang kebanyakan diam-diam
        // diabaikan parser yang tidak mengenal namespace-nya) - dua lapis
        // ini yang sudah dipakai GPX (lihat GpxWriter), disamakan di sini
        // supaya toggle "Sertakan penanda data sintetis" konsisten di GPX,
        // TCX, dan JSON - sebelumnya TCX satu-satunya format yang diam-diam
        // tidak pernah menandai apa pun, apa pun posisi togglenya.
        if (act.config != null && act.config.stampSyntheticMetadata) {
            sb.append("      <Notes>Data sintetis dari SimTrackLab - bukan aktivitas GPS sungguhan.</Notes>\n")
              .append("      <Extensions>\n")
              .append("        <simlab:Synthetic>true</simlab:Synthetic>\n")
              .append("        <simlab:Generator>").append(GpxWriter.esc(act.generatorVersion)).append("</simlab:Generator>\n")
              .append("        <simlab:Dataset>").append(GpxWriter.esc(act.config.datasetLabel)).append("</simlab:Dataset>\n")
              .append("        <simlab:Seed>").append(act.config.seed).append("</simlab:Seed>\n")
              .append("      </Extensions>\n");
        }
        sb.append("      <Creator xsi:type=\"Device_t\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n")
          .append("        <Name>").append(GpxWriter.esc(act.generatorVersion)).append("</Name>\n")
          .append("      </Creator>\n")
          .append("    </Activity>\n  </Activities>\n</TrainingCenterDatabase>\n");
        return sb.toString();
    }
}

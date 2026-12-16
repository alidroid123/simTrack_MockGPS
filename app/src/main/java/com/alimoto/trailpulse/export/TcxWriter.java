package com.alimoto.trailpulse.export;

import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.model.WorkoutKind;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * TCX (Garmin Training Center). Lebih kaya daripada GPX: membawa jarak
 * kumulatif, kalori, kecepatan, watt, dan cadence secara eksplisit - berguna
 * kalau backend Anda mau membandingkan jarak yang dilaporkan perangkat
 * dengan jarak hasil hitung ulang dari koordinat.
 *
 * Langkah: skema TCX inti tidak punya kolom langkah. Yang resmi ada di
 * ekstensi Garmin ActivityExtension v2 tingkat Lap - {@code ns3:LX/ns3:Steps}
 * (total langkah satu Lap, tipe unsignedShort = maks. 65535). Itu yang
 * ditulis jam Garmin dan dibaca Garmin Connect, jadi itu yang dipakai di
 * sini untuk semua aktivitas berkaki (jalan, lari, hiking, permainan, HIIT,
 * dll). Sesi yang langkahnya melebihi batas itu dipecah jadi beberapa Lap.
 */
public final class TcxWriter {

    /** batas aman langkah per Lap (skema: unsignedShort) */
    private static final int MAX_STEPS_PER_LAP = 60000;

    private TcxWriter() {}

    public static String write(SimulatedActivity act) {
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));

        boolean workout = act.summary.type != null && act.summary.type.isWorkout();
        WorkoutKind kind = workout && act.config != null && act.config.workout != null
                ? act.config.workout.kind : null;
        WorkoutKind.Machine machine = kind != null ? kind.machine : WorkoutKind.Machine.NONE;
        // Skema TCX cuma mengenal Running/Biking/Other. Treadmill & sepeda
        // statis dipetakan ke olahraga aslinya supaya aplikasi penerima
        // menampilkan pace/kecepatan yang benar; sisanya "Other".
        String sport;
        if (!workout) sport = act.summary.type != null && act.summary.type.isBike() ? "Biking" : "Running";
        else if (machine == WorkoutKind.Machine.TREADMILL) sport = "Running";
        else if (machine == WorkoutKind.Machine.BIKE) sport = "Biking";
        else sport = "Other";

        boolean bike = act.summary.type == ActivityType.RIDE || act.summary.type == ActivityType.MTB
                || machine == WorkoutKind.Machine.BIKE;
        boolean footCadence = !bike && (!workout || machine == WorkoutKind.Machine.TREADMILL
                || (kind != null && kind.countsSteps));

        StringBuilder sb = new StringBuilder(act.samples.size() * 320 + 2048);
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
          .append("<TrainingCenterDatabase xmlns=\"http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2\"\n")
          .append("  xmlns:ns3=\"http://www.garmin.com/xmlschemas/ActivityExtension/v2\"\n")
          .append("  xmlns:trailpulse=\"https://trailpulse.local/ns/1\">\n")
          .append("  <Activities>\n    <Activity Sport=\"").append(sport).append("\">\n")
          .append("      <Id>").append(iso.format(new Date(act.summary.startEpochMs))).append("</Id>\n");

        // Potong jadi beberapa Lap hanya bila langkah satu Lap melewati batas skema.
        List<int[]> laps = new ArrayList<>();
        int lapStart = 0, stepsAtLapStart = 0;
        for (int i = 0; i < act.samples.size(); i++) {
            if (i > lapStart && act.samples.get(i).steps - stepsAtLapStart > MAX_STEPS_PER_LAP) {
                laps.add(new int[]{lapStart, i});
                lapStart = i;
                stepsAtLapStart = act.samples.get(i - 1).steps;
            }
        }
        laps.add(new int[]{lapStart, act.samples.size()});
        for (int[] lap : laps) {
            writeLap(sb, act, iso, lap[0], lap[1], laps.size() == 1, bike, footCadence, workout);
        }

        // Skema TCX v2 (ActivityT): Notes lalu Extensions WAJIB di antara Lap
        // terakhir dan Creator, urutan lain ditolak validator schema-strict.
        // Notes = teks polos yang ditampilkan apa adanya oleh banyak alat
        // analisis (beda dari Extensions, yang kebanyakan diam-diam
        // diabaikan parser yang tidak mengenal namespace-nya) - dua lapis
        // ini yang sudah dipakai GPX (lihat GpxWriter), disamakan di sini
        // supaya toggle "Sertakan penanda data sintetis" konsisten di GPX,
        // TCX, dan JSON.
        if (act.config != null && act.config.stampSyntheticMetadata) {
            sb.append("      <Notes>Data sintetis dari TrailPulse - bukan aktivitas GPS sungguhan.</Notes>\n")
              .append("      <Extensions>\n")
              .append("        <trailpulse:Synthetic>true</trailpulse:Synthetic>\n")
              .append("        <trailpulse:Generator>").append(GpxWriter.esc(act.generatorVersion)).append("</trailpulse:Generator>\n")
              .append("        <trailpulse:Dataset>").append(GpxWriter.esc(act.config.datasetLabel)).append("</trailpulse:Dataset>\n")
              .append("        <trailpulse:Seed>").append(act.config.seed).append("</trailpulse:Seed>\n")
              .append("      </Extensions>\n");
        }
        sb.append("      <Creator xsi:type=\"Device_t\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">\n")
          .append("        <Name>").append(GpxWriter.esc(act.generatorVersion)).append("</Name>\n")
          .append("      </Creator>\n")
          .append("    </Activity>\n  </Activities>\n</TrainingCenterDatabase>\n");
        return sb.toString();
    }

    /** Satu Lap TCX: ringkasan potongan sampel [from, to) lalu titik-titiknya. */
    private static void writeLap(StringBuilder sb, SimulatedActivity act, SimpleDateFormat iso,
                                 int from, int to, boolean whole, boolean bike,
                                 boolean footCadence, boolean workout) {
        boolean empty = to <= from;
        TrackSample last = empty ? null : act.samples.get(to - 1);
        TrackSample before = from > 0 ? act.samples.get(from - 1) : null;

        double maxSpeed = 0, hrSum = 0, cadSum = 0, powSum = 0, maxPow = 0;
        int hrN = 0, cadN = 0, powN = 0, maxHr = 0, maxCad = 0;
        for (int i = from; i < to; i++) {
            TrackSample s = act.samples.get(i);
            maxSpeed = Math.max(maxSpeed, s.speedMs);
            if (s.heartRate > 0) { hrSum += s.heartRate; hrN++; maxHr = Math.max(maxHr, s.heartRate); }
            if (s.cadence > 0)   { cadSum += s.cadence; cadN++; maxCad = Math.max(maxCad, s.cadence); }
            if (s.powerW > 0)    { powSum += s.powerW; powN++; maxPow = Math.max(maxPow, s.powerW); }
        }
        long startMs = before != null ? before.timestampMs : act.summary.startEpochMs;
        double startSec = before != null ? before.elapsedSec : 0;
        // Satu Lap: angka ringkasan dipakai apa adanya supaya sama persis
        // dengan yang tampil di Hasil / GPX / JSON.
        double time = whole ? act.summary.elapsedSec : (last != null ? last.elapsedSec - startSec : 0);
        double dist = whole ? act.summary.distanceM
                : (last != null ? last.distanceM - (before != null ? before.distanceM : 0) : 0);
        double kcal = whole ? act.summary.calories
                : (last != null ? last.calories - (before != null ? before.calories : 0) : 0);
        int avgHr = whole ? act.summary.avgHr : (hrN > 0 ? (int) Math.round(hrSum / hrN) : 0);
        int hrMax = whole ? act.summary.maxHr : maxHr;
        int steps = last != null ? last.steps - (before != null ? before.steps : 0) : 0;
        int avgCad = cadN > 0 ? (int) Math.round(cadSum / cadN) : 0;

        sb.append("      <Lap StartTime=\"").append(iso.format(new Date(startMs))).append("\">\n")
          .append(String.format(Locale.US, "        <TotalTimeSeconds>%.1f</TotalTimeSeconds>%n", time))
          .append(String.format(Locale.US, "        <DistanceMeters>%.1f</DistanceMeters>%n", dist))
          .append(String.format(Locale.US, "        <MaximumSpeed>%.3f</MaximumSpeed>%n",
                  whole ? act.summary.maxSpeedMs : maxSpeed))
          .append(String.format(Locale.US, "        <Calories>%d</Calories>%n", Math.round(kcal)));
        if (avgHr > 0) sb.append("        <AverageHeartRateBpm><Value>").append(avgHr).append("</Value></AverageHeartRateBpm>\n");
        if (hrMax > 0) sb.append("        <MaximumHeartRateBpm><Value>").append(hrMax).append("</Value></MaximumHeartRateBpm>\n");
        sb.append("        <Intensity>Active</Intensity>\n");
        if (bike && avgCad > 0) sb.append("        <Cadence>").append(Math.min(254, avgCad)).append("</Cadence>\n");
        sb.append("        <TriggerMethod>Manual</TriggerMethod>\n")
          .append("        <Track>\n");

        for (int i = from; i < to; i++) {
            TrackSample s = act.samples.get(i);
            sb.append("          <Trackpoint>\n")
              .append("            <Time>").append(iso.format(new Date(s.timestampMs))).append("</Time>\n");
            // Workout = latihan di satu tempat: tanpa Position, seperti yang
            // ditulis jam olahraga untuk sesi indoor.
            if (s.gpsFix && !workout) {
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
            if (footCadence && s.cadence > 0) sb.append("<ns3:RunCadence>").append(Math.min(254, s.cadence)).append("</ns3:RunCadence>");
            if (s.powerW > 0) sb.append("<ns3:Watts>").append(Math.round(s.powerW)).append("</ns3:Watts>");
            sb.append("</ns3:TPX>");
            // ns3:TPX resmi cuma menerima Speed/Watts/RunCadence - langkah
            // kumulatif per titik ditaruh sebagai sibling namespace sendiri
            // (trailpulse); total resminya ada di ns3:LX tingkat Lap di bawah.
            if (s.steps > 0) sb.append("<trailpulse:Steps>").append(s.steps).append("</trailpulse:Steps>");
            sb.append("</Extensions>\n")
              .append("          </Trackpoint>\n");
        }
        sb.append("        </Track>\n");

        // Ekstensi Lap resmi Garmin, urutan elemen sesuai skema LX:
        // AvgSpeed, MaxBikeCadence, AvgRunCadence, MaxRunCadence, Steps, AvgWatts, MaxWatts.
        StringBuilder lx = new StringBuilder();
        if (time > 0 && dist > 0) {
            double avgSpeed = whole && act.summary.avgSpeedMs > 0 ? act.summary.avgSpeedMs : dist / time;
            lx.append(String.format(Locale.US, "<ns3:AvgSpeed>%.3f</ns3:AvgSpeed>", avgSpeed));
        }
        if (bike && maxCad > 0) lx.append("<ns3:MaxBikeCadence>").append(Math.min(254, maxCad)).append("</ns3:MaxBikeCadence>");
        if (footCadence && avgCad > 0) {
            lx.append("<ns3:AvgRunCadence>").append(Math.min(254, avgCad)).append("</ns3:AvgRunCadence>")
              .append("<ns3:MaxRunCadence>").append(Math.min(254, maxCad)).append("</ns3:MaxRunCadence>");
        }
        if (steps > 0) lx.append("<ns3:Steps>").append(Math.min(65535, steps)).append("</ns3:Steps>");
        if (powN > 0) {
            lx.append("<ns3:AvgWatts>").append(Math.min(65535, Math.round(powSum / powN))).append("</ns3:AvgWatts>")
              .append("<ns3:MaxWatts>").append(Math.min(65535, Math.round(maxPow))).append("</ns3:MaxWatts>");
        }
        if (lx.length() > 0) {
            sb.append("        <Extensions><ns3:LX>").append(lx).append("</ns3:LX></Extensions>\n");
        }
        sb.append("      </Lap>\n");
    }
}

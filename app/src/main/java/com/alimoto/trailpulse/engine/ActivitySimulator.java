package com.alimoto.trailpulse.engine;

import com.alimoto.trailpulse.model.ActivitySummary;
import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.Geo;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Mesin simulasi utama. Dipakai dua cara:
 *
 *   - {@link #runAll()} untuk menghasilkan seluruh aktivitas sekaligus
 *     (dipakai saat generate batch / uji backend).
 *   - {@link #tick()} berulang untuk pemutaran real-time di layar.
 *
 * Urutan tiap langkah waktu:
 *   intensitas target -> gradien -> kecepatan target -> inersia kecepatan
 *   -> jarak -> kebutuhan VO2 -> HR (dengan lag) -> cadence/power/kalori
 *   -> derau GPS -> sampel.
 */
public class ActivitySimulator implements Simulator {

    private final SimulationConfig cfg;
    private final Route route;
    private final Rng rng;
    private final RouteWalker walker;
    private final PacingModel pacing;
    private final HeartRateModel hrModel;

    private final double dt;
    private final double totalRouteM;
    private final double targetTotalM;
    /** true bila titik awal & akhir jalur berdekatan (rute lingkar asli, atau
     *  hasil "Pulang-pergi") - lihat {@link #onRouteFor(double)}. */
    private final boolean closedLoop;

    private double elapsed = 0;
    private double distance = 0;
    private double speed = 0;
    private double movingSec = 0;
    private double calories = 0;
    private double stepsAccum = 0;
    private double pauseRemaining = 0;
    /** Jeda "ambil napas": berakhir saat HR sudah turun ke ambang ini (fraksi
     *  HRR) - bukan setelah hitungan detik yang tetap. -1 = jeda biasa. */
    private double resumeBelowHrr = -1;
    private double pauseElapsed = 0, pauseMinSec = 0;
    /** detik berturut-turut dengan HR sangat tinggi - pemicu berhenti karena capek */
    private double redlineSec = 0;
    private double nextPauseAtM;
    private double lastLat, lastLon;
    private boolean started = false;
    private boolean finished = false;
    /** Rasio jarak terekam : jarak di peta. Jejak sungguhan tidak pernah sama
     *  persis dengan garis rute - memotong tikungan, menyeberang, berkelok di
     *  trotoar, derau GPS - biasanya sedikit lebih panjang. */
    private final double distScale;
    /** Batas durasi efektif (detik), diacak di sekitar pilihan pengguna; 0 = tanpa batas. */
    private final double effectiveMaxSec;
    /** Detik tersisa "berdiri sebelum stop ditekan" setelah selesai. */
    private double tailRemaining = 0;
    private boolean tailStarted = false;

    private final List<TrackSample> emitted = new ArrayList<>();

    public ActivitySimulator(SimulationConfig cfg, Route route) {
        this.cfg = cfg;
        this.route = route;
        this.rng = new Rng(cfg.seed);
        this.walker = new RouteWalker(route);
        this.pacing = new PacingModel(cfg.athlete, cfg.activityType, cfg.effort,
                cfg.environment, rng, cfg.targetSpeedMs);
        this.hrModel = new HeartRateModel(cfg.athlete, cfg.environment, rng);
        this.dt = 1.0 / Math.max(0.1, cfg.sampleHz);
        this.totalRouteM = route.totalDistanceM;
        this.targetTotalM = totalRouteM * Math.max(1, cfg.loopCount);
        this.closedLoop = isClosedLoop(route);
        this.nextPauseAtM = nextPauseDistance(0);

        // Acakan "manusiawi" memakai aliran Rng tersendiri (tetap dari seed).
        Rng j = new Rng(cfg.seed ^ 0x2545F4914F6CDD1DL);
        this.distScale = Physiology.clamp(1.006 + j.gaussian() * 0.008, 0.99, 1.03);
        this.effectiveMaxSec = cfg.maxDurationSec > 0
                ? WorkoutSimulator.fuzzCap(j, cfg.maxDurationSec) : 0;
        // Jam ditekan "mulai", lalu beberapa detik sebelum benar-benar bergerak.
        this.pauseRemaining = j.range(1.5, 7);
        this.speed = 0;
    }

    @Override public boolean isFinished() { return finished; }
    @Override public double getElapsed() { return elapsed; }
    public double getDistance() { return distance; }
    @Override public double getTargetDistance() { return targetTotalM; }
    @Override public double progress() { return Physiology.clamp(distance / Math.max(1, targetTotalM), 0, 1); }
    @Override public List<TrackSample> getEmitted() { return emitted; }
    public HeartRateModel heartRate() { return hrModel; }
    public PacingModel pacing() { return pacing; }

    // ------------------------------------------------------------------ tick

    /** Majukan simulasi satu langkah. Mengembalikan null bila sudah selesai. */
    @Override public TrackSample tick() {
        if (finished) return null;

        elapsed += dt;
        double progress = Physiology.clamp(distance / Math.max(1, targetTotalM), 0, 1);
        double onRoute = onRouteFor(distance);

        double grade = walker.gradeAt(onRoute);
        double intensity = pacing.intensityAt(elapsed, progress);

        // --- jeda otomatis (lampu merah, persimpangan, ambil napas)
        boolean moving = true;
        boolean stopping = tailStarted;
        if (stopping) {
            // Sudah sampai / waktu habis: melambat, berdiri, baru menekan stop.
            tailRemaining -= dt;
            moving = false;
        } else if (pauseRemaining > 0) {
            pauseRemaining -= dt;
            pauseElapsed += dt;
            // jeda ambil napas selesai begitu napas & HR sudah pulih
            if (resumeBelowHrr >= 0 && pauseElapsed >= pauseMinSec
                    && hrModel.fractionHrr() <= resumeBelowHrr) {
                pauseRemaining = 0;
            }
            moving = false;
        } else if (cfg.simulateAutoPause && distance >= nextPauseAtM && distance < targetTotalM - 50) {
            startPause();
            nextPauseAtM = nextPauseDistance(distance);
            moving = false;
        } else if (cfg.simulateAutoPause && redlineSec > 75 && distance < targetTotalM - 150
                && rng.chance(dt / 40.0)) {
            // HR terlalu lama di ambang batas: berhenti sebentar sampai pulih.
            startRecoveryPause();
            moving = false;
        }

        // --- kecepatan target
        double targetSpeed;
        if (!moving) {
            targetSpeed = 0;
        } else {
            targetSpeed = pacing.speedForIntensity(intensity, grade);
            // melambat di tikungan tajam
            double turn = walker.turnSharpnessAt(onRoute);
            if (turn > 35) targetSpeed *= Physiology.clamp(1.0 - (turn - 35) / 260.0, 0.62, 1.0);
            // finish: sedikit menurun di 30 m terakhir
            if (targetTotalM - distance < 30) targetSpeed *= 0.85;
        }

        // --- inersia: massa tubuh tidak bisa berubah kecepatan seketika
        double tauSpeed = cfg.activityType.isBike() ? 7.0 : 4.0;
        if (targetSpeed < speed) tauSpeed *= 0.55;           // melambat lebih cepat
        speed += (targetSpeed - speed) * (1 - Math.exp(-dt / tauSpeed));
        if (speed < 0.12) speed = moving ? speed : 0;

        double stepDist = speed * dt;
        distance = Math.min(targetTotalM, distance + stepDist);
        if (moving && speed > 0.3) movingSec += dt;

        // --- kebutuhan metabolik dari kecepatan & gradien yang BENAR-BENAR terjadi
        double vo2 = vo2Demand(speed, grade);
        double hrRaw = hrModel.step(vo2, dt);
        pacing.accumulateFatigue(hrModel.fractionHrr(), dt);
        redlineSec = hrModel.fractionHrr() > 0.92 ? redlineSec + dt : Math.max(0, redlineSec - dt * 2);

        // --- cadence & langkah
        double cadence = 0;
        if (speed > 0.4) {
            cadence = Physiology.cadenceFor(cfg.activityType, speed, cfg.athlete.heightCm);
            cadence += rng.fractalNoise(37, elapsed, 22, 2) * 3.0;
            if (grade > 0.04) cadence += grade * 22;      // tanjakan: langkah lebih pendek & cepat
            if (grade < -0.05) cadence += Math.abs(grade) * 10;
        }
        if (cfg.activityType.isFoot()) stepsAccum += (cadence / 60.0) * dt;

        // --- power
        double power = powerAt(speed, grade);

        // --- kalori: rata-rata metode VO2 dan Keytel (HR), keduanya "active kcal"
        double kcalVo2 = Physiology.kcalPerMinFromVo2(vo2, cfg.athlete.weightKg);
        double kcalHrGross = Physiology.keytelKcalPerMin(cfg.athlete.sex, hrModel.smoothHr(),
                cfg.athlete.ageYears, cfg.athlete.weightKg, hrModel.getVo2max());
        double restKcalMin = Physiology.kcalPerMinFromVo2(2 * Physiology.VO2_REST, cfg.athlete.weightKg);
        double kcalHr = Math.max(0, kcalHrGross - restKcalMin);
        calories += ((kcalVo2 * 0.55 + kcalHr * 0.45) / 60.0) * dt;

        // --- posisi + derau GPS
        double[] pos = walker.positionAt(onRoute);
        double lat = pos[0], lon = pos[1], ele = pos[2];

        // Derau GPS punya dua komponen dan keduanya perlu ada:
        //   - hanyutan berkorelasi (multipath, geometri satelit) yang bergerak
        //     halus selama beberapa detik, dan
        //   - derau putih per-fix yang berbeda tiap sampel.
        // Kalau hanya komponen pertama yang dipakai, selisih koordinat antar
        // sampel jadi berulang dan itu terbaca sebagai jejak hasil interpolasi.
        double noiseScale = cfg.gpsNoiseMeters;
        double nN = rng.fractalNoise(53, elapsed, 9, 2) * noiseScale * 0.90
                  + rng.gaussian() * noiseScale * 0.15;
        double nE = rng.fractalNoise(71, elapsed, 9, 2) * noiseScale * 0.90
                  + rng.gaussian() * noiseScale * 0.15;
        double[] noisy = Geo.offsetMeters(lat, lon, nN, nE);

        boolean fix = true;
        if (rng.chance(cfg.gpsDropoutRate) && started) {
            fix = false;
            noisy[0] = lastLat; noisy[1] = lastLon;
        }
        lastLat = noisy[0]; lastLon = noisy[1];
        started = true;

        TrackSample s = new TrackSample();
        s.elapsedSec = elapsed;
        s.timestampMs = cfg.startEpochMs + (long) (elapsed * 1000);
        s.lat = noisy[0];
        s.lon = noisy[1];
        s.elevationM = ele + rng.fractalNoise(89, elapsed, 30, 2) * 0.8;
        s.accuracyM = Physiology.clamp(noiseScale * (fix ? rng.range(0.8, 2.2) : 8), 2, 45);
        s.gpsFix = fix;
        s.distanceM = distance * distScale;
        s.speedMs = speed * distScale;
        s.gradePct = grade * 100.0;
        s.bearingDeg = walker.bearingAt(onRoute);
        s.heartRate = (int) Math.round(hrRaw);
        s.cadence = (int) Math.round(Math.max(0, cadence));
        s.steps = (int) Math.round(stepsAccum);
        s.powerW = power;
        s.calories = calories;
        s.vo2 = vo2;
        s.moving = moving && speed > 0.3;

        emitted.add(s);

        boolean distanceDone = distance >= targetTotalM - 0.5;
        boolean timeUp = effectiveMaxSec > 0 && elapsed >= effectiveMaxSec;
        if (!tailStarted) {
            if (distanceDone || timeUp) {
                tailStarted = true;
                tailRemaining = rng.range(3, 22);
            }
        } else if (tailRemaining <= 0) {
            finished = true;
        }

        return s;
    }

    // ------------------------------------------------------------------ run

    /** Jalankan sampai selesai dan bangun objek aktivitas lengkap. */
    @Override public SimulatedActivity runAll() {
        int guard = 0;
        int maxTicks = 60 * 60 * 24;   // pengaman: maksimum 24 jam simulasi
        while (!finished && guard++ < maxTicks) tick();

        SimulatedActivity act = new SimulatedActivity();
        act.config = cfg;
        act.route = route;
        act.samples = emitted;
        act.summary = summarize(emitted);
        return act;
    }

    // ------------------------------------------------------------ internals

    private double vo2Demand(double speedMs, double grade) {
        switch (cfg.activityType) {
            case WALK:
            case HIKE:
                return Physiology.vo2Walking(speedMs * cfg.activityType.terrainCostFactor, grade);
            case RIDE:
            case MTB: {
                double p = powerAt(speedMs, grade);
                return Physiology.vo2Cycling(p, cfg.athlete.weightKg);
            }
            default: {
                // Gunakan Minetti untuk bagian lereng agar turunan curam tidak
                // dianggap "gratis" seperti pada ACSM linier.
                double flat = Physiology.vo2Running(speedMs * cfg.activityType.terrainCostFactor, 0);
                double factor = Physiology.gradeAdjustFactor(grade);
                return Physiology.VO2_REST + (flat - Physiology.VO2_REST) * factor;
            }
        }
    }

    private double powerAt(double speedMs, double grade) {
        double rho = cfg.environment.airDensity();
        double headwind = headwindComponent();
        if (cfg.activityType.isBike()) {
            double bikeMass = (cfg.activityType == ActivityType.MTB) ? 13.0 : 9.0;
            double crr = (cfg.activityType == ActivityType.MTB) ? 0.012 : 0.005;
            double cdA = (cfg.activityType == ActivityType.MTB) ? 0.42 : 0.32;
            return Physiology.cyclingPower(speedMs, grade, cfg.athlete.weightKg + bikeMass,
                    rho, crr, cdA, headwind, 0.97);
        }
        boolean walking = cfg.activityType == ActivityType.WALK
                       || cfg.activityType == ActivityType.HIKE;
        return Physiology.footPower(walking, speedMs, grade, cfg.athlete.weightKg, rho, headwind);
    }

    private double headwindComponent() {
        double bearing = walker.bearingAt(onRouteFor(distance));
        double rel = Math.toRadians(cfg.environment.windBearingDeg - bearing);
        return cfg.environment.windSpeedMs * Math.cos(rel);
    }

    /**
     * Jeda di jalan. Jenisnya diacak, dan lamanya ikut kondisi tubuh saat itu:
     *  - lampu merah / menyeberang: lamanya tidak bergantung tubuh;
     *  - minum / betulkan tali sepatu / cek ponsel: lebih lama kalau capek;
     *  - ambil napas: berakhir saat HR sudah turun cukup jauh.
     */
    private void startPause() {
        double hrr = hrModel.fractionHrr();
        double fatigue = pacing.getFatigue();
        double u = rng.nextDouble();
        resumeBelowHrr = -1;
        pauseElapsed = 0;
        if (u < 0.45) {
            pauseRemaining = rng.range(6, 25) + Math.pow(rng.nextDouble(), 1.6) * 75;   // lampu / menyeberang
        } else if (u < 0.80 || hrr < 0.55) {
            pauseRemaining = (rng.range(12, 45) + fatigue * rng.range(20, 90))
                    * Physiology.clamp(0.8 + hrr * 0.5, 0.8, 1.3);                      // minum / tali sepatu
        } else {
            startRecoveryPause();
        }
    }

    /** Berhenti ambil napas: minimal sebentar, lalu lanjut saat HR pulih. */
    private void startRecoveryPause() {
        double hrr = hrModel.fractionHrr();
        pauseElapsed = 0;
        pauseMinSec = rng.range(8, 20);
        resumeBelowHrr = Physiology.clamp(hrr - rng.range(0.15, 0.28), 0.35, 0.80);
        pauseRemaining = rng.range(90, 210);         // batas atas - biasanya selesai lebih dulu
        redlineSec = 0;
    }

    private double nextPauseDistance(double from) {
        double perKm = Math.max(0.05, cfg.pauseProbabilityPerKm);
        double meanGap = 1000.0 / perKm;
        double gap = -meanGap * Math.log(Math.max(1e-6, rng.nextDouble()));  // eksponensial
        return from + Physiology.clamp(gap, 180, meanGap * 3);
    }

    /**
     * Jalur lingkar asli (park loop) punya titik awal & akhir yang praktis
     * sama - lihat 30 m sebagai ambang "sama tempat", cukup longgar untuk
     * ketidaktepatan GPS/snap tapi cukup ketat untuk membedakannya dari rute
     * titik-ke-titik biasa.
     */
    private static boolean isClosedLoop(Route route) {
        List<RoutePoint> geo = route.geometry;
        if (geo == null || geo.size() < 2) return true;
        RoutePoint a = geo.get(0);
        RoutePoint b = geo.get(geo.size() - 1);
        return Geo.haversineMeters(a.lat, a.lon, b.lat, b.lon) < 30.0;
    }

    /**
     * Posisi di sepanjang jalur untuk jarak tempuh TOTAL (termasuk putaran
     * ulang) tertentu.
     *
     * Jalur lingkar ({@link #closedLoop}): dibungkus modulo apa adanya -
     * awal dan akhir jalur sudah praktis di tempat yang sama, jadi
     * pengulangan mulus tanpa lompatan.
     *
     * Jalur titik-ke-titik yang di-loop (mis. jalan lurus A ke B, dengan
     * "Jumlah putaran rute" > 1 TANPA "Pulang-pergi" diterapkan dulu):
     * dulu di sini posisi dan ELEVASI melompat seketika dari B kembali ke A
     * setiap putaran - seolah pelari teleportasi - dan itu terlihat sebagai
     * elevasi yang naik-turun tajam berulang seperti org loncat-loncat.
     * Sekarang jalur seperti ini dipantulkan bolak-balik (segitiga: maju
     * sampai B, mundur sampai A, maju lagi, ...) - pelari benar-benar
     * berbalik arah di ujung jalur, persis seperti yang harus terjadi
     * secara fisik di jalur yang tidak melingkar.
     */
    private double onRouteFor(double distanceM) {
        double d = Math.min(distanceM, targetTotalM);
        double span = Math.max(1, totalRouteM);
        if (closedLoop) {
            double onRoute = d % span;
            if (distanceM >= targetTotalM - 0.5) onRoute = totalRouteM;
            return onRoute;
        }
        double cycle = 2 * span;
        double pos = d % cycle;
        return pos <= span ? pos : cycle - pos;
    }

    // ------------------------------------------------------------- summary

    @Override public ActivitySummary summarize(List<TrackSample> samples) {
        ActivitySummary sum = new ActivitySummary();
        sum.activityId = UUID.randomUUID().toString();
        sum.type = cfg.activityType;
        sum.effort = cfg.effort;
        sum.startEpochMs = cfg.startEpochMs;
        sum.name = buildName();

        if (samples.isEmpty()) return sum;

        TrackSample last = samples.get(samples.size() - 1);
        sum.distanceM = last.distanceM;
        sum.elapsedSec = last.elapsedSec;
        sum.movingSec = movingSec;
        sum.calories = last.calories;
        sum.steps = last.steps;

        double hrSum = 0, cadSum = 0, powSum = 0;
        int hrN = 0, cadN = 0, powN = 0;
        double prevEle = samples.get(0).elevationM;
        double stepSec = 1.0 / Math.max(0.1, cfg.sampleHz);

        int hrRest = Physiology.restingHr(cfg.athlete);
        int hrr = Physiology.heartRateReserve(cfg.athlete);

        for (TrackSample s : samples) {
            if (s.speedMs > sum.maxSpeedMs) sum.maxSpeedMs = s.speedMs;
            if (s.heartRate > sum.maxHr) sum.maxHr = s.heartRate;
            if (s.heartRate > 0) { hrSum += s.heartRate; hrN++; }
            if (s.cadence > 0)   { cadSum += s.cadence; cadN++; }
            if (s.powerW > 0)    { powSum += s.powerW; powN++; }

            double dz = s.elevationM - prevEle;
            if (dz > 0.35) { sum.ascentM += dz; prevEle = s.elevationM; }
            else if (dz < -0.35) { sum.descentM -= dz; prevEle = s.elevationM; }

            double frac = (s.heartRate - hrRest) / (double) hrr;
            int zone = Physiology.zoneForFraction(frac);
            sum.hrZoneSeconds[zone - 1] += stepSec;
            if (frac > 0) sum.trainingLoad += frac * frac * (stepSec / 60.0) * 5;
        }

        sum.avgHr = hrN > 0 ? (int) Math.round(hrSum / hrN) : 0;
        sum.avgCadence = cadN > 0 ? (int) Math.round(cadSum / cadN) : 0;
        sum.avgPowerW = powN > 0 ? powSum / powN : 0;
        sum.avgSpeedMs = sum.movingSec > 0 ? sum.distanceM / sum.movingSec : 0;
        sum.normalizedPowerW = normalizedPower(samples, stepSec);
        sum.decouplingPct = decoupling(samples);
        return sum;
    }

    /** Normalized Power: rata-rata bergerak 30 detik, dipangkatkan 4, lalu akar 4. */
    private double normalizedPower(List<TrackSample> samples, double stepSec) {
        int window = (int) Math.max(1, Math.round(30 / stepSec));
        if (samples.size() < window) return 0;
        double running = 0, sum4 = 0;
        int n = 0;
        for (int i = 0; i < samples.size(); i++) {
            running += samples.get(i).powerW;
            if (i >= window) running -= samples.get(i - window).powerW;
            if (i >= window - 1) {
                double avg = running / window;
                sum4 += avg * avg * avg * avg;
                n++;
            }
        }
        return n > 0 ? Math.pow(sum4 / n, 0.25) : 0;
    }

    /**
     * Aerobic decoupling: rasio HR/pace paruh kedua dibanding paruh pertama.
     * Nilai wajar untuk usaha aerobik stabil adalah 0-8%. Data yang dibuat
     * dengan HR konstan akan menghasilkan ~0% dan itu sinyal mencurigakan.
     */
    private double decoupling(List<TrackSample> samples) {
        int half = samples.size() / 2;
        if (half < 30) return 0;
        double r1 = ratio(samples, 0, half);
        double r2 = ratio(samples, half, samples.size());
        if (r1 <= 0) return 0;
        return (r2 - r1) / r1 * 100.0;
    }

    /**
     * Rasio HR terhadap kecepatan yang sudah dinormalisasi gradien (GAP).
     * Tanpa normalisasi, rute yang naik di paruh pertama dan turun di paruh
     * kedua akan selalu terbaca "decoupling" padahal itu cuma efek medan.
     */
    private double ratio(List<TrackSample> s, int from, int to) {
        double hr = 0, sp = 0; int n = 0;
        for (int i = from; i < to; i++) {
            TrackSample t = s.get(i);
            if (t.speedMs > 0.5) {
                double gapSpeed = t.speedMs * Physiology.gradeAdjustFactor(t.gradePct / 100.0);
                hr += t.heartRate; sp += gapSpeed; n++;
            }
        }
        if (n == 0 || sp <= 0) return 0;
        return (hr / n) / (sp / n);
    }

    private String buildName() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(cfg.startEpochMs);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        String part = h < 10 ? "Pagi" : h < 15 ? "Siang" : h < 19 ? "Sore" : "Malam";
        return part + " " + cfg.activityType.label + " - " + cfg.effort.label;
    }
}

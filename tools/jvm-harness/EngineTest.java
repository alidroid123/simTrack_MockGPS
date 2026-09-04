import com.alimoto.simtracklab.model.*;
import com.alimoto.simtracklab.engine.*;
import java.util.*;

public class EngineTest {

    static Route syntheticRoute(double lat0, double lon0, double lengthM, double hillAmp) {
        Route r = new Route();
        r.name = "Uji sintetis";
        int n = (int) (lengthM / 10);
        for (int i = 0; i <= n; i++) {
            double d = i * 10.0;
            // lintasan zig-zag ringan supaya ada tikungan
            double dN = d * Math.cos(Math.toRadians(20 * Math.sin(d / 400.0)));
            double dE = d * Math.sin(Math.toRadians(20 * Math.sin(d / 400.0)));
            double[] ll = Geo.offsetMeters(lat0, lon0, dN * 0.7, dE * 0.7);
            double ele = 25 + hillAmp * Math.sin(d / 600.0) + 3 * Math.sin(d / 90.0);
            r.geometry.add(new RoutePoint(ll[0], ll[1], ele));
        }
        r.recompute();
        return r;
    }

    static void report(String title, SimulationConfig cfg, Route route) {
        ActivitySimulator sim = new ActivitySimulator(cfg, route);
        SimulatedActivity act = sim.runAll();
        ActivitySummary s = act.summary;
        int hrMax = Physiology.hrMax(cfg.athlete);
        int hrRest = Physiology.restingHr(cfg.athlete);
        System.out.printf(Locale.US,
            "%-34s %5.2f km | %s | pace %s /km | HR %d avg / %d max (rest %d, max %d, VO2max %.1f) | cad %d | %5.0f W (NP %.0f) | %4.0f kcal | steps %d | naik %.0f m | decoup %+.1f%% | zona %s%n",
            title,
            s.distanceM / 1000.0,
            fmtTime(s.elapsedSec),
            s.avgPaceString(),
            s.avgHr, s.maxHr, hrRest, hrMax, Physiology.vo2max(cfg.athlete),
            s.avgCadence, s.avgPowerW, s.normalizedPowerW, s.calories, s.steps, s.ascentM,
            s.decouplingPct, zoneStr(s));
    }

    static String zoneStr(ActivitySummary s) {
        StringBuilder sb = new StringBuilder();
        double tot = 0; for (double d : s.hrZoneSeconds) tot += d;
        for (int i = 0; i < 5; i++) sb.append(String.format(Locale.US, "%.0f%% ", 100 * s.hrZoneSeconds[i] / Math.max(1, tot)));
        return sb.toString().trim();
    }

    static String fmtTime(double sec) {
        int t = (int) sec;
        return String.format("%02d:%02d:%02d", t / 3600, (t % 3600) / 60, t % 60);
    }

    public static void main(String[] args) {
        Route flat = syntheticRoute(-6.2088, 106.8456, 5000, 4);
        Route hilly = syntheticRoute(-6.2088, 106.8456, 5000, 70);

        System.out.println("=== Sanity fisiologi ===");
        for (int age : new int[]{18, 25, 35, 45, 55, 65}) {
            AthleteProfile p = new AthleteProfile();
            p.ageYears = age;
            for (FitnessLevel f : FitnessLevel.values()) {
                p.fitness = f;
                System.out.printf(Locale.US, "umur %2d %-14s HRmax %3d rest %2d VO2max %4.1f  Z2=%3.0f  Z4=%3.0f bpm%n",
                    age, f.label, Physiology.hrMax(p), Physiology.restingHr(p), Physiology.vo2max(p),
                    Physiology.hrForFraction(p, 0.65), Physiology.hrForFraction(p, 0.85));
            }
        }

        System.out.println("\n=== Minetti grade adjust ===");
        for (double g : new double[]{-0.20,-0.10,-0.05,0,0.05,0.10,0.20}) {
            System.out.printf(Locale.US, "grade %+5.0f%%  faktor %.3f%n", g*100, Physiology.gradeAdjustFactor(g));
        }

        System.out.println("\n=== Skenario ===");
        // 1. pelari rekreasional 30 th, easy, datar
        SimulationConfig c1 = new SimulationConfig();
        report("30th rekreasional / Easy / datar", c1, flat);

        // 2. sama tapi berbukit
        SimulationConfig c2 = c1.copy();
        report("30th rekreasional / Easy / bukit", c2, hilly);

        // 3. umur 55, sedentary, jalan kaki
        SimulationConfig c3 = new SimulationConfig();
        c3.athlete.ageYears = 55; c3.athlete.fitness = FitnessLevel.SEDENTARY;
        c3.athlete.weightKg = 82; c3.activityType = ActivityType.WALK; c3.effort = EffortPreset.COMMUTE;
        report("55th sedentary / Jalan / datar", c3, flat);

        // 4. atlet kompetitif 25, threshold
        SimulationConfig c4 = new SimulationConfig();
        c4.athlete.ageYears = 25; c4.athlete.fitness = FitnessLevel.COMPETITIVE; c4.athlete.weightKg = 62;
        c4.effort = EffortPreset.THRESHOLD;
        report("25th kompetitif / Threshold / datar", c4, flat);

        // 5. interval
        SimulationConfig c5 = c4.copy();
        c5.effort = EffortPreset.INTERVAL_400;
        report("25th kompetitif / Interval 400", c5, flat);

        // 6. sepeda
        SimulationConfig c6 = new SimulationConfig();
        c6.activityType = ActivityType.RIDE; c6.effort = EffortPreset.STEADY;
        c6.athlete.fitness = FitnessLevel.TRAINED;
        report("Sepeda road / Steady / bukit", c6, hilly);

        // 7. wanita 42, tempo, panas
        SimulationConfig c7 = new SimulationConfig();
        c7.athlete.sex = Sex.FEMALE; c7.athlete.ageYears = 42; c7.athlete.weightKg = 58;
        c7.athlete.hrMaxFormula = AthleteProfile.HrMaxFormula.GULATI;
        c7.effort = EffortPreset.TEMPO; c7.environment.temperatureC = 34; c7.environment.humidityPct = 85;
        report("42th wanita / Tempo / panas 34C", c7, flat);

        // 8. long slow, 3 loop
        SimulationConfig c8 = new SimulationConfig();
        c8.effort = EffortPreset.LONG_SLOW; c8.loopCount = 4;
        report("Long slow 4 loop (20 km)", c8, flat);

        // Determinisme
        SimulationConfig d = new SimulationConfig();
        SimulatedActivity a = new ActivitySimulator(d, flat).runAll();
        SimulatedActivity b = new ActivitySimulator(d, flat).runAll();
        boolean same = a.samples.size() == b.samples.size();
        for (int i = 0; same && i < a.samples.size(); i++) {
            same = a.samples.get(i).heartRate == b.samples.get(i).heartRate
                && Math.abs(a.samples.get(i).lat - b.samples.get(i).lat) < 1e-12;
        }
        System.out.println("\nDeterministik dengan seed sama: " + same);

        // Sampel HR 60 detik pertama & di sekitar tanjakan
        SimulatedActivity h = new ActivitySimulator(c2, hilly).runAll();
        System.out.println("\n=== Jejak per 60 detik (rute berbukit) ===");
        System.out.println("t(min)  km   pace   grade%   HR   cad   W");
        for (int i = 0; i < h.samples.size(); i += 60) {
            TrackSample s = h.samples.get(i);
            int p = (int) s.paceSecPerKm();
            System.out.printf(Locale.US, "%5.1f  %4.2f  %2d:%02d  %+6.1f  %3d  %3d  %4.0f%n",
                s.elapsedSec/60, s.distanceM/1000, p/60, p%60, s.gradePct, s.heartRate, s.cadence, s.powerW);
        }
    }
}

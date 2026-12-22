package com.alimoto.trailpulse.engine;

import com.alimoto.trailpulse.model.ActivitySummary;
import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.model.WorkoutConfig;
import com.alimoto.trailpulse.model.WorkoutKind;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Mesin simulasi latihan di tempat (ActivityType.WORKOUT).
 *
 * Tidak ada rute: posisi diam di satu titik (lokasi gym), dan yang
 * disimulasikan adalah <b>jadwal beban</b> sesi - pemanasan, blok kerja dan
 * istirahat bergantian, pendinginan. Tiap detik:
 *
 *   fase jadwal -> beban target -> kebutuhan VO2 -> HR (model yang sama
 *   dengan aktivitas rute: lag, drift, panas, derau) -> cadence / repetisi /
 *   daya / jarak mesin -> kalori -> sampel.
 *
 * Beban target berasal dari dua sumber berbeda:
 *  - jenis tanpa alat (HIIT, beban, yoga, ...) memakai intensitas langsung
 *    sebagai fraksi HRR, diterjemahkan ke VO2 lewat VO2max atlet;
 *  - alat kardio memakai parameter fisiknya (kecepatan & tanjakan treadmill
 *    lewat persamaan ACSM, watt sepeda statis / rowing lewat efisiensi
 *    mekanis), jadi HR-nya mengikuti beban sungguhan, bukan angka karangan.
 *
 * Deterministik terhadap seed, sama seperti {@link ActivitySimulator}.
 */
public class WorkoutSimulator implements Simulator {

    /** Satu potongan jadwal sesi. */
    private static final class Segment {
        final int phase;
        final double start;
        final double dur;
        final int block, repeat;
        /** target repetisi set ini (latihan beban), sudah diacak per set */
        final int reps;
        /** pengali beban blok kerja ini - tiap interval sedikit lebih/kurang
         *  dari target, seperti orang sungguhan */
        final double load;
        /** detik (dari awal set) saat tiap repetisi selesai; null = merata */
        final double[] repEnds;

        Segment(int phase, double start, double dur, int block, int repeat) {
            this(phase, start, dur, block, repeat, 0, 1.0, null);
        }

        Segment(int phase, double start, double dur, int block, int repeat, int reps, double load) {
            this(phase, start, dur, block, repeat, reps, load, null);
        }

        Segment(int phase, double start, double dur, int block, int repeat, int reps, double load,
                double[] repEnds) {
            this.phase = phase; this.start = start; this.dur = dur;
            this.block = block; this.repeat = repeat; this.reps = reps; this.load = load;
            this.repEnds = repEnds;
        }

        Segment withDuration(double d) {
            return new Segment(phase, start, d, block, repeat, reps, load, repEnds);
        }

        double end() { return start + dur; }
    }

    private final SimulationConfig cfg;
    private final WorkoutConfig w;
    private final WorkoutKind kind;
    private final Rng rng;
    private final HeartRateModel hrModel;
    private final double dt;
    private final double vo2max;
    private final List<Segment> schedule = new ArrayList<>();
    private final double totalSec;
    /** batas durasi efektif (detik dinding); 0 = tanpa batas */
    private final double capSec;
    /** Detik "molor" karena tubuh belum pulih: jam jadwal berhenti sementara
     *  saat istirahat diperpanjang, jadi semua fase sesudahnya ikut bergeser. */
    private double shift = 0;
    private int extendSeg = -1;
    private double extendedInSeg = 0, extendAllowance = 0;
    private double pauseExtended = 0;

    private double elapsed = 0;
    private int segIdx = 0;
    private double distance = 0;
    private double calories = 0;
    private double stepsAccum = 0;
    private double ascent = 0;
    private int totalReps = 0;
    private double repsInSet = 0;
    private int repsSegment = -1;
    private double movingSec = 0;
    /** kecepatan sabuk treadmill saat ini - sabuk butuh beberapa detik untuk
     *  naik/turun ke kecepatan target, tidak melompat seketika */
    private double beltKmh = 0;

    // --- olahraga permainan: reli <-> jeda antar poin di dalam satu set
    private int gameSeg = -1;
    private boolean inRally = false;
    private double gameStateLeft = 0;
    /** pengali intensitas, kecepatan gerak, dan langkah reli yang sedang berjalan */
    private double rallyLevel = 1, rallyMove = 0, rallyCadence = 0;
    /** jeda antar poin ini: jalan ambil bola / balik posisi, atau diam */
    private double pauseMove = 0, pauseCadence = 0;
    private int rallies = 0;
    private boolean finished = false;

    private final List<TrackSample> emitted = new ArrayList<>();

    public WorkoutSimulator(SimulationConfig cfg) {
        this.cfg = cfg;
        this.w = cfg.workout != null ? cfg.workout : new WorkoutConfig();
        this.kind = w.kind;
        this.rng = new Rng(cfg.seed);
        this.hrModel = new HeartRateModel(cfg.athlete, cfg.environment, rng);
        this.dt = 1.0 / Math.max(0.1, cfg.sampleHz);
        this.vo2max = Physiology.vo2max(cfg.athlete);
        // Acakan jadwal memakai aliran Rng tersendiri (tetap dari seed), supaya
        // urutan derau HR/kadens tidak ikut bergeser saat jadwal berubah.
        Rng jitter = new Rng(cfg.seed ^ 0x5DEECE66DL);
        buildSchedule(jitter);
        double t = schedule.isEmpty() ? 0 : schedule.get(schedule.size() - 1).end();
        double cap = cfg.maxDurationSec > 0 ? fuzzCap(jitter, cfg.maxDurationSec) : 0;
        if (cap > 0) t = Math.min(t, cap);
        this.capSec = cap;
        // Jangan pernah berakhir tepat di menit bulat (mis. 30:00).
        double secOfMin = t % 60.0;
        if (secOfMin < 2 || secOfMin > 58) t += jitter.range(3, 17);
        this.totalSec = Math.max(dt, t);
    }

    // ------------------------------------------------------------ acakan

    /**
     * Durasi menit yang dipilih pengguna -> detik sungguhan: di sekitar angka
     * itu (±spread, sebaran normal) plus beberapa detik acak. Orang tidak
     * pernah pemanasan tepat 5:00.
     */
    static double fuzzMinutes(Rng j, double minutes, double spread) {
        double base = minutes * 60.0;
        double f = Physiology.clamp(1 + j.gaussian() * spread / 2, 1 - spread, 1 + spread);
        return Math.max(20, base * f + j.range(-12, 12));
    }

    /** Batas durasi (detik): berhenti di sekitar angka itu, tidak tepat. */
    static double fuzzCap(Rng j, double sec) {
        double jitter = Math.max(12, sec * 0.012) * j.range(-1, 1);
        if (Math.abs(jitter) < 3) jitter = jitter < 0 ? -3 - j.range(0, 5) : 3 + j.range(0, 5);
        return Math.max(30, sec + jitter);
    }

    /**
     * Repetisi satu set. Dengan beban sama, jumlah repetisi turun dari set ke
     * set, dan seberapa cepat turunnya bergantung pada lama istirahat:
     * istirahat ~1 menit -> turun sejak set ke-2; 2-3 menit -> baru sejak set
     * ke-3; >= 3-5 menit -> hampir terjaga (Miranda dkk. 2007; Ratamess dkk.
     * 2007; Willardson & Burkett 2005). Kebanyakan orang tidak berlatih
     * sampai gagal (menyisakan 1-3 repetisi), jadi penurunannya lebih landai
     * daripada di studi-studi itu.
     */
    private int setReps(Rng j, int r, int nr) {
        int base = Math.max(1, w.reps);
        if (base <= 3) return base;                     // set berat: target dipegang
        int rest = Math.max(0, w.restSec);
        int startDrop = rest < 75 ? 2 : rest < 150 ? 3 : 4;
        double perSet = rest < 75 ? 0.9 : rest < 150 ? 0.5 : 0.25;
        double drop = r >= startDrop ? perSet * (r - startDrop + 1) * 0.6 : 0;
        double d = j.gaussian() * 0.55 - drop;
        if (r == 1 && j.chance(0.15)) d += 1;          // set pertama masih segar
        int reps = (int) Math.round(base + d);
        return Math.max(Math.max(1, base - 4), Math.min(base + 2, reps));
    }

    /**
     * Seberapa patuh jenis latihan ini pada timer: 1 = mengikuti bunyi
     * timer/bel (Tabata, HIIT, ronde tinju), 0 = sepenuhnya menurut rasa
     * (angkat beban, kalistenik). Menentukan seberapa lebar istirahat
     * menyimpang dari angka yang dipilih pengguna.
     */
    private double timerDiscipline() {
        if (kind.isStrength()) return 0.15;
        switch (kind) {
            case TABATA:    return 0.95;
            case HIIT:      return 0.85;
            case BOXING:    return 0.85;
            case CIRCUIT:   return 0.55;
            case JUMP_ROPE: return 0.50;
            default:        return kind.isMachine() ? 0.70 : 0.55;
        }
    }

    /** Kebiasaan sesi ini (diacak sekali per sesi): ada hari orang
     *  beristirahat lebih lama/singkat, atau bergerak lebih cepat/lambat. */
    private double sessionRestBias = 1, sessionTempo = 1;

    /**
     * Lama satu istirahat (detik) dari angka pengguna, dialamikan.
     *
     * Dasar:
     *  - Istirahat yang ditentukan sendiri lebih lama dan lebih lebar
     *    sebarannya daripada yang ditetapkan: 3,7 +- 1,2 mnt vs 2,4 mnt
     *    (latihan tungkai), 51 +- 15 dtk vs 30 dtk (interval lari). Sebaran
     *    ini condong ke kanan - log-normal, bukan normal.
     *  - Istirahat merambat naik dari set ke set seiring lelah menumpuk
     *    (Ibbott dkk. 2019: set 3-5 squat 5RM lebih lama dari set 1).
     *  - Sesekali jeda molor jauh: minum, cek HP, ngobrol, menunggu alat;
     *    jauh lebih sering saat ganti gerakan/alat.
     *  - Sesi bertimer mengikuti bunyi timer, hanya telat reaksi 0-2 dtk.
     *
     * @param setIdx  urutan istirahat dalam blok (1 = sesudah set pertama)
     * @param hard    0..1, seberapa berat set sebelumnya (dekat gagal)
     * @param block   jeda antar blok / ganti gerakan
     */
    private double naturalRest(Rng j, double nominal, int setIdx, double hard, boolean block) {
        double p = timerDiscipline(), self = 1 - p;
        double median = (1 + self * 0.28) * Math.pow(sessionRestBias, self);
        median *= 1 + self * 0.055 * Math.max(0, setIdx - 1);     // lelah menumpuk
        median *= 1 + self * 0.12 * Physiology.clamp(hard, 0, 1);  // set barusan berat
        if (block) median *= 1 + self * 0.10;                      // pindah alat / ganti beban
        double sigma = 0.035 + self * 0.21;
        double z = Physiology.clamp(j.gaussian(), -2.4, 2.6);
        double sec = nominal * median * Math.exp(z * sigma);
        // jeda terdistraksi - hanya bila tidak terikat timer; sesi bertimer
        // (Tabata, HIIT) jalan terus mengikuti bunyi berikutnya
        double loose = Physiology.clamp((self - 0.3) / 0.7, 0, 1);
        double distract = loose * (block ? 0.30 : 0.10);
        if (j.chance(distract)) sec += j.range(8, 18 + nominal * 0.45 + (block ? 50 : 0));
        // reaksi terhadap bunyi timer / bersiap kembali ke posisi
        sec += j.range(0, 0.6 + 1.4 * p);
        // patuh timer: hampir tidak pernah lebih singkat dari timer
        return Math.max(nominal * (0.80 + 0.17 * p), sec);
    }

    /**
     * Satu set beban/kalistenik dari repetisi ke repetisi.
     *
     *  - Persiapan sebelum repetisi pertama: ambil/angkat beban, atur
     *    posisi, tarik napas; set pertama tiap gerakan lebih lama (atur alat).
     *  - Repetisi melambat seiring lelah: kecepatan fase konsentrik turun
     *    makin dekat ke gagal ("velocity loss", Sanchez-Medina & Gonzalez-
     *    Badillo 2011), sementara fase eksentrik relatif tetap. Perlambatan
     *    menumpuk di repetisi-repetisi terakhir.
     *  - Repetisi akhir kadang diselingi tarikan napas di posisi atas.
     *  - Sesudah repetisi terakhir: taruh beban.
     *
     * @return {durasi set, tingkat berat 0..1, waktu selesai rep 1..n}
     */
    private Object[] strengthSet(Rng j, int reps, int r, int nr) {
        double tempo = Math.max(0.5, w.tempoSec) * sessionTempo
                * Physiology.clamp(1 + j.gaussian() * 0.05, 0.85, 1.2);
        double fatigue = nr > 1 ? (r - 1) / (double) (nr - 1) : 0.5;
        double near = Physiology.clamp(0.35 + 0.40 * fatigue
                + (w.restSec < 75 ? 0.12 : 0) + j.gaussian() * 0.08, 0.15, 1.0);
        double t = j.range(1.5, 5.0) + (r == 1 ? j.range(1.5, 7.0) : 0);
        double[] ends = new double[reps];
        for (int i = 1; i <= reps; i++) {
            double x = i / (double) reps;
            double rd = tempo * (1 + near * 0.45 * x * x * x)
                    * Physiology.clamp(1 + j.gaussian() * 0.06, 0.85, 1.2);
            if (i > 1 && j.chance(near * 0.30 * x)) t += j.range(0.8, 3.0);
            t += rd;
            ends[i - 1] = t;
        }
        t += j.range(1.0, 3.5);
        return new Object[]{t, near, ends};
    }

    // ------------------------------------------------------------- jadwal

    /**
     * Jadwal sesi dari parameter pengguna, dengan variasi alami: tiap fase
     * sedikit lebih panjang/pendek dari angka yang dipilih, istirahat cenderung
     * molor beberapa detik, set beban punya jumlah repetisi & tempo sendiri,
     * dan ada jeda beberapa detik sebelum tombol stop ditekan di akhir.
     */
    private void buildSchedule(Rng j) {
        sessionRestBias = Math.exp(Physiology.clamp(j.gaussian(), -2, 2) * 0.10);
        sessionTempo = Math.exp(Physiology.clamp(j.gaussian(), -2, 2) * 0.06);
        double p = timerDiscipline();
        double t = 0;
        if (w.warmupMin > 0) {
            double d = fuzzMinutes(j, w.warmupMin, 0.12);
            schedule.add(new Segment(TrackSample.PHASE_WARMUP, t, d, 0, 0));
            t += d;
        }
        if (!w.usesIntervals()) {
            double main = fuzzMinutes(j, Math.max(1, w.mainMin), 0.05);
            double load = Physiology.clamp(1 + j.gaussian() * 0.025, 0.94, 1.06);
            schedule.add(new Segment(TrackSample.PHASE_MAIN, t, main, 1, 1, 0, load));
            t += main;
        } else if (kind.isGame()) {
            // Lama satu set/game sangat bergantung jalannya pertandingan:
            // skor ketat bisa jauh lebih lama dari biasanya.
            int nb = Math.max(1, w.blocks);
            for (int b = 1; b <= nb; b++) {
                double set = Math.max(60, w.workSec * Physiology.clamp(1 + j.gaussian() * 0.13, 0.7, 1.4)
                        + j.range(-15, 15));
                double load = Physiology.clamp(1 + j.gaussian() * 0.04, 0.9, 1.1);
                schedule.add(new Segment(TrackSample.PHASE_WORK, t, set, b, 1, 0, load));
                t += set;
                if (b < nb && w.blockRestSec > 0) {
                    double rest = naturalRest(j, w.blockRestSec, b, 0.5, true);
                    schedule.add(new Segment(TrackSample.PHASE_BLOCK_REST, t, rest, b, 1));
                    t += rest;
                }
            }
        } else {
            int nb = Math.max(1, w.blocks), nr = Math.max(1, w.repeats);
            for (int b = 1; b <= nb; b++) {
                double hard = 0.5;
                for (int r = 1; r <= nr; r++) {
                    double work;
                    int reps = 0;
                    double[] repEnds = null;
                    if (kind.isStrength()) {
                        reps = setReps(j, r, nr);
                        Object[] set = strengthSet(j, reps, r, nr);
                        work = (Double) set[0];
                        hard = (Double) set[1];
                        repEnds = (double[]) set[2];
                    } else {
                        // Bertimer: hampir tepat (bunyi timer yang menutup interval).
                        // Menurut rasa (circuit, alat): lebih lebar, dan interval
                        // akhir di blok cenderung sedikit lebih pendek (lelah).
                        double self = 1 - p;
                        double fade = nr > 1 ? (r - 1) / (double) (nr - 1) : 0;
                        double f = Math.exp(Physiology.clamp(j.gaussian(), -2.5, 2.5)
                                * (0.012 + self * 0.07)) * (1 - self * 0.04 * fade);
                        work = w.workSec * f + j.range(-0.6, 0.9);
                        hard = 0.4 + 0.5 * fade;
                    }
                    work = Math.max(3, work);
                    double load = Physiology.clamp(1 + j.gaussian() * 0.035, 0.9, 1.1);
                    schedule.add(new Segment(TrackSample.PHASE_WORK, t, work, b, r, reps, load, repEnds));
                    t += work;
                    if (r < nr && w.restSec > 0) {
                        double rest = naturalRest(j, w.restSec, r, hard, false);
                        schedule.add(new Segment(TrackSample.PHASE_REST, t, rest, b, r));
                        t += rest;
                    }
                }
                if (b < nb && w.blockRestSec > 0) {
                    double rest = naturalRest(j, w.blockRestSec, b, hard, true);
                    schedule.add(new Segment(TrackSample.PHASE_BLOCK_REST, t, rest, b, nr));
                    t += rest;
                }
            }
        }
        if (w.cooldownMin > 0) {
            double d = fuzzMinutes(j, w.cooldownMin, 0.12);
            schedule.add(new Segment(TrackSample.PHASE_COOLDOWN, t, d, 0, 0));
            t += d;
        }
        // Beberapa detik sebelum tombol stop benar-benar ditekan.
        if (!schedule.isEmpty()) {
            int last = schedule.size() - 1;
            Segment seg = schedule.get(last);
            schedule.set(last, seg.withDuration(seg.dur + j.range(3, 20)));
        }
    }

    /** Potongan jadwal pada detik ke-t (t selalu maju, jadi cukup satu penunjuk). */
    private Segment segmentAt(double t) {
        while (segIdx < schedule.size() - 1 && t >= schedule.get(segIdx).end()) segIdx++;
        return schedule.isEmpty() ? new Segment(TrackSample.PHASE_MAIN, 0, totalSec, 1, 1)
                                  : schedule.get(segIdx);
    }

    // ------------------------------------------------------------- simulator

    @Override public boolean isFinished() { return finished; }
    @Override public double getElapsed() { return elapsed; }
    @Override public double progress() { return Physiology.clamp((elapsed - shift) / totalSec, 0, 1); }
    @Override public double getTargetDistance() { return 0; }
    @Override public List<TrackSample> getEmitted() { return emitted; }

    /** Durasi total jadwal (detik). */
    public double getTotalSec() { return totalSec; }

    @Override
    public TrackSample tick() {
        if (finished) return null;
        elapsed += dt;

        double t = elapsed - shift;                       // waktu menurut jadwal
        Segment seg = segmentAt(t - dt * 0.5);
        // Istirahat baru selesai kalau tubuh sudah cukup pulih: di ujung fase
        // istirahat, selama HR masih jauh di atas target istirahat, jadwal
        // "ditahan" sebentar. Orang sungguhan memang menunggu napasnya tenang
        // sebelum set / ronde berikutnya.
        if ((seg.phase == TrackSample.PHASE_REST || seg.phase == TrackSample.PHASE_BLOCK_REST)
                && seg.end() - t < dt * 1.5) {
            if (extendSeg != segIdx) {
                extendSeg = segIdx;
                extendedInSeg = 0;
                // Sesi bertimer (HIIT, Tabata, alat kardio, ...) kebanyakan
                // mengikuti bunyi timer - hanya sesekali telat beberapa detik.
                // Latihan bertempo sendiri (beban, kalistenik) dan jeda antar
                // ronde boleh molor lebih jauh. Jatahnya diacak per istirahat.
                boolean selfPaced = kind.isStrength() || seg.phase == TrackSample.PHASE_BLOCK_REST;
                // Jadwal sudah membawa variasi alami; ini hanya tambahan
                // kalau napas memang belum tenang.
                extendAllowance = selfPaced ? seg.dur * rng.range(0.05, 0.25)
                        : rng.chance(0.25) ? Math.min(seg.dur * 0.2, rng.range(1, 4)) : 0;
            }
            double target = Math.min(w.restIntensity, w.workIntensity) + 0.18;
            double over = hrModel.fractionHrr() - target;
            if (over > 0 && extendedInSeg < extendAllowance
                    && rng.chance(Physiology.clamp(over / 0.12, 0.3, 0.95))) {
                shift += dt;
                extendedInSeg += dt;
                t -= dt;
            }
        }
        double local = Physiology.clamp((t - seg.start) / Math.max(1, seg.dur), 0, 1);
        int phase = seg.phase;
        boolean active = phase == TrackSample.PHASE_WORK || phase == TrackSample.PHASE_MAIN;
        boolean resting = phase == TrackSample.PHASE_REST || phase == TrackSample.PHASE_BLOCK_REST;

        double speed = 0, grade = 0, power = 0, cadence = 0, vo2;
        double noise = rng.fractalNoise(23, elapsed, 60, 3);

        switch (kind.machine) {
            case TREADMILL: {
                double target = treadmillSpeedKmh(phase, local);
                // Sabuk naik ~1.2 km/j per detik dan turun ~1.5 km/j per detik.
                beltKmh += Physiology.clamp(target - beltKmh, -1.5 * dt, 1.2 * dt);
                speed = Math.max(0, beltKmh / 3.6 * (1 + noise * 0.01));
                grade = (active ? w.inclinePct : Math.min(w.inclinePct, 1.0)) / 100.0;
                boolean walking = speed < 2.0;
                vo2 = walking ? Physiology.vo2Walking(speed, grade) : Physiology.vo2Running(speed, grade);
                power = Physiology.footPower(walking, speed, grade, cfg.athlete.weightKg,
                        cfg.environment.airDensity(), -speed); // treadmill: tanpa hambatan udara
                ActivityType gait = walking ? ActivityType.WALK : ActivityType.RUN;
                cadence = Physiology.cadenceFor(gait, speed, cfg.athlete.heightCm)
                        + rng.fractalNoise(37, elapsed, 22, 2) * 2.5;
                ascent += speed * Math.max(0, grade) * dt;
                break;
            }
            case BIKE: {
                power = w.powerW * machineLoad(phase, local) * (active ? seg.load : 1) * (1 + noise * 0.04);
                power = Math.max(0, power);
                vo2 = Physiology.vo2Cycling(power, cfg.athlete.weightKg);
                speed = virtualBikeSpeed(power);
                cadence = w.machineCadence * (active ? 1.0 : resting ? 0.85 : 0.92)
                        + rng.fractalNoise(37, elapsed, 15, 2) * 2.0;
                break;
            }
            case ROWER: {
                power = w.powerW * machineLoad(phase, local) * (active ? seg.load : 1) * (1 + noise * 0.05);
                power = Math.max(0, power);
                // efisiensi kotor ergometer dayung ~20%; 1 L O2 ~ 20.9 kJ
                double metabolicW = power / 0.20;
                vo2 = Physiology.VO2_REST
                        + metabolicW * 60.0 / 20900.0 * 1000.0 / Math.max(30, cfg.athlete.weightKg);
                // Concept2: pace (dtk/m) = (2.80 / P)^(1/3)
                speed = power > 1 ? Math.cbrt(power / 2.80) : 0;
                cadence = active ? w.machineCadence : resting ? 19 : Math.max(18, w.machineCadence * 0.8);
                cadence += rng.fractalNoise(37, elapsed, 15, 2) * 1.2;
                break;
            }
            case NONE:
            default: {
                if (kind.isGame() && phase == TrackSample.PHASE_WORK) {
                    double[] g = gameTick(seg, noise);
                    vo2 = g[0]; speed = g[1]; cadence = g[2];
                    break;
                }
                double intensity = intensityFor(phase, local);
                if (active) intensity = intensity * seg.load + noise * kind.variability;
                intensity = Physiology.clamp(intensity, 0.05, 1.02);
                vo2 = Physiology.VO2_REST + intensity * (vo2max - Physiology.VO2_REST);
                if (kind.cadenceHigh > 0 && !resting) {
                    double frac = Physiology.clamp((intensity - 0.35) / 0.55, 0, 1);
                    cadence = kind.cadenceLow + (kind.cadenceHigh - kind.cadenceLow) * frac;
                    if (!active) cadence *= 0.85;
                    cadence += rng.fractalNoise(37, elapsed, 18, 2) * 3.0;
                }
                break;
            }
        }
        cadence = Math.max(0, cadence);

        double hr = hrModel.step(vo2, dt);

        // --- langkah / lompatan
        if (kind.countsSteps || kind.machine == WorkoutKind.Machine.TREADMILL) {
            stepsAccum += cadence / 60.0 * dt;
            // istirahat antar interval/ronde: tetap jalan-jalan kecil, ambil napas
            if (resting && cadence <= 0) stepsAccum += incidentalSteps(18, 40) * dt;
        } else if (kind.machine == WorkoutKind.Machine.NONE) {
            // Beban, kalistenik, yoga, pilates: tidak ada langkah ritmis, tapi
            // jam tetap mencatat langkah kecil - jalan ke rak, ganti beban,
            // ambil minum, pindah posisi matras.
            if (resting) stepsAccum += incidentalSteps(10, 30) * dt;
            else if (phase == TrackSample.PHASE_WARMUP || phase == TrackSample.PHASE_COOLDOWN)
                stepsAccum += incidentalSteps(kind.isStrength() ? 15 : 4, kind.isStrength() ? 45 : 14) * dt;
            else if (kind.isStrength()) stepsAccum += incidentalSteps(0, 4) * dt;
        } else if (resting || phase == TrackSample.PHASE_WARMUP && local < 0.05) {
            // sepeda statis / rowing: turun dari alat sebentar
            stepsAccum += incidentalSteps(0, 12) * dt;
        }

        // --- repetisi (beban & kalistenik): target set ini (sudah diacak per
        // set) dicapai merata sepanjang durasi set
        if (kind.isStrength() && phase == TrackSample.PHASE_WORK && seg.reps > 0) {
            if (repsSegment != segIdx) { repsSegment = segIdx; repsInSet = 0; }
            double before = Math.floor(repsInSet);
            if (seg.repEnds != null) {
                // repetisi dihitung saat benar-benar selesai (sudah termasuk
                // persiapan & perlambatan karena lelah)
                double into = t - seg.start;
                int done = 0;
                while (done < seg.repEnds.length && seg.repEnds[done] <= into) done++;
                repsInSet = Math.max(repsInSet, done);
            } else {
                repsInSet = Math.min(seg.reps, repsInSet + dt * seg.reps / Math.max(1, seg.dur - 1));
            }
            totalReps += (int) (Math.floor(repsInSet) - before);
        }

        distance += speed * dt;
        boolean moving = !resting && (!kind.isGame() || phase != TrackSample.PHASE_WORK
                || inRally || speed > 0.3);
        if (moving) movingSec += dt;

        // --- kalori: campuran metode VO2 & Keytel (HR), seperti ActivitySimulator
        double kcalVo2 = Physiology.kcalPerMinFromVo2(vo2, cfg.athlete.weightKg);
        double kcalHrGross = Physiology.keytelKcalPerMin(cfg.athlete.sex, hrModel.smoothHr(),
                cfg.athlete.ageYears, cfg.athlete.weightKg, vo2max);
        double restKcalMin = Physiology.kcalPerMinFromVo2(2 * Physiology.VO2_REST, cfg.athlete.weightKg);
        double kcalHr = Math.max(0, kcalHrGross - restKcalMin);
        double kcalMin = kcalVo2 * 0.55 + kcalHr * 0.45;
        // Latihan beban menaikkan HR lebih tinggi dari kebutuhan oksigennya
        // (respons pressor saat mengejan) - energi sesungguhnya lebih rendah
        // dari yang tersirat dari HR.
        if (kind.isStrength()) kcalMin *= 0.80;
        calories += kcalMin / 60.0 * dt;

        TrackSample s = new TrackSample();
        s.elapsedSec = elapsed;
        s.timestampMs = cfg.startEpochMs + (long) (elapsed * 1000);
        s.lat = w.lat;
        s.lon = w.lon;
        s.elevationM = w.elevationM;
        s.accuracyM = Physiology.clamp(8 + rng.range(-2, 4), 4, 20);
        s.gpsFix = true;
        s.distanceM = distance;
        s.speedMs = speed;
        s.gradePct = grade * 100.0;
        s.bearingDeg = 0;
        s.heartRate = (int) Math.round(hr);
        s.cadence = (int) Math.round(cadence);
        s.steps = (int) Math.round(stepsAccum);
        s.powerW = power;
        s.calories = calories;
        s.vo2 = vo2;
        s.moving = moving;
        s.phase = phase;
        s.block = seg.block;
        s.repeat = seg.repeat;
        s.reps = totalReps;
        emitted.add(s);

        if (t >= totalSec - 1e-6 || (capSec > 0 && elapsed >= capSec)) finished = true;
        return s;
    }

    /**
     * Satu langkah olahraga permainan di dalam set: reli dan jeda antar poin
     * bergantian. Tiap reli punya lama, intensitas, kecepatan gerak, dan
     * tempo langkah sendiri; jeda kadang dipakai jalan mengambil bola /
     * kembali ke posisi, kadang diam, sesekali jadi jeda panjang (time-out,
     * pindah sisi, ganti pemain). HR tidak mengikuti tiap reli seketika -
     * model HR menghaluskannya - jadi hasilnya naik-turun gergaji khas
     * permainan, bukan kotak-kotak.
     *
     * @return {vo2, kecepatan m/dtk, langkah per menit}
     */
    private double[] gameTick(Segment seg, double noise) {
        WorkoutKind.Game g = kind.game;
        if (gameSeg != segIdx) {             // set baru: mulai dari servis pertama
            gameSeg = segIdx;
            inRally = false;
            gameStateLeft = rng.range(3, 9);
            pauseMove = 0.4; pauseCadence = 40;
        }
        gameStateLeft -= dt;
        // Belum siap servis: napas masih tersengal -> jeda antar poin molor
        // beberapa detik (maks. ~15 dtk per poin).
        if (gameStateLeft <= 0 && !inRally && pauseExtended < 15
                && hrModel.fractionHrr() > w.restIntensity + 0.28 && rng.chance(0.8)) {
            double extra = rng.range(1, 3);
            gameStateLeft = extra;
            pauseExtended += extra;
        }
        if (gameStateLeft <= 0) {
            pauseExtended = 0;
            if (inRally) {
                inRally = false;
                boolean longBreak = rng.chance(g.longBreakChance);
                gameStateLeft = longBreak ? rng.range(g.longBreakMin, g.longBreakMax)
                                          : skewed(g.pauseMin, g.pauseMax, 1.3);
                if (longBreak || rng.chance(0.35)) {    // berdiri / minum / dengar instruksi
                    pauseMove = 0; pauseCadence = 0;
                } else {                                // jalan ambil bola / balik posisi
                    pauseMove = rng.range(0.4, 1.1);
                    pauseCadence = rng.range(55, 95);
                }
            } else {
                inRally = true;
                rallies++;
                // kebanyakan reli pendek, sesekali panjang & melelahkan
                gameStateLeft = skewed(g.rallyMin, g.rallyMax, 1.8);
                double longness = (gameStateLeft - g.rallyMin) / Math.max(1, g.rallyMax - g.rallyMin);
                // makin lama bermain, usaha per reli sedikit turun (lelah)
                double tired = Math.min(1, elapsed / 5400.0) * 0.07;
                rallyLevel = Physiology.clamp(0.92 + longness * 0.16 + rng.gaussian() * 0.06 - tired, 0.75, 1.25);
                rallyMove = g.moveMs * Physiology.clamp(0.75 + rng.gaussian() * 0.2 + longness * 0.3, 0.4, 1.5);
                rallyCadence = kind.cadenceLow + (kind.cadenceHigh - kind.cadenceLow)
                        * Physiology.clamp(0.45 + rng.gaussian() * 0.2 + longness * 0.25, 0, 1);
            }
        }

        double intensity, speed, cadence;
        if (inRally) {
            intensity = w.workIntensity * seg.load * rallyLevel + noise * kind.variability;
            // gerak meledak-ledak: lari pendek, berhenti, geser
            double burst = 0.65 + 0.35 * Math.abs(rng.fractalNoise(41, elapsed, 2.5, 2)) * 2;
            speed = rallyMove * Physiology.clamp(burst, 0.3, 1.6);
            cadence = rallyCadence + rng.fractalNoise(37, elapsed, 4, 2) * 8;
        } else {
            intensity = w.restIntensity * (1 + noise * 0.3);
            speed = pauseMove * (1 + rng.fractalNoise(43, elapsed, 6, 1) * 0.25);
            cadence = pauseCadence > 0 ? pauseCadence + rng.fractalNoise(37, elapsed, 6, 1) * 6 : 0;
        }
        intensity = Physiology.clamp(intensity, 0.05, 1.02);
        double vo2 = Physiology.VO2_REST + intensity * (vo2max - Physiology.VO2_REST);
        return new double[]{vo2, Math.max(0, speed), Math.max(0, cadence)};
    }

    /** Langkah "tak sengaja" (langkah per detik) - bergelombang, sering nol. */
    private double incidentalSteps(double loPerMin, double hiPerMin) {
        double wave = rng.smoothNoise(47, elapsed, 25);       // -1..1, berubah tiap ~25 dtk
        double perMin = loPerMin + (hiPerMin - loPerMin) * Physiology.clamp(wave * 0.9 + 0.4, 0, 1);
        return Math.max(0, perMin) / 60.0;
    }

    /** Acak di [lo, hi] condong ke bawah (pangkat > 1 = lebih sering pendek). */
    private double skewed(double lo, double hi, double power) {
        return lo + (hi - lo) * Math.pow(rng.nextDouble(), power);
    }

    /** Intensitas target (fraksi HRR) jenis tanpa alat pada fase tertentu. */
    private double intensityFor(int phase, double local) {
        double work = w.workIntensity, rest = Math.min(w.restIntensity, work);
        switch (phase) {
            case TrackSample.PHASE_WARMUP: {
                double from = Math.min(0.22, rest), to = Math.max(from, work * 0.70);
                return from + (to - from) * local;
            }
            case TrackSample.PHASE_COOLDOWN: {
                double from = w.usesIntervals() ? rest : work * 0.65;
                return from + (0.15 - from) * local;
            }
            case TrackSample.PHASE_REST:       return rest;
            case TrackSample.PHASE_BLOCK_REST: return rest * 0.85;
            case TrackSample.PHASE_WORK:
            case TrackSample.PHASE_MAIN:
            default:                           return work;
        }
    }

    /** Pengali beban mesin (terhadap beban blok kerja) - sepeda statis & rowing. */
    private double machineLoad(int phase, double local) {
        double rest = Physiology.clamp(w.restPowerFraction, 0.1, 1.0);
        switch (phase) {
            case TrackSample.PHASE_WARMUP:     return 0.40 + 0.35 * local;
            case TrackSample.PHASE_COOLDOWN: {
                double from = w.usesIntervals() ? rest : 0.60;
                return from + (0.30 - from) * local;
            }
            case TrackSample.PHASE_REST:       return rest;
            case TrackSample.PHASE_BLOCK_REST: return rest * 0.85;
            default:                           return 1.0;
        }
    }

    /** Kecepatan sabuk treadmill (km/j) pada fase tertentu. */
    private double treadmillSpeedKmh(int phase, double local) {
        double work = Math.max(1, w.speedKmh);
        double rest = Math.max(1, Math.min(w.restSpeedKmh, work));
        switch (phase) {
            case TrackSample.PHASE_WARMUP: {
                double from = Math.min(4.5, rest), to = Math.max(from, Math.min(work * 0.8, work));
                return from + (to - from) * local;
            }
            case TrackSample.PHASE_COOLDOWN: {
                double from = w.usesIntervals() ? rest : Math.max(rest, work * 0.7);
                return from + (Math.min(4.0, from) - from) * local;
            }
            case TrackSample.PHASE_REST:
            case TrackSample.PHASE_BLOCK_REST: return rest;
            default:                           return work;
        }
    }

    /** Kecepatan "virtual" sepeda statis: kecepatan di jalan datar tanpa angin
     *  yang membutuhkan daya ini - cara yang sama dipakai aplikasi indoor
     *  untuk melaporkan jarak. */
    private double virtualBikeSpeed(double powerW) {
        if (powerW < 5) return 0;
        double mass = cfg.athlete.weightKg + 9.0;
        double rho = cfg.environment.airDensity();
        double lo = 0.3, hi = 25.0;
        for (int i = 0; i < 40; i++) {
            double mid = (lo + hi) / 2;
            double p = Physiology.cyclingPower(mid, 0, mass, rho, 0.005, 0.32, 0, 0.97);
            if (p < powerW) lo = mid; else hi = mid;
        }
        return (lo + hi) / 2;
    }

    // ------------------------------------------------------------------ run

    @Override
    public SimulatedActivity runAll() {
        int guard = 0;
        int maxTicks = (int) Math.min(Integer.MAX_VALUE, Math.ceil(24 * 3600 / dt));
        while (!finished && guard++ < maxTicks) tick();

        SimulatedActivity act = new SimulatedActivity();
        act.config = cfg;
        act.route = null;
        act.samples = emitted;
        act.summary = summarize(emitted);
        return act;
    }

    // -------------------------------------------------------------- summary

    @Override
    public ActivitySummary summarize(List<TrackSample> samples) {
        ActivitySummary sum = new ActivitySummary();
        sum.activityId = UUID.randomUUID().toString();
        sum.type = ActivityType.WORKOUT;
        sum.effort = cfg.effort;
        sum.startEpochMs = cfg.startEpochMs;
        sum.workoutLabel = kind.label;
        sum.name = buildName();
        if (samples.isEmpty()) return sum;

        TrackSample last = samples.get(samples.size() - 1);
        sum.distanceM = last.distanceM;
        sum.elapsedSec = last.elapsedSec;
        sum.movingSec = movingSec;
        sum.calories = last.calories;
        sum.steps = last.steps;
        sum.totalReps = last.reps;
        sum.rallies = rallies;
        sum.volumeKg = last.reps * Math.max(0, w.weightKg);
        sum.ascentM = ascent;

        double stepSec = 1.0 / Math.max(0.1, cfg.sampleHz);
        int hrRest = Physiology.restingHr(cfg.athlete);
        int hrr = Physiology.heartRateReserve(cfg.athlete);
        double hrSum = 0, cadSum = 0, powSum = 0;
        int hrN = 0, cadN = 0, powN = 0;
        Set<Long> workBlocks = new HashSet<>();

        for (TrackSample s : samples) {
            if (s.speedMs > sum.maxSpeedMs) sum.maxSpeedMs = s.speedMs;
            if (s.heartRate > sum.maxHr) sum.maxHr = s.heartRate;
            if (s.heartRate > 0) { hrSum += s.heartRate; hrN++; }
            if (s.cadence > 0)   { cadSum += s.cadence; cadN++; }
            if (s.powerW > 0)    { powSum += s.powerW; powN++; }
            if (s.phase == TrackSample.PHASE_WORK || s.phase == TrackSample.PHASE_MAIN) {
                sum.workSec += stepSec;
            }
            if (s.phase == TrackSample.PHASE_WORK) {
                workBlocks.add(((long) s.block << 20) | s.repeat);
            }
            double frac = (s.heartRate - hrRest) / (double) hrr;
            int zone = Physiology.zoneForFraction(frac);
            sum.hrZoneSeconds[zone - 1] += stepSec;
            if (frac > 0) sum.trainingLoad += frac * frac * (stepSec / 60.0) * 5;
        }
        sum.workIntervals = workBlocks.size();
        sum.avgHr = hrN > 0 ? (int) Math.round(hrSum / hrN) : 0;
        sum.avgCadence = cadN > 0 ? (int) Math.round(cadSum / cadN) : 0;
        sum.avgPowerW = powN > 0 ? powSum / powN : 0;
        sum.avgSpeedMs = sum.movingSec > 0 ? sum.distanceM / sum.movingSec : 0;
        sum.normalizedPowerW = normalizedPower(samples, stepSec);
        sum.decouplingPct = 0;
        return sum;
    }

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

    private String buildName() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.setTimeInMillis(cfg.startEpochMs);
        int h = c.get(java.util.Calendar.HOUR_OF_DAY);
        String part = h < 10 ? "Pagi" : h < 15 ? "Siang" : h < 19 ? "Sore" : "Malam";
        return part + " Workout - " + kind.label;
    }
}

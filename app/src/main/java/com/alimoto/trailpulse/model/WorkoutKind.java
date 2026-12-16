package com.alimoto.trailpulse.model;

/**
 * Jenis latihan untuk {@link ActivityType#WORKOUT}.
 *
 * Tiap jenis membawa nilai bawaan yang masuk akal untuk dirinya sendiri -
 * struktur sesi, intensitas kerja/istirahat (fraksi HRR, sama seperti
 * {@link EffortPreset}), dan untuk alat kardio, beban mesinnya. Pengguna
 * tetap bisa mengubah semuanya di mode Lanjutan; nilai di sini hanya titik
 * awal setiap kali jenisnya diganti (lihat {@link WorkoutConfig#applyDefaults}).
 *
 * Intensitas bawaan mengikuti rentang yang lazim dilaporkan untuk tiap jenis
 * latihan (mis. HIIT/Tabata menyentuh zona 4-5 saat blok kerja, yoga jarang
 * lewat zona 1, angkat beban naik-turun di zona 2-3 dengan lonjakan tiap set).
 */
public enum WorkoutKind {
    //            label                          struktur             alat              kerja  istrht blk rep kerja istr blkIstr inti  cadLo cadHi unit          langkah  variasi
    HIIT         ("HIIT",                        Structure.INTERVAL,  Machine.NONE,     0.86, 0.50,  2,  8,  40,  20,  90,  20,   60, 150,  "spm",         true,    0.035),
    TABATA       ("Tabata",                      Structure.INTERVAL,  Machine.NONE,     0.92, 0.62,  4,  8,  20,  10,  60,  16,   70, 160,  "spm",         true,    0.030),
    CIRCUIT      ("Circuit training",            Structure.INTERVAL,  Machine.NONE,     0.74, 0.48,  3,  8,  45,  15,  90,  30,   40, 120,  "spm",         true,    0.040),
    STRENGTH     ("Angkat beban (strength)",     Structure.STRENGTH,  Machine.NONE,     0.68, 0.38,  5,  4,  30,  90, 120,  45,    0,   0,  "",            false,   0.030),
    CALISTHENICS ("Kalistenik / bodyweight",     Structure.STRENGTH,  Machine.NONE,     0.70, 0.42,  5,  3,  30,  60,  90,  30,    0,   0,  "",            false,   0.035),
    FUNCTIONAL   ("Functional / AMRAP",          Structure.CONTINUOUS,Machine.NONE,     0.84, 0.55,  3,  5,  60,  30,  60,  20,   50, 130,  "spm",         true,    0.080),
    BOXING       ("Tinju / kickboxing",          Structure.INTERVAL,  Machine.NONE,     0.80, 0.45,  1,  6, 180,  60,   0,  25,   70, 140,  "spm",         true,    0.050),
    JUMP_ROPE    ("Lompat tali",                 Structure.INTERVAL,  Machine.NONE,     0.84, 0.50,  1, 10,  60,  30,   0,  15,  100, 140,  "lompat/mnt",  true,    0.030),
    AEROBIC      ("Senam aerobik / Zumba",       Structure.CONTINUOUS,Machine.NONE,     0.66, 0.45,  3,  4, 240,  60,  60,  45,  118, 140,  "spm",         true,    0.060),
    YOGA         ("Yoga",                        Structure.CONTINUOUS,Machine.NONE,     0.20, 0.12,  1,  1,  60,  30,   0,  45,    0,   0,  "",            false,   0.030),
    PILATES      ("Pilates",                     Structure.CONTINUOUS,Machine.NONE,     0.32, 0.20,  1,  1,  60,  30,   0,  40,    0,   0,  "",            false,   0.030),
    ELLIPTICAL   ("Elliptical",                  Structure.CONTINUOUS,Machine.NONE,     0.64, 0.45,  1,  6, 120,  60,   0,  30,  128, 160,  "spm",         true,    0.030),
    STAIR        ("Stair climber",               Structure.CONTINUOUS,Machine.NONE,     0.76, 0.50,  1,  6, 120,  60,   0,  20,   60,  92,  "spm",         true,    0.030),
    TREADMILL    ("Treadmill",                   Structure.CONTINUOUS,Machine.TREADMILL,0.70, 0.45,  1,  8,  60,  90,   0,  30,    0,   0,  "spm",         true,    0.020),
    INDOOR_BIKE  ("Sepeda statis / spinning",    Structure.CONTINUOUS,Machine.BIKE,     0.70, 0.45,  1,  8,  60,  90,   0,  40,    0,   0,  "rpm",         false,   0.020),
    ROWING       ("Rowing machine",              Structure.CONTINUOUS,Machine.ROWER,    0.72, 0.45,  1,  8,  60,  60,   0,  25,    0,   0,  "spm",         false,   0.020),

    // ---- Permainan (raket, bola, net). Struktur GAME: "blok" = set/game/
    // babak, workSec = durasi satu set (dtk), blockRestSec = jeda antar set.
    // Di dalam set, permainan dipecah jadi reli/bola hidup dan jeda antar
    // poin (lihat Game) - itulah yang membuat HR naik-turun khas olahraga
    // permainan. Intensitas kerja = saat reli, istirahat = di sela poin.
    //            label                          struktur             alat              reli   sela   set rep  set  -   jeda  -   langkah/mnt unit  langkah  variasi
    TABLE_TENNIS ("Tenis meja / pingpong",       Structure.GAME,      Machine.NONE,     0.55, 0.30,  5,  1, 480,   0,  60,   0,   70, 140,  "spm",         true,    0.040,
                  new Game("Game",    2.5,  9,   6, 15, 0.020,  30,  60, 0.9)),
    BADMINTON    ("Bulu tangkis",                Structure.GAME,      Machine.NONE,     0.73, 0.45,  3,  1, 960,   0, 120,   0,   80, 150,  "spm",         true,    0.040,
                  new Game("Game",    4,   14,  10, 22, 0.030,  45,  70, 1.6)),
    VOLLEYBALL   ("Bola voli",                   Structure.GAME,      Machine.NONE,     0.62, 0.33,  4,  1,1320,   0, 180,   0,   60, 130,  "spm",         true,    0.050,
                  new Game("Set",     4,   12,  12, 28, 0.035,  30,  75, 1.2)),
    SEPAK_TAKRAW ("Sepak takraw",                Structure.GAME,      Machine.NONE,     0.72, 0.40,  3,  1, 720,   0, 120,   0,   70, 140,  "spm",         true,    0.050,
                  new Game("Set",     3,   10,  10, 25, 0.030,  30,  60, 1.1)),
    TENNIS       ("Tenis lapangan",              Structure.GAME,      Machine.NONE,     0.70, 0.38,  2,  1,2400,   0, 120,   0,   80, 160,  "spm",         true,    0.040,
                  new Game("Set",     3,   12,  18, 28, 0.050,  60, 100, 2.0)),
    PADEL        ("Padel",                       Structure.GAME,      Machine.NONE,     0.66, 0.38,  3,  1,1500,   0, 120,   0,   80, 150,  "spm",         true,    0.040,
                  new Game("Set",     5,   16,  12, 25, 0.040,  45,  90, 1.5)),
    SQUASH       ("Squash",                      Structure.GAME,      Machine.NONE,     0.86, 0.60,  4,  1, 660,   0,  90,   0,  100, 160,  "spm",         true,    0.035,
                  new Game("Game",    8,   25,   7, 14, 0.010,  30,  60, 2.0)),
    BASKETBALL   ("Bola basket",                 Structure.GAME,      Machine.NONE,     0.76, 0.50,  4,  1, 720,   0, 120,   0,  120, 175,  "spm",         true,    0.050,
                  new Game("Kuarter",15,   60,   5, 25, 0.040,  60,  90, 2.4)),
    FUTSAL       ("Futsal",                      Structure.GAME,      Machine.NONE,     0.82, 0.55,  2,  1,1500,   0, 600,   0,  130, 180,  "spm",         true,    0.050,
                  new Game("Babak",  20,   80,   5, 20, 0.020,  60,  90, 2.6)),
    SOCCER       ("Sepak bola",                  Structure.GAME,      Machine.NONE,     0.72, 0.48,  2,  1,2820,   0, 900,   0,  120, 175,  "spm",         true,    0.050,
                  new Game("Babak",  30,  120,   8, 35, 0.020,  45,  90, 2.0));

    /**
     * Pola permainan di dalam satu set: reli / bola hidup bergantian dengan
     * jeda antar poin (ambil bola, servis ulang, peluit). Sesekali ada jeda
     * panjang - time-out, pergantian sisi, pergantian pemain, lap handuk.
     */
    public static final class Game {
        /** sebutan satu set: Set / Game / Babak / Kuarter */
        public final String setNoun;
        /** lama reli (dtk): kebanyakan pendek, sesekali panjang */
        public final double rallyMin, rallyMax;
        /** jeda antar poin (dtk) */
        public final double pauseMin, pauseMax;
        /** peluang jeda panjang setelah satu poin, dan lamanya (dtk) */
        public final double longBreakChance, longBreakMin, longBreakMax;
        /** kecepatan gerak rata-rata saat reli (m/dtk) */
        public final double moveMs;

        Game(String setNoun, double rallyMin, double rallyMax, double pauseMin, double pauseMax,
             double longBreakChance, double longBreakMin, double longBreakMax, double moveMs) {
            this.setNoun = setNoun;
            this.rallyMin = rallyMin; this.rallyMax = rallyMax;
            this.pauseMin = pauseMin; this.pauseMax = pauseMax;
            this.longBreakChance = longBreakChance;
            this.longBreakMin = longBreakMin; this.longBreakMax = longBreakMax;
            this.moveMs = moveMs;
        }
    }

    /**
     * Bentuk sesi:
     *  - INTERVAL   : ronde x gerakan, tiap gerakan = blok kerja + istirahat
     *  - STRENGTH   : gerakan x set, blok kerja = repetisi x tempo
     *  - CONTINUOUS : satu blok inti kontinu (boleh diubah jadi interval
     *                 lewat {@link WorkoutConfig#intervalMode})
     *  - GAME       : set/babak permainan, di dalamnya reli & jeda antar poin
     */
    public enum Structure { INTERVAL, STRENGTH, CONTINUOUS, GAME }

    /** Alat kardio yang bebannya diatur lewat parameter fisik (kecepatan,
     *  tanjakan, watt) alih-alih langsung lewat persen HRR. */
    public enum Machine { NONE, TREADMILL, BIKE, ROWER }

    public final String label;
    public final Structure structure;
    public final Machine machine;
    /** intensitas bawaan blok kerja & istirahat (fraksi HRR) */
    public final double workIntensity;
    public final double restIntensity;
    /** INTERVAL: jumlah ronde; STRENGTH: jumlah gerakan */
    public final int blocks;
    /** INTERVAL: gerakan per ronde; STRENGTH: set per gerakan */
    public final int repeats;
    public final int workSec;
    public final int restSec;
    /** istirahat antar ronde (INTERVAL) / antar gerakan (STRENGTH) */
    public final int blockRestSec;
    /** durasi blok inti bawaan untuk struktur CONTINUOUS (menit) */
    public final int mainMin;
    /** rentang cadence (0 = tidak ada cadence yang berarti) */
    public final double cadenceLow;
    public final double cadenceHigh;
    public final String cadenceUnit;
    /** cadence dihitung sebagai langkah/lompatan kumulatif */
    public final boolean countsSteps;
    /** amplitudo variasi acak usaha (fraksi HRR) */
    public final double variability;
    /** pola permainan; null untuk jenis yang bukan permainan */
    public final Game game;

    WorkoutKind(String label, Structure structure, Machine machine,
                double workIntensity, double restIntensity, int blocks, int repeats,
                int workSec, int restSec, int blockRestSec, int mainMin,
                double cadenceLow, double cadenceHigh, String cadenceUnit,
                boolean countsSteps, double variability) {
        this(label, structure, machine, workIntensity, restIntensity, blocks, repeats, workSec,
                restSec, blockRestSec, mainMin, cadenceLow, cadenceHigh, cadenceUnit,
                countsSteps, variability, null);
    }

    WorkoutKind(String label, Structure structure, Machine machine,
                double workIntensity, double restIntensity, int blocks, int repeats,
                int workSec, int restSec, int blockRestSec, int mainMin,
                double cadenceLow, double cadenceHigh, String cadenceUnit,
                boolean countsSteps, double variability, Game game) {
        this.game = game;
        this.label = label;
        this.structure = structure;
        this.machine = machine;
        this.workIntensity = workIntensity;
        this.restIntensity = restIntensity;
        this.blocks = blocks;
        this.repeats = repeats;
        this.workSec = workSec;
        this.restSec = restSec;
        this.blockRestSec = blockRestSec;
        this.mainMin = mainMin;
        this.cadenceLow = cadenceLow;
        this.cadenceHigh = cadenceHigh;
        this.cadenceUnit = cadenceUnit;
        this.countsSteps = countsSteps;
        this.variability = variability;
    }

    public boolean isMachine() { return machine != Machine.NONE; }
    public boolean isStrength() { return structure == Structure.STRENGTH; }
    public boolean isContinuous() { return structure == Structure.CONTINUOUS; }
    public boolean isGame() { return structure == Structure.GAME; }
    public boolean hasCadence() { return cadenceHigh > 0 || machine != Machine.NONE; }
    /** Alat yang menghasilkan jarak (treadmill, sepeda statis, rowing). */
    public boolean producesDistance() { return machine != Machine.NONE || isGame(); }

    /** Nama blok luar & dalam untuk label UI. */
    public String blockNoun()  { return isGame() ? game.setNoun : isStrength() ? "Gerakan" : "Ronde"; }
    public String repeatNoun() { return isStrength() ? "Set" : isGame() ? "Reli" : "Interval"; }

    /** Label untuk daftar pilihan, dengan ikon & kelompoknya. */
    public String pickerLabel() {
        switch (this) {
            case TABLE_TENNIS: return "🏓 " + label;
            case BADMINTON:    return "🏸 " + label;
            case VOLLEYBALL:   return "🏐 " + label;
            case SEPAK_TAKRAW: return "🦶 " + label;
            case TENNIS:       return "🎾 " + label;
            case PADEL:        return "🎾 " + label;
            case SQUASH:       return "🟢 " + label;
            case BASKETBALL:   return "🏀 " + label;
            case FUTSAL:       return "⚽ " + label;
            case SOCCER:       return "⚽ " + label;
            case STRENGTH:     return "🏋️ " + label;
            case CALISTHENICS: return "🤸 " + label;
            case BOXING:       return "🥊 " + label;
            case JUMP_ROPE:    return "🪢 " + label;
            case YOGA:
            case PILATES:      return "🧘 " + label;
            case TREADMILL:    return "🏃 " + label;
            case INDOOR_BIKE:  return "🚴 " + label;
            case ROWING:       return "🚣 " + label;
            case AEROBIC:      return "💃 " + label;
            default:           return "🔥 " + label;
        }
    }
}

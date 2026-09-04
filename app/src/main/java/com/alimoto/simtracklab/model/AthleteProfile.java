package com.alimoto.simtracklab.model;

import java.io.Serializable;

/**
 * Profil atlet. Semua turunan fisiologis (HRmax, HRR, VO2max, zona) dihitung
 * dari sini oleh {@link com.alimoto.simtracklab.engine.Physiology}.
 */
public class AthleteProfile implements Serializable {

    public enum HrMaxFormula {
        TANAKA  ("Tanaka 2001  (208 - 0.7 x umur)"),
        GELLISH ("Gellish 2007 (207 - 0.7 x umur)"),
        GULATI  ("Gulati 2010  (206 - 0.88 x umur, wanita)"),
        FOX     ("Fox 1971     (220 - umur)"),
        MANUAL  ("Manual (isi sendiri)");

        public final String label;
        HrMaxFormula(String label) { this.label = label; }
    }

    public String name = "Atlet Uji";
    public int ageYears = 30;
    public Sex sex = Sex.MALE;
    public double weightKg = 70.0;
    public double heightCm = 172.0;
    public FitnessLevel fitness = FitnessLevel.RECREATIONAL;

    /** <=0 berarti pakai nilai tipikal dari level kebugaran */
    public int restingHrOverride = 0;
    public HrMaxFormula hrMaxFormula = HrMaxFormula.TANAKA;
    /** dipakai hanya bila hrMaxFormula == MANUAL */
    public int hrMaxManual = 190;
    /** <=0 berarti VO2max diestimasi dari HRmax/HRrest dan level kebugaran */
    public double vo2maxOverride = 0;

    /** karakter individual: sebagian orang HR-nya lebih "reaktif" */
    public double hrResponsivenessTau = 26.0;   // detik, konstanta waktu orde-1
    public double hrNoiseBpm = 1.4;             // sd derau sensor optik
    public double cardiacDriftBpmPerHour = 6.0; // dasar; dikali driftFactor

    public AthleteProfile() {}

    public AthleteProfile copy() {
        AthleteProfile p = new AthleteProfile();
        p.name = name; p.ageYears = ageYears; p.sex = sex;
        p.weightKg = weightKg; p.heightCm = heightCm; p.fitness = fitness;
        p.restingHrOverride = restingHrOverride; p.hrMaxFormula = hrMaxFormula;
        p.hrMaxManual = hrMaxManual; p.vo2maxOverride = vo2maxOverride;
        p.hrResponsivenessTau = hrResponsivenessTau; p.hrNoiseBpm = hrNoiseBpm;
        p.cardiacDriftBpmPerHour = cardiacDriftBpmPerHour;
        return p;
    }
}

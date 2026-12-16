package com.alimoto.trailpulse.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.engine.Physiology;
import com.alimoto.trailpulse.model.AthleteProfile;
import com.alimoto.trailpulse.model.FitnessLevel;
import com.alimoto.trailpulse.model.Sex;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.sim.SimSession;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Profil atlet. Setiap perubahan langsung memperlihatkan turunannya:
 * HRmax, HR istirahat, VO2max prediksi, dan batas kelima zona.
 *
 * Ini bagian yang membuat "ratusan kombinasi" itu nyata: umur, jenis kelamin,
 * berat, tinggi, level kebugaran, rumus HRmax, dan tiga parameter karakter
 * jantung semuanya masuk ke persamaan yang sama, jadi dua profil berbeda
 * menghasilkan pola HR yang berbeda pada rute dan usaha yang identik.
 */
public class AthleteFragment extends Fragment {

    private static final String[] ZONE_NAMES = {"Z1", "Z2", "Z3", "Z4", "Z5"};

    private AppPrefs prefs;
    private AthleteProfile athlete;

    private EditText etName, etAge, etWeight, etHeight, etRhr, etHrManual, etVo2;
    private FormBuilder.Dropdown spSex, spFitness, spFormula;
    private FormBuilder.Slider slTau, slNoise, slDrift;
    private FormBuilder f;
    private LinearLayout statsBox, zoneBox;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c,
                             @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        prefs = new AppPrefs(requireContext());
        athlete = prefs.loadAthlete();

        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        f.hero("💓", "Profil atlet", "Dasar perhitungan detak jantung, zona, dan kalori.",
                R.color.hero_athlete_start, R.color.hero_athlete_end);
        f.header("🪪 Identitas");
        etName = f.text("Nama profil", athlete.name);
        etAge = f.number("Umur (tahun)", String.valueOf(athlete.ageYears), false);

        List<String> sexes = new ArrayList<>();
        for (Sex x : Sex.values()) sexes.add(x.label);
        spSex = f.spinner("Jenis kelamin (pemilih koefisien rumus)", sexes, athlete.sex.ordinal());

        etWeight = f.number("Berat (kg)", trim(athlete.weightKg), true);
        etHeight = f.number("Tinggi (cm)", trim(athlete.heightCm), true);

        List<String> levels = new ArrayList<>();
        for (FitnessLevel x : FitnessLevel.values()) levels.add(x.label);
        spFitness = f.spinner("Level kebugaran", levels, athlete.fitness.ordinal());

        f.header("❤️ Parameter jantung");
        f.note("HR = detak jantung (heart rate). HRmax = detak jantung maksimal yang "
             + "wajar dicapai orang ini saat usaha paling berat.");
        List<String> formulas = new ArrayList<>();
        for (AthleteProfile.HrMaxFormula x : AthleteProfile.HrMaxFormula.values()) formulas.add(x.label);
        spFormula = f.spinner("Rumus HR maksimum", formulas, athlete.hrMaxFormula.ordinal());
        f.note("Rumus baku yang umum dipakai untuk memperkirakan HRmax dari umur, tanpa "
             + "perlu tes laboratorium. Pilih \"Manual\" untuk mengisi angkanya sendiri.");
        etHrManual = f.number("HRmax manual, bpm (dipakai bila rumus = Manual)",
                String.valueOf(athlete.hrMaxManual), false);
        etRhr = f.number("HR istirahat, bpm (0 = ikut level kebugaran)",
                String.valueOf(athlete.restingHrOverride), false);
        etVo2 = f.number("VO2max, ml/kg/menit (0 = diestimasi otomatis)", trim(athlete.vo2maxOverride), true);
        f.note("VO2max = kapasitas tubuh menyerap oksigen saat berolahraga - ukuran "
             + "kebugaran aerobik umum dipakai. Makin tinggi angkanya, makin bugar.");

        f.header("🧬 Karakter respons");
        f.note("Tiga angka ini yang membedakan \"jantung\" satu orang dengan yang lain. "
             + "Konstanta waktu kecil = HR cepat menyusul beban. Drift = kenaikan HR "
             + "pada usaha yang sama seiring lamanya aktivitas.");
        slTau = f.slider("Kecepatan jantung menyesuaikan usaha", 10, 60, athlete.hrResponsivenessTau, 50, " dtk", 0);
        slNoise = f.slider("Derau sensor (goyangan kecil pembacaan HR)", 0, 4, athlete.hrNoiseBpm, 40, " bpm", 1);
        slDrift = f.slider("Kenaikan HR seiring waktu (cardiac drift)", 0, 15, athlete.cardiacDriftBpmPerHour, 30, " bpm/jam", 1);

        f.header("📈 Ringkasan turunan");
        f.note("Angka-angka ini dihitung otomatis dari data di atas, dipakai mesin "
             + "simulasi setiap kali menjalankan sesi.");
        statsBox = f.statTiles(null, "HRmax", "-", "HR istirahat", "-", "HR reserve", "-");
        f.note("HR reserve = rentang detak jantung yang bisa dipakai, dari istirahat "
             + "sampai maksimal. Ambang = perkiraan batas usaha sebelum tubuh mulai "
             + "kesulitan bernapas normal (dalam % VO2max).");
        zoneBox = f.zoneBar(null, new double[5], ZONE_NAMES);
        f.onSliderChanged = this::refresh;

        FormBuilder.onSelect(spSex, this::refresh);
        FormBuilder.onSelect(spFitness, this::refresh);
        FormBuilder.onSelect(spFormula, this::refresh);
        watch(etAge); watch(etWeight); watch(etHeight); watch(etRhr); watch(etHrManual); watch(etVo2);

        f.header("💾 Simpan");
        f.button("Simpan profil", R.drawable.ic_save, FormBuilder.ButtonStyle.FILLED, x -> save());
        f.note("Profil dipakai oleh mesin simulasi setiap kali Anda menjalankan sesi.");

        refresh();
    }

    private void watch(EditText et) {
        et.setOnFocusChangeListener((vv, hasFocus) -> { if (!hasFocus) refresh(); });
        et.addTextChangedListener(new SimpleTextWatcher(this::refresh));
    }

    /** Salin isi form ke objek profil. */
    private void collect() {
        athlete.name = etName.getText().toString().trim();
        athlete.ageYears = Physiology.clampInt(FormBuilder.parseInt(etAge, athlete.ageYears), 10, 95);
        athlete.sex = Sex.values()[spSex.getSelectedItemPosition()];
        athlete.weightKg = Physiology.clamp(FormBuilder.parseDouble(etWeight, athlete.weightKg), 30, 200);
        athlete.heightCm = Physiology.clamp(FormBuilder.parseDouble(etHeight, athlete.heightCm), 120, 220);
        athlete.fitness = FitnessLevel.values()[spFitness.getSelectedItemPosition()];
        athlete.hrMaxFormula = AthleteProfile.HrMaxFormula.values()[spFormula.getSelectedItemPosition()];
        athlete.hrMaxManual = FormBuilder.parseInt(etHrManual, athlete.hrMaxManual);
        athlete.restingHrOverride = FormBuilder.parseInt(etRhr, athlete.restingHrOverride);
        athlete.vo2maxOverride = FormBuilder.parseDouble(etVo2, athlete.vo2maxOverride);
        athlete.hrResponsivenessTau = slTau.value();
        athlete.hrNoiseBpm = slNoise.value();
        athlete.cardiacDriftBpmPerHour = slDrift.value();
    }

    private void refresh() {
        if (statsBox == null) return;
        collect();
        int hrMax = Physiology.hrMax(athlete);
        int hrRest = Physiology.restingHr(athlete);
        int hrr = Physiology.heartRateReserve(athlete);
        double vo2 = Physiology.vo2max(athlete);

        statsBox = f.statTiles(statsBox,
                "HRmax", hrMax + " bpm",
                "HR istirahat", hrRest + " bpm",
                "HR reserve", hrr + " bpm",
                "VO2max prediksi", String.format(Locale.US, "%.1f", vo2),
                "Ambang", String.format(Locale.US, "%.0f%% VO2max",
                        Physiology.thresholdFraction(athlete.fitness) * 100));

        // Zona Karvonen sebagai durasi semu (batas atas dikurangi batas bawah,
        // dalam bpm) hanya supaya lebar tiap segmen di zoneBar proporsional
        // terhadap rentang bpm zona itu, bukan durasi waktu sungguhan.
        double[] zoneWidths = new double[5];
        double prev = 0;
        String[] rangeLabels = new String[5];
        for (int i = 0; i < 5; i++) {
            double up = Physiology.ZONE_UPPER_HRR[i];
            int lo = (int) Math.round(Physiology.hrForFraction(athlete, prev));
            int hi = (int) Math.round(Physiology.hrForFraction(athlete, Math.min(1.0, up)));
            zoneWidths[i] = Math.max(1, hi - lo);
            rangeLabels[i] = ZONE_NAMES[i] + " " + lo + "-" + hi;
            prev = up;
        }
        zoneBox = f.zoneBar(zoneBox, zoneWidths, rangeLabels);
    }

    private void save() {
        collect();
        prefs.saveAthlete(athlete);
        SimulationConfig cfg = SimSession.get().getConfig();
        if (cfg != null) cfg.athlete = athlete.copy();
        Toast.makeText(requireContext(), "Profil disimpan.", Toast.LENGTH_SHORT).show();
    }

    @Override public void onPause() {
        super.onPause();
        collect();
        prefs.saveAthlete(athlete);
    }

    private static String trim(double v) {
        if (v == Math.rint(v)) return String.valueOf((long) v);
        return String.format(Locale.US, "%.1f", v);
    }
}

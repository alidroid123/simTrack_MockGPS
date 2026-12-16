package com.alimoto.trailpulse.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.SubPageActivity;
import com.alimoto.trailpulse.data.ActivityStore;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.model.ActivitySummary;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.WorkoutKind;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.sim.SimSession;
import com.google.android.material.datepicker.MaterialDatePicker;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import java.io.File;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Ringkasan aktivitas terakhir, grafiknya, dan tombol untuk menyimpan atau
 * membagikan berkasnya (GPX / TCX / JSON).
 *
 * Mode Sederhana menampilkan angka inti saja; Lanjutan menampilkan semua
 * metrik (NP, decoupling, training load, seed). Riwayat berkas yang sudah
 * tersimpan dibuka lewat tombol "Riwayat" ({@link LogFragment}).
 */
public class ResultFragment extends Fragment implements SimSession.Listener {

    private static final String[] ZONE_NAMES = {"Z1", "Z2", "Z3", "Z4", "Z5"};

    private FormBuilder f;
    private LinearLayout statsBox, zoneBox;
    private TextView metaView, logView;
    private ChartView chart;
    private ActivityStore store;
    private AppPrefs prefs;
    private ActivityStore.Saved lastSaved;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private boolean advanced;
    private FormBuilder.Hero hero;
    /** Ekspor TCX yang menunggu izin penyimpanan (Android 9 ke bawah). */
    private boolean pendingExport;
    private final androidx.activity.result.ActivityResultLauncher<String> storagePermission =
            registerForActivityResult(new androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
                    granted -> {
                        boolean wanted = pendingExport;
                        pendingExport = false;
                        if (granted && wanted) exportTcx();
                        else if (!granted) toast("Izin penyimpanan ditolak - berkas tidak disimpan.");
                    });
    /** activityId terakhir yang chart-nya sudah digambar - dipakai membedakan
     *  "pengguna kembali ke tab ini, aktivitas masih sama" (zoom dipertahankan)
     *  dari "ada hasil simulasi baru" (zoom mesti direset - lihat refresh()). */
    private String renderedActivityId;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        store = new ActivityStore(requireContext());
        prefs = new AppPrefs(requireContext());
        advanced = prefs.advancedMode();

        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        hero = f.hero("🏁", "Hasil", "Belum ada hasil", R.color.hero_result_start, R.color.hero_result_end);
        f.header("📈 Aktivitas terakhir");
        statsBox = f.statTiles(null, "Status", "Belum ada hasil");
        if (advanced) {
            f.note("NP (daya ternormalisasi) = rata-rata daya yang memperhitungkan naik-turun "
                 + "usaha. Training load = angka gabungan seberapa berat sesi ini buat tubuh. "
                 + "Decoupling = pergeseran efisiensi detak jantung dibanding kecepatan "
                 + "sepanjang sesi - makin kecil makin stabil.");
        }
        zoneBox = f.zoneBar(null, new double[5], ZONE_NAMES);
        metaView = f.readout("Jalankan simulasi dulu di halaman Simulasi.");

        chart = new ChartView(requireContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, f.dp(190));
        lp.topMargin = f.dp(12);
        f.addView(chart, lp);

        f.header("💾 Simpan & bagikan");
        f.button("Simpan ke berkas", R.drawable.ic_download, FormBuilder.ButtonStyle.FILLED,
                x -> pickStartTimeThenSave(this::exportTcxWithPermission));
        f.note("Pilih tanggal & jam mulai aktivitas (semua titik jejak ikut bergeser; detiknya "
             + "diacak ±75 dtk supaya tidak tepat :00), lalu berkas TCX ditulis ke folder "
             + "Download/" + com.alimoto.trailpulse.data.PublicFileSaver.FOLDER
             + " dan langsung terlihat di aplikasi Berkas. TCX membawa HR, kalori, jarak, "
             + "cadence, watt, dan total langkah.");
        f.button("Bagikan TCX", R.drawable.ic_share, FormBuilder.ButtonStyle.OUTLINED, x -> share());
        f.button("Riwayat aktivitas tersimpan", R.drawable.ic_history, FormBuilder.ButtonStyle.TONAL,
                x -> SubPageActivity.open(requireContext(), SubPageActivity.PAGE_HISTORY));
        logView = f.readout("-");

        refresh();
    }

    private void refresh() {
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null || act.samples.isEmpty()) {
            statsBox = f.statTiles(statsBox, "Status", "Belum ada hasil");
            zoneBox = f.zoneBar(zoneBox, new double[5], ZONE_NAMES);
            metaView.setText("Jalankan simulasi dulu di halaman Simulasi.");
            hero.setTitle("Hasil");
            hero.setSubtitle("Belum ada hasil - jalankan Generate atau Putar di halaman Simulasi");
            chart.clear();
            renderedActivityId = null;
            return;
        }
        // refresh() juga terpanggil tiap kali tab ini dibuka lagi (onResume)
        // walau aktivitasnya belum berganti - chart.clear() di sini HANYA
        // saat activityId benar-benar berbeda dari yang terakhir digambar,
        // supaya zoom yang sedang dipakai pengguna tidak ikut hilang cuma
        // karena berpindah tab lalu kembali lagi.
        if (!act.summary.activityId.equals(renderedActivityId)) {
            chart.clear();
            // Berkas tersimpan milik aktivitas sebelumnya - jangan sampai
            // "Bagikan" mengirim berkas lama untuk hasil yang baru.
            if (renderedActivityId != null) lastSaved = null;
            renderedActivityId = act.summary.activityId;
        }
        hero.setTitle(act.summary.workoutLabel != null ? act.summary.workoutLabel
                : act.config != null ? act.config.activityType.label : "Hasil");
        hero.setSubtitle(String.format(Locale.US, "%s  ·  %s%s",
                android.text.format.DateFormat.getMediumDateFormat(requireContext())
                        .format(new java.util.Date(act.config != null ? act.config.startEpochMs : System.currentTimeMillis())),
                SimulateFragment.hms(act.summary.elapsedSec),
                act.summary.distanceM > 0 ? String.format(Locale.US, "  ·  %.2f km", act.summary.distanceM / 1000.0) : ""));
        statsBox = f.statTiles(statsBox, tiles(act));
        zoneBox = f.zoneBar(zoneBox, act.summary.hrZoneSeconds, ZONE_NAMES);
        String meta = act.summary.name;
        if (act.config != null && act.config.isWorkout() && act.config.workout != null) {
            meta += "\n" + act.config.workout.describe();
        }
        if (advanced && act.config != null) {
            meta += String.format(Locale.US, "%nSeed %d   |   label \"%s\"   |   penanda sintetis: %s",
                    act.config.seed, act.config.datasetLabel,
                    act.config.stampSyntheticMetadata ? "ya" : "tidak");
        }
        metaView.setText(meta);
        drawChart(act);
    }

    private String[] tiles(SimulatedActivity a) {
        if (a.summary.workoutLabel != null) return workoutTiles(a);
        if (!advanced) {
            return new String[]{
                    "Jarak", String.format(Locale.US, "%.2f km", a.summary.distanceM / 1000.0),
                    "Durasi", SimulateFragment.hms(a.summary.elapsedSec),
                    "Pace", a.summary.avgPaceString() + "/km",
                    "HR rata2", a.summary.avgHr + " bpm",
                    "HR maks", a.summary.maxHr + " bpm",
                    "Kalori", String.format(Locale.US, "%.0f kcal", a.summary.calories),
            };
        }
        return new String[]{
                "Jarak", String.format(Locale.US, "%.2f km", a.summary.distanceM / 1000.0),
                "Durasi", SimulateFragment.hms(a.summary.elapsedSec),
                "Pace", a.summary.avgPaceString() + "/km",
                "HR rata2", a.summary.avgHr + " bpm",
                "HR maks", a.summary.maxHr + " bpm",
                "Cadence", String.valueOf(a.summary.avgCadence),
                "Power", String.format(Locale.US, "%.0f W", a.summary.avgPowerW),
                "NP", String.format(Locale.US, "%.0f W", a.summary.normalizedPowerW),
                "Kalori", String.format(Locale.US, "%.0f kcal", a.summary.calories),
                "Langkah", String.valueOf(a.summary.steps),
                "Naik", String.format(Locale.US, "%.0f m", a.summary.ascentM),
                "Turun", String.format(Locale.US, "%.0f m", a.summary.descentM),
                "Training load", String.format(Locale.US, "%.0f", a.summary.trainingLoad),
                "Decoupling", String.format(Locale.US, "%+.1f%%", a.summary.decouplingPct),
        };
    }

    private String[] workoutTiles(SimulatedActivity a) {
        ActivitySummary s = a.summary;
        List<String> t = new ArrayList<>();
        t.add("Workout"); t.add(s.workoutLabel);
        t.add("Durasi"); t.add(SimulateFragment.hms(s.elapsedSec));
        t.add("Kalori"); t.add(String.format(Locale.US, "%.0f kcal", s.calories));
        t.add("HR rata2"); t.add(s.avgHr + " bpm");
        t.add("HR maks"); t.add(s.maxHr + " bpm");
        t.add("Waktu kerja"); t.add(SimulateFragment.hms(s.workSec));
        if (s.rallies > 0) {
            String noun = a.config != null && a.config.workout != null && a.config.workout.kind.isGame()
                    ? a.config.workout.kind.blockNoun() : "Set";
            t.add(noun); t.add(String.valueOf(s.workIntervals));
            t.add("Reli / poin"); t.add(String.valueOf(s.rallies));
        } else if (s.workIntervals > 0) { t.add("Blok kerja"); t.add(String.valueOf(s.workIntervals)); }
        if (s.totalReps > 0) { t.add("Repetisi"); t.add(String.valueOf(s.totalReps)); }
        if (s.volumeKg > 0) { t.add("Volume"); t.add(String.format(Locale.US, "%.0f kg", s.volumeKg)); }
        if (s.distanceM > 0) { t.add("Jarak"); t.add(String.format(Locale.US, "%.2f km", s.distanceM / 1000.0)); }
        if (s.avgPowerW > 0) { t.add("Power"); t.add(String.format(Locale.US, "%.0f W", s.avgPowerW)); }
        if (s.avgCadence > 0) { t.add("Cadence"); t.add(String.valueOf(s.avgCadence)); }
        if (s.steps > 0) { t.add("Langkah"); t.add(String.valueOf(s.steps)); }
        if (advanced) {
            t.add("Training load"); t.add(String.format(Locale.US, "%.0f", s.trainingLoad));
            if (s.normalizedPowerW > 0) { t.add("NP"); t.add(String.format(Locale.US, "%.0f W", s.normalizedPowerW)); }
            if (s.ascentM > 1) { t.add("Naik"); t.add(String.format(Locale.US, "%.0f m", s.ascentM)); }
        }
        return t.toArray(new String[0]);
    }

    private void drawChart(SimulatedActivity act) {
        if (act.summary.workoutLabel != null) { drawWorkoutChart(act); return; }
        drawChart(act.samples);
    }

    /** Workout: HR + kalori kumulatif, atau HR + daya/kecepatan untuk alat kardio. */
    private void drawWorkoutChart(SimulatedActivity act) {
        List<TrackSample> samples = act.samples;
        WorkoutKind.Machine m = act.config != null && act.config.workout != null
                ? act.config.workout.kind.machine : WorkoutKind.Machine.NONE;
        ChartView.Series hr = new ChartView.Series("HR", 0xFFE5484D); hr.unit = " bpm";
        ChartView.Series b = m == WorkoutKind.Machine.NONE
                ? new ChartView.Series("Kalori", 0xFFF59E0B)
                : m == WorkoutKind.Machine.TREADMILL
                    ? new ChartView.Series("Kecepatan", 0xFF0A7AFF)
                    : new ChartView.Series("Daya", 0xFF8B5CF6);
        b.unit = m == WorkoutKind.Machine.NONE ? " kkal" : m == WorkoutKind.Machine.TREADMILL ? " km/j" : " W";
        int stride = Math.max(1, samples.size() / 900);
        for (int i = 0; i < samples.size(); i += stride) {
            TrackSample s = samples.get(i);
            hr.values.add((float) s.heartRate);
            b.values.add((float) (m == WorkoutKind.Machine.NONE ? s.calories
                    : m == WorkoutKind.Machine.TREADMILL ? s.speedMs * 3.6 : s.powerW));
        }
        List<ChartView.Series> list = new ArrayList<>();
        list.add(b); list.add(hr);
        chart.setDurationSec(samples.isEmpty() ? 0 : samples.get(samples.size() - 1).elapsedSec);
        chart.setSeries(list);
    }

    private void drawChart(List<TrackSample> samples) {
        List<ChartView.Series> list = new ArrayList<>();
        ChartView.Series hr = new ChartView.Series("HR", 0xFFE5484D); hr.unit = " bpm";
        ChartView.Series sp = new ChartView.Series("Kecepatan", 0xFF0A7AFF); sp.unit = " km/j";
        ChartView.Series el = new ChartView.Series("Elevasi", 0xFF2E9E5B); el.unit = " m";
        int stride = Math.max(1, samples.size() / 900);
        for (int i = 0; i < samples.size(); i += stride) {
            TrackSample s = samples.get(i);
            hr.values.add((float) s.heartRate);
            sp.values.add((float) (s.speedMs * 3.6));
            el.values.add((float) s.elevationM);
        }
        list.add(el); list.add(sp); list.add(hr);
        // Durasi dari sampel asli, bukan yang kebetulan terpilih stride di
        // atas - lihat catatan yang sama di SimulateFragment.fillSeriesFrom().
        chart.setDurationSec(samples.isEmpty() ? 0 : samples.get(samples.size() - 1).elapsedSec);
        chart.setSeries(list);
    }

    // ------------------------------------------------------------- actions

    /**
     * Tanggal dulu, lalu jam - keduanya default ke waktu mulai aktivitas
     * yang sekarang tersimpan di config, supaya pengguna yang tidak ingin
     * mengubah apa pun cukup menekan OK dua kali.
     *
     * MaterialDatePicker bekerja di kalender UTC (dokumentasi resminya
     * memang begitu) - tanggal hasil pilihannya diambil dari field
     * Y/M/D kalender UTC itu, baru diterapkan ke Calendar zona waktu
     * perangkat bersama jam:menit dari MaterialTimePicker. Menyatukan
     * epoch UTC mentah dengan jam lokal langsung akan salah tanggal di
     * banyak zona waktu.
     */
    /** Dipakai Simpan dan Bagikan (lewat pickStartTimeThenSave) saat belum ada
     *  aktivitas untuk disimpan/dibagikan - popup, bukan cuma teks di bawah
     *  layar yang gampang tidak disadari kalau pengguna sudah menggulir jauh. */
    private void showNoResultDialog() {
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Belum ada hasil")
                .setMessage("Belum ada aktivitas untuk disimpan atau dibagikan. Jalankan "
                        + "simulasi dulu di halaman Simulasi - \"Generate\" untuk hasil instan, "
                        + "atau \"Putar\" untuk sesi real-time.")
                .setPositiveButton("Mengerti", null)
                .show();
    }

    private void pickStartTimeThenSave(@Nullable Runnable afterSaved) {
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null) { showNoResultDialog(); return; }
        if (!isAdded()) return;

        long currentStart = act.config.startEpochMs;
        MaterialDatePicker<Long> datePicker = MaterialDatePicker.Builder.datePicker()
                .setTitleText("Tanggal mulai aktivitas")
                .setSelection(currentStart)
                .build();
        datePicker.addOnPositiveButtonClickListener(dateUtcMillis ->
                pickStartTimeOfDay(act, dateUtcMillis, currentStart, afterSaved));
        datePicker.show(getParentFragmentManager(), "pick_start_date");
    }

    private void pickStartTimeOfDay(SimulatedActivity act, long dateUtcMillis, long currentStart,
                                     @Nullable Runnable afterSaved) {
        if (!isAdded()) return;
        Calendar existing = Calendar.getInstance();
        existing.setTimeInMillis(currentStart);

        MaterialTimePicker timePicker = new MaterialTimePicker.Builder()
                .setTimeFormat(TimeFormat.CLOCK_24H)
                .setHour(existing.get(Calendar.HOUR_OF_DAY))
                .setMinute(existing.get(Calendar.MINUTE))
                .setTitleText("Jam mulai aktivitas")
                .build();
        timePicker.addOnPositiveButtonClickListener(v -> {
            Calendar dateUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
            dateUtc.setTimeInMillis(dateUtcMillis);

            Calendar result = Calendar.getInstance();
            result.clear();
            result.set(dateUtc.get(Calendar.YEAR), dateUtc.get(Calendar.MONTH),
                    dateUtc.get(Calendar.DAY_OF_MONTH),
                    timePicker.getHour(), timePicker.getMinute(), 0);
            // Jam mulai sungguhan tidak pernah tepat hh:mm:00 - geser acak
            // beberapa puluh detik di sekitar jam yang dipilih.
            int jitterSec = new java.util.Random().nextInt(151) - 75;      // -75..+75 dtk
            if (Math.abs(jitterSec) < 4) jitterSec += jitterSec < 0 ? -7 : 7;
            result.add(Calendar.SECOND, jitterSec);

            act.shiftStartTo(result.getTimeInMillis());
            doSaveFiles(act);
            if (afterSaved != null) afterSaved.run();
        });
        timePicker.show(getParentFragmentManager(), "pick_start_time");
    }

    private void doSaveFiles(SimulatedActivity act) {
        try {
            lastSaved = store.save(act);
            log("Tercatat di Riwayat: " + lastSaved.baseName);
        } catch (Exception e) {
            log("Gagal menyimpan: " + e.getMessage());
        }
    }

    // ------------------------------------------------------- simpan ke berkas

    /** Setelah tanggal & jam dipilih (berkas internal sudah ditulis): salin
     *  TCX ke Download, minta izin penyimpanan dulu di Android 9 ke bawah. */
    private void exportTcxWithPermission() {
        if (!isAdded() || lastSaved == null) return;
        if (com.alimoto.trailpulse.data.PublicFileSaver.needsLegacyPermission(requireContext())) {
            pendingExport = true;
            storagePermission.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        } else {
            exportTcx();
        }
    }

    private void exportTcx() {
        ActivityStore.Saved src = lastSaved;
        if (src == null) return;
        android.content.Context app = requireContext().getApplicationContext();
        io.execute(() -> {
            List<String> ok = new ArrayList<>();
            List<String> failed = new ArrayList<>();
            try {
                ok.add(com.alimoto.trailpulse.data.PublicFileSaver.saveToDownloads(app, src.tcx));
            } catch (Exception e) {
                failed.add(src.tcx.getName() + " (" + e.getMessage() + ")");
            }
            post(() -> showExportResult(ok, failed));
        });
    }

    private void showExportResult(List<String> ok, List<String> failed) {
        StringBuilder sb = new StringBuilder();
        if (!ok.isEmpty()) {
            sb.append("Tersimpan:\n");
            for (String path : ok) sb.append("  •  ").append(path).append('\n');
        }
        if (!failed.isEmpty()) {
            sb.append(ok.isEmpty() ? "" : "\n").append("Gagal:\n");
            for (String fl : failed) sb.append("  •  ").append(fl).append('\n');
        }
        log(sb.toString().trim());
        if (!isAdded()) return;
        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(failed.isEmpty() ? "✅ Berkas tersimpan" : "Sebagian gagal disimpan")
                .setMessage(sb.toString().trim()
                        + (ok.isEmpty() ? "" : "\n\nBuka lewat aplikasi Berkas / File Manager, folder Download."))
                .setPositiveButton("OK", null)
                .show();
    }

    private void share() {
        if (lastSaved == null) {
            pickStartTimeThenSave(this::shareSaved);
            return;
        }
        shareSaved();
    }

    private void shareSaved() {
        if (lastSaved == null) return;
        File file = lastSaved.tcx;
        try {
            Uri uri = FileProvider.getUriForFile(requireContext(),
                    requireContext().getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_SEND);
            String name = file.getName();
            i.setType("application/vnd.garmin.tcx+xml");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Bagikan " + file.getName()));
        } catch (Exception e) {
            log("Gagal membagikan: " + e.getMessage());
        }
    }

    private void log(String s) {
        if (logView != null) logView.setText(s);
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    @Override public void onResume() {
        super.onResume();
        SimSession.get().addListener(this);
        refresh();
    }

    @Override public void onPause() {
        SimSession.get().removeListener(this);
        super.onPause();
    }

    // Halaman ini bisa sedang terbuka saat sesi real-time selesai.
    @Override public void onTick(TrackSample sample, double progress) { }
    @Override public void onStateChanged(SimSession.State state) { }
    @Override public void onFinished(SimulatedActivity activity) { post(this::refresh); }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    @SuppressWarnings("unused")
    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }
}

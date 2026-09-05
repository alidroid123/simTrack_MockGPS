package com.alimoto.simtracklab.ui;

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

import com.alimoto.simtracklab.R;
import com.alimoto.simtracklab.data.ActivityStore;
import com.alimoto.simtracklab.data.AppPrefs;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.model.TrackSample;
import com.alimoto.simtracklab.net.ActivityUploader;
import com.alimoto.simtracklab.net.UploadResult;
import com.alimoto.simtracklab.sim.SimSession;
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
 * Ringkasan aktivitas terakhir, grafiknya, dan tombol untuk menyimpan
 * berkas atau mengirimkannya ke backend.
 *
 * Riwayat berkas yang sudah tersimpan dipindah ke tab Log
 * ({@link LogFragment}) - layar ini murni tentang aktivitas yang BARU SAJA
 * dihasilkan, belum tentu sudah disimpan.
 */
public class ResultFragment extends Fragment {

    private static final String[] ZONE_NAMES = {"Z1", "Z2", "Z3", "Z4", "Z5"};

    private FormBuilder f;
    private LinearLayout statsBox, zoneBox;
    private TextView metaView, logView;
    private ChartView chart;
    private ActivityStore store;
    private AppPrefs prefs;
    private ActivityStore.Saved lastSaved;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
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

        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        f.header("🏁 Aktivitas terakhir");
        statsBox = f.statTiles(null, "Status", "Belum ada hasil");
        f.note("NP (daya ternormalisasi) = rata-rata daya yang memperhitungkan naik-turun "
             + "usaha, bukan cuma dirata-ratakan polos. Training load = angka gabungan "
             + "seberapa berat sesi ini buat tubuh. Decoupling = pergeseran efisiensi "
             + "detak jantung dibanding kecepatan sepanjang sesi - makin kecil makin stabil.");
        zoneBox = f.zoneBar(null, new double[5], ZONE_NAMES);
        metaView = f.readout("Jalankan simulasi dulu di tab Simulasi.");

        chart = new ChartView(requireContext());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, f.dp(190));
        lp.topMargin = f.dp(12);
        f.addView(chart, lp);

        f.button("Segarkan", R.drawable.ic_refresh, FormBuilder.ButtonStyle.TONAL, x -> refresh());
        f.button("Simpan GPX + TCX + JSON", R.drawable.ic_save, FormBuilder.ButtonStyle.FILLED,
                x -> pickStartTimeThenSave(null));
        f.note("Sebelum menulis berkas, Anda memilih tanggal & jam mulai aktivitas ini - "
             + "berguna untuk data uji yang berpura-pura terjadi di waktu tertentu, bukan "
             + "saat ini juga. Semua titik jejak ikut bergeser mengikuti pilihan itu.");
        f.button("Bagikan GPX", R.drawable.ic_share, FormBuilder.ButtonStyle.OUTLINED, x -> share("gpx"));
        f.button("Bagikan JSON", R.drawable.ic_share, FormBuilder.ButtonStyle.OUTLINED, x -> share("json"));
        f.button("Kirim ke server", R.drawable.ic_cloud_upload, FormBuilder.ButtonStyle.FILLED,
                x -> upload());
        f.note("GPX & JSON dibuat sekaligus tiap Simpan (TCX ikut tersimpan, tinggal diambil "
             + "dari tab Log). GPX/TCX untuk aplikasi lain (Strava, Garmin Connect, dll.) - "
             + "JSON untuk backend Anda sendiri, lihat tab Server. Ketiganya menyertakan "
             + "langkah untuk aktivitas kaki (kosong untuk sepeda).");

        f.header("🗒️ Log");
        logView = f.readout("-");
        f.note("Berkas yang sudah tersimpan, termasuk dari sesi sebelumnya, ada di tab Log.");

        refresh();
    }

    private void refresh() {
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null || act.samples.isEmpty()) {
            statsBox = f.statTiles(statsBox, "Status", "Belum ada hasil");
            zoneBox = f.zoneBar(zoneBox, new double[5], ZONE_NAMES);
            metaView.setText("Jalankan simulasi dulu di tab Simulasi.");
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
            renderedActivityId = act.summary.activityId;
        }
        statsBox = f.statTiles(statsBox, tiles(act));
        zoneBox = f.zoneBar(zoneBox, act.summary.hrZoneSeconds, ZONE_NAMES);
        metaView.setText(String.format(Locale.US, "%s%nSeed %d   |   label \"%s\"   |   penanda sintetis: %s",
                act.summary.name, act.config.seed, act.config.datasetLabel,
                act.config.stampSyntheticMetadata ? "ya" : "tidak"));
        drawChart(act.samples);
    }

    private String[] tiles(SimulatedActivity a) {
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
                        + "simulasi dulu di tab Simulasi - \"Generate\" untuk hasil instan, "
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

            act.shiftStartTo(result.getTimeInMillis());
            doSaveFiles(act);
            if (afterSaved != null) afterSaved.run();
        });
        timePicker.show(getParentFragmentManager(), "pick_start_time");
    }

    private void doSaveFiles(SimulatedActivity act) {
        try {
            lastSaved = store.save(act);
            log("Tersimpan:\n  " + lastSaved.gpx.getName()
              + "\n  " + lastSaved.tcx.getName()
              + "\n  " + lastSaved.json.getName()
              + "\n\nUkuran JSON: " + (lastSaved.json.length() / 1024) + " KB"
              + "\n\nLihat/kelola di tab Log.");
        } catch (Exception e) {
            log("Gagal menyimpan: " + e.getMessage());
        }
    }

    private void share(String ext) {
        if (lastSaved == null) {
            pickStartTimeThenSave(() -> shareSaved(ext));
            return;
        }
        shareSaved(ext);
    }

    private void shareSaved(String ext) {
        if (lastSaved == null) return;
        File file = "gpx".equals(ext) ? lastSaved.gpx : lastSaved.json;
        try {
            Uri uri = FileProvider.getUriForFile(requireContext(),
                    requireContext().getPackageName() + ".fileprovider", file);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(file.getName().endsWith(".json") ? "application/json" : "application/gpx+xml");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Bagikan " + file.getName()));
        } catch (Exception e) {
            log("Gagal membagikan: " + e.getMessage());
        }
    }

    private void upload() {
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null) { log("Belum ada hasil."); return; }
        String endpoint = prefs.getEndpoint();
        if (endpoint.isEmpty()) { log("Endpoint belum diisi. Buka tab Server."); return; }

        log("Mengirim ke " + endpoint + " ...");
        io.execute(() -> {
            ActivityUploader up = new ActivityUploader();
            up.setEndpointUrl(endpoint);
            up.setBearerToken(prefs.getToken());
            up.setHmacSecret(prefs.getHmacSecret());
            UploadResult r = up.upload(act);
            post(() -> log(r.ok
                    ? "Terkirim.\nBalasan server:\n" + shorten(r.responseBody)
                    : r.message));
        });
    }

    private static String shorten(String s) {
        if (s == null) return "";
        return s.length() > 600 ? s.substring(0, 600) + "..." : s;
    }

    private void log(String s) {
        if (logView != null) logView.setText(s);
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    @Override public void onResume() { super.onResume(); refresh(); }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

    @SuppressWarnings("unused")
    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }
}

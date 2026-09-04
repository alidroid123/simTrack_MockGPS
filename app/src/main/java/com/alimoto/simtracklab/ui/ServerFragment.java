package com.alimoto.simtracklab.ui;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.alimoto.simtracklab.R;
import com.alimoto.simtracklab.data.AppPrefs;
import com.alimoto.simtracklab.export.JsonExporter;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.net.ActivityUploader;
import com.alimoto.simtracklab.net.UploadResult;
import com.alimoto.simtracklab.sim.SimSession;
import com.google.android.material.materialswitch.MaterialSwitch;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Setelan tujuan pengiriman: endpoint backend Anda, token, kunci HMAC, dan
 * server OSRM. Ada juga contoh bentuk payload supaya sisi server tahu persis
 * apa yang akan diterimanya.
 */
public class ServerFragment extends Fragment {

    private AppPrefs prefs;
    private EditText etEndpoint, etToken, etHmac, etOsrm;
    private MaterialSwitch swAuto;
    private TextView log;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        prefs = new AppPrefs(requireContext());
        LinearLayout root = v.findViewById(R.id.form_container);
        FormBuilder f = new FormBuilder(requireContext(), root);

        f.header("🌐 Backend Anda");
        etEndpoint = f.text("Endpoint POST", prefs.getEndpoint());
        f.note("Endpoint = alamat API di server Anda sendiri yang akan menerima data "
             + "aktivitas ini. Contoh: https://api.contoh.dev/v1/activities/ingest");
        etToken = f.text("Bearer token (opsional)", prefs.getToken());
        f.note("Semacam kata sandi yang dikirim diam-diam di setiap pengiriman, supaya "
             + "server Anda tahu ini permintaan yang sah dari aplikasi ini.");
        etHmac = f.text("Kunci HMAC-SHA256 (opsional)", prefs.getHmacSecret());
        f.note("Tanda tangan digital opsional supaya server yakin datanya tidak diubah "
             + "di tengah jalan. Bila diisi, setiap kiriman membawa header "
             + "X-SimTrack-Signature. Server menghitung HMAC yang sama atas body mentah "
             + "untuk memastikan payload memang berasal dari alat ini.");
        swAuto = f.toggle("Kirim otomatis setiap simulasi selesai", prefs.autoUpload());

        f.header("🗺️ Routing");
        etOsrm = f.text("Base URL OSRM (mesin pencari rute jalan)", prefs.getOsrmUrl());
        f.note("OSRM adalah mesin routing open-source yang mencari jalur menempel jalan "
             + "sungguhan. Bawaannya server demo publik OSRM: gratis, tanpa kunci, tapi "
             + "dibatasi lajunya dan tidak dijamin untuk produksi. Untuk pemakaian "
             + "rutin, jalankan OSRM sendiri lalu tempel URL-nya di sini.");

        f.button("Simpan setelan", R.drawable.ic_save, FormBuilder.ButtonStyle.FILLED, x -> save());
        f.button("Uji kirim (payload contoh)", R.drawable.ic_cloud_upload, FormBuilder.ButtonStyle.TONAL,
                x -> testSend());
        f.button("Lihat contoh payload", x -> showSample());

        f.header("🗒️ Log");
        log = f.readout("-");

        f.header("📝 Catatan integrasi");
        f.note("Setiap kiriman membawa header:\n"
             + "  X-SimTrack-Synthetic: true\n"
             + "  X-SimTrack-Dataset: <label dataset>\n"
             + "  X-SimTrack-Generator: SimTrackLab/1.0\n"
             + "dan body JSON dengan blok provenance berisi seed serta hash stream. "
             + "Itu titik masuk paling mudah untuk aturan penyaringan di sisi server.");
    }

    private void save() {
        prefs.saveServer(
                etEndpoint.getText().toString(),
                etToken.getText().toString(),
                etHmac.getText().toString(),
                etOsrm.getText().toString(),
                swAuto.isChecked());
        Toast.makeText(requireContext(), "Setelan server disimpan.", Toast.LENGTH_SHORT).show();
    }

    private void testSend() {
        save();
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null) {
            log.setText("Belum ada hasil simulasi untuk dikirim. Jalankan simulasi dulu.");
            return;
        }
        log.setText("Mengirim...");
        io.execute(() -> {
            ActivityUploader up = new ActivityUploader();
            up.setEndpointUrl(prefs.getEndpoint());
            up.setBearerToken(prefs.getToken());
            up.setHmacSecret(prefs.getHmacSecret());
            UploadResult r = up.upload(act);
            post(() -> log.setText(r.ok
                    ? "Berhasil. Balasan:\n" + r.responseBody
                    : r.message));
        });
    }

    private void showSample() {
        SimulatedActivity act = SimSession.get().getResult();
        if (act == null) {
            log.setText("Jalankan satu simulasi dulu supaya ada payload untuk ditampilkan.");
            return;
        }
        String json = JsonExporter.toJson(act);
        int cut = Math.min(json.length(), 1400);
        log.setText("Ukuran payload: " + (json.length() / 1024) + " KB\n\n"
                + json.substring(0, cut) + (json.length() > cut ? "\n... (dipotong)" : ""));
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    @Override public void onPause() {
        super.onPause();
        if (etEndpoint != null) {
            prefs.saveServer(etEndpoint.getText().toString(), etToken.getText().toString(),
                    etHmac.getText().toString(), etOsrm.getText().toString(), swAuto.isChecked());
        }
    }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}

package com.alimoto.simtracklab.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateFormat;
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
import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Riwayat semua aktivitas yang pernah disimpan ({@link ActivityStore}),
 * dipindah keluar dari tab Hasil supaya punya tempat sendiri - tab Hasil
 * fokus ke aktivitas yang baru saja dihasilkan, tab ini ke semua yang
 * pernah ditulis ke penyimpanan.
 */
public class LogFragment extends Fragment {

    private static final int REQ_SAVE_COPY = 6301;

    private FormBuilder f;
    private LinearLayout historyBox;
    private TextView logView;
    private ActivityStore store;

    /** Berkas sumber untuk permintaan SAF yang sedang menunggu hasil pemilihan folder. */
    private File pendingSaveSource;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_form, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle s) {
        store = new ActivityStore(requireContext());
        LinearLayout root = v.findViewById(R.id.form_container);
        f = new FormBuilder(requireContext(), root);

        f.header("🗂️ Log aktivitas");
        f.note("Semua aktivitas yang pernah disimpan dari tab Hasil, terbaru dulu. "
             + "Bagikan mengirim GPX ke aplikasi lain; Simpan menulis salinan ke folder "
             + "pilihan Anda (mis. Downloads) supaya tetap ada walau aplikasi ini dihapus; "
             + "Hapus membuang berkasnya dari aplikasi ini secara permanen.");

        historyBox = new LinearLayout(requireContext());
        historyBox.setOrientation(LinearLayout.VERTICAL);
        f.addView(historyBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        f.button("Hapus semua berkas", R.drawable.ic_delete, FormBuilder.ButtonStyle.OUTLINED, x -> {
            int n = store.clearAll();
            log("Menghapus " + n + " berkas.");
            renderHistory();
        });

        f.header("🗒️ Log");
        logView = f.readout("-");

        renderHistory();
    }

    @Override public void onResume() {
        super.onResume();
        renderHistory();
    }

    // ------------------------------------------------------------- riwayat

    private void renderHistory() {
        if (historyBox == null) return;
        historyBox.removeAllViews();
        List<File> files = store.list();

        Map<String, List<File>> groups = new LinkedHashMap<>();
        for (File file : files) {
            String base = stripExt(file.getName());
            groups.computeIfAbsent(base, k -> new ArrayList<>()).add(file);
        }
        if (groups.isEmpty()) {
            TextView empty = new TextView(requireContext());
            empty.setText("Belum ada aktivitas tersimpan. Simpan dari tab Hasil dulu.");
            empty.setTextSize(12.5f);
            empty.setAlpha(0.7f);
            empty.setPadding(0, f.dp(4), 0, f.dp(4));
            historyBox.addView(empty);
            return;
        }
        for (Map.Entry<String, List<File>> e : groups.entrySet()) {
            historyBox.addView(historyRow(e.getKey(), e.getValue()));
        }
    }

    private View historyRow(String baseName, List<File> group) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, f.dp(8), 0, f.dp(8));
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        LinearLayout info = new LinearLayout(requireContext());
        info.setOrientation(LinearLayout.VERTICAL);
        TextView name = new TextView(requireContext());
        name.setText(baseName);
        name.setTextSize(13f);
        TextView date = new TextView(requireContext());
        long modified = group.isEmpty() ? 0 : group.get(0).lastModified();
        date.setText(DateFormat.format("d MMM yyyy, HH:mm", modified));
        date.setTextSize(11f);
        date.setAlpha(0.65f);
        info.addView(name);
        info.addView(date);
        row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        File gpx = firstEnding(group, ".gpx");
        if (gpx != null) {
            row.addView(smallTextButton("Bagikan", x -> shareFile(gpx)));
            row.addView(smallTextButton("Simpan", x -> saveCopyOf(gpx)));
        }
        row.addView(smallTextButton("Hapus", x -> {
            for (File file : group) store.delete(file);
            log("Menghapus " + baseName);
            renderHistory();
        }));
        return row;
    }

    private MaterialButton smallTextButton(String text, View.OnClickListener onClick) {
        MaterialButton b = new MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.borderlessButtonStyle);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12f);
        b.setOnClickListener(onClick);
        return b;
    }

    private static File firstEnding(List<File> group, String suffix) {
        for (File file : group) if (file.getName().endsWith(suffix)) return file;
        return null;
    }

    private static String stripExt(String name) {
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private void shareFile(File file) {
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

    // ------------------------------------------------------------ simpan

    /**
     * Salin berkas ke lokasi pilihan pengguna lewat Storage Access
     * Framework - tidak perlu izin runtime apa pun, dan hasilnya benar-benar
     * terlihat di aplikasi Berkas/file manager, beda dari "Bagikan" yang
     * cuma mengirim ke satu aplikasi lain lewat Intent.
     */
    private void saveCopyOf(File source) {
        pendingSaveSource = source;
        try {
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/gpx+xml");
            i.putExtra(Intent.EXTRA_TITLE, source.getName());
            startActivityForResult(i, REQ_SAVE_COPY);
        } catch (Exception e) {
            log("Tidak bisa membuka pemilih lokasi simpan: " + e.getMessage());
        }
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SAVE_COPY) return;
        File source = pendingSaveSource;
        pendingSaveSource = null;
        if (data == null || data.getData() == null || source == null) return;

        try (InputStream in = new FileInputStream(source);
             OutputStream out = requireContext().getContentResolver().openOutputStream(data.getData())) {
            if (out == null) throw new IOException("Tidak bisa membuka tujuan.");
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            log("Tersimpan ke lokasi pilihan Anda: " + source.getName());
            toast("Disimpan: " + source.getName());
        } catch (IOException e) {
            log("Gagal menyimpan salinan: " + e.getMessage());
        }
    }

    private void log(String s) {
        if (logView != null) logView.setText(s);
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }
}

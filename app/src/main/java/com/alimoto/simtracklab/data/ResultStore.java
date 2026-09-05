package com.alimoto.simtracklab.data;

import android.content.Context;

import com.alimoto.simtracklab.model.SimulatedActivity;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

/**
 * Hasil simulasi TERAKHIR (Generate instan maupun real-time - keduanya
 * berakhir lewat SimSession.finish()) dipersist ke satu berkas biner,
 * dipulihkan otomatis saat aplikasi dibuka lagi (lihat MainActivity) supaya
 * tab Hasil tidak kosong cuma karena proses sempat mati.
 *
 * Beda dari {@link ActivityStore}: itu cuma menulis saat pengguna EKSPLISIT
 * menekan "Simpan", berupa GPX/TCX/JSON untuk dibagikan/dibuka aplikasi
 * lain. Ini otomatis, diam-diam, dan formatnya biner murni untuk dibaca
 * ulang aplikasi ini sendiri.
 *
 * Java serialization dipakai apa adanya (bukan JSON) karena tidak ada
 * kebutuhan interoperabilitas di sini - semua model yang terlibat
 * (SimulatedActivity, TrackSample, dst.) sudah Serializable, jadi tidak
 * perlu menulis parser dua arah terpisah seperti yang dibutuhkan kalau
 * memakai JSON ({@link com.alimoto.simtracklab.export.JsonExporter} sengaja
 * cuma satu arah, untuk backend eksternal, bukan untuk dibaca balik).
 */
public class ResultStore {

    private final File file;

    public ResultStore(Context ctx) {
        file = new File(ctx.getFilesDir(), "last_result.ser");
    }

    public void saveLast(SimulatedActivity act) {
        if (act == null) return;
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(file))) {
            out.writeObject(act);
        } catch (IOException ignored) {
            // Kegagalan di sini cuma berarti pemulihan otomatis lain kali
            // gagal - bukan kegagalan yang berarti bagi pengguna sekarang,
            // hasil yang baru selesai tetap ada normal di SimSession memori.
        }
    }

    public SimulatedActivity loadLast() {
        if (!file.exists()) return null;
        try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(file))) {
            return (SimulatedActivity) in.readObject();
        } catch (Exception e) {
            // Termasuk InvalidClassException kalau skema model berubah antar
            // rilis aplikasi - berkas lama yang tidak cocok lagi dilewati
            // diam-diam, bukan bikin aplikasi gagal start.
            return null;
        }
    }
}

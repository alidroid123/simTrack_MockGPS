package com.alimoto.trailpulse.data;

import android.annotation.SuppressLint;
import android.content.Context;
import android.provider.Settings;

/**
 * Pengenal perangkat yang dikirim sebagai parameter "mac" ke endpoint login
 * Apps Script (lihat net.AuthClient dan server-example).
 *
 * MAC Wi-Fi asli tidak lagi bisa dibaca sejak Android 6 (API 23) - API
 * publik selalu mengembalikan "02:00:00:00:00:00" demi privasi, jadi
 * mengirim itu apa adanya akan membuat SEMUA perangkat lolos sebagai MAC
 * yang sama. ANDROID_ID dipakai sebagai gantinya: unik per kombinasi
 * perangkat + app-signing-key, bertahan sampai factory reset, dan tidak
 * butuh izin runtime apa pun - cukup untuk mengikat satu akun ke satu
 * perangkat sebagaimana dimaksud skrip di sisi server.
 */
public final class DeviceId {
    private DeviceId() {}

    @SuppressLint("HardwareIds")
    public static String get(Context ctx) {
        String id = Settings.Secure.getString(ctx.getContentResolver(), Settings.Secure.ANDROID_ID);
        return id == null || id.trim().isEmpty() ? "unknown-device" : id;
    }
}

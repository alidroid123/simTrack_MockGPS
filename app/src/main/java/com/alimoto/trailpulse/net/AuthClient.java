package com.alimoto.trailpulse.net;

import com.alimoto.trailpulse.route.Http;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Klien untuk Web App Google Apps Script doGet(action=login) milik pengguna.
 *
 * Skrip di sisi server mencocokkan baris di sheet "login": Username
 * (kolom C), Password (kolom D), MAC Address (kolom E - lihat DeviceId,
 * yang sebenarnya dikirim adalah ANDROID_ID karena MAC Wi-Fi asli tidak
 * bisa dibaca lagi di Android modern). Baris dengan MAC kosong terikat
 * otomatis ke perangkat yang login pertama kali; login berikutnya dengan
 * kredensial yang sama dari perangkat LAIN akan ditolak sampai kolom MAC
 * itu dikosongkan manual di sheet. Responsnya teks polos "LOGIN SUKSES"
 * atau "LOGIN GAGAL" - bukan JSON, dan tanpa token sesi apa pun.
 */
public class AuthClient {

    private static final String SCRIPT_URL =
            "https://script.google.com/macros/s/AKfycbx48mqKOdWNkIsCIMCxpgdMCPyNly-ZCBMLazqzfWKLI_vu77JmGomWGLJv0wMQAQCl/exec";
    private static final String SUCCESS_BODY = "LOGIN SUKSES";

    private int timeoutMs = 20000;

    public void setTimeoutMs(int ms) { this.timeoutMs = ms; }

    public LoginResult login(String username, String password, String deviceId) {
        if (username == null || username.trim().isEmpty()
                || password == null || password.isEmpty()
                || deviceId == null || deviceId.trim().isEmpty()) {
            return LoginResult.failure("Username dan kata sandi wajib diisi.");
        }
        try {
            String url = SCRIPT_URL + "?action=login"
                    + "&username=" + encode(username.trim())
                    + "&password=" + encode(password)
                    + "&mac=" + encode(deviceId.trim());
            String body = Http.get(url, timeoutMs);
            boolean ok = body != null && SUCCESS_BODY.equals(body.trim());
            return ok ? LoginResult.success()
                    : LoginResult.failure("Username, kata sandi, atau perangkat tidak dikenali.");
        } catch (Exception e) {
            String m = e.getMessage() == null ? e.toString() : e.getMessage();
            return LoginResult.failure("Gagal menghubungi server login: " + m);
        }
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name());
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }
}

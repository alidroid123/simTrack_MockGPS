package com.alimoto.trailpulse.data;

/**
 * Status login untuk proses aplikasi yang sedang berjalan.
 *
 * Sengaja terpisah dari AppPrefs.rememberMe: skrip Apps Script di sisi
 * server (lihat server-example) tidak mengenal token sesi, jadi "tetap
 * masuk" lintas proses HANYA berlaku kalau pengguna mencentang "Ingat saya"
 * - lihat LoginActivity.autoLogin(). Tanpa itu, status masuk di sini sengaja
 * hilang begitu proses aplikasi mati, memaksa login ulang tiap aplikasi
 * benar-benar dibuka dari awal (bukan cuma dipindah ke latar belakang).
 */
public class AuthSession {

    private static AuthSession instance;

    public static synchronized AuthSession get() {
        if (instance == null) instance = new AuthSession();
        return instance;
    }

    private boolean loggedIn = false;

    private AuthSession() {}

    public boolean isLoggedIn() { return loggedIn; }

    public void setLoggedIn(boolean loggedIn) { this.loggedIn = loggedIn; }
}

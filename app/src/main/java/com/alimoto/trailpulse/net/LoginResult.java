package com.alimoto.trailpulse.net;

public class LoginResult {
    public final boolean ok;
    public final String message;

    private LoginResult(boolean ok, String message) {
        this.ok = ok;
        this.message = message;
    }

    public static LoginResult success() {
        return new LoginResult(true, "Login berhasil.");
    }

    public static LoginResult failure(String msg) {
        return new LoginResult(false, msg);
    }
}

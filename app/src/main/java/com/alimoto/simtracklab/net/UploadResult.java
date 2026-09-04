package com.alimoto.simtracklab.net;

public class UploadResult {
    public final boolean ok;
    public final int httpCode;
    public final String message;
    public final String responseBody;

    public UploadResult(boolean ok, int httpCode, String message, String responseBody) {
        this.ok = ok;
        this.httpCode = httpCode;
        this.message = message;
        this.responseBody = responseBody;
    }

    public static UploadResult success(String body) {
        return new UploadResult(true, 200, "Terkirim", body);
    }

    public static UploadResult failure(String msg) {
        return new UploadResult(false, 0, msg, "");
    }
}

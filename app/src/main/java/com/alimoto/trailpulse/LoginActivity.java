package com.alimoto.trailpulse;

import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.text.method.PasswordTransformationMethod;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.data.AuthSession;
import com.alimoto.trailpulse.data.DeviceId;
import com.alimoto.trailpulse.net.AuthClient;
import com.alimoto.trailpulse.net.LoginResult;
import com.alimoto.trailpulse.ui.FormBuilder;
import com.alimoto.trailpulse.ui.ThemeController;

import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class LoginActivity extends AppCompatActivity {

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AppPrefs prefs;
    private ProgressBar progress;
    private LinearLayout formContainer;

    private TextInputEditText etUsername;
    private TextInputEditText etPassword;
    private MaterialSwitch swRemember;
    private TextView error;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ThemeController.applyNightMode(this);
        super.onCreate(savedInstanceState);
        ThemeController.enableEdgeToEdge(this, false);
        setContentView(R.layout.activity_login);
        ThemeController.applyInsetsPadding(findViewById(R.id.login_root));
        prefs = new AppPrefs(this);
        progress = findViewById(R.id.login_progress);
        formContainer = findViewById(R.id.form_container);

        if (AuthSession.get().isLoggedIn()) {
            goToMain();
            return;
        }
        if (prefs.rememberMe() && !prefs.rememberedUsername().isEmpty()) {
            buildForm(prefs.rememberedUsername(), prefs.rememberedPassword(), true);
            autoLogin(prefs.rememberedUsername(), prefs.rememberedPassword());
        } else {
            buildForm("", "", false);
        }
    }

    /** Login senyap dengan kredensial tersimpan - form tetap dibangun di
     *  belakang layar (bukan cuma progress kosong) supaya kalau ternyata
     *  gagal (mis. kredensial diubah dari sheet, atau MAC sudah dipakai
     *  perangkat lain), pengguna langsung melihat formnya terisi, bukan
     *  transisi tambahan yang membingungkan. */
    private void autoLogin(String username, String password) {
        setLoading(true);
        String deviceId = DeviceId.get(this);
        io.execute(() -> {
            LoginResult r = new AuthClient().login(username, password, deviceId);
            runOnUiThread(() -> {
                setLoading(false);
                if (r.ok) {
                    AuthSession.get().setLoggedIn(true);
                    goToMain();
                } else {
                    showError(r.message);
                }
            });
        });
    }

    private void buildForm(String username, String password, boolean remember) {
        formContainer.removeAllViews();
        FormBuilder f = new FormBuilder(this, formContainer);

        f.hero("💓", "TrailPulse", "Simulator aktivitas olahraga: rute, workout, detak jantung, "
                + "lokasi tiruan & BLE.", R.color.header_start, R.color.header_end);
        f.header("🔐 Masuk"); 
        f.note("Login menggunakan kredensial yang di berikan oleh admin aplikasi,"
                + "satu akun hanya berlaku di satu perangkat, akun yang "
             + "sama tidak akan diterima dari perangkat lain.");
        etUsername = f.text("Username", username);
        etPassword = f.text("Kata sandi", password);
        etPassword.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        etPassword.setTransformationMethod(PasswordTransformationMethod.getInstance());
        if (etPassword.getParent() instanceof TextInputLayout) {
            ((TextInputLayout) etPassword.getParent())
                    .setEndIconMode(TextInputLayout.END_ICON_PASSWORD_TOGGLE);
        }
        swRemember = f.toggle("Ingat saya", remember);

        error = f.note("");
        error.setVisibility(View.GONE);
        error.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorError));

        f.button("Masuk", R.drawable.ic_login, FormBuilder.ButtonStyle.FILLED, x -> attemptLogin());
    }

    private void attemptLogin() {
        String username = String.valueOf(etUsername.getText()).trim();
        String password = String.valueOf(etPassword.getText());
        if (username.isEmpty() || password.isEmpty()) {
            showError("Username dan kata sandi wajib diisi.");
            return;
        }
        boolean remember = swRemember.isChecked();
        setLoading(true);
        String deviceId = DeviceId.get(this);
        io.execute(() -> {
            LoginResult r = new AuthClient().login(username, password, deviceId);
            runOnUiThread(() -> {
                setLoading(false);
                if (r.ok) {
                    prefs.saveRemembered(username, password, remember);
                    AuthSession.get().setLoggedIn(true);
                    goToMain();
                } else {
                    showError(r.message);
                }
            });
        });
    }

    private void showError(String msg) {
        if (error == null) return;
        error.setText(msg);
        error.setVisibility(View.VISIBLE);
    }

    private void setLoading(boolean loading) {
        progress.setVisibility(loading ? View.VISIBLE : View.GONE);
        formContainer.setVisibility(loading ? View.GONE : View.VISIBLE);
    }

    private void goToMain() {
        startActivity(new Intent(this, MainActivity.class));
        finish();
    }

    private int resolveAttrColor(int attr) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    @Override
    protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}

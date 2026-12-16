package com.alimoto.trailpulse;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.data.AuthSession;
import com.alimoto.trailpulse.sim.OverlayControls;
import com.alimoto.trailpulse.ui.HeaderActions;
import com.alimoto.trailpulse.ui.LogFragment;
import com.alimoto.trailpulse.ui.MockLocationFragment;
import com.alimoto.trailpulse.ui.ThemeController;
import com.google.android.material.appbar.MaterialToolbar;

/**
 * Wadah satu halaman pendukung dengan tombol kembali - Riwayat aktivitas
 * tersimpan dan Mock Lokasi titik statis. Dulu keduanya tab tersendiri;
 * sekarang dibuka dari menu/tombol supaya navigasi utama cukup berisi alur
 * inti (Rute - Simulasi - Hasil).
 */
public class SubPageActivity extends AppCompatActivity {

    public static final String EXTRA_PAGE = "page";
    public static final String PAGE_HISTORY = "history";
    public static final String PAGE_MOCK = "mock";

    public static void open(Context ctx, String page) {
        ctx.startActivity(new Intent(ctx, SubPageActivity.class).putExtra(EXTRA_PAGE, page));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        ThemeController.applyNightMode(this);
        boolean loggedIn = AuthSession.get().isLoggedIn();
        super.onCreate(loggedIn ? savedInstanceState : null);
        if (!loggedIn) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }
        ThemeController.enableEdgeToEdge(this, true);
        setContentView(R.layout.activity_subpage);
        ThemeController.applyInsets(findViewById(R.id.subpage_root), findViewById(R.id.subpage_header),
                findViewById(R.id.subpage_container), null);

        String page = getIntent().getStringExtra(EXTRA_PAGE);
        boolean mock = PAGE_MOCK.equals(page);

        MaterialToolbar toolbar = findViewById(R.id.subpage_toolbar);
        toolbar.setTitle(mock ? R.string.action_mock : R.string.action_history);
        toolbar.setNavigationOnClickListener(v -> finish());
        toolbar.inflateMenu(R.menu.subpage_menu);
        HeaderActions.setup(toolbar, R.id.action_history, R.drawable.ic_history,
                getString(R.string.header_history), v -> { open(this, PAGE_HISTORY); finish(); });
        HeaderActions.setup(toolbar, R.id.action_theme, R.drawable.ic_theme,
                getString(R.string.header_theme), v -> HeaderActions.showThemeChooser(this));
        toolbar.getMenu().findItem(R.id.action_history).setVisible(mock);

        if (savedInstanceState == null) {
            Fragment f = mock ? new MockLocationFragment() : new LogFragment();
            getSupportFragmentManager().beginTransaction()
                    .replace(R.id.subpage_container, f)
                    .commit();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        OverlayControls.get().setHostVisible(true);
    }

    @Override protected void onPause() {
        OverlayControls.get().setHostVisible(false);
        super.onPause();
    }
}

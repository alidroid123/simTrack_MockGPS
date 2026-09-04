package com.alimoto.simtracklab;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.viewpager2.adapter.FragmentStateAdapter;
import androidx.viewpager2.widget.ViewPager2;

import com.google.android.material.appbar.MaterialToolbar;

import com.alimoto.simtracklab.data.AppPrefs;
import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.model.SimulationConfig;
import com.alimoto.simtracklab.model.TrackSample;
import com.alimoto.simtracklab.net.ActivityUploader;
import com.alimoto.simtracklab.net.UploadResult;
import com.alimoto.simtracklab.sim.OverlayControls;
import com.alimoto.simtracklab.sim.SimSession;
import com.alimoto.simtracklab.sim.SystemSinks;
import com.alimoto.simtracklab.ui.AthleteFragment;
import com.alimoto.simtracklab.ui.LogFragment;
import com.alimoto.simtracklab.ui.MapFragment;
import com.alimoto.simtracklab.ui.MockLocationFragment;
import com.alimoto.simtracklab.ui.ResultFragment;
import com.alimoto.simtracklab.ui.ServerFragment;
import com.alimoto.simtracklab.ui.SimulateFragment;
import com.alimoto.simtracklab.ui.SystemFragment;
import com.google.android.material.tabs.TabLayout;
import com.google.android.material.tabs.TabLayoutMediator;

import org.osmdroid.config.Configuration;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements SimSession.Listener {

    private static final String[] TITLES = {
            "Peta", "Atlet", "Simulasi", "Sistem", "Hasil", "Server", "Mock Lokasi", "Log"
    };
    private static final int[] TAB_ICONS = {
            R.drawable.ic_place, R.drawable.ic_person, R.drawable.ic_play,
            R.drawable.ic_tune, R.drawable.ic_bar_chart, R.drawable.ic_cloud,
            R.drawable.ic_my_location, R.drawable.ic_save,
    };
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AppPrefs prefs;
    private ViewPager2 pager;
    private MaterialToolbar toolbar;
    private TextView statusIndicator;
    private ObjectAnimator statusAnimator;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // osmdroid butuh User-Agent yang unik, kalau tidak server tile OSM menolak.
        Configuration.getInstance().load(getApplicationContext(),
                getSharedPreferences("osmdroid", MODE_PRIVATE));
        Configuration.getInstance().setUserAgentValue(getPackageName());

        // Cache ubin osmdroid HARUS di penyimpanan internal, bukan bawaan
        // (penyimpanan eksternal spesifik-app). Di Android 10+ direktori
        // eksternal dipasang lewat FUSE, dan sebagian perangkat/ROM menolak
        // ioctl yang dipakai SQLite (WAL) di sana - kelihatannya sebagai peta
        // yang cuma menampilkan kotak-kotak grid tanpa gambar, kadang permanen
        // untuk sisa masa hidup proses. Penyimpanan internal tidak lewat FUSE
        // sehingga tidak kena masalah ini.
        File tileCache = new File(getFilesDir(), "osmdroid/tiles");
        Configuration.getInstance().setOsmdroidBasePath(tileCache.getParentFile());
        Configuration.getInstance().setOsmdroidTileCache(tileCache);

        setContentView(R.layout.activity_main);
        prefs = new AppPrefs(this);

        if (SimSession.get().getConfig() == null) {
            SimSession.get().setConfig(prefs.loadConfig());
        }

        toolbar = findViewById(R.id.toolbar);
        pager = findViewById(R.id.pager);
        TabLayout tabs = findViewById(R.id.tabs);
        pager.setOffscreenPageLimit(2);
        pager.setUserInputEnabled(!prefs.tabLocked());
        pager.setAdapter(new FragmentStateAdapter(this) {
            @Override public int getItemCount() { return TITLES.length; }
            @NonNull @Override public Fragment createFragment(int position) {
                switch (position) {
                    case 0: return new MapFragment();
                    case 1: return new AthleteFragment();
                    case 2: return new SimulateFragment();
                    case 3: return new SystemFragment();
                    case 4: return new ResultFragment();
                    case 5: return new ServerFragment();
                    case 6: return new MockLocationFragment();
                    default: return new LogFragment();
                }
            }
        });
        new TabLayoutMediator(tabs, pager, (tab, pos) -> {
            tab.setText(TITLES[pos]);
            tab.setIcon(TAB_ICONS[pos]);
        }).attach();
        pager.setCurrentItem(0, false);

        toolbar.inflateMenu(R.menu.main_menu);
        updateTabLockIcon();
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.action_tab_lock) {
                toggleTabLock();
                return true;
            }
            return false;
        });

        MenuItem statusItem = toolbar.getMenu().findItem(R.id.action_status);
        if (statusItem != null) statusIndicator = (TextView) statusItem.getActionView();

        requestNotificationPermissionIfNeeded();
        SimSession.get().addListener(this);
        updateStatusIndicator();
    }

    // Panel kendali mengambang hanya berguna saat aplikasi LAIN yang di depan.
    // Selama layar ini terlihat, panelnya justru menutupi UI-nya sendiri.
    @Override protected void onResume() {
        super.onResume();
        OverlayControls.get().setHostVisible(true);
    }

    @Override protected void onPause() {
        OverlayControls.get().setHostVisible(false);
        super.onPause();
    }

    /**
     * ViewPager2 dan MapView/slider sama-sama menafsirkan geser jari
     * horizontal - tanpa ini, menggeser peta atau slider lebar di tab
     * Simulasi gampang salah kebaca sebagai perintah pindah tab. "Kunci tab"
     * mematikan geser ViewPager2 sepenuhnya; pindah tab tetap bisa lewat
     * ketuk TabLayout.
     */
    private void toggleTabLock() {
        boolean locked = !prefs.tabLocked();
        prefs.setTabLocked(locked);
        pager.setUserInputEnabled(!locked);
        updateTabLockIcon();
        Toast.makeText(this, locked ? R.string.tab_locked_toast : R.string.tab_unlocked_toast,
                Toast.LENGTH_SHORT).show();
    }

    private void updateTabLockIcon() {
        MenuItem item = toolbar.getMenu().findItem(R.id.action_tab_lock);
        if (item == null) return;
        boolean locked = prefs.tabLocked();
        item.setIcon(locked ? R.drawable.ic_tab_lock : R.drawable.ic_tab_unlock);
    }

    /**
     * Android 13+ butuh izin eksplisit untuk menampilkan notifikasi, dan
     * foreground service tanpa notifikasi tidak diizinkan berjalan lama.
     */
    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 77);
            }
        }
    }

    // ---------------------------------------------------------- auto upload

    @Override public void onTick(TrackSample sample, double progress) {}

    @Override public void onStateChanged(SimSession.State state) {
        // emitState() bisa dipanggil dari thread ticker SimulationService
        // ATAU dari executor generateNow() di SimulateFragment - bukan cuma
        // main thread - jadi sentuhan UI di sini wajib lewat runOnUiThread.
        runOnUiThread(this::updateStatusIndicator);
    }

    // ------------------------------------------------------- status toolbar

    /**
     * Indikator emoji + animasi di toolbar: menunjukkan sekilas dari layar
     * mana pun bahwa simulasi sedang berjalan, dan jenis aktivitasnya.
     * Emoji dipilih meniru konstanta ikon yang sudah dipakai
     * SimulationService untuk notifikasi (I_RUN, I_BIKE, dst.) - bukan aset
     * animasi pihak ketiga, supaya tidak menambah dependency/lisensi baru.
     */
    private void updateStatusIndicator() {
        if (statusIndicator == null) return;
        SimSession.State state = SimSession.get().getState();
        if (state != SimSession.State.RUNNING && state != SimSession.State.PAUSED) {
            stopStatusAnimation();
            statusIndicator.setVisibility(View.GONE);
            return;
        }

        SimulationConfig cfg = SimSession.get().getConfig();
        ActivityType type = cfg != null ? cfg.activityType : ActivityType.WALK;
        statusIndicator.setVisibility(View.VISIBLE);
        statusIndicator.setText(emojiFor(type));
        statusIndicator.setAlpha(state == SimSession.State.RUNNING ? 1f : 0.4f);

        if (state == SimSession.State.RUNNING) startStatusAnimation(type);
        else stopStatusAnimation();
    }

    private static String emojiFor(ActivityType t) {
        switch (t) {
            case RUN:
            case TRAIL_RUN: return "🏃";
            case RIDE:      return "🚴";
            case MTB:       return "🚵";
            case HIKE:      return "🥾";
            default:        return "🚶";
        }
    }

    private void startStatusAnimation(ActivityType type) {
        stopStatusAnimation();
        if (type.isBike()) {
            statusAnimator = ObjectAnimator.ofFloat(statusIndicator, View.ROTATION, 0f, 360f);
            statusAnimator.setDuration(900);
            statusAnimator.setInterpolator(new LinearInterpolator());
        } else {
            boolean fast = type == ActivityType.RUN || type == ActivityType.TRAIL_RUN;
            float bounce = dp(4);
            statusAnimator = ObjectAnimator.ofFloat(statusIndicator,
                    View.TRANSLATION_Y, 0f, -bounce, 0f);
            statusAnimator.setDuration(fast ? 320 : 620);
            statusAnimator.setInterpolator(new AccelerateDecelerateInterpolator());
        }
        statusAnimator.setRepeatCount(ValueAnimator.INFINITE);
        statusAnimator.start();
    }

    private void stopStatusAnimation() {
        if (statusAnimator != null) {
            statusAnimator.cancel();
            statusAnimator = null;
        }
        if (statusIndicator != null) {
            statusIndicator.setRotation(0f);
            statusIndicator.setTranslationY(0f);
        }
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override public void onFinished(SimulatedActivity activity) {
        if (!prefs.autoUpload() || prefs.getEndpoint().isEmpty()) return;
        io.execute(() -> {
            ActivityUploader up = new ActivityUploader();
            up.setEndpointUrl(prefs.getEndpoint());
            up.setBearerToken(prefs.getToken());
            up.setHmacSecret(prefs.getHmacSecret());
            UploadResult r = up.upload(activity);
            runOnUiThread(() -> Toast.makeText(this,
                    r.ok ? "Aktivitas terkirim ke server." : r.message,
                    Toast.LENGTH_LONG).show());
        });
    }

    @Override
    protected void onDestroy() {
        SimSession.get().removeListener(this);
        stopStatusAnimation();
        io.shutdownNow();
        // Jaring pengaman: lokasi tiruan tidak boleh tertinggal menyala setelah
        // aplikasi ditutup sementara tidak ada sesi yang hidup. Sesi yang
        // sedang berjalan ATAU dijeda sengaja dilewati - service-nya masih
        // hidup di latar belakang dan pengguna memang berniat melanjutkannya,
        // jadi mematikan sink di sini justru memutus sesi yang masih dipakai.
        // Mock Lokasi berdiri sendiri (bukan lewat SimSession) jadi ikut
        // dilewati juga selama masih ditandai aktif.
        SimSession.State state = SimSession.get().getState();
        if (isFinishing() && state != SimSession.State.RUNNING
                && state != SimSession.State.PAUSED
                && !SystemSinks.get().isMockStandaloneActive()) {
            SystemSinks.get().stopAll();
        }
        super.onDestroy();
    }
}

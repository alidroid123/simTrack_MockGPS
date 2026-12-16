package com.alimoto.trailpulse;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.widget.ImageView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.data.AuthSession;
import com.alimoto.trailpulse.data.ResultStore;
import com.alimoto.trailpulse.data.RouteStore;
import com.alimoto.trailpulse.model.ActivityType;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.model.SimulatedActivity;
import com.alimoto.trailpulse.model.SimulationConfig;
import com.alimoto.trailpulse.model.TrackSample;
import com.alimoto.trailpulse.route.GoogleMapsRouteParser;
import com.alimoto.trailpulse.sim.OverlayControls;
import com.alimoto.trailpulse.sim.SimSession;
import com.alimoto.trailpulse.sim.SystemSinks;
import com.alimoto.trailpulse.ui.AthleteFragment;
import com.alimoto.trailpulse.ui.MapFragment;
import com.alimoto.trailpulse.ui.ResultFragment;
import com.alimoto.trailpulse.ui.SavedRoutesDialog;
import com.alimoto.trailpulse.ui.SimulateFragment;
import com.alimoto.trailpulse.ui.ThemeController;
import com.alimoto.trailpulse.ui.SystemFragment;

import org.osmdroid.config.Configuration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Layar utama: satu baris navigasi bawah, satu halaman tampil pada satu waktu.
 *
 * Dua mode:
 *  - <b>Sederhana</b> (bawaan): Rute - Simulasi - Hasil. Halaman Simulasi
 *    sudah memuat profil singkat dan sakelar keluaran ke perangkat, jadi alur
 *    lengkap cukup tiga langkah: pilih jalur (atau Workout), jalankan, simpan.
 *  - <b>Lanjutan</b>: tambah halaman Atlet (profil jantung rinci) dan
 *    Perangkat (lokasi tiruan, BLE HR, routing, baterai), serta seluruh
 *    parameter di halaman Simulasi & Hasil.
 *
 * Riwayat aktivitas dan Mock Lokasi titik statis dibuka dari menu sebagai
 * sub-halaman ({@link SubPageActivity}), bukan tab tersendiri.
 */
public class MainActivity extends AppCompatActivity implements SimSession.Listener {

    public static final String PAGE_ROUTE = "route";
    public static final String PAGE_ATHLETE = "athlete";
    public static final String PAGE_SIMULATE = "simulate";
    public static final String PAGE_RESULT = "result";
    public static final String PAGE_DEVICE = "device";

    private static final String TAG_PREFIX = "page_";
    private static final String STATE_PAGE = "current_page";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AppPrefs prefs;
    private RouteStore routeStore;
    private ResultStore resultStore;
    private MaterialToolbar toolbar;
    private BottomNavigationView bottomNav;
    private ImageView statusIndicator;
    private View statusRoot;
    private android.widget.TextView statusLabel;
    private View modeAction;

    private String currentPage = PAGE_ROUTE;
    /** Menandai pemilihan item navigasi yang kita lakukan sendiri. */
    private boolean syncingNav = false;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        // Jaring pengaman: MainActivity semestinya hanya dicapai lewat
        // LoginActivity sesudah login sukses. Kalau proses sempat mati dan
        // Android memulihkan Activity ini langsung dari recents tanpa
        // AuthSession di memori, lempar balik ke layar login. State fragment
        // lama sengaja tidak dipulihkan (null) - halaman-halamannya tidak
        // punya wadah untuk dipasang karena layout tidak pernah dibuat.
        ThemeController.applyNightMode(this);
        boolean loggedIn = AuthSession.get().isLoggedIn();
        super.onCreate(loggedIn ? savedInstanceState : null);
        if (!loggedIn) {
            startActivity(new Intent(this, LoginActivity.class));
            finish();
            return;
        }

        // osmdroid butuh User-Agent yang unik, kalau tidak server tile OSM menolak.
        Configuration.getInstance().load(getApplicationContext(),
                getSharedPreferences("osmdroid", MODE_PRIVATE));
        Configuration.getInstance().setUserAgentValue(getPackageName());

        // Cache ubin osmdroid HARUS di penyimpanan internal: di Android 10+
        // direktori eksternal lewat FUSE, dan sebagian perangkat menolak ioctl
        // SQLite (WAL) di sana - terlihat sebagai peta kotak-kotak tanpa gambar.
        File tileCache = new File(getFilesDir(), "osmdroid/tiles");
        Configuration.getInstance().setOsmdroidBasePath(tileCache.getParentFile());
        Configuration.getInstance().setOsmdroidTileCache(tileCache);

        ThemeController.enableEdgeToEdge(this, true);
        setContentView(R.layout.activity_main);
        prefs = new AppPrefs(this);
        prefs.purgeLegacyServerSettings();
        routeStore = new RouteStore(this);
        resultStore = new ResultStore(this);

        if (SimSession.get().getConfig() == null) {
            SimSession.get().setConfig(prefs.loadConfig());
        }
        if (SimSession.get().getRoute() == null) {
            Route lastRoute = prefs.loadLastRoute();
            if (lastRoute != null) SimSession.get().setRoute(lastRoute);
        }
        if (SimSession.get().getResult() == null) {
            // Dibaca di latar belakang - hasil bisa berisi ribuan TrackSample.
            io.execute(() -> {
                SimulatedActivity last = resultStore.loadLast();
                if (last != null) runOnUiThread(() -> SimSession.get().restoreResult(last));
            });
        }

        toolbar = findViewById(R.id.toolbar);
        bottomNav = findViewById(R.id.bottom_nav);
        ThemeController.applyInsets(findViewById(R.id.main_root), findViewById(R.id.app_header),
                findViewById(R.id.page_container), bottomNav);
        styleBottomNav();
        findViewById(R.id.ly_tutorial).setOnClickListener(view -> {
            String youtubeUrl = "https://youtu.be/v8V-Yj0w6ms?si=AzyrTEI8X6PjaCvw";
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(youtubeUrl)));
            } catch (Exception e) {
                Toast.makeText(this, "Tidak ada aplikasi untuk membuka video.", Toast.LENGTH_SHORT).show();
            }
        });

        toolbar.inflateMenu(R.menu.main_menu);
        MenuItem statusItem = toolbar.getMenu().findItem(R.id.action_status);
        if (statusItem != null && statusItem.getActionView() != null) {
            statusRoot = statusItem.getActionView();
            statusIndicator = statusRoot.findViewById(R.id.toolbar_status);
            statusLabel = statusRoot.findViewById(R.id.toolbar_status_label);
            statusRoot.setOnClickListener(v -> showPage(PAGE_SIMULATE));
            androidx.appcompat.widget.TooltipCompat.setTooltipText(statusRoot, "Buka halaman Simulasi");
        }
        modeAction = setupLabeledAction(R.id.action_mode, R.drawable.ic_tune,
                getString(R.string.header_mode), v -> toggleMode());
        setupLabeledAction(R.id.action_more, R.drawable.ic_more_vert,
                getString(R.string.header_menu), this::showMoreMenu);

        bottomNav.setOnItemSelectedListener(item -> {
            if (!syncingNav) showPage(pageForNavId(item.getItemId()));
            return true;
        });
        bottomNav.setOnItemReselectedListener(item -> { });

        if (savedInstanceState != null) {
            currentPage = savedInstanceState.getString(STATE_PAGE, PAGE_ROUTE);
        }
        buildBottomNav();
        showPage(pagesForMode().contains(currentPage) ? currentPage : PAGE_ROUTE);
        updateModeUi();

        requestNotificationPermissionIfNeeded();
        SimSession.get().addListener(this);
        updateStatusIndicator();

        handleShareIntent(getIntent());
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putString(STATE_PAGE, currentPage);
    }

    /**
     * launchMode="singleTop" (lihat manifest) membuat berbagi berulang
     * sementara aplikasi sudah terbuka masuk lewat sini. setIntent() WAJIB
     * dipanggil supaya getIntent() berikutnya mengembalikan intent terbaru.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    // Panel kendali mengambang hanya berguna saat aplikasi LAIN yang di depan.
    @Override protected void onResume() {
        super.onResume();
        OverlayControls.get().setHostVisible(true);
    }

    @Override protected void onPause() {
        OverlayControls.get().setHostVisible(false);
        super.onPause();
    }

    // ------------------------------------------------------------ halaman

    /** Halaman yang tersedia di mode saat ini, berurutan seperti di navigasi. */
    private List<String> pagesForMode() {
        List<String> pages = new ArrayList<>();
        boolean advanced = prefs.advancedMode();
        pages.add(PAGE_ROUTE);
        if (advanced) pages.add(PAGE_ATHLETE);
        pages.add(PAGE_SIMULATE);
        pages.add(PAGE_RESULT);
        if (advanced) pages.add(PAGE_DEVICE);
        return pages;
    }

    private void buildBottomNav() {
        Menu menu = bottomNav.getMenu();
        menu.clear();
        int order = 0;
        for (String page : pagesForMode()) {
            menu.add(Menu.NONE, navIdFor(page), order++, navTitleFor(page)).setIcon(navIconFor(page));
        }
    }

    private static int navIdFor(String page) {
        switch (page) {
            case PAGE_ATHLETE:  return R.id.nav_athlete;
            case PAGE_SIMULATE: return R.id.nav_simulate;
            case PAGE_RESULT:   return R.id.nav_result;
            case PAGE_DEVICE:   return R.id.nav_device;
            default:            return R.id.nav_route;
        }
    }

    private static String pageForNavId(int id) {
        if (id == R.id.nav_athlete) return PAGE_ATHLETE;
        if (id == R.id.nav_simulate) return PAGE_SIMULATE;
        if (id == R.id.nav_result) return PAGE_RESULT;
        if (id == R.id.nav_device) return PAGE_DEVICE;
        return PAGE_ROUTE;
    }

    private static int navTitleFor(String page) {
        switch (page) {
            case PAGE_ATHLETE:  return R.string.nav_athlete;
            case PAGE_SIMULATE: return R.string.nav_simulate;
            case PAGE_RESULT:   return R.string.nav_result;
            case PAGE_DEVICE:   return R.string.nav_device;
            default:            return R.string.nav_route;
        }
    }

    private static int navIconFor(String page) {
        switch (page) {
            case PAGE_ATHLETE:  return R.drawable.ic_heart_profile;
            case PAGE_SIMULATE: return R.drawable.ic_run;
            case PAGE_RESULT:   return R.drawable.ic_bar_chart;
            case PAGE_DEVICE:   return R.drawable.ic_device_signal;
            default:            return R.drawable.ic_map;
        }
    }

    private static Fragment createPage(String page) {
        switch (page) {
            case PAGE_ATHLETE:  return new AthleteFragment();
            case PAGE_SIMULATE: return new SimulateFragment();
            case PAGE_RESULT:   return new ResultFragment();
            case PAGE_DEVICE:   return new SystemFragment();
            default:            return new MapFragment();
        }
    }

    /**
     * Tampilkan satu halaman, sembunyikan sisanya. Halaman yang tersembunyi
     * dibatasi ke STARTED dan yang tampil RESUMED (sama seperti perilaku
     * ViewPager2 dulu), jadi onResume()/onPause() tiap halaman tetap terpanggil
     * saat berpindah - di situlah halaman menyegarkan isinya.
     */
    public void showPage(String page) {
        FragmentManager fm = getSupportFragmentManager();
        if (fm.isStateSaved()) return;
        currentPage = page;
        FragmentTransaction tx = fm.beginTransaction().setReorderingAllowed(true);
        for (Fragment f : fm.getFragments()) {
            String tag = f.getTag();
            if (tag == null || !tag.startsWith(TAG_PREFIX) || tag.equals(TAG_PREFIX + page)) continue;
            if (!f.isHidden()) tx.hide(f);
            tx.setMaxLifecycle(f, Lifecycle.State.STARTED);
        }
        Fragment target = fm.findFragmentByTag(TAG_PREFIX + page);
        if (target == null) {
            target = createPage(page);
            tx.add(R.id.page_container, target, TAG_PREFIX + page);
        } else {
            tx.show(target);
        }
        tx.setMaxLifecycle(target, Lifecycle.State.RESUMED);
        tx.commitNow();

        syncingNav = true;
        try {
            int id = navIdFor(page);
            if (bottomNav.getSelectedItemId() != id && bottomNav.getMenu().findItem(id) != null) {
                bottomNav.setSelectedItemId(id);
            }
        } finally {
            syncingNav = false;
        }
    }

    /** Fragment halaman yang sudah hidup, atau null. */
    @Nullable
    private Fragment pageFragment(String page) {
        return getSupportFragmentManager().findFragmentByTag(TAG_PREFIX + page);
    }

    // ------------------------------------------------------------ mode

    private void toggleMode() {
        boolean advanced = !prefs.advancedMode();
        prefs.setAdvancedMode(advanced);

        // Semua halaman dibangun ulang: isinya berbeda per mode. Halaman yang
        // dilepas sempat menyimpan isian form-nya sendiri lewat onPause().
        FragmentManager fm = getSupportFragmentManager();
        FragmentTransaction tx = fm.beginTransaction();
        for (Fragment f : fm.getFragments()) {
            String tag = f.getTag();
            if (tag != null && tag.startsWith(TAG_PREFIX)) tx.remove(f);
        }
        tx.commitNow();

        buildBottomNav();
        showPage(pagesForMode().contains(currentPage) ? currentPage : PAGE_SIMULATE);
        updateModeUi();
        Toast.makeText(this, advanced ? R.string.mode_advanced_toast : R.string.mode_simple_toast,
                Toast.LENGTH_SHORT).show();
    }

    private void updateModeUi() {
        boolean advanced = prefs.advancedMode();
        toolbar.setSubtitle(advanced ? R.string.mode_advanced : R.string.mode_simple);
        if (modeAction != null) {
            String hint = getString(advanced ? R.string.action_mode_simple : R.string.action_mode_advanced);
            modeAction.setContentDescription(hint);
            androidx.appcompat.widget.TooltipCompat.setTooltipText(modeAction, hint);
        }
    }

    /** Pasang ikon + label di bawahnya pada satu item header. */
    @Nullable
    private View setupLabeledAction(int itemId, int iconRes, String label, View.OnClickListener onClick) {
        MenuItem item = toolbar.getMenu().findItem(itemId);
        if (item == null || item.getActionView() == null) return null;
        View v = item.getActionView();
        ((ImageView) v.findViewById(R.id.labeled_icon)).setImageResource(iconRes);
        ((android.widget.TextView) v.findViewById(R.id.labeled_text)).setText(label);
        v.setContentDescription(label);
        androidx.appcompat.widget.TooltipCompat.setTooltipText(v, label);
        v.setOnClickListener(onClick);
        return v;
    }

    /** Isi tombol "Menu": popup dengan ikon di setiap pilihan. */
    private void showMoreMenu(View anchor) {
        androidx.appcompat.widget.PopupMenu popup = new androidx.appcompat.widget.PopupMenu(this, anchor);
        popup.inflate(R.menu.overflow_menu);
        popup.setForceShowIcon(true);
        popup.setOnMenuItemClickListener(this::onToolbarItem);
        popup.show();
    }

    /** Bilah navigasi bawah: indikator "pil" berwarna brand, ikon & label
     *  aktif berwarna brand, sisanya netral. */
    private void styleBottomNav() {
        int[][] states = { { android.R.attr.state_checked }, { } };
        int primary = resolveAttrColor(com.google.android.material.R.attr.colorPrimary);
        int onContainer = resolveAttrColor(com.google.android.material.R.attr.colorOnPrimaryContainer);
        int neutral = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);
        bottomNav.setBackgroundColor(resolveAttrColor(com.google.android.material.R.attr.colorSurfaceContainerLow));
        bottomNav.setItemActiveIndicatorColor(android.content.res.ColorStateList.valueOf(
                resolveAttrColor(com.google.android.material.R.attr.colorPrimaryContainer)));
        bottomNav.setItemIconTintList(new android.content.res.ColorStateList(states,
                new int[]{ onContainer, neutral }));
        bottomNav.setItemTextColor(new android.content.res.ColorStateList(states,
                new int[]{ primary, neutral }));
    }

    private int resolveAttrColor(int attr) {
        android.util.TypedValue tv = new android.util.TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        return tv.data;
    }

    // ------------------------------------------------------------ menu

    private boolean onToolbarItem(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_favorites) { showSavedRoutes(); return true; }
        if (id == R.id.action_theme) { showThemeChooser(); return true; }
        if (id == R.id.action_history) {
            SubPageActivity.open(this, SubPageActivity.PAGE_HISTORY);
            return true;
        }
        if (id == R.id.action_mock) {
            SubPageActivity.open(this, SubPageActivity.PAGE_MOCK);
            return true;
        }
        if (id == R.id.action_logout) { logout(); return true; }
        return false;
    }

    /** Rute tersimpan: ketuk untuk memuat, tombol hapus per baris + "Hapus semua".
     *  Publik supaya halaman Rute bisa membukanya dari tombol di peta. */
    public void showSavedRoutes() {
        SavedRoutesDialog.show(this, routeStore, this::loadSavedRoute);
    }

    /** Pilihan tema: ikuti sistem / terang / gelap. AppCompat membuat ulang
     *  Activity yang terbuka, jadi warna langsung berganti. */
    private void showThemeChooser() {
        int[] modes = {
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM,
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO,
                androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES };
        String[] labels = {
                "🌗  " + getString(R.string.theme_system),
                "☀️  " + getString(R.string.theme_light),
                "🌙  " + getString(R.string.theme_dark) };
        int current = 0;
        for (int i = 0; i < modes.length; i++) if (modes[i] == prefs.themeMode()) current = i;
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.action_theme)
                .setSingleChoiceItems(labels, current, (d, which) -> {
                    d.dismiss();
                    if (modes[which] != prefs.themeMode()) ThemeController.setNightMode(this, modes[which]);
                })
                .setNegativeButton("Batal", null)
                .show();
    }

    /** Muat rute favorit terpilih ke SimSession, lalu tampilkan di halaman Rute. */
    private void loadSavedRoute(RouteStore.Entry entry) {
        io.execute(() -> {
            Route r;
            try {
                r = routeStore.load(entry.file);
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(this,
                        "Gagal memuat rute: " + e.getMessage(), Toast.LENGTH_LONG).show());
                return;
            }
            runOnUiThread(() -> {
                SimSession.get().setRoute(r);
                prefs.saveLastRoute(r);
                showPage(PAGE_ROUTE);
                Fragment f = pageFragment(PAGE_ROUTE);
                if (f instanceof MapFragment) ((MapFragment) f).reloadRouteFromSession();
                Toast.makeText(this, "Rute \"" + entry.name + "\" dimuat.", Toast.LENGTH_SHORT).show();
            });
        });
    }

    /** Menghapus status masuk (dan kredensial "Ingat saya") lalu kembali ke
     *  LoginActivity. Sesi simulasi yang sedang berjalan sengaja TIDAK
     *  dihentikan - ia hidup di foreground service. */
    private void logout() {
        AuthSession.get().setLoggedIn(false);
        prefs.clearRemembered();
        Toast.makeText(this, R.string.logout_toast, Toast.LENGTH_SHORT).show();
        startActivity(new Intent(this, LoginActivity.class));
        finish();
    }

    // -------------------------------------------------------- terima share

    /**
     * Tombol "Bagikan" pada rute di Google Maps mengirim ACTION_SEND berisi
     * teks (biasanya tautan). Intent filter di manifest membuat TrailPulse
     * muncul di lembar Bagikan; ini yang memprosesnya.
     */
    private void handleShareIntent(Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        if (!"text/plain".equals(intent.getType())) return;
        String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null || text.trim().isEmpty()) return;

        io.execute(() -> {
            List<double[]> points;
            String error = null;
            try {
                points = GoogleMapsRouteParser.extractPoints(text);
            } catch (IOException e) {
                points = new ArrayList<>();
                error = "Gagal membuka tautan: " + e.getMessage()
                        + " - pastikan ada koneksi internet untuk tautan pendek Google Maps.";
            }
            List<double[]> finalPoints = points;
            String finalError = error;
            runOnUiThread(() -> onShareParsed(finalPoints, finalError));
        });
    }

    private void onShareParsed(List<double[]> points, String error) {
        if (error != null) {
            Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            return;
        }
        if (points.size() < 2) {
            Toast.makeText(this, "Tidak ditemukan rute (minimal 2 titik) pada teks yang dibagikan.",
                    Toast.LENGTH_LONG).show();
            return;
        }
        List<RoutePoint> waypoints = new ArrayList<>(points.size());
        for (double[] p : points) waypoints.add(new RoutePoint(p[0], p[1]));
        SimSession.get().setPendingImportedWaypoints(waypoints);

        showPage(PAGE_ROUTE);
        // Aman dipanggil walau MapFragment juga mengeceknya sendiri di
        // onViewCreated()/onResume(): take...() cuma memberikan hasilnya sekali.
        Fragment f = pageFragment(PAGE_ROUTE);
        if (f instanceof MapFragment && f.getView() != null) ((MapFragment) f).importPendingRouteIfAny();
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

    // ------------------------------------------------------- listener sesi

    @Override public void onTick(TrackSample sample, double progress) {}

    @Override public void onStateChanged(SimSession.State state) {
        // Bisa dipanggil dari thread ticker service atau executor Generate.
        runOnUiThread(this::updateStatusIndicator);
    }

    @Override public void onFinished(SimulatedActivity activity) {
        // Dipersist untuk SETIAP simulasi yang selesai (Generate maupun
        // real-time) supaya halaman Hasil tidak kosong kalau proses mati
        // sebelum pengguna sempat menyimpan.
        io.execute(() -> resultStore.saveLast(activity));
    }

    // ------------------------------------------------------- status toolbar

    /**
     * Indikator animasi di toolbar: menunjukkan dari halaman mana pun bahwa
     * simulasi sedang berjalan, dan jenis aktivitasnya.
     */
    private void updateStatusIndicator() {
        if (statusIndicator == null) return;
        SimSession.State state = SimSession.get().getState();
        if (state != SimSession.State.RUNNING && state != SimSession.State.PAUSED) {
            stopStatusAnimation();
            statusRoot.setVisibility(View.GONE);
            return;
        }
        SimulationConfig cfg = SimSession.get().getConfig();
        ActivityType type = cfg != null ? cfg.activityType : ActivityType.WALK;
        statusRoot.setVisibility(View.VISIBLE);
        if (statusLabel != null) {
            statusLabel.setText(state == SimSession.State.RUNNING
                    ? R.string.status_running : R.string.status_paused);
        }
        statusIndicator.setImageResource(avdFor(type));
        statusIndicator.setAlpha(state == SimSession.State.RUNNING ? 1f : 0.4f);
        if (state == SimSession.State.RUNNING) startStatusAnimation();
        else stopStatusAnimation();
    }

    private static int avdFor(ActivityType t) {
        switch (t) {
            case RUN:
            case TRAIL_RUN: return R.drawable.avd_status_run;
            case RIDE:      return R.drawable.avd_status_ride;
            case MTB:       return R.drawable.avd_status_mtb;
            case HIKE:      return R.drawable.avd_status_hike;
            case WORKOUT:   return R.drawable.avd_status_workout;
            default:        return R.drawable.avd_status_walk;
        }
    }

    private void startStatusAnimation() {
        startAnimatable(statusIndicator.getDrawable());
        startAnimatable(statusIndicator.getBackground());
    }

    private void stopStatusAnimation() {
        if (statusIndicator == null) return;
        stopAnimatable(statusIndicator.getDrawable());
        stopAnimatable(statusIndicator.getBackground());
    }

    private static void startAnimatable(Drawable d) {
        if (d instanceof Animatable) ((Animatable) d).start();
    }

    private static void stopAnimatable(Drawable d) {
        if (d instanceof Animatable) ((Animatable) d).stop();
    }

    @Override
    protected void onDestroy() {
        SimSession.get().removeListener(this);
        stopStatusAnimation();
        io.shutdownNow();
        // Jaring pengaman: lokasi tiruan tidak boleh tertinggal menyala setelah
        // aplikasi ditutup sementara tidak ada sesi yang hidup. Sesi yang
        // berjalan/dijeda dan Mock Lokasi titik statis sengaja dilewati.
        SimSession.State state = SimSession.get().getState();
        if (isFinishing() && state != SimSession.State.RUNNING
                && state != SimSession.State.PAUSED
                && !SystemSinks.get().isMockStandaloneActive()) {
            SystemSinks.get().stopAll();
        }
        super.onDestroy();
    }
}

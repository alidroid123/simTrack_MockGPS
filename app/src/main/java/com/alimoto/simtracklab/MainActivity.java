package com.alimoto.simtracklab;

import android.Manifest;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;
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
import com.alimoto.simtracklab.data.ResultStore;
import com.alimoto.simtracklab.data.RouteStore;
import com.alimoto.simtracklab.model.ActivityType;
import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.RoutePoint;
import com.alimoto.simtracklab.model.SimulatedActivity;
import com.alimoto.simtracklab.model.SimulationConfig;
import com.alimoto.simtracklab.model.TrackSample;
import com.alimoto.simtracklab.net.ActivityUploader;
import com.alimoto.simtracklab.net.UploadResult;
import com.alimoto.simtracklab.route.GoogleMapsRouteParser;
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

import org.osmdroid.config.Configuration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements SimSession.Listener {

    /**
     * Urutan halaman ViewPager2. Sengaja dikelompokkan berdasarkan kapan
     * dipakai, bukan urutan historis penambahan fitur: tiga halaman persiapan
     * dulu, lalu keluarannya, lalu urusan perangkat, terakhir integrasi.
     * Anggota satu kelompok WAJIB bersebelahan - lihat {@link #GROUPS}.
     */
    private static final String[] TITLES = {
            "Peta", "Atlet", "Simulasi",   // Siapkan
            "Hasil", "Log",                // Hasil
            "Mock Lokasi", "Sistem",       // Perangkat
            "Server",                      // Server
    };
    private static final int[] TAB_ICONS = {
            R.drawable.ic_place, R.drawable.ic_person, R.drawable.ic_play,
            R.drawable.ic_bar_chart, R.drawable.ic_save,
            R.drawable.ic_my_location, R.drawable.ic_tune,
            R.drawable.ic_cloud,
    };

    /**
     * Satu kelompok fungsi di baris tab paling atas. Delapan tab sejajar
     * membuat tiga tab terakhir selalu terpotong di luar layar dan praktis
     * tidak pernah ditemukan; dikelompokkan begini, semua pintu masuk terlihat
     * sekaligus dan halaman yang saling berkaitan duduk berdampingan.
     */
    private static final class Group {
        final String title;
        final int colorRes;
        /** Indeks halaman ViewPager2 milik kelompok ini, berurutan. */
        final int[] pages;

        Group(String title, int colorRes, int... pages) {
            this.title = title;
            this.colorRes = colorRes;
            this.pages = pages;
        }
    }

    private static final Group[] GROUPS = {
            new Group("Siapkan", R.color.cat_1, 0, 1, 2),
            new Group("Hasil", R.color.cat_2, 3, 4),
            new Group("Perangkat", R.color.cat_3, 5, 6),
            new Group("Server", R.color.cat_4, 7),
    };

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AppPrefs prefs;
    private RouteStore routeStore;
    private ResultStore resultStore;
    private ViewPager2 pager;
    private MaterialToolbar toolbar;
    private TabLayout groupTabs, pageTabs;
    private Spinner routeSpinner;
    private TextView statusIndicator;
    private ObjectAnimator statusAnimator;

    /** Kelompok "Siapkan" (Peta/Atlet/Simulasi) - satu-satunya yang boleh
     *  menampilkan spinner rute favorit, lihat refreshRouteSpinner(). */
    private static final int GROUP_SIAPKAN = 0;
    private List<RouteStore.Entry> savedRoutes = new ArrayList<>();
    /** Menandai pengembalian spinner ke posisi 0 (hint) yang kita lakukan
     *  sendiri sesudah memuat rute, supaya listener tidak membacanya sebagai
     *  pengguna memilih ulang item hint itu. */
    private boolean suppressSpinnerCallback = false;

    /** Warna teks/ikon tab yang tidak sedang terpilih. */
    private int idleTabColor;
    /** Kelompok yang baris sub-tabnya sedang terpasang; -1 = belum ada. */
    private int builtGroup = -1;
    /** Menandai perubahan tab yang kita lakukan sendiri, supaya listener tidak
     *  memantulkannya balik jadi perpindahan halaman kedua. */
    private boolean syncingTabs = false;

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
            // Dibaca di latar belakang - hasil bisa berisi ribuan TrackSample
            // untuk sesi panjang, dan ini terjadi tepat di jalur cold-start
            // yang tidak boleh macet menunggu berkas dibaca.
            io.execute(() -> {
                SimulatedActivity last = resultStore.loadLast();
                if (last != null) runOnUiThread(() -> SimSession.get().restoreResult(last));
            });
        }

        toolbar = findViewById(R.id.toolbar);
        pager = findViewById(R.id.pager);
        groupTabs = findViewById(R.id.group_tabs);
        pageTabs = findViewById(R.id.tabs);
        routeSpinner = findViewById(R.id.route_spinner);
        pager.setOffscreenPageLimit(2);
        pager.setUserInputEnabled(!prefs.tabLocked());
        pager.setAdapter(new FragmentStateAdapter(this) {
            @Override public int getItemCount() { return TITLES.length; }
            @NonNull @Override public Fragment createFragment(int position) {
                switch (position) {
                    case 0: return new MapFragment();
                    case 1: return new AthleteFragment();
                    case 2: return new SimulateFragment();
                    case 3: return new ResultFragment();
                    case 4: return new LogFragment();
                    case 5: return new MockLocationFragment();
                    case 6: return new SystemFragment();
                    default: return new ServerFragment();
                }
            }
        });
        setupGroupedTabs();
        pager.setCurrentItem(0, false);
        syncTabsTo(0);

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

        handleShareIntent(getIntent());
    }

    /**
     * launchMode="singleTop" (lihat manifest) membuat berbagi berulang
     * sementara aplikasi sudah terbuka masuk lewat sini, bukan lewat
     * onCreate() baru. setIntent() WAJIB dipanggil - tanpa itu getIntent()
     * di pemanggilan berikutnya masih mengembalikan intent PERTAMA yang
     * membuka Activity ini, bukan yang baru saja diterima.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShareIntent(intent);
    }

    // -------------------------------------------------------- terima share

    /**
     * Tombol "Bagikan" pada rute di Google Maps (dan sejenisnya) mengirim
     * ACTION_SEND berisi teks - biasanya tautan panjang atau pendek. Intent
     * filter di manifest yang membuat SimTrack Lab muncul di lembar Bagikan
     * Android; ini yang memprosesnya begitu dipilih.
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

        pager.setCurrentItem(0, false);
        // pager.setCurrentItem() di atas TIDAK memicu callback apa pun kalau
        // sudah berada di halaman 0 sebelumnya (mis. share diterima sementara
        // pengguna sedang membuka tab Peta) - dicari langsung lewat tag
        // FragmentStateAdapter ("f" + posisi) untuk kasus itu. Aman dipanggil
        // dua kali: takePendingImportedWaypoints() di SimSession cuma
        // memberikan hasilnya sekali.
        Fragment f = getSupportFragmentManager().findFragmentByTag("f0");
        if (f instanceof MapFragment) ((MapFragment) f).importPendingRouteIfAny();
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

    // ---------------------------------------------------------- navigasi tab

    /**
     * Pasang dua baris tab: kelompok fungsi di atas, halaman anggota kelompok
     * itu di bawahnya.
     *
     * Sengaja TIDAK memakai TabLayoutMediator: mediator memetakan tepat satu
     * tab untuk satu halaman, sedangkan di sini baris atas mewakili beberapa
     * halaman sekaligus dan baris bawah isinya berganti mengikuti kelompok
     * yang sedang aktif.
     */
    private void setupGroupedTabs() {
        idleTabColor = resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant);

        for (Group g : GROUPS) groupTabs.addTab(groupTabs.newTab().setText(g.title));

        groupTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                if (syncingTabs) return;
                pager.setCurrentItem(GROUPS[tab.getPosition()].pages[0], false);
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            // Mengetuk ulang kelompok yang sedang aktif sengaja tidak
            // memindahkan apa pun - pengguna sudah berada di dalamnya, dan
            // melompat balik ke halaman pertama justru terasa kehilangan tempat.
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });

        pageTabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override public void onTabSelected(TabLayout.Tab tab) {
                if (syncingTabs) return;
                Object page = tab.getTag();
                if (page instanceof Integer) pager.setCurrentItem((Integer) page, true);
            }
            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });

        pager.registerOnPageChangeCallback(new ViewPager2.OnPageChangeCallback() {
            @Override public void onPageSelected(int position) {
                syncTabsTo(position);
            }
        });

        routeSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                // Posisi 0 = hint ("Rute favorit"), bukan pilihan sungguhan -
                // dan lompatan balik ke situ yang kita picu sendiri sesudah
                // memuat rute (lihat loadSavedRoute) juga harus diabaikan.
                if (position == 0 || suppressSpinnerCallback) return;
                loadSavedRoute(savedRoutes.get(position - 1));
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
    }

    /**
     * Selaraskan kedua baris tab dengan halaman yang sedang tampil - dipakai
     * baik saat halaman berpindah karena ketukan tab maupun karena geser jari,
     * sehingga menggeser melewati batas kelompok ikut memindahkan sorotan di
     * baris atas.
     */
    private void syncTabsTo(int page) {
        int groupIndex = groupOf(page);
        syncingTabs = true;
        try {
            if (groupTabs.getSelectedTabPosition() != groupIndex) {
                TabLayout.Tab g = groupTabs.getTabAt(groupIndex);
                if (g != null) g.select();
            }
            rebuildPageTabs(groupIndex);
            refreshRouteSpinner(groupIndex);
            int[] pages = GROUPS[groupIndex].pages;
            for (int i = 0; i < pages.length; i++) {
                if (pages[i] != page) continue;
                TabLayout.Tab p = pageTabs.getTabAt(i);
                if (p != null && !p.isSelected()) p.select();
                break;
            }
        } finally {
            syncingTabs = false;
        }
        applyGroupColor(GROUPS[groupIndex].colorRes);
    }

    /** Isi baris kedua dengan halaman milik kelompok tersebut; hanya dibangun
     *  ulang saat kelompoknya memang berganti. */
    private void rebuildPageTabs(int groupIndex) {
        if (builtGroup == groupIndex) return;
        builtGroup = groupIndex;
        int[] pages = GROUPS[groupIndex].pages;

        pageTabs.removeAllTabs();
        // Kelompok berisi satu halaman tidak perlu baris kedua - satu tab
        // sendirian tidak menawarkan pilihan apa pun, cuma memakan tinggi layar.
        pageTabs.setVisibility(pages.length > 1 ? View.VISIBLE : View.GONE);
        if (pages.length <= 1) return;
        for (int page : pages) {
            pageTabs.addTab(pageTabs.newTab()
                    .setText(TITLES[page])
                    .setIcon(TAB_ICONS[page])
                    .setTag(page));
        }
    }

    /**
     * Isi ulang daftar rute favorit dan tampilkan/sembunyikan spinnernya.
     * Dipanggil dari syncTabsTo() - jadi tiap kali halaman berpindah, bukan
     * cuma saat kelompok berganti - supaya rute yang baru saja disimpan dari
     * tab Peta langsung muncul begitu pengguna berpindah ke tab Simulasi,
     * tanpa perlu menutup-buka aplikasi.
     *
     * Muncul di ujung KANAN baris sub-tab kelompok Siapkan - karena urutan
     * halamannya Peta/Atlet/Simulasi, itu otomatis berarti "di sebelah kanan
     * tab Simulasi" tanpa perlu logika posisi terpisah.
     */
    private void refreshRouteSpinner(int groupIndex) {
        savedRoutes = routeStore.list();
        boolean show = groupIndex == GROUP_SIAPKAN && !savedRoutes.isEmpty();
        routeSpinner.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;

        List<String> labels = new ArrayList<>();
        labels.add("Rute favorit");
        for (RouteStore.Entry e : savedRoutes) {
            labels.add(String.format(java.util.Locale.US, "%s (%.1f km)", e.name, e.distanceM / 1000.0));
        }
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        routeSpinner.setAdapter(adapter);

        suppressSpinnerCallback = true;
        routeSpinner.setSelection(0, false);
        suppressSpinnerCallback = false;
    }

    /** Muat rute favorit terpilih ke SimSession, lalu ke tampilan peta kalau
     *  fragment-nya sedang hidup - lihat MapFragment.reloadRouteFromSession(). */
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
            Route finalR = r;
            runOnUiThread(() -> {
                SimSession.get().setRoute(finalR);
                prefs.saveLastRoute(finalR);
                pager.setCurrentItem(0, true);
                Fragment f = getSupportFragmentManager().findFragmentByTag("f0");
                if (f instanceof MapFragment) ((MapFragment) f).reloadRouteFromSession();
                Toast.makeText(this, "Rute \"" + entry.name + "\" dimuat.", Toast.LENGTH_SHORT).show();

                // Spinner sengaja dikembalikan ke posisi hint - ini bertindak
                // sebagai tombol "muat rute X", bukan pilihan tunggal yang
                // menetap, supaya memilih rute yang sama dua kali berturut-
                // turut tetap memicu onItemSelected (Spinner Android tidak
                // memanggil listener kalau posisinya tidak berubah).
                suppressSpinnerCallback = true;
                routeSpinner.setSelection(0, false);
                suppressSpinnerCallback = false;
            });
        });
    }

    /** Tiap kelompok memakai satu warna dari palet kategori yang sama dengan
     *  form (lihat FormBuilder), jadi sekali lihat ketahuan sedang berada di
     *  bagian aplikasi yang mana. */
    private void applyGroupColor(int colorRes) {
        int color = ContextCompat.getColor(this, colorRes);
        int[][] states = { { android.R.attr.state_selected }, { } };
        ColorStateList tint = new ColorStateList(states, new int[]{ color, idleTabColor });

        groupTabs.setSelectedTabIndicatorColor(color);
        groupTabs.setTabTextColors(idleTabColor, color);
        pageTabs.setSelectedTabIndicatorColor(color);
        pageTabs.setTabTextColors(idleTabColor, color);
        pageTabs.setTabIconTint(tint);
    }

    private static int groupOf(int page) {
        for (int i = 0; i < GROUPS.length; i++) {
            for (int p : GROUPS[i].pages) if (p == page) return i;
        }
        return 0;
    }

    private int resolveAttrColor(int attr) {
        TypedValue tv = new TypedValue();
        getTheme().resolveAttribute(attr, tv, true);
        if (tv.resourceId != 0) {
            try { return ContextCompat.getColor(this, tv.resourceId); } catch (Exception ignored) { }
        }
        return tv.data;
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
        // Dipersist untuk SETIAP simulasi yang selesai (Generate maupun
        // real-time), lepas dari pengaturan auto-upload di bawah - ini yang
        // membuat tab Hasil tidak kosong lagi kalau proses aplikasi sempat
        // mati sebelum pengguna sempat menekan Simpan.
        io.execute(() -> resultStore.saveLast(activity));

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

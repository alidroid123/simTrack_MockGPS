package com.alimoto.trailpulse.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.alimoto.trailpulse.data.RouteStore;
import com.alimoto.trailpulse.model.Geo;
import com.alimoto.trailpulse.model.MapViewMode;
import com.alimoto.trailpulse.model.Route;
import com.alimoto.trailpulse.model.RoutePoint;
import com.alimoto.trailpulse.route.ElevationService;
import com.alimoto.trailpulse.route.OsrmRouteService;
import com.alimoto.trailpulse.sim.SimSession;
import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.snackbar.Snackbar;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Layar pemilihan jalur.
 *
 * Alurnya: ketuk peta untuk menaruh waypoint -> "Ikuti jalan" mengirim
 * waypoint ke OSRM supaya jalurnya menempel ke jaringan jalan sungguhan ->
 * "Ambil elevasi" mengisi ketinggian dari DEM. Kalau salah satu layanan tidak
 * bisa dihubungi, aplikasi tetap jalan dengan garis lurus dan profil elevasi
 * sintetis, dan itu diberitahukan apa adanya, bukan diam-diam.
 */
public class MapFragment extends Fragment {

    private static final int REQ_LOCATION = 5310;

    private MapView map;
    private TextView info;
    private ElevationProfileView elevationProfile;
    /** Standar / Topografi / Hike & Bike / Gelap - dipilih lewat fab_map_mode,
     *  disimpan bersama tab Mock Lokasi lewat AppPrefs.mapViewMode. */
    private MapViewMode mapMode;
    private Polyline routeLine;
    private final List<RoutePoint> waypoints = new ArrayList<>();
    private final List<Marker> markers = new ArrayList<>();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private AppPrefs prefs;
    private RouteStore routeStore;
    private Route currentRoute;
    /** true selagi menunggu balasan OSRM untuk menempelkan jalur ke jalan,
     *  ATAU balasan elevasi asli dari DEM. "Pakai jalur ini" DIBLOKIR
     *  selama salah satu dari keduanya true - lihat catatan di
     *  {@link #useRoute()} kenapa ini penting. */
    private boolean snapPending = false;
    private boolean elevationPending = false;
    private BottomActionBar.Item itemUseRoute;

    /** Jalur satu-arah sebelum "Pulang-pergi" diterapkan - dipakai untuk
     *  mengembalikannya kalau tombolnya diketuk lagi (toggle). */
    private Route oneWayRoute;
    private boolean outAndBackActive = false;
    private BottomActionBar.Item itemOutBack;

    // ------------------------------------------------------------ freehand
    /** Jarak minimum antar titik yang direkam saat menggambar, supaya jumlah
     *  titik yang dikirim ke OSRM /match tidak meledak dari gestur seret yang
     *  dilaporkan puluhan kali per detik. */
    private static final double FREEHAND_MIN_SPACING_M = 6.0;
    /** Jaring pengaman kalau jari diseret lama tanpa diangkat. */
    private static final int FREEHAND_MAX_RAW_POINTS = 4000;

    private BottomActionBar.Item itemFreehand;
    private BottomActionBar.Item itemFollowRoad;
    /** Sejak titik ke-2, jalur menempel ke jalan lewat OSRM selama ini aktif;
     *  dimatikan berarti tetap garis lurus antar titik apa adanya. */
    private boolean followRoadMode = true;
    private Polyline freehandLine;
    private boolean freehandMode = false;
    private final List<GeoPoint> freehandRaw = new ArrayList<>();
    /** true kalau jari kedua sempat menyentuh di tengah coretan - dipakai
     *  supaya lepas-tangan sesudah cubit-zoom murni tidak memunculkan pesan
     *  "coretan terlalu pendek" yang membingungkan. */
    private boolean freehandInterruptedByZoom = false;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_map, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        prefs = new AppPrefs(requireContext());
        routeStore = new RouteStore(requireContext());
        map = v.findViewById(R.id.map);
        info = v.findViewById(R.id.route_info);
        elevationProfile = v.findViewById(R.id.elevation_profile);

        mapMode = prefs.loadMapViewMode();
        MapModeSwitcher.apply(map, mapMode);
        // osmdroid, secara default, MENGHANCURKAN TOTAL tile provider dan
        // seluruh overlay-nya (lewat onDetach()) setiap kali View MapView ini
        // lepas dari window - dan ViewPager2 (dipakai MainActivity untuk
        // tab) melakukan itu secara rutin begitu tab Peta bukan lagi salah
        // satu yang dipertahankan di offscreenPageLimit. Objek MapView Java
        // yang sama lalu dipasang lagi saat kembali ke tab ini, tapi tanpa
        // provider ubin yang hidup - itulah yang terlihat sebagai peta yang
        // cuma kotak-kotak grid, kadang permanen. Ini juga akar dari NPE
        // Polyline.mOutline yang pernah terjadi (overlay-nya ikut dilepas
        // lewat jalur yang sama). setDestroyMode(false) mematikan perilaku
        // hancur-otomatis itu; siklus pause/resume yang benar tetap lewat
        // onPause()/onResume() di bawah.
        map.setDestroyMode(false);
        map.setMultiTouchControls(true);
        map.getController().setZoom(15.0);
        map.getController().setCenter(new GeoPoint(-7.1500, 110.1403)); // Jawa Tengah (sekitar Semarang-Salatiga)

        routeLine = new Polyline(map);
        routeLine.getOutlinePaint().setColor(Color.parseColor("#FF3D71"));
        routeLine.getOutlinePaint().setStrokeWidth(10f);
        map.getOverlays().add(routeLine);

        freehandLine = new Polyline(map);
        freehandLine.getOutlinePaint().setColor(Color.parseColor("#0A7AFF"));
        freehandLine.getOutlinePaint().setStrokeWidth(8f);
        freehandLine.getOutlinePaint().setPathEffect(new android.graphics.DashPathEffect(new float[]{18f, 14f}, 0));
        map.getOverlays().add(freehandLine);

        MapEventsOverlay events = new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) {
                addWaypoint(p);
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint p) {
                removeLastWaypoint();
                return true;
            }
        });
        map.getOverlays().add(0, events);

        // Saat mode gambar bebas aktif, listener ini menelan sentuhan SATU
        // jari sebelum sempat diproses MapView, jadi menyeret jari menggambar
        // alih-alih menggeser peta. Begitu jari kedua turun (pointerCount>1)
        // event dilepas balik ke MapView (return false) supaya cubit-zoom
        // baku tetap jalan seperti biasa - coretan yang sedang berjalan
        // dibatalkan dulu supaya tidak tercampur lompatan titik akibat
        // gestur zoom. Saat mode nonaktif listener mengembalikan false
        // secepatnya supaya interaksi peta biasa (ketuk, tekan lama,
        // geser, cubit-zoom) tidak terpengaruh sama sekali.
        map.setOnTouchListener((view, event) -> {
            if (!freehandMode) return false;
            if (event.getPointerCount() > 1) {
                if (!freehandRaw.isEmpty()) {
                    freehandInterruptedByZoom = true;
                    freehandRaw.clear();
                    freehandLine = safeSetPoints(freehandLine, new ArrayList<>());
                    map.invalidate();
                }
                return false;
            }
            handleFreehandTouch(event);
            return true;
        });

        BottomActionBar actions = v.findViewById(R.id.map_actions);
        // Mode Sederhana: "Ikuti jalan" selalu aktif dan "Gambar bebas"
        // disembunyikan - cukup ketuk titik, undo, kosongkan, pulang-pergi, pakai.
        boolean advanced = prefs.advancedMode();
        if (advanced) {
            itemFollowRoad = actions.add(R.drawable.ic_directions, getString(R.string.act_follow_road),
                    BottomActionBar.Style.NORMAL, x -> toggleFollowRoad());
            itemFollowRoad.setActive(followRoadMode);
            itemFreehand = actions.add(R.drawable.ic_gesture, getString(R.string.act_freehand),
                    BottomActionBar.Style.NORMAL, x -> toggleFreehand());
        }
        actions.add(R.drawable.ic_undo, getString(R.string.act_undo),
                BottomActionBar.Style.NORMAL, x -> removeLastWaypoint());
        actions.add(R.drawable.ic_delete_sweep, getString(R.string.act_clear),
                BottomActionBar.Style.DANGER, x -> clearAll());
        itemOutBack = actions.add(R.drawable.ic_u_turn, getString(R.string.act_outback),
                BottomActionBar.Style.NORMAL, x -> toggleOutAndBack());
        itemUseRoute = actions.add(R.drawable.ic_check_circle, getString(R.string.act_use_route),
                BottomActionBar.Style.PRIMARY, x -> useRoute());

        ((FloatingActionButton) v.findViewById(R.id.fab_refresh_map)).setOnClickListener(x -> refreshMapTiles());
        ((FloatingActionButton) v.findViewById(R.id.fab_saved_routes)).setOnClickListener(x -> {
            if (getActivity() instanceof com.alimoto.trailpulse.MainActivity) {
                ((com.alimoto.trailpulse.MainActivity) getActivity()).showSavedRoutes();
            }
        });
        ((FloatingActionButton) v.findViewById(R.id.fab_my_location)).setOnClickListener(x -> goToMyLocation());
        ((FloatingActionButton) v.findViewById(R.id.fab_map_mode)).setOnClickListener(x -> cycleMapMode());

        Route existing = SimSession.get().getRoute();
        if (existing != null && existing.isUsable()) {
            currentRoute = existing;
            waypoints.clear();
            waypoints.addAll(existing.waypoints);
            redrawMarkers();
            drawRoute(existing);
            focusOnRoute(existing);
        }
        updateInfo("Ketuk peta untuk menaruh titik - sejak titik ke-2, jalur otomatis "
                + "menempel ke jalan. Tekan lama untuk undo titik terakhir.");

        // Kalau layar ini baru dibuat KARENA menerima rute yang dibagikan
        // (lihat importPendingRouteIfAny()), timpa apa pun yang barusan
        // dipulihkan dari SimSession.getRoute() di atas - rute baru yang
        // sengaja dibagikan pengguna lebih diutamakan daripada sesi lama.
        importPendingRouteIfAny();
    }

    // ----------------------------------------------------------- waypoints

    private void addWaypoint(GeoPoint p) {
        waypoints.add(new RoutePoint(p.getLatitude(), p.getLongitude()));
        Marker m = new Marker(map);
        m.setPosition(p);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        m.setTitle("Titik " + waypoints.size());
        markers.add(m);
        map.getOverlays().add(m);
        buildStraightRoute();
        autoSnapIfEligible();
    }

    private void removeLastWaypoint() {
        if (waypoints.isEmpty()) return;
        RoutePoint removed = waypoints.remove(waypoints.size() - 1);
        Marker m = markers.remove(markers.size() - 1);
        map.getOverlays().remove(m);
        buildStraightRoute();
        autoSnapIfEligible();

        Snackbar.make(map, "Titik dihapus (undo).", Snackbar.LENGTH_LONG)
                .setAction("Urungkan", x -> addWaypoint(new GeoPoint(removed.lat, removed.lon)))
                .show();
    }

    private void clearAll() {
        List<RoutePoint> savedWaypoints = new ArrayList<>(waypoints);
        Route savedRoute = currentRoute;
        boolean hadSomething = !savedWaypoints.isEmpty() || savedRoute != null;

        waypoints.clear();
        for (Marker m : markers) map.getOverlays().remove(m);
        markers.clear();
        routeLine = safeSetPoints(routeLine, new ArrayList<>());
        currentRoute = null;
        map.invalidate();
        if (elevationProfile != null) elevationProfile.clear();
        updateInfo("Jalur dikosongkan.");

        if (hadSomething) {
            Snackbar.make(map, "Jalur & titik dikosongkan.", Snackbar.LENGTH_LONG)
                    .setAction("Urungkan", x -> {
                        waypoints.clear();
                        waypoints.addAll(savedWaypoints);
                        redrawMarkers();
                        currentRoute = savedRoute;
                        if (currentRoute != null) drawRoute(currentRoute);
                        else updateInfo("Ketuk peta untuk menaruh titik.");
                    })
                    .show();
        }
    }

    /**
     * osmdroid melepas objek internal Polyline begitu overlay-nya sempat
     * ter-onDetach (mis. window Activity lepas-pasang sesaat karena layar
     * mati, umum terjadi di device dengan manajemen daya agresif) - sesudah
     * itu setPoints() SELALU NullPointerException secara permanen untuk
     * objek Polyline itu. Satu-satunya pemulihan: buat ulang Polyline-nya
     * dengan gaya yang sama dan pasang lagi ke overlay peta.
     */
    private Polyline safeSetPoints(Polyline line, List<GeoPoint> pts) {
        try {
            line.setPoints(pts);
            return line;
        } catch (NullPointerException e) {
            map.getOverlays().remove(line);
            Polyline fresh = new Polyline(map);
            fresh.getOutlinePaint().set(line.getOutlinePaint());
            map.getOverlays().add(fresh);
            fresh.setPoints(pts);
            return fresh;
        }
    }

    private void redrawMarkers() {
        for (Marker m : markers) map.getOverlays().remove(m);
        markers.clear();
        for (int i = 0; i < waypoints.size(); i++) {
            RoutePoint p = waypoints.get(i);
            Marker m = new Marker(map);
            m.setPosition(new GeoPoint(p.lat, p.lon));
            m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            m.setTitle("Titik " + (i + 1));
            markers.add(m);
            map.getOverlays().add(m);
        }
    }

    // --------------------------------------------------------- ikuti jalan

    private void toggleFollowRoad() {
        followRoadMode = !followRoadMode;
        if (itemFollowRoad != null) itemFollowRoad.setActive(followRoadMode);
        if (followRoadMode) {
            autoSnapIfEligible();
            updateInfo("Ikuti jalan aktif - jalur ditempelkan ke jalan lewat OSRM.");
        } else {
            // Balasan OSRM yang masih di jalan (kalau ada) akan melihat mode
            // ini sudah mati dan tidak akan menimpa garis lurus ini - lihat
            // pengecekan followRoadMode di callback autoSnapIfEligible().
            setSnapPending(false);
            buildStraightRoute();
            updateInfo("Ikuti jalan nonaktif - jalur memakai garis lurus apa adanya antar titik.");
        }
    }

    // ------------------------------------------------------------ freehand

    private void toggleFreehand() {
        freehandMode = !freehandMode;
        updateFreehandButton();
        freehandRaw.clear();
        freehandLine = safeSetPoints(freehandLine, new ArrayList<>());
        map.invalidate();
        updateInfo(freehandMode
                ? "Mode gambar bebas aktif. Seret SATU jari di peta untuk menggambar jalur - "
                + "dilepas otomatis ditempelkan ke jalan terdekat. Peta tidak bisa digeser "
                + "dengan satu jari selama mode ini aktif, tapi cubit dua jari tetap bisa zoom."
                : "Mode gambar bebas nonaktif. Ketuk peta untuk menaruh titik seperti biasa.");
    }

    /** Mode gambar bebas menyala ditandai lewat warna item di baris aksi,
     *  plus labelnya berubah jadi "Selesai" supaya jalan keluarnya jelas. */
    private void updateFreehandButton() {
        if (itemFreehand == null) return;
        itemFreehand.setActive(freehandMode);
        itemFreehand.setLabel(getString(freehandMode
                ? R.string.act_freehand_active : R.string.act_freehand));
    }

    private void handleFreehandTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                freehandInterruptedByZoom = false;
                freehandRaw.clear();
                addFreehandPoint(event);
                break;
            case MotionEvent.ACTION_MOVE:
                addFreehandPoint(event);
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                addFreehandPoint(event);
                if (freehandInterruptedByZoom && freehandRaw.size() < 2) {
                    // Cuma cubit-zoom, bukan usaha menggambar - reset diam-diam.
                    freehandRaw.clear();
                    freehandLine = safeSetPoints(freehandLine, new ArrayList<>());
                    map.invalidate();
                } else {
                    finishFreehandDrawing();
                }
                freehandInterruptedByZoom = false;
                break;
        }
    }

    private void addFreehandPoint(MotionEvent event) {
        if (freehandRaw.size() >= FREEHAND_MAX_RAW_POINTS) return;
        GeoPoint p = (GeoPoint) map.getProjection().fromPixels((int) event.getX(), (int) event.getY());
        if (!freehandRaw.isEmpty()) {
            GeoPoint last = freehandRaw.get(freehandRaw.size() - 1);
            double d = Geo.haversineMeters(last.getLatitude(), last.getLongitude(),
                    p.getLatitude(), p.getLongitude());
            if (d < FREEHAND_MIN_SPACING_M) return;
        }
        freehandRaw.add(p);
        freehandLine = safeSetPoints(freehandLine, new ArrayList<>(freehandRaw));
        map.invalidate();
    }

    private void finishFreehandDrawing() {
        List<GeoPoint> drawn = new ArrayList<>(freehandRaw);
        freehandRaw.clear();
        freehandLine = safeSetPoints(freehandLine, new ArrayList<>());
        map.invalidate();

        if (drawn.size() < 2) {
            updateInfo("Coretan terlalu pendek, coba lagi.");
            return;
        }
        List<RoutePoint> trace = new ArrayList<>(drawn.size());
        for (GeoPoint g : drawn) trace.add(new RoutePoint(g.getLatitude(), g.getLongitude()));

        updateInfo("Menempelkan coretan ke jalan...");
        final OsrmRouteService.Profile profile = profileForActivity();
        io.execute(() -> {
            OsrmRouteService svc = new OsrmRouteService();
            svc.setBaseUrl(prefs.getOsrmUrl());
            try {
                Route r = svc.matchToRoads(trace, profile);
                ElevationService.synthesizeElevation(r, 25, 8, 42);
                post(() -> {
                    applyDrawnRoute(r);
                    toast("Coretan ditempelkan ke jalan (" + profile.slug + ").");
                });
            } catch (Exception e) {
                Route fallback = OsrmRouteService.straightLineRoute(trace);
                fallback.name = "Coretan (belum menempel jalan)";
                ElevationService.synthesizeElevation(fallback, 25, 8, 42);
                post(() -> {
                    applyDrawnRoute(fallback);
                    updateInfo("Gagal menempel ke jalan: " + e.getMessage()
                            + "\nCoretan dipakai apa adanya.");
                    toast("Gagal menempel ke jalan, memakai coretan asli.");
                });
            }
        });
    }

    /** Jalur hasil gambar bebas menggantikan waypoint tap - keduanya tidak
     *  dicampur, supaya tidak muncul ratusan marker dari titik-titik coretan. */
    private void applyDrawnRoute(Route r) {
        for (Marker m : markers) map.getOverlays().remove(m);
        markers.clear();
        waypoints.clear();
        outAndBackActive = false;
        if (itemOutBack != null) itemOutBack.setActive(false);
        currentRoute = r;
        drawRoute(r);
        fetchRealElevation(r);
    }

    // --------------------------------------------------------------- route

    private void buildStraightRoute() {
        outAndBackActive = false;
        if (itemOutBack != null) itemOutBack.setActive(false);
        if (waypoints.size() < 2) {
            routeLine = safeSetPoints(routeLine, new ArrayList<>());
            map.invalidate();
            if (elevationProfile != null) elevationProfile.clear();
            // Tidak ada jalur lagi untuk ditunggu balasannya - lepas kuncian
            // supaya tidak macet kalau titik ditambah lagi nanti tapi
            // followRoadMode true (yang berarti buildStraightRoute() sendiri
            // tidak akan memanggil fetchRealElevation lagi untuk melepasnya).
            setElevationPending(false);
            return;
        }
        currentRoute = OsrmRouteService.straightLineRoute(waypoints);
        ElevationService.synthesizeElevation(currentRoute, 25, 8, 42);
        drawRoute(currentRoute);
        // Kalau "Ikuti jalan" menyala, jalur ini cuma tampilan sementara
        // sampai autoSnapIfEligible() selesai - elevasi asli diambil di
        // sana untuk jalur yang benar-benar final, bukan di sini, supaya
        // tidak dua kali memanggil API untuk jalur yang bakal dibuang.
        if (!followRoadMode) fetchRealElevation(currentRoute);
    }

    /**
     * Sejak titik ke-2, jalur otomatis ditempelkan ke jalan lewat OSRM selama
     * mode "Ikuti jalan" menyala - dipanggil tiap kali titik ditambah atau
     * dihapus. Mode ini bisa dimatikan lewat baris aksi kalau jalur memang
     * dimaksudkan garis lurus (mis. lintas alam tanpa jalan sungguhan).
     */
    private void autoSnapIfEligible() {
        if (!followRoadMode || waypoints.size() < 2) {
            // Tidak ada snap yang akan terjadi (mode mati, atau titik kurang
            // dari 2) - jangan biarkan "Pakai jalur ini" tetap terkunci dari
            // permintaan sebelumnya yang sudah tidak relevan lagi.
            setSnapPending(false);
            return;
        }
        setSnapPending(true);
        updateInfo("Menghubungi OSRM...");
        final List<RoutePoint> wp = new ArrayList<>(waypoints);
        final OsrmRouteService.Profile profile = profileForActivity();
        io.execute(() -> {
            OsrmRouteService svc = new OsrmRouteService();
            svc.setBaseUrl(prefs.getOsrmUrl());
            try {
                Route r = svc.buildRoute(wp, profile);
                ElevationService.synthesizeElevation(r, 25, 8, 42);
                post(() -> {
                    // Balasan basi: pengguna sudah menambah/menghapus titik
                    // lagi sebelum balasan OSRM ini tiba - abaikan saja,
                    // permintaan yang lebih baru (dan snapPending) akan
                    // segera menyusul. JANGAN sentuh snapPending di sini -
                    // itu berarti permintaan yang lebih baru masih ditunggu.
                    if (wp.size() != waypoints.size()) return;
                    if (!followRoadMode) {
                        // Mode dimatikan SELAGI balasan ini di jalan - jangan
                        // menimpa garis lurus yang sudah dipilih pengguna,
                        // tapi tetap lepas kuncian "Pakai jalur ini".
                        setSnapPending(false);
                        return;
                    }
                    setSnapPending(false);
                    currentRoute = r;
                    drawRoute(r);
                    fetchRealElevation(r);
                });
            } catch (Exception e) {
                post(() -> {
                    if (wp.size() != waypoints.size()) return;
                    setSnapPending(false);
                    updateInfo("OSRM gagal: " + e.getMessage()
                            + "\nJalur tetap memakai garis lurus antar titik.");
                    // Ikuti jalan gagal - garis lurus dari buildStraightRoute()
                    // di awal tetap jadi jalur final, jadi elevasi asli untuk
                    // itu belum pernah diambil (tadi sengaja dilewati karena
                    // saat itu masih menunggu hasil snap ini).
                    fetchRealElevation(currentRoute);
                });
            }
        });
    }

    /**
     * Selama {@link #snapPending} ATAU {@link #elevationPending} true,
     * "Pakai jalur ini" dikunci (abu-abu, tidak bisa diketuk).
     *
     * Tanpa penguncian ini: OSRM/DEM dihubungi lewat jaringan (bisa makan
     * waktu beberapa detik terutama untuk jalur panjang - elevasi 10 km bisa
     * perlu ratusan titik dalam beberapa permintaan), dan kalau pengguna
     * sempat menekan "Pakai jalur ini" DI TENGAH jeda itu, jalur yang
     * tersalin ke simulasi adalah versi SEBELUM balasan tiba - masih pakai
     * geometri lama dan/atau elevasi PERKIRAAN (bukan data DEM asli).
     * Simulasi lalu jalan di atas data yang berbeda dari yang terlihat di
     * peta sesudahnya - persis gejala "elevasi hasil naik-turun aneh padahal
     * di peta sudah rapi" yang sebelumnya dilaporkan.
     */
    private void setSnapPending(boolean pending) {
        snapPending = pending;
        refreshUseRouteEnabled();
    }

    private void setElevationPending(boolean pending) {
        elevationPending = pending;
        refreshUseRouteEnabled();
    }

    private void refreshUseRouteEnabled() {
        if (itemUseRoute != null) itemUseRoute.setItemEnabled(!snapPending && !elevationPending);
    }

    /**
     * Elevasi ASLI dari DEM ({@link ElevationService#resolve}, Copernicus
     * 90m lewat Open-Meteo) - dipanggil otomatis setiap jalur final berubah,
     * sejak titik ke-2. Profil sintetis yang sudah tergambar dari
     * {@code synthesizeElevation} tetap terlihat sampai balasan ini tiba
     * (atau dipakai permanen kalau permintaannya gagal) supaya peta tidak
     * pernah kosong menunggu jaringan.
     */
    private void fetchRealElevation(Route route) {
        if (route == null) return;
        setElevationPending(true);
        io.execute(() -> {
            try {
                new ElevationService().resolve(route);
                post(() -> {
                    // Jalur ini sudah digantikan yang lain (titik diubah lagi,
                    // atau ini balasan untuk versi lama sebelum snap) -
                    // buang. JANGAN sentuh elevationPending di sini - berarti
                    // ada permintaan lebih baru untuk jalur yang sekarang
                    // aktif, dan penyelesaiannya-lah yang menentukan status
                    // kuncian, bukan balasan basi ini.
                    if (currentRoute != route) return;
                    setElevationPending(false);
                    drawRoute(route);
                });
            } catch (Exception e) {
                post(() -> {
                    if (currentRoute != route) return;
                    setElevationPending(false);
                    updateInfo("Elevasi asli gagal diambil: " + e.getMessage()
                            + "\nMemakai perkiraan elevasi sementara.");
                });
            }
        });
    }

    private OsrmRouteService.Profile profileForActivity() {
        try {
            return SimSession.get().getConfig() != null
                    && SimSession.get().getConfig().activityType.isBike()
                    ? OsrmRouteService.Profile.BIKE
                    : OsrmRouteService.Profile.FOOT;
        } catch (Exception e) {
            return OsrmRouteService.Profile.FOOT;
        }
    }

    /**
     * Toggle, bukan aksi sekali tembak - sebelumnya tiap ketukan menambahkan
     * satu lapis "pulang-pergi" lagi di atas jalur yang SUDAH pulang-pergi
     * (baliknya-dari-balikan), jadi 3x, 4x ketuk menghasilkan jalur bolak-
     * balik berkali-kali lipat. Sekarang ketuk kedua mengembalikan ke jalur
     * satu-arah semula.
     */
    private void toggleOutAndBack() {
        if (outAndBackActive) {
            currentRoute = oneWayRoute;
            outAndBackActive = false;
            itemOutBack.setActive(false);
            drawRoute(currentRoute);
            toast("Kembali ke jalur satu arah.");
            return;
        }
        if (currentRoute == null || !currentRoute.isUsable()) {
            toast("Belum ada jalur.");
            return;
        }
        oneWayRoute = currentRoute;
        currentRoute = currentRoute.outAndBack();
        outAndBackActive = true;
        itemOutBack.setActive(true);
        drawRoute(currentRoute);
        toast("Jalur diubah jadi pulang-pergi.");
    }

    private void useRoute() {
        if (snapPending) {
            toast("Tunggu jalur selesai menempel ke jalan dulu...");
            return;
        }
        if (elevationPending) {
            toast("Tunggu elevasi asli selesai diambil dulu...");
            return;
        }
        if (currentRoute == null || !currentRoute.isUsable()) {
            toast("Belum ada jalur yang bisa dipakai.");
            return;
        }
        SimSession.get().setRoute(currentRoute);
        // Selalu ditulis ulang, diam-diam - ini yang membuat rute bertahan
        // lebih lama dari proses aplikasi (lihat AppPrefs.loadLastRoute),
        // beda dari tawaran simpan-sebagai-favorit di bawah yang opsional
        // dan perlu nama dari pengguna.
        prefs.saveLastRoute(currentRoute);
        offerSaveAsFavorite(currentRoute);
        if (getActivity() instanceof com.alimoto.trailpulse.MainActivity) {
            Snackbar.make(map, "Jalur dipakai.", Snackbar.LENGTH_LONG)
                    .setAction("Ke Simulasi", x -> {
                        if (getActivity() instanceof com.alimoto.trailpulse.MainActivity) {
                            ((com.alimoto.trailpulse.MainActivity) getActivity())
                                    .showPage(com.alimoto.trailpulse.MainActivity.PAGE_SIMULATE);
                        }
                    })
                    .show();
        } else {
            toast("Jalur dipakai.");
        }
    }

    /**
     * Tawaran simpan rute sebagai favorit bernama, muncul setiap kali
     * "Pakai jalur ini" ditekan - beda dari penyimpanan otomatis di atas,
     * ini rute BERNAMA yang dikelola pengguna sendiri dan muncul di spinner
     * sebelah tab Simulasi (lihat MainActivity) untuk dipilih ulang tanpa
     * menggambar dari awal.
     */
    private void offerSaveAsFavorite(Route route) {
        if (!isAdded()) return;
        android.content.Context ctx = requireContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        int padH = Math.round(20 * density), padTop = Math.round(8 * density);

        com.google.android.material.textfield.TextInputLayout til =
                new com.google.android.material.textfield.TextInputLayout(ctx, null,
                        com.google.android.material.R.attr.textInputOutlinedStyle);
        til.setHint("Nama rute");
        til.setPadding(padH, padTop, padH, 0);
        com.google.android.material.textfield.TextInputEditText edit =
                new com.google.android.material.textfield.TextInputEditText(til.getContext());
        edit.setSingleLine(true);
        til.addView(edit);

        new com.google.android.material.dialog.MaterialAlertDialogBuilder(ctx)
                .setTitle("Simpan rute ini? (sering dipakai)")
                .setMessage("Rute tersimpan bisa dimuat (atau dihapus) lain kali lewat tombol "
                        + "🔖 di peta atau menu \u22ee > Rute tersimpan.")
                .setView(til)
                .setPositiveButton("Simpan", (d, w) -> {
                    String name = edit.getText() != null ? edit.getText().toString().trim() : "";
                    saveFavorite(route, name);
                })
                .setNegativeButton("Lewati", null)
                .show();
    }

    private void saveFavorite(Route route, String name) {
        if (name.isEmpty()) {
            name = String.format(Locale.US, "Rute %.1f km", route.totalDistanceM / 1000.0);
        }
        try {
            routeStore.save(name, route);
            toast("Rute \"" + name + "\" disimpan - buka lagi lewat tombol 🔖 di peta.");
        } catch (Exception e) {
            toast("Gagal menyimpan rute: " + e.getMessage());
        }
    }

    /**
     * Muat ulang rute yang sedang aktif di {@link SimSession} ke tampilan
     * peta - dipakai saat rute diganti dari LUAR fragment ini selagi ia
     * sudah hidup (mis. memilih rute favorit dari spinner di MainActivity).
     * Beda dari {@link #importPendingRouteIfAny()}: itu untuk titik mentah
     * hasil impor yang masih perlu melalui addWaypoint() satu per satu
     * (auto-snap, dst.) - ini untuk rute yang geometrinya SUDAH final,
     * cukup digambar apa adanya.
     */
    public void reloadRouteFromSession() {
        Route r = SimSession.get().getRoute();
        if (r == null || !r.isUsable() || map == null) return;
        // redrawMarkers() sudah membersihkan marker lama sendiri (lihat
        // definisinya) - tidak perlu diulang manual di sini seperti di
        // importPendingRouteIfAny(), yang jalurnya lewat addWaypoint() satu
        // per satu dan memang butuh pembersihan eksplisit sebelumnya.
        waypoints.clear();
        waypoints.addAll(r.waypoints);
        outAndBackActive = false;
        if (itemOutBack != null) itemOutBack.setActive(false);
        currentRoute = r;
        redrawMarkers();
        drawRoute(r);
        RoutePoint first = r.geometry.get(0);
        map.getController().animateTo(new GeoPoint(first.lat, first.lon));
    }

    private void drawRoute(Route r) {
        List<GeoPoint> pts = new ArrayList<>(r.geometry.size());
        for (RoutePoint p : r.geometry) pts.add(new GeoPoint(p.lat, p.lon));
        routeLine = safeSetPoints(routeLine, pts);
        map.invalidate();
        if (elevationProfile != null) elevationProfile.setRoute(r);
        updateInfo(String.format(Locale.US,
                "Panjang %.2f km  |  naik %.0f m  |  turun %.0f m  |  %d titik  |  %s  |  %s",
                r.totalDistanceM / 1000.0, r.ascentM, r.descentM, r.geometry.size(),
                r.snappedToRoads ? "ikut jalan" : "garis lurus",
                r.elevationResolved ? "elevasi dari data satelit" : "elevasi perkiraan"));
    }

    /**
     * Arahkan kamera peta supaya seluruh rute yang sudah ada terlihat, dipakai
     * saat tab Peta dibuka ulang dan sebuah rute (favorit atau rute terakhir
     * yang dipulihkan) sudah tergambar - tanpa ini kamera diam di pusat
     * default (area Jawa Tengah) walau rutenya ada di tempat lain sama sekali.
     *
     * zoomToBoundingBox butuh MapView sudah punya ukuran (lebar/tinggi > 0);
     * saat dipanggil dari onViewCreated, layout pertama belum tentu selesai,
     * jadi ditunda lewat addOnFirstLayoutListener kalau perlu.
     */
    private void focusOnRoute(Route r) {
        if (map == null || r == null || r.geometry.isEmpty()) return;
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        for (RoutePoint p : r.geometry) {
            minLat = Math.min(minLat, p.lat); maxLat = Math.max(maxLat, p.lat);
            minLon = Math.min(minLon, p.lon); maxLon = Math.max(maxLon, p.lon);
        }
        BoundingBox box = new BoundingBox(maxLat, maxLon, minLat, minLon);
        if (map.getWidth() > 0 && map.getHeight() > 0) {
            map.zoomToBoundingBox(box, false, 64);
        } else {
            map.addOnFirstLayoutListener((v, left, top, right, bottom) ->
                    map.zoomToBoundingBox(box, false, 64));
        }
    }

    // ------------------------------------------------------------ FAB peta

    /**
     * Pemulihan satu ketuk untuk bug osmdroid "peta cuma kotak-kotak grid":
     * memaksa cache ubin dibersihkan lalu tile source dipasang ulang, supaya
     * ubin yang gagal/rusak diminta ulang dari awal alih-alih tersangkut
     * permanen untuk sisa umur MapView ini.
     */
    private void refreshMapTiles() {
        try {
            if (map.getTileProvider() != null) map.getTileProvider().clearTileCache();
        } catch (Exception ignored) { }
        MapModeSwitcher.apply(map, mapMode);
        toast("Memuat ulang ubin peta...");
    }

    /** Siklus Standar -> Topografi -> Hike & Bike -> Gelap -> (ulang), lewat
     *  fab_map_mode. Pilihannya dipakai bersama tab Mock Lokasi. */
    private void cycleMapMode() {
        mapMode = mapMode.next();
        prefs.saveMapViewMode(mapMode);
        MapModeSwitcher.apply(map, mapMode);
        toast(mapMode.emoji + " Mode peta: " + mapMode.label);
    }

    private void goToMyLocation() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(requireActivity(),
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOCATION);
            return;
        }
        LocationManager lm = (LocationManager) requireContext().getSystemService(android.content.Context.LOCATION_SERVICE);
        if (lm == null) { toast("Layanan lokasi tidak tersedia."); return; }

        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException ignored) { }
        }
        if (best != null) {
            centerMapOn(best);
            return;
        }

        toast("Mencari lokasi...");
        try {
            LocationListener oneShot = new LocationListener() {
                @Override public void onLocationChanged(@NonNull Location location) {
                    centerMapOn(location);
                    lm.removeUpdates(this);
                }
                @Override public void onProviderDisabled(@NonNull String provider) {
                    toast("Penyedia lokasi nonaktif.");
                }
            };
            String provider = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            lm.requestLocationUpdates(provider, 0, 0, oneShot, Looper.getMainLooper());
        } catch (SecurityException | IllegalArgumentException e) {
            toast("Gagal meminta lokasi: " + e.getMessage());
        }
    }

    /**
     * Dulu cuma memusatkan kamera - lokasi saat ini tidak ikut jadi titik
     * jalur, beda dari tab Mock Lokasi yang sudah menaruh marker lewat
     * setPoint() saat tombol serupa ditekan. addWaypoint() dipakai supaya
     * jalannya (marker, jalur lurus, auto-snap ke jalan) persis sama dengan
     * mengetuk peta manual.
     */
    private void centerMapOn(Location l) {
        if (!isAdded() || map == null) return;
        GeoPoint p = new GeoPoint(l.getLatitude(), l.getLongitude());
        addWaypoint(p);
        map.getController().animateTo(p);
        map.getController().setZoom(17.0);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            goToMyLocation();
        } else if (requestCode == REQ_LOCATION) {
            toast("Izin lokasi diperlukan untuk memusatkan peta ke posisi Anda.");
        }
    }

    private void updateInfo(String s) { if (info != null) info.setText(s); }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }

    private void post(Runnable r) {
        if (isAdded() && getActivity() != null) getActivity().runOnUiThread(r);
    }

    @Override public void onResume() {
        super.onResume();
        if (map != null) map.onResume();
        // Menutupi kasus layar ini sudah hidup (mis. sedang di tab lain) saat
        // share diterima - onViewCreated() tidak terpanggil ulang untuk itu,
        // tapi ViewPager2 selalu membawa fragment ini ke RESUMED begitu
        // MainActivity berpindah ke tab Peta, jadi pengecekan di sini cukup.
        importPendingRouteIfAny();
    }
    @Override public void onPause()  { super.onPause();  if (map != null) map.onPause(); }

    // -------------------------------------------------------------- impor

    /**
     * Konsumsi titik hasil berbagi rute (mis. dari Google Maps) yang
     * dititipkan {@link MainActivity#handleShareIntent} lewat
     * {@link SimSession#takePendingImportedWaypoints()}. Dipanggil dari
     * onViewCreated() DAN onResume() - lihat catatan di masing-masing -
     * "take" pada SimSession memastikan titik yang sama tidak pernah
     * terpasang dua kali walau keduanya sempat memanggil ini untuk
     * peristiwa yang sama.
     */
    public void importPendingRouteIfAny() {
        List<RoutePoint> pts = SimSession.get().takePendingImportedWaypoints();
        if (pts == null || pts.size() < 2) return;

        for (Marker m : markers) map.getOverlays().remove(m);
        markers.clear();
        waypoints.clear();
        outAndBackActive = false;
        if (itemOutBack != null) itemOutBack.setActive(false);

        for (RoutePoint p : pts) addWaypoint(new GeoPoint(p.lat, p.lon));

        double sumLat = 0, sumLon = 0;
        for (RoutePoint p : pts) { sumLat += p.lat; sumLon += p.lon; }
        map.getController().animateTo(new GeoPoint(sumLat / pts.size(), sumLon / pts.size()));

        toast("Rute dari berbagi dimuat (" + pts.size() + " titik).");
    }

    @Override public void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }
}

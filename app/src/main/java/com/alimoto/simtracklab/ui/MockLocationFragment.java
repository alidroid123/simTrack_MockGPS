package com.alimoto.simtracklab.ui;

import android.Manifest;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.alimoto.simtracklab.R;
import com.alimoto.simtracklab.data.AppPrefs;
import com.alimoto.simtracklab.model.MapViewMode;
import com.alimoto.simtracklab.model.TrackSample;
import com.alimoto.simtracklab.sim.SimSession;
import com.alimoto.simtracklab.sim.SimulationService;
import com.alimoto.simtracklab.sim.SystemSinks;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Marker;

import java.util.Locale;

/**
 * Tab "Mock Lokasi": versi sesederhana mungkin dari tab Peta - cuma satu
 * titik statis, tanpa rute/OSRM/elevasi - dipakai untuk menyalakan lokasi
 * tiruan sistem di satu tempat saja tanpa perlu menyiapkan seluruh simulasi.
 *
 * Memakai {@link MockLocationInjector} yang SAMA (lewat {@link SystemSinks})
 * dengan yang dipakai simulasi real-time di tab Simulasi, jadi keduanya
 * tidak boleh menyala berbarengan - lihat {@link SystemSinks#isMockStandaloneActive()}
 * dan pengecekan di {@link SimulateFragment#playRealtime()}.
 */
public class MockLocationFragment extends Fragment {

    private static final int REQ_LOCATION = 5311;

    private MapView map;
    private TextView info;
    private Marker marker;
    private BottomActionBar.Item itemPlayStop;
    private AppPrefs prefs;
    /** Dipakai bersama tab Peta lewat AppPrefs.mapViewMode. */
    private MapViewMode mapMode;

    /** Titik terpilih saat ini, atau null bila belum pernah ditaruh. */
    private double[] point;

    @Nullable @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup c, @Nullable Bundle b) {
        return inflater.inflate(R.layout.fragment_mock_location, c, false);
    }

    @Override
    public void onViewCreated(@NonNull View v, @Nullable Bundle savedInstanceState) {
        prefs = new AppPrefs(requireContext());
        map = v.findViewById(R.id.mock_map);
        info = v.findViewById(R.id.mock_info);

        mapMode = prefs.loadMapViewMode();
        MapModeSwitcher.apply(map, mapMode);
        // Sama seperti MapFragment: ViewPager2 melepas-pasang MapView ini
        // setiap kali tab bukan lagi salah satu yang dipertahankan
        // offscreenPageLimit, dan destroy-otomatis osmdroid bawaan membuat
        // peta jadi kotak-kotak grid permanen sesudahnya.
        map.setDestroyMode(false);
        map.setMultiTouchControls(true);
        map.getController().setZoom(15.0);

        point = prefs.loadMockPoint();
        GeoPoint start = point != null
                ? new GeoPoint(point[0], point[1])
                : new GeoPoint(-7.1500, 110.1403);
        map.getController().setCenter(start);
        if (point != null) placeMarker(point[0], point[1]);

        MapEventsOverlay events = new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) {
                setPoint(p.getLatitude(), p.getLongitude());
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint p) { return false; }
        });
        map.getOverlays().add(0, events);

        v.findViewById(R.id.fab_mock_refresh_map).setOnClickListener(x -> refreshMapTiles());
        v.findViewById(R.id.fab_mock_map_mode).setOnClickListener(x -> cycleMapMode());

        BottomActionBar actions = v.findViewById(R.id.mock_actions);
        actions.add(R.drawable.ic_my_location, getString(R.string.act_mock_here),
                BottomActionBar.Style.NORMAL, x -> useMyLocation());
        itemPlayStop = actions.add(R.drawable.ic_play, getString(R.string.act_mock_start),
                BottomActionBar.Style.PRIMARY, x -> togglePlayStop());

        refreshPlayIcon();
        updateInfo();
    }

    @Override public void onResume() {
        super.onResume();
        if (map != null) map.onResume();
        refreshPlayIcon();
        updateInfo();
    }

    @Override public void onPause() {
        super.onPause();
        if (map != null) map.onPause();
    }

    // ------------------------------------------------------------ titik

    private void setPoint(double lat, double lon) {
        point = new double[]{ lat, lon };
        prefs.saveMockPoint(lat, lon);
        placeMarker(lat, lon);
        updateInfo();
        // Titik dipindah sementara siaran sedang jalan - segarkan lokasi
        // yang disiarkan supaya tidak perlu stop/play ulang.
        if (isMockRunning()) primeCurrentPoint();
    }

    private void placeMarker(double lat, double lon) {
        if (marker == null) {
            marker = new Marker(map);
            marker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
            marker.setTitle("Titik mock lokasi");
            map.getOverlays().add(marker);
        }
        marker.setPosition(new GeoPoint(lat, lon));
        map.invalidate();
    }

    // -------------------------------------------------------------- FAB peta

    private void refreshMapTiles() {
        try {
            if (map.getTileProvider() != null) map.getTileProvider().clearTileCache();
        } catch (Exception ignored) { }
        MapModeSwitcher.apply(map, mapMode);
        toast("Memuat ulang ubin peta...");
    }

    /** Siklus Standar -> Topografi -> Hike & Bike -> Gelap -> (ulang), lewat
     *  fab_mock_map_mode. Pilihannya dipakai bersama tab Peta. */
    private void cycleMapMode() {
        mapMode = mapMode.next();
        prefs.saveMapViewMode(mapMode);
        MapModeSwitcher.apply(map, mapMode);
        toast(mapMode.emoji + " Mode peta: " + mapMode.label);
    }

    private void useMyLocation() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(requireActivity(),
                    new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOCATION);
            return;
        }
        LocationManager lm = (LocationManager) requireContext()
                .getSystemService(android.content.Context.LOCATION_SERVICE);
        if (lm == null) { toast("Layanan lokasi tidak tersedia."); return; }

        Location best = null;
        for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
            try {
                if (!lm.isProviderEnabled(p)) continue;
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            } catch (SecurityException ignored) { }
        }
        if (best != null) { applyMyLocation(best); return; }

        toast("Mencari lokasi...");
        try {
            LocationListener oneShot = new LocationListener() {
                @Override public void onLocationChanged(@NonNull Location location) {
                    applyMyLocation(location);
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

    private void applyMyLocation(Location l) {
        if (!isAdded() || map == null) return;
        setPoint(l.getLatitude(), l.getLongitude());
        map.getController().animateTo(new GeoPoint(l.getLatitude(), l.getLongitude()));
        map.getController().setZoom(17.0);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                            @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_LOCATION && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            useMyLocation();
        } else if (requestCode == REQ_LOCATION) {
            toast("Izin lokasi diperlukan untuk memakai posisi Anda.");
        }
    }

    // ---------------------------------------------------------- play/stop

    private boolean isMockRunning() {
        return SystemSinks.get().location().isActive() && SystemSinks.get().isMockStandaloneActive();
    }

    private void togglePlayStop() {
        if (isMockRunning()) { stopMock(); return; }

        SimSession.State st = SimSession.get().getState();
        if (st == SimSession.State.RUNNING || st == SimSession.State.PAUSED) {
            new MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Simulasi sedang berjalan")
                    .setMessage("Hentikan dulu simulasi di tab Simulasi sebelum menjalankan "
                            + "Mock Lokasi - keduanya sama-sama memakai lokasi tiruan sistem "
                            + "dan tidak boleh aktif bersamaan.")
                    .setPositiveButton("Mengerti", null)
                    .show();
            return;
        }
        if (point == null) { toast("Ketuk peta dulu untuk menaruh satu titik."); return; }
        startMock();
    }

    private void startMock() {
        boolean ok = SystemSinks.get().location().start(requireContext());
        if (!ok) {
            toast("Gagal mengaktifkan lokasi tiruan: " + SystemSinks.get().location().getLastError());
            return;
        }
        SystemSinks.get().setMockStandaloneActive(true);
        primeCurrentPoint();
        // Tanpa ini, thread penahan lokasi tiruan (di MockLocationInjector)
        // hidup di proses aplikasi biasa - begitu pengguna pindah ke aplikasi
        // lain untuk mengetes (mis. Strava), proses masuk status "cached" dan
        // Android 12+ membekukan seluruh thread-nya, termasuk penahan itu.
        // Provider jadi basi selama beku, lalu lokasi "lompat" balik ke real
        // GPS sesaat. Foreground service + wakelock ini mencegahnya, persis
        // seperti yang sudah dipakai simulasi real-time di tab Simulasi.
        SimulationService.send(requireContext(), SimulationService.ACTION_START_STATIC);
        refreshPlayIcon();
        updateInfo();
        toast("Lokasi tiruan aktif pada titik ini.");
    }

    private void primeCurrentPoint() {
        if (point == null) return;
        TrackSample s = new TrackSample();
        s.lat = point[0];
        s.lon = point[1];
        s.elevationM = 0;
        s.accuracyM = 5;
        s.speedMs = 0;
        s.bearingDeg = 0;
        s.gpsFix = true;
        s.timestampMs = System.currentTimeMillis();
        SystemSinks.get().location().prime(s);
    }

    private void stopMock() {
        SystemSinks.get().location().stop();
        SystemSinks.get().setMockStandaloneActive(false);
        // Melepas pelindung foreground service + wakelock yang dipasang di
        // startMock(). ACTION_STOP_STATIC juga idempotent terhadap stop() di
        // atas (dipanggil lagi di sisi service) supaya tombol "Hentikan" di
        // notifikasi tetap berfungsi walau fragment ini sedang tidak terbuka.
        SimulationService.send(requireContext(), SimulationService.ACTION_STOP_STATIC);
        refreshPlayIcon();
        updateInfo();
        toast("Lokasi tiruan dihentikan.");
    }

    private void refreshPlayIcon() {
        if (itemPlayStop == null) return;
        boolean running = isMockRunning();
        itemPlayStop.setIcon(running ? R.drawable.ic_stop : R.drawable.ic_play);
        itemPlayStop.setLabel(getString(running ? R.string.act_mock_stop : R.string.act_mock_start));
        itemPlayStop.setActive(running);
    }

    // --------------------------------------------------------------- info

    private void updateInfo() {
        if (info == null) return;
        boolean running = isMockRunning();
        if (point == null) {
            info.setText("Belum ada titik. Ketuk peta untuk menaruhnya, atau pakai lokasi saya.");
            return;
        }
        info.setText(String.format(Locale.US, "Titik: %.6f, %.6f%nLokasi tiruan: %s",
                point[0], point[1], running ? "AKTIF" : "nonaktif"));
    }

    private void toast(String s) {
        if (isAdded()) Toast.makeText(requireContext(), s, Toast.LENGTH_SHORT).show();
    }
}

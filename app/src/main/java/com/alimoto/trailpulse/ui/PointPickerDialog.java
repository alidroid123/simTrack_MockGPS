package com.alimoto.trailpulse.ui;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.alimoto.trailpulse.R;
import com.alimoto.trailpulse.data.AppPrefs;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.osmdroid.events.MapListener;
import org.osmdroid.events.ScrollEvent;
import org.osmdroid.events.ZoomEvent;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.events.MapEventsReceiver;

import java.util.Locale;

/**
 * Memilih SATU titik di peta (dipakai untuk lokasi Workout).
 *
 * Pola "pin di tengah": peta digeser, pin tetap di tengah, titik terpilih =
 * pusat peta. Lebih presisi di layar kecil daripada mengetuk titik, dan tidak
 * bentrok dengan gestur geser/zoom. Ketuk peta juga memindahkan pusat ke sana.
 */
public final class PointPickerDialog {

    public interface OnPicked { void picked(double lat, double lon); }

    private static final int REQ_LOCATION = 4321;

    private PointPickerDialog() {}

    public static void show(Activity act, String title, double lat, double lon, OnPicked onPicked) {
        float density = act.getResources().getDisplayMetrics().density;
        AppPrefs prefs = new AppPrefs(act);

        FrameLayout frame = new FrameLayout(act);
        MapView map = new MapView(act);
        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        MapModeSwitcher.apply(map, prefs.loadMapViewMode());
        map.getController().setZoom(16.0);
        map.getController().setCenter(new GeoPoint(lat, lon));
        frame.addView(map, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(380 * density)));

        MapEventsOverlay tap = new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) {
                map.getController().animateTo(p);
                return true;
            }
            @Override public boolean longPressHelper(GeoPoint p) { return false; }
        });
        map.getOverlays().add(0, tap);

        // Pin tetap di tengah; ujung bawah ikon tepat di pusat peta.
        ImageView pin = new ImageView(act);
        pin.setImageResource(R.drawable.ic_place);
        pin.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(act, R.color.brand)));
        int pinSize = Math.round(46 * density);
        FrameLayout.LayoutParams pinLp = new FrameLayout.LayoutParams(pinSize, pinSize, Gravity.CENTER);
        // Gravity.CENTER menaruh pusat ikon di pusat peta; digeser naik setengah
        // tinggi ikon supaya UJUNG bawah pin yang menunjuk pusat peta.
        pinLp.bottomMargin = pinSize / 2;
        frame.addView(pin, pinLp);

        TextView coords = new TextView(act);
        coords.setTextSize(12.5f);
        coords.setTextColor(0xFFFFFFFF);
        int p = Math.round(10 * density);
        coords.setPadding(p, Math.round(6 * density), p, Math.round(6 * density));
        GradientDrawable chip = new GradientDrawable();
        chip.setCornerRadius(16 * density);
        chip.setColor(0xCC171A24);
        coords.setBackground(chip);
        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        cLp.bottomMargin = Math.round(10 * density);
        frame.addView(coords, cLp);

        Runnable updateCoords = () -> {
            org.osmdroid.api.IGeoPoint c = map.getMapCenter();
            coords.setText(String.format(Locale.US, "📍 %.5f, %.5f", c.getLatitude(), c.getLongitude()));
        };
        updateCoords.run();
        map.addMapListener(new MapListener() {
            @Override public boolean onScroll(ScrollEvent event) { updateCoords.run(); return false; }
            @Override public boolean onZoom(ZoomEvent event) { updateCoords.run(); return false; }
        });

        LocationManager lm = (LocationManager) act.getSystemService(Activity.LOCATION_SERVICE);
        final LocationListener[] pending = { null };

        AlertDialog dialog = new MaterialAlertDialogBuilder(act)
                .setTitle(title)
                .setView(frame)
                .setPositiveButton("Pakai titik ini", (d, w) -> {
                    org.osmdroid.api.IGeoPoint c = map.getMapCenter();
                    onPicked.picked(c.getLatitude(), c.getLongitude());
                })
                .setNeutralButton("Lokasi saya", null)
                .setNegativeButton("Batal", null)
                .create();

        dialog.setOnShowListener(d -> {
            map.onResume();
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                if (ContextCompat.checkSelfPermission(act, Manifest.permission.ACCESS_FINE_LOCATION)
                        != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(act,
                            new String[]{ Manifest.permission.ACCESS_FINE_LOCATION }, REQ_LOCATION);
                    Toast.makeText(act, "Izinkan akses lokasi, lalu ketuk \"Lokasi saya\" lagi.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (lm == null) return;
                Location best = null;
                for (String prov : new String[]{ LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER }) {
                    try {
                        if (!lm.isProviderEnabled(prov)) continue;
                        Location l = lm.getLastKnownLocation(prov);
                        if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
                    } catch (SecurityException ignored) { }
                }
                if (best != null) {
                    map.getController().animateTo(new GeoPoint(best.getLatitude(), best.getLongitude()));
                    return;
                }
                Toast.makeText(act, "Mencari lokasi...", Toast.LENGTH_SHORT).show();
                LocationListener once = new LocationListener() {
                    @Override public void onLocationChanged(@NonNull Location l) {
                        lm.removeUpdates(this);
                        pending[0] = null;
                        map.getController().animateTo(new GeoPoint(l.getLatitude(), l.getLongitude()));
                    }
                    @Override public void onStatusChanged(String s, int i, Bundle b) { }
                    @Override public void onProviderEnabled(@NonNull String s) { }
                    @Override public void onProviderDisabled(@NonNull String s) { }
                };
                try {
                    String prov = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                            ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
                    lm.requestLocationUpdates(prov, 0, 0, once, Looper.getMainLooper());
                    pending[0] = once;
                } catch (Exception e) {
                    Toast.makeText(act, "Lokasi tidak tersedia - aktifkan GPS.", Toast.LENGTH_SHORT).show();
                }
            });
        });
        dialog.setOnDismissListener(d -> {
            if (pending[0] != null && lm != null) lm.removeUpdates(pending[0]);
            map.onPause();
            map.onDetach();
        });
        dialog.show();
    }
}

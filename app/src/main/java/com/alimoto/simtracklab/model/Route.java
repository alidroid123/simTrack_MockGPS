package com.alimoto.simtracklab.model;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/** Jalur hasil pemilihan di peta (sudah ter-snap ke jalan bila memakai OSRM). */
public class Route implements Serializable {

    public String name = "Rute tanpa nama";
    /** waypoint mentah yang di-tap pengguna */
    public List<RoutePoint> waypoints = new ArrayList<>();
    /** geometri padat hasil snap-to-road / interpolasi */
    public List<RoutePoint> geometry = new ArrayList<>();
    public boolean snappedToRoads = false;
    public boolean elevationResolved = false;
    public double totalDistanceM = 0;
    public double ascentM = 0;
    public double descentM = 0;

    public boolean isUsable() { return geometry != null && geometry.size() >= 2; }

    /** Hitung ulang jarak kumulatif, total, dan gain/loss elevasi. */
    public void recompute() {
        totalDistanceM = 0; ascentM = 0; descentM = 0;
        if (geometry == null || geometry.isEmpty()) return;
        geometry.get(0).cumulativeM = 0;
        for (int i = 1; i < geometry.size(); i++) {
            RoutePoint a = geometry.get(i - 1);
            RoutePoint b = geometry.get(i);
            double d = Geo.haversineMeters(a.lat, a.lon, b.lat, b.lon);
            totalDistanceM += d;
            b.cumulativeM = totalDistanceM;
            double dz = b.elevationM - a.elevationM;
            if (dz > 0) ascentM += dz; else descentM -= dz;
        }
    }

    /** Balikkan arah rute (out-and-back sering dipakai untuk uji). */
    public Route reversedCopy() {
        Route r = new Route();
        r.name = name + " (balik)";
        r.snappedToRoads = snappedToRoads;
        r.elevationResolved = elevationResolved;
        for (int i = geometry.size() - 1; i >= 0; i--) {
            RoutePoint p = geometry.get(i);
            r.geometry.add(new RoutePoint(p.lat, p.lon, p.elevationM));
        }
        for (int i = waypoints.size() - 1; i >= 0; i--) {
            RoutePoint p = waypoints.get(i);
            r.waypoints.add(new RoutePoint(p.lat, p.lon, p.elevationM));
        }
        r.recompute();
        return r;
    }

    /** Sambung rute dengan versi terbaliknya -> pulang pergi. */
    public Route outAndBack() {
        Route r = new Route();
        r.name = name + " (PP)";
        r.snappedToRoads = snappedToRoads;
        r.elevationResolved = elevationResolved;
        r.geometry.addAll(deepCopy(geometry));
        List<RoutePoint> back = deepCopy(geometry);
        java.util.Collections.reverse(back);
        for (int i = 1; i < back.size(); i++) r.geometry.add(back.get(i));
        r.waypoints.addAll(deepCopy(waypoints));
        r.recompute();
        return r;
    }

    private static List<RoutePoint> deepCopy(List<RoutePoint> src) {
        List<RoutePoint> out = new ArrayList<>(src.size());
        for (RoutePoint p : src) out.add(new RoutePoint(p.lat, p.lon, p.elevationM));
        return out;
    }
}

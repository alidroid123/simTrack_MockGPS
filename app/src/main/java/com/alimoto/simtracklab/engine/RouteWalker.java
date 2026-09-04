package com.alimoto.simtracklab.engine;

import com.alimoto.simtracklab.model.Geo;
import com.alimoto.simtracklab.model.Route;
import com.alimoto.simtracklab.model.RoutePoint;

import java.util.List;

/**
 * Menyusuri geometri rute berdasarkan jarak tempuh.
 *
 * Gradien dihitung pada jendela geser (default 40 m) - bukan antar dua titik
 * berturut-turut. Ini penting: elevasi dari API punya resolusi ~30 m, dan
 * beda ketinggian antar titik yang berjarak 5 m menghasilkan gradien liar
 * ratusan persen yang membuat data langsung ketahuan sintetis.
 */
public class RouteWalker {

    private final List<RoutePoint> pts;
    private final double totalM;
    private final double gradeWindowM;
    private int cursor = 0;

    public RouteWalker(Route route) { this(route, 40.0); }

    public RouteWalker(Route route, double gradeWindowM) {
        this.pts = route.geometry;
        this.totalM = route.totalDistanceM;
        this.gradeWindowM = gradeWindowM;
    }

    public double totalDistance() { return totalM; }

    /** Posisi [lat, lon, elevasi] pada jarak kumulatif tertentu. */
    public double[] positionAt(double distanceM) {
        double d = Physiology.clamp(distanceM, 0, totalM);
        int i = indexFor(d);
        RoutePoint a = pts.get(i);
        RoutePoint b = pts.get(Math.min(i + 1, pts.size() - 1));
        double seg = b.cumulativeM - a.cumulativeM;
        double t = seg > 1e-6 ? (d - a.cumulativeM) / seg : 0;
        double[] ll = Geo.interpolate(a.lat, a.lon, b.lat, b.lon, t);
        double ele = a.elevationM + (b.elevationM - a.elevationM) * t;
        return new double[] { ll[0], ll[1], ele };
    }

    /** Gradien fraksional pada jarak tertentu, dirata-rata pada jendela geser. */
    public double gradeAt(double distanceM) {
        double half = gradeWindowM / 2.0;
        double d0 = Math.max(0, distanceM - half);
        double d1 = Math.min(totalM, distanceM + half);
        if (d1 - d0 < 1.0) return 0;
        double e0 = positionAt(d0)[2];
        double e1 = positionAt(d1)[2];
        return Physiology.clamp((e1 - e0) / (d1 - d0), -0.35, 0.35);
    }

    public double bearingAt(double distanceM) {
        double d0 = Math.max(0, distanceM - 5);
        double d1 = Math.min(totalM, distanceM + 5);
        double[] p0 = positionAt(d0);
        double[] p1 = positionAt(d1);
        return Geo.bearingDeg(p0[0], p0[1], p1[0], p1[1]);
    }

    /** Perubahan arah (derajat) di sekitar titik - dipakai untuk melambat di tikungan. */
    public double turnSharpnessAt(double distanceM) {
        double b0 = bearingAt(Math.max(0, distanceM - 12));
        double b1 = bearingAt(Math.min(totalM, distanceM + 12));
        double diff = Math.abs(b1 - b0) % 360;
        if (diff > 180) diff = 360 - diff;
        return diff;
    }

    private int indexFor(double d) {
        // cursor maju monoton -> O(1) amortized untuk pemakaian berurutan
        if (cursor > 0 && pts.get(cursor).cumulativeM > d) cursor = 0;
        while (cursor < pts.size() - 2 && pts.get(cursor + 1).cumulativeM <= d) cursor++;
        return cursor;
    }
}

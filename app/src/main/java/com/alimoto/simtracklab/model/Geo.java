package com.alimoto.simtracklab.model;

/** Utilitas geodesi ringan (tanpa dependensi Android supaya bisa di-unit-test). */
public final class Geo {

    public static final double EARTH_RADIUS_M = 6371008.8;

    private Geo() {}

    public static double haversineMeters(double lat1, double lon1, double lat2, double lon2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                 + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                 * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }

    public static double bearingDeg(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dl = Math.toRadians(lon2 - lon1);
        double y = Math.sin(dl) * Math.cos(p2);
        double x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl);
        double b = Math.toDegrees(Math.atan2(y, x));
        return (b + 360.0) % 360.0;
    }

    /** Interpolasi linier antara dua titik (cukup akurat untuk jarak pendek). */
    public static double[] interpolate(double lat1, double lon1, double lat2, double lon2, double t) {
        return new double[] { lat1 + (lat2 - lat1) * t, lon1 + (lon2 - lon1) * t };
    }

    /** Geser sebuah koordinat sejauh dNorth/dEast meter. */
    public static double[] offsetMeters(double lat, double lon, double dNorth, double dEast) {
        double dLat = dNorth / EARTH_RADIUS_M;
        double dLon = dEast / (EARTH_RADIUS_M * Math.cos(Math.toRadians(lat)));
        return new double[] { lat + Math.toDegrees(dLat), lon + Math.toDegrees(dLon) };
    }
}

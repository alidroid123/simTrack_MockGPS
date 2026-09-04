package com.alimoto.simtracklab.model;

import java.io.Serializable;

/** Satu simpul pada jalur yang dipilih di peta. */
public class RoutePoint implements Serializable {
    public double lat;
    public double lon;
    public double elevationM;
    /** jarak kumulatif dari titik awal (meter) */
    public double cumulativeM;

    public RoutePoint() {}

    public RoutePoint(double lat, double lon) { this.lat = lat; this.lon = lon; }

    public RoutePoint(double lat, double lon, double elevationM) {
        this.lat = lat; this.lon = lon; this.elevationM = elevationM;
    }

    @Override public String toString() {
        return String.format(java.util.Locale.US, "%.6f,%.6f@%.1fm", lat, lon, elevationM);
    }
}

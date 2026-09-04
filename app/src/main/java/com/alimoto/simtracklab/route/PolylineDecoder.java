package com.alimoto.simtracklab.route;

import com.alimoto.simtracklab.model.RoutePoint;

import java.util.ArrayList;
import java.util.List;

/**
 * Decoder Encoded Polyline Algorithm (Google/OSRM).
 * OSRM v5 memakai presisi 6 (polyline6) secara default pada endpoint publik.
 */
public final class PolylineDecoder {

    private PolylineDecoder() {}

    public static List<RoutePoint> decode(String encoded, int precision) {
        List<RoutePoint> path = new ArrayList<>();
        if (encoded == null || encoded.isEmpty()) return path;
        double factor = Math.pow(10, precision);
        int index = 0, lat = 0, lng = 0;
        int len = encoded.length();

        while (index < len) {
            int result = 1, shift = 0, b;
            do {
                b = encoded.charAt(index++) - 63 - 1;
                result += b << shift;
                shift += 5;
            } while (b >= 0x1f && index < len);
            lat += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);

            result = 1; shift = 0;
            do {
                b = encoded.charAt(index++) - 63 - 1;
                result += b << shift;
                shift += 5;
            } while (b >= 0x1f && index < len);
            lng += (result & 1) != 0 ? ~(result >> 1) : (result >> 1);

            path.add(new RoutePoint(lat / factor, lng / factor));
        }
        return path;
    }
}

package com.alimoto.simtracklab.model;

/**
 * Mode tampilan peta yang bisa dipilih pengguna di tab Peta dan Mock Lokasi.
 *
 * Cuma empat, dan sengaja begitu: keempatnya gratis, global, dan tidak butuh
 * API key. Satelit sungguhan (Mapbox/Google/Bing) sengaja tidak disertakan -
 * semuanya butuh API key + kuota berbayar yang harus didaftarkan sendiri oleh
 * pengguna, dan satu-satunya sumber satelit gratis osmdroid (USGS) cuma
 * menutupi wilayah Amerika Serikat, kosong untuk lokasi lain.
 */
public enum MapViewMode {
    STANDARD("Standar", "🗺️"),
    TOPOGRAPHIC("Topografi", "⛰️"),
    HIKE_BIKE("Hike & Bike", "🥾"),
    DARK("Gelap", "🌙");

    public final String label;
    public final String emoji;

    MapViewMode(String label, String emoji) {
        this.label = label;
        this.emoji = emoji;
    }

    /** Mode berikutnya, berputar - dipakai tombol satu-ketuk yang menyiklus
     *  keempat mode tanpa perlu menu terpisah. */
    public MapViewMode next() {
        MapViewMode[] v = values();
        return v[(ordinal() + 1) % v.length];
    }
}

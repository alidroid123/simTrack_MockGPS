package com.alimoto.simtracklab.ui;

import com.alimoto.simtracklab.model.MapViewMode;

import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.TilesOverlay;

/**
 * Menerapkan {@link MapViewMode} ke satu {@link MapView} - dipakai bersama
 * oleh tab Peta dan tab Mock Lokasi supaya logikanya tidak dobel.
 *
 * Mode "Gelap" sengaja tidak mengunduh ubin lain: ubin Mapnik yang sama
 * dipakai, warnanya cuma dibalik lewat {@link TilesOverlay#INVERT_COLORS} -
 * ini juga trik "night mode" bawaan osmdroid, jadi tidak perlu tambahan
 * bandwidth atau tile server baru untuk mode ini.
 */
public final class MapModeSwitcher {

    private MapModeSwitcher() {}

    public static void apply(MapView map, MapViewMode mode) {
        if (map == null || mode == null) return;
        ITileSource source;
        switch (mode) {
            case TOPOGRAPHIC: source = TileSourceFactory.OpenTopo; break;
            case HIKE_BIKE:   source = TileSourceFactory.HIKEBIKEMAP; break;
            case STANDARD:
            case DARK:
            default:          source = TileSourceFactory.MAPNIK;
        }
        map.setTileSource(source);

        TilesOverlay tiles = map.getOverlayManager().getTilesOverlay();
        if (tiles != null) {
            tiles.setColorFilter(mode == MapViewMode.DARK ? TilesOverlay.INVERT_COLORS : null);
        }
        map.invalidate();
    }
}

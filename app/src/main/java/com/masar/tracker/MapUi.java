package com.masar.tracker;

import android.content.Context;
import android.graphics.Paint;

import org.osmdroid.tileprovider.tilesource.ITileSource;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.CustomZoomButtonsController;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.CopyrightOverlay;
import org.osmdroid.views.overlay.Overlay;
import org.osmdroid.views.overlay.Polyline;
import org.osmdroid.views.overlay.ScaleBarOverlay;

import java.util.List;

final class MapUi {
    static final String[] LAYER_NAMES = {"Topographic (OpenTopoMap)", "Street (OpenStreetMap)", "Satellite (Esri)"};

    static final OnlineTileSourceBase ESRI = new OnlineTileSourceBase("EsriWorldImagery", 0, 19, 256, ".jpg",
            new String[]{"https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/"},
            "Imagery © Esri, Maxar, Earthstar Geographics") {
        @Override
        public String getTileURLString(long idx) {
            return getBaseUrl() + MapTileIndex.getZoom(idx) + "/" + MapTileIndex.getY(idx) + "/" + MapTileIndex.getX(idx);
        }
    };

    static ITileSource source(int layer) {
        switch (layer) {
            case 1: return TileSourceFactory.MAPNIK;
            case 2: return ESRI;
            default: return TileSourceFactory.OpenTopo;
        }
    }

    static void setup(MapView map) {
        map.setMultiTouchControls(true);
        map.getZoomController().setVisibility(CustomZoomButtonsController.Visibility.NEVER);
        map.setTilesScaledToDpi(true);
        map.setMinZoomLevel(3.0);
        map.setMaxZoomLevel(20.0);
        map.setVerticalMapRepetitionEnabled(false);
        map.setScrollableAreaLimitLatitude(MapView.getTileSystem().getMaxLatitude(), MapView.getTileSystem().getMinLatitude(), 0);
    }

    static void applyLayer(MapView map, int layer) {
        map.setTileSource(source(layer));
    }

    static void addChrome(MapView map, Context c) {
        float d = c.getResources().getDisplayMetrics().density;
        ScaleBarOverlay sb = new ScaleBarOverlay(map);
        sb.setAlignBottom(true);
        sb.setScaleBarOffset((int) (16 * d), (int) (120 * d));
        map.getOverlays().add(sb);
        CopyrightOverlay co = new CopyrightOverlay(c);
        map.getOverlays().add(co);
    }

    /** Replace the drawn track with the lines of r, inserted just below 'above'. */
    static void setLines(MapView map, List<Polyline> lines, TrackProcessor.Result r, Overlay above) {
        map.getOverlays().removeAll(lines);
        lines.clear();
        if (r == null) return;
        float d = map.getContext().getResources().getDisplayMetrics().density;
        int idx = map.getOverlays().indexOf(above);
        if (idx < 0) idx = map.getOverlays().size();
        for (TrackProcessor.Line ln : r.lines) {
            if (ln.pts.size() < 2) continue;
            Polyline halo = line(map, 0xFFFFFFFF, 8.5f * d);
            Polyline main = line(map, 0xFFE8462A, 5f * d);
            halo.setPoints(ln.pts);
            main.setPoints(ln.pts);
            map.getOverlays().add(idx++, halo);
            map.getOverlays().add(idx++, main);
            lines.add(halo);
            lines.add(main);
        }
    }

    private static Polyline line(MapView map, int color, float width) {
        Polyline p = new Polyline(map);
        Paint pt = p.getOutlinePaint();
        pt.setColor(color);
        pt.setStrokeWidth(width);
        pt.setStrokeCap(Paint.Cap.ROUND);
        pt.setStrokeJoin(Paint.Join.ROUND);
        pt.setAntiAlias(true);
        p.setOnClickListener((pl, mv, pos) -> false);
        return p;
    }
}

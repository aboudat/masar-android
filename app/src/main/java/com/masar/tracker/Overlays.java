package com.masar.tracker;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

final class Overlays {

    /** Every raw GPS fix: grey = used, orange = rejected for poor accuracy, red = rejected as a jump. */
    static final class Dots extends Overlay {
        private double[] lat, lon;
        private byte[] st;
        private final Paint ok = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint acc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint jump = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float rOk, rBad;
        private final Point pt = new Point();
        private final GeoPoint g = new GeoPoint(0.0, 0.0);

        Dots(Context c) {
            float d = c.getResources().getDisplayMetrics().density;
            rOk = 2.3f * d;
            rBad = 3.4f * d;
            ok.setColor(0x9937474F);
            acc.setColor(0xDDFF9800);
            jump.setColor(0xEEE53935);
        }

        void set(TrackProcessor.Result r) {
            if (r == null) { lat = null; return; }
            lat = r.rawLat; lon = r.rawLon; st = r.status;
        }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow || lat == null || mv.getZoomLevelDouble() < 13) return;
            Projection pj = mv.getProjection();
            BoundingBox bb = pj.getBoundingBox();
            for (int pass = 0; pass < 2; pass++) {
                for (int i = 0; i < lat.length && i < st.length; i++) {
                    boolean bad = st[i] != TrackProcessor.OK;
                    if (bad != (pass == 1)) continue;
                    if (!bb.contains(lat[i], lon[i])) continue;
                    g.setCoords(lat[i], lon[i]);
                    pj.toPixels(g, pt);
                    if (!bad) c.drawCircle(pt.x, pt.y, rOk, ok);
                    else c.drawCircle(pt.x, pt.y, rBad, st[i] == TrackProcessor.JUMP ? jump : acc);
                }
            }
        }
    }

    /** You-are-here: accuracy circle, dot, and a heading arrow when moving. */
    static final class Position extends Overlay {
        private GeoPoint p;
        private float accM, bearing = Float.NaN;
        private boolean filtered;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path arrow = new Path();
        private final Point a = new Point(), b = new Point();
        private final float d;

        Position(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            fill.setColor(0x221E88E5);
            ring.setColor(0x661E88E5);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(1.2f * d);
            white.setColor(0xFFFFFFFF);
            white.setShadowLayer(3 * d, 0, d, 0x55000000);
            dot.setColor(0xFF1E88E5);
        }

        void set(GeoPoint p, float accM, float bearing, boolean filtered) {
            this.p = p;
            this.accM = accM;
            this.bearing = bearing;
            this.filtered = filtered;
        }

        GeoPoint get() { return p; }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow || p == null) return;
            Projection pj = mv.getProjection();
            pj.toPixels(p, a);
            if (accM > 0) {
                pj.toPixels(p.destinationPoint(accM, 90), b);
                float r = Math.abs(b.x - a.x);
                if (r > 8 * d) {
                    c.drawCircle(a.x, a.y, r, fill);
                    c.drawCircle(a.x, a.y, r, ring);
                }
            }
            if (!Float.isNaN(bearing)) {
                c.save();
                c.rotate(bearing, a.x, a.y);
                arrow.reset();
                arrow.moveTo(a.x, a.y - 19 * d);
                arrow.lineTo(a.x - 7 * d, a.y - 8 * d);
                arrow.lineTo(a.x + 7 * d, a.y - 8 * d);
                arrow.close();
                c.drawPath(arrow, dot);
                c.restore();
            }
            c.drawCircle(a.x, a.y, 9 * d, white);
            dot.setColor(filtered ? 0xFF1E88E5 : 0xFF78909C);
            c.drawCircle(a.x, a.y, 6.5f * d, dot);
            dot.setColor(0xFF1E88E5);
        }
    }

    /** Start (green) and finish (red) pins for a saved track. */
    static final class Ends extends Overlay {
        private GeoPoint s, e;
        private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint green = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint red = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Point pt = new Point();
        private final float d;

        Ends(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            white.setColor(0xFFFFFFFF);
            white.setShadowLayer(3 * d, 0, d, 0x55000000);
            green.setColor(0xFF2E7D32);
            red.setColor(0xFFC62828);
        }

        void set(GeoPoint s, GeoPoint e) { this.s = s; this.e = e; }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow) return;
            Projection pj = mv.getProjection();
            if (e != null) pin(c, pj, e, red);
            if (s != null) pin(c, pj, s, green);
        }

        private void pin(Canvas c, Projection pj, GeoPoint g, Paint p) {
            pj.toPixels(g, pt);
            c.drawCircle(pt.x, pt.y, 9 * d, white);
            c.drawCircle(pt.x, pt.y, 6.5f * d, p);
        }
    }
}

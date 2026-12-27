package com.masar.tracker;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Point;
import android.location.Location;

import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.Projection;
import org.osmdroid.views.overlay.Overlay;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Saved spots (camp, car, meeting point) and "navigate back" math. Works fully offline. */
final class Waypoints {

    static final class Wp {
        long id;        // creation time, UTC ms
        double lat, lon;
        String name;
    }

    private static File file(Context c) { return new File(c.getFilesDir(), "waypoints.tsv"); }

    static List<Wp> load(Context c) {
        ArrayList<Wp> out = new ArrayList<>();
        File f = file(c);
        if (!f.exists()) return out;
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                String[] p = line.split("\t", 4);
                if (p.length < 4) continue;
                try {
                    Wp w = new Wp();
                    w.id = Long.parseLong(p[0]);
                    w.lat = Double.parseDouble(p[1]);
                    w.lon = Double.parseDouble(p[2]);
                    w.name = p[3];
                    out.add(w);
                } catch (NumberFormatException ignored) { }
            }
        } catch (IOException ignored) { }
        return out;
    }

    static void save(Context c, List<Wp> list) {
        try (Writer w = new OutputStreamWriter(new FileOutputStream(file(c)), StandardCharsets.UTF_8)) {
            for (Wp p : list)
                w.write(String.format(Locale.US, "%d\t%.7f\t%.7f\t%s\n", p.id, p.lat, p.lon, p.name.replace('\t', ' ').replace('\n', ' ')));
        } catch (IOException ignored) { }
    }

    static Wp add(Context c, String name, double lat, double lon) {
        List<Wp> l = load(c);
        Wp w = new Wp();
        w.id = System.currentTimeMillis();
        w.lat = lat;
        w.lon = lon;
        w.name = name;
        l.add(w);
        save(c, l);
        return w;
    }

    static Wp find(List<Wp> l, long id) {
        for (Wp w : l) if (w.id == id) return w;
        return null;
    }

    /** {distance m, initial bearing deg 0..360} */
    static double[] distBearing(double lat1, double lon1, double lat2, double lon2) {
        float[] r = new float[2];
        Location.distanceBetween(lat1, lon1, lat2, lon2, r);
        return new double[]{r[0], (r[1] + 360) % 360};
    }

    static String compass(double deg) {
        String[] n = {"N", "NE", "E", "SE", "S", "SW", "W", "NW"};
        return n[(int) Math.round(((deg % 360) + 360) % 360 / 45.0) % 8];
    }

    /** Draws saved spots and a dashed line from you to the current target. */
    static final class Layer extends Overlay {
        private List<Wp> list = new ArrayList<>();
        private GeoPoint me, target;
        private final Paint pin = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint halo = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Point a = new Point(), b = new Point();
        private final Path diamond = new Path();
        private final float d;

        Layer(Context c) {
            d = c.getResources().getDisplayMetrics().density;
            pin.setColor(0xFF7B1FA2);
            white.setColor(0xFFFFFFFF);
            white.setShadowLayer(3 * d, 0, d, 0x55000000);
            text.setColor(0xFF4A148C);
            text.setTextSize(13 * d);
            text.setFakeBoldText(true);
            halo.set(text);
            halo.setColor(0xFFFFFFFF);
            halo.setStyle(Paint.Style.STROKE);
            halo.setStrokeWidth(3.5f * d);
            dash.setColor(0xCC7B1FA2);
            dash.setStyle(Paint.Style.STROKE);
            dash.setStrokeWidth(3 * d);
            dash.setPathEffect(new DashPathEffect(new float[]{10 * d, 8 * d}, 0));
        }

        void set(List<Wp> l, GeoPoint me, GeoPoint target) {
            list = l;
            this.me = me;
            this.target = target;
        }

        @Override
        public void draw(Canvas c, MapView mv, boolean shadow) {
            if (shadow) return;
            Projection pj = mv.getProjection();
            if (me != null && target != null) {
                pj.toPixels(me, a);
                pj.toPixels(target, b);
                c.drawLine(a.x, a.y, b.x, b.y, dash);
            }
            for (Wp w : list) {
                pj.toPixels(new GeoPoint(w.lat, w.lon), a);
                float r = 10 * d;
                diamond.reset();
                diamond.moveTo(a.x, a.y - r);
                diamond.lineTo(a.x + r, a.y);
                diamond.lineTo(a.x, a.y + r);
                diamond.lineTo(a.x - r, a.y);
                diamond.close();
                c.drawPath(diamond, white);
                c.save();
                c.scale(0.7f, 0.7f, a.x, a.y);
                c.drawPath(diamond, pin);
                c.restore();
                c.drawText(w.name, a.x + 13 * d, a.y + 5 * d, halo);
                c.drawText(w.name, a.x + 13 * d, a.y + 5 * d, text);
            }
        }
    }
}

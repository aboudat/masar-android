package com.masar.tracker;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import org.junit.Test;
import org.w3c.dom.Document;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import javax.xml.parsers.DocumentBuilderFactory;

public class RobustnessTest {
    static final double LAT0 = 24.80, LON0 = 46.40, KY = 111319.49, KX = Math.cos(Math.toRadians(LAT0)) * KY; // west of Riyadh

    static Fix fix(long tMs, double x, double y, float acc) {
        Fix f = new Fix();
        f.t = tMs; f.acc = acc;
        f.lat = LAT0 + y / KY; f.lon = LON0 + x / KX;
        return f;
    }

    /** 30 min parked at camp. Phone gives NO Doppler speed (some cheap chipsets / power-save). */
    @Test
    public void campStopWithoutDoppler() {
        Random rnd = new Random(1);
        ArrayList<Fix> fx = new ArrayList<>();
        double ex = 0, ey = 0;
        for (int t = 0; t < 1800; t++) {
            ex = 0.95 * ex + rnd.nextGaussian() * 1.2;
            ey = 0.95 * ey + rnd.nextGaussian() * 1.2;
            fx.add(fix(t * 1000L, ex, ey, 8f));
        }
        for (Profile p : Profile.values()) {
            TrackProcessor.Result r = TrackProcessor.process(fx, p, 25f);
            int pts = 0; for (TrackProcessor.Line l : r.lines) pts += l.pts.size();
            System.out.printf("parked 30 min, no Doppler, %-6s: drawn %d pts, phantom distance %.0f m, moving %.0f s%n", p, pts, r.distance, r.movingSec);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        assertTrue("phantom distance " + r.distance, r.distance < 60);
    }

    /** Same, but with Doppler (normal phones): should be essentially zero. */
    @Test
    public void campStopWithDoppler() {
        Random rnd = new Random(2);
        ArrayList<Fix> fx = new ArrayList<>();
        double ex = 0, ey = 0;
        for (int t = 0; t < 1800; t++) {
            ex = 0.95 * ex + rnd.nextGaussian() * 1.2;
            ey = 0.95 * ey + rnd.nextGaussian() * 1.2;
            Fix f = fix(t * 1000L, ex, ey, 8f);
            f.speed = (float) Math.abs(rnd.nextGaussian() * 0.1);
            fx.add(f);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        System.out.printf("parked 30 min, with Doppler: phantom distance %.0f m, moving %.0f s%n", r.distance, r.movingSec);
        assertTrue(r.distance < 15);
    }

    /** Drive, lose GPS for 2.5 min (phone in glovebox / overheated), come back 1.5 km away. */
    @Test
    public void signalGap() {
        ArrayList<Fix> fx = new ArrayList<>();
        Random rnd = new Random(4);
        for (int t = 0; t < 600; t++) {
            if (t >= 200 && t < 350) continue;
            Fix f = fix(t * 1000L, 10.0 * t + rnd.nextGaussian() * 2, rnd.nextGaussian() * 2, 4f);
            f.speed = 10f; f.bearing = 90f; f.sacc = 0.3f; f.bacc = 3f;
            fx.add(f);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        System.out.printf("2.5 min gap: accepted %d/%d, dist %.0f m (truth 5990)%n", r.accepted, fx.size(), r.distance);
        assertEquals(fx.size(), r.accepted);
        assertTrue(Math.abs(r.distance - 5990) < 60);
    }

    /** Pause/resume: segments must not be joined, time must exclude the pause. */
    @Test
    public void pauseResume() {
        ArrayList<Fix> fx = new ArrayList<>();
        for (int t = 0; t < 100; t++) { Fix f = fix(t * 1000L, 2.0 * t, 0, 4f); f.seg = 0; fx.add(f); }
        for (int t = 0; t < 100; t++) { Fix f = fix(1_000_000L + t * 1000L, 1000 + 2.0 * t, 0, 4f); f.seg = 1; fx.add(f); }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.WALK, 25f);
        System.out.printf("pause/resume: lines %d, dist %.0f m (truth 396), total %.0f s (truth 198)%n", r.lines.size(), r.distance, r.totalSec);
        assertEquals(2, r.lines.size());
        assertTrue(Math.abs(r.distance - 396) < 20);
        assertEquals(198, r.totalSec, 0.5);
        assertEquals(198_000, Recorder.segmentSpanMs(fx));
    }

    /** Duplicate timestamps and out-of-order fixes some chipsets emit. */
    @Test
    public void duplicates() {
        ArrayList<Fix> fx = new ArrayList<>();
        for (int t = 0; t < 50; t++) {
            fx.add(fix(t * 1000L, t * 1.4, 0, 4f));
            if (t % 10 == 5) fx.add(fix(t * 1000L, t * 1.4 + 3, 0, 4f));
            if (t % 10 == 7) fx.add(fix((t - 3) * 1000L, 0, 0, 4f));
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.WALK, 25f);
        int dup = 0; for (byte b : r.status) if (b == TrackProcessor.DUP) dup++;
        System.out.printf("duplicates: dup-rejected %d (injected 10), dist %.0f m (truth ~69)%n", dup, r.distance);
        assertEquals(10, dup);
    }

    /** 10 hours at 1 Hz: the live re-smoothing must stay fast. */
    @Test
    public void performanceTenHours() {
        ArrayList<Fix> fx = new ArrayList<>();
        Random rnd = new Random(9);
        double x = 0, y = 0, hd = 0;
        for (int t = 0; t < 36000; t++) {
            hd += rnd.nextGaussian() * 5;
            x += 8 * Math.sin(Math.toRadians(hd)); y += 8 * Math.cos(Math.toRadians(hd));
            Fix f = fix(t * 1000L, x + rnd.nextGaussian() * 3, y + rnd.nextGaussian() * 3, 4f);
            f.speed = 8f; f.bearing = (float) ((hd % 360 + 360) % 360); f.alt = 600 + rnd.nextGaussian() * 3;
            fx.add(f);
        }
        TrackProcessor.process(fx, Profile.DUNES, 25f); // warm-up JIT
        long t0 = System.nanoTime();
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        double ms = (System.nanoTime() - t0) / 1e6;
        int pts = 0; for (TrackProcessor.Line l : r.lines) pts += l.pts.size();
        System.out.printf("10 h track: %d fixes processed in %.0f ms on desktop JVM, %d drawn points, %.1f km%n", fx.size(), ms, pts, r.distance / 1000);
        assertTrue(ms < 1500);
    }

    @Test
    public void csvRoundTrip() {
        Fix f = fix(1234567L, 12.3, -45.6, 3.5f);
        f.seg = 2; f.alt = 612.3; f.speed = 7.25f; f.sats = 14; // vacc, sacc, bearing, bacc stay NaN
        Fix g = Fix.parse(f.toCsv());
        assertEquals(f.t, g.t);
        assertEquals(f.seg, g.seg);
        assertEquals(f.lat, g.lat, 1e-7);
        assertEquals(f.lon, g.lon, 1e-7);
        assertEquals(f.alt, g.alt, 0.05);
        assertEquals(14, g.sats);
        assertTrue(Float.isNaN(g.bearing) && Float.isNaN(g.vacc));
        assertEquals(null, Fix.parse("garbage,line"));
    }

    @Test
    public void gpxIsValid() throws Exception {
        File dir = Files.createTempDirectory("masar").toFile();
        Context c = new ContextWrapper(null) {
            @Override public File getCacheDir() { return dir; }
            @Override public File getFilesDir() { return dir; }
        };
        Waypoints.Wp w = Waypoints.add(c, "Camp <dunes> & \"tea\"", LAT0, LON0);
        List<Fix> fx = new ArrayList<>();
        for (int t = 0; t < 120; t++) {
            Fix f = fix(w.id + t * 1000L, t * 5.0, 0, t == 60 ? 90f : 4f);
            f.alt = 600 + t * 0.1; f.seg = t < 60 ? 0 : 1;
            fx.add(f);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        for (boolean raw : new boolean[]{false, true}) {
            File g = TrackStore.writeGpx(c, "Dunes · test/<1>", r, fx, raw);
            Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(g);
            int trkpt = doc.getElementsByTagName("trkpt").getLength();
            int seg = doc.getElementsByTagName("trkseg").getLength();
            int wpt = doc.getElementsByTagName("wpt").getLength();
            System.out.printf("GPX %s: file '%s', %d trkpt, %d trkseg, %d wpt, wpt name '%s'%n", raw ? "raw" : "clean", g.getName(), trkpt, seg, wpt,
                    doc.getElementsByTagName("wpt").item(0).getTextContent().replaceAll("^.*Z", ""));
            assertEquals(2, seg);
            assertEquals(1, wpt);
            if (raw) assertEquals(120, trkpt);
        }
    }

    /** Parked 1 h with engine/AC running: barometer jitter + door slams must not invent climb. */
    @Test
    public void parkedBarometerNoise() {
        Random rnd = new Random(8);
        ArrayList<Fix> fx = new ArrayList<>();
        for (int t = 0; t < 3600; t++) {
            Fix f = fix(t * 1000L, rnd.nextGaussian() * 3, rnd.nextGaussian() * 3, 5f);
            f.speed = (float) Math.abs(rnd.nextGaussian() * 0.1);
            double p = 945.0 + rnd.nextGaussian() * 0.03 + 0.04 * Math.sin(t / 7.0) + 0.5 * t / 3600.0;
            if (t % 600 < 3) p += 0.12;  // door open/close pressure pulse
            f.press = (float) p;
            fx.add(f);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        System.out.printf("parked 1 h, barometer noise: phantom climb %.1f m, descent %.1f m (weather drift alone = 4.4 m down)%n", r.gain, r.loss);
        assertTrue(r.gain < 5);
    }
}

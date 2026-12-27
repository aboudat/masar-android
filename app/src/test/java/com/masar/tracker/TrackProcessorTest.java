package com.masar.tracker;

import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.osmdroid.util.GeoPoint;

import java.util.ArrayList;
import java.util.Random;

public class TrackProcessorTest {
    static final double LAT0 = 31.95, LON0 = 35.93, KY = 111319.49, KX = Math.cos(Math.toRadians(LAT0)) * KY;

    /** Truth: walk east 300 s @1.4 m/s, stand 120 s, walk north 300 s, climbing 30 m. */
    static double[] truth(double t) {
        if (t < 300) return new double[]{1.4 * t, 0, 1.4, 0, 800 + 0.05 * t};
        if (t < 420) return new double[]{420, 0, 0, 0, 815};
        double s = t - 420;
        return new double[]{420, 1.4 * s, 0, 1.4, 815 + 0.05 * s};
    }

    @Test
    public void cleansNoisyHike() {
        Random rnd = new Random(7);
        ArrayList<Fix> fx = new ArrayList<>();
        double ex = 0, ey = 0, ez = 0;
        int injectedJumps = 0, injectedBad = 0;
        double rawDist = 0, px = Double.NaN, py = 0, rawSq = 0; int rawN = 0;
        for (int t = 0; t < 720; t++) {
            double[] tr = truth(t);
            ex = 0.92 * ex + rnd.nextGaussian() * 1.6;   // correlated (AR1) error, sigma ~4 m
            ey = 0.92 * ey + rnd.nextGaussian() * 1.6;
            ez = 0.95 * ez + rnd.nextGaussian() * 1.5;
            Fix f = new Fix();
            f.t = 1_700_000_000_000L + t * 1000L;
            double x = tr[0] + ex, y = tr[1] + ey;
            f.acc = 5f;
            if (t % 61 == 30) { x += 70; y -= 40; injectedJumps++; f.acc = 8f; }      // multipath, lying accuracy
            if (t % 97 == 50) { x -= 45; f.acc = 55f; injectedBad++; }                 // honest bad fix
            f.lat = LAT0 + y / KY; f.lon = LON0 + x / KX;
            f.alt = tr[4] + ez; f.vacc = 6f;
            double v = Math.hypot(tr[2], tr[3]);
            f.speed = (float) Math.max(0, v + rnd.nextGaussian() * 0.15);
            f.sacc = 0.3f;
            f.bearing = (float) ((Math.toDegrees(Math.atan2(tr[2], tr[3])) + rnd.nextGaussian() * 5 + 360) % 360);
            f.bacc = 8f;
            fx.add(f);
            if (f.acc <= 25) {
                if (!Double.isNaN(px)) rawDist += Math.hypot(x - px, y - py);
                px = x; py = y;
                rawSq += Math.pow(x - tr[0], 2) + Math.pow(y - tr[1], 2); rawN++;
            }
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.WALK, 25f);

        double sq = 0; int n = 0, stillPts = 0;
        TrackProcessor.Line ln = r.lines.get(0);
        for (int i = 0; i < ln.pts.size(); i++) {
            GeoPoint g = ln.pts.get(i);
            double t = (ln.times.get(i) - 1_700_000_000_000L) / 1000.0;
            double[] tr = truth(t);
            double x = (g.getLongitude() - LON0) * KX, y = (g.getLatitude() - LAT0) * KY;
            sq += Math.pow(x - tr[0], 2) + Math.pow(y - tr[1], 2); n++;
            if (t > 305 && t < 415) stillPts++;
        }
        double rawRms = Math.sqrt(rawSq / rawN), rms = Math.sqrt(sq / n);
        int jumps = 0, bad = 0;
        for (byte s : r.status) { if (s == TrackProcessor.JUMP) jumps++; if (s == TrackProcessor.BAD_ACC) bad++; }
        System.out.printf("truth dist 840 m | raw dist %.0f m | cleaned dist %.0f m%n", rawDist, r.distance);
        System.out.printf("raw RMS err %.2f m | cleaned RMS err %.2f m%n", rawRms, rms);
        System.out.printf("jumps injected %d rejected %d | bad-acc injected %d rejected %d%n", injectedJumps, jumps, injectedBad, bad);
        System.out.printf("points drawn while standing 2 min: %d | climb %.0f m (truth 30) | moving %.0f s (truth 600) | total %.0f s%n",
                stillPts, r.gain, r.movingSec, r.totalSec);

        assertTrue(rms < rawRms * 0.75);
        assertTrue(Math.abs(r.distance - 840) < 40);
        assertTrue(jumps >= injectedJumps);
        assertTrue(bad == injectedBad);
        assertTrue(stillPts <= 6);
        assertTrue(Math.abs(r.gain - 30) <= 20); // GPS-only altitude; barometer fusion is a v1.1 item
        assertTrue(Math.abs(r.movingSec - 600) < 40);
    }

    @Test
    public void recoversFromBadFirstFix() {
        ArrayList<Fix> fx = new ArrayList<>();
        Random rnd = new Random(3);
        for (int t = 0; t < 60; t++) {
            Fix f = new Fix();
            f.t = t * 1000L;
            double x = 1.4 * t + rnd.nextGaussian() * 3, y = rnd.nextGaussian() * 3;
            if (t == 0) { x += 300; }                 // first fix is 300 m off but claims ±4 m
            f.acc = 4f;
            f.lat = LAT0 + y / KY; f.lon = LON0 + x / KX;
            fx.add(f);
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.WALK, 25f);
        System.out.printf("bad-first-fix: status[0]=%d accepted=%d dist=%.0f m (truth ~83)%n", r.status[0], r.accepted, r.distance);
        assertTrue(r.status[0] != TrackProcessor.OK);
        assertTrue(Math.abs(r.distance - 83) < 25);
    }

    /** 4x4 on a trail: crawl, accelerate to 15 m/s, hairpin switchbacks (radius 12 m). */
    static ArrayList<double[]> offroadTruth() {
        ArrayList<double[]> out = new ArrayList<>(); // x, y, vx, vy per second
        double x = 0, y = 0, hd = 0; // heading deg
        for (int t = 0; t < 600; t++) {
            double v; double turn = 0;
            int ph = t % 150;
            if (ph < 30) v = 1.0;                  // rock crawl
            else if (ph < 80) v = Math.min(15, 1 + (ph - 30) * 0.6); // accelerate on gravel
            else if (ph < 110) { v = 4.0; turn = 6.0; } // hairpin: 180 deg in 30 s at 4 m/s (r ~ 38 m)... tighten below
            else v = 8.0;
            if (ph >= 95 && ph < 110) turn = 12.0;  // sharper part of the hairpin
            hd += turn;
            double vx = v * Math.sin(Math.toRadians(hd)), vy = v * Math.cos(Math.toRadians(hd));
            out.add(new double[]{x, y, vx, vy});
            x += vx; y += vy;
        }
        return out;
    }

    static ArrayList<Fix> noisy(ArrayList<double[]> tr, long seed) {
        Random rnd = new Random(seed);
        ArrayList<Fix> fx = new ArrayList<>();
        double ex = 0, ey = 0;
        for (int t = 0; t < tr.size(); t++) {
            double[] s = tr.get(t);
            ex = 0.9 * ex + rnd.nextGaussian() * 1.3;
            ey = 0.9 * ey + rnd.nextGaussian() * 1.3;
            Fix f = new Fix();
            f.t = t * 1000L;
            f.acc = 4.5f;
            double x = s[0] + ex, y = s[1] + ey;
            if (t % 45 == 20) { x += 55; f.acc = 7f; }  // multipath off a canyon wall
            f.lat = LAT0 + y / KY; f.lon = LON0 + x / KX;
            double v = Math.hypot(s[2], s[3]);
            f.speed = (float) Math.max(0, v + rnd.nextGaussian() * 0.15);
            f.sacc = 0.3f;
            f.bearing = (float) ((Math.toDegrees(Math.atan2(s[2], s[3])) + rnd.nextGaussian() * 3 + 360) % 360);
            f.bacc = 5f;
            fx.add(f);
        }
        return fx;
    }

    static double[] score(ArrayList<double[]> tr, TrackProcessor.Result r) {
        double sq = 0, worst = 0; int n = 0;
        for (TrackProcessor.Line ln : r.lines) for (int i = 0; i < ln.pts.size(); i++) {
            int t = (int) (ln.times.get(i) / 1000);
            double[] s = tr.get(t);
            double x = (ln.pts.get(i).getLongitude() - LON0) * KX, y = (ln.pts.get(i).getLatitude() - LAT0) * KY;
            double e = Math.hypot(x - s[0], y - s[1]);
            sq += e * e; n++; worst = Math.max(worst, e);
        }
        double truthDist = 0;
        for (int i = 1; i < tr.size(); i++) truthDist += Math.hypot(tr.get(i)[0] - tr.get(i - 1)[0], tr.get(i)[1] - tr.get(i - 1)[1]);
        return new double[]{Math.sqrt(sq / n), worst, truthDist};
    }

    @Test
    public void offroadSwitchbacks() {
        ArrayList<double[]> tr = offroadTruth();
        ArrayList<Fix> fx = noisy(tr, 11);
        for (Profile p : new Profile[]{Profile.DUNES, Profile.WALK, Profile.DRIVE}) {
            TrackProcessor.Result r = TrackProcessor.process(fx, p, 25f);
            double[] s = score(tr, r);
            int jumps = 0; for (byte b : r.status) if (b == TrackProcessor.JUMP) jumps++;
            System.out.printf("offroad data, %-8s profile: RMS %.2f m, worst %.1f m, dist %.0f/%.0f m, jumps rejected %d (injected 14), max %.0f km/h%n",
                    p.name(), s[0], s[1], r.distance, s[2], jumps, r.maxSpeed * 3.6);
            if (p == Profile.DUNES) {
                assertTrue(s[0] < 3.5);
                assertTrue(s[1] < 12);
                assertTrue(Math.abs(r.distance - s[2]) / s[2] < 0.03);
                assertTrue(jumps >= 12 && jumps <= 18);
            }
        }
    }

    @Test
    public void duneClimbs() {
        // 10 m/s across dunes: altitude swings 40 m every 40 s, weaving heading.
        Random rnd = new Random(5);
        ArrayList<Fix> fx = new ArrayList<>();
        double x = 0, y = 0, ez = 0, truthGain = 0, prevAlt = 600;
        for (int t = 0; t < 400; t++) {
            double hd = 40 * Math.sin(t / 15.0);
            double alt = 600 + 20 * Math.sin(2 * Math.PI * t / 40.0);
            if (alt > prevAlt) truthGain += alt - prevAlt;
            prevAlt = alt;
            ez = 0.9 * ez + rnd.nextGaussian() * 1.0;
            Fix f = new Fix();
            f.t = t * 1000L; f.acc = 3f;
            f.lat = LAT0 + (y + rnd.nextGaussian() * 2) / KY; f.lon = LON0 + (x + rnd.nextGaussian() * 2) / KX;
            f.alt = alt + ez; f.vacc = 4f;
            f.speed = 10f; f.sacc = 0.3f; f.bearing = (float) ((hd + 360) % 360); f.bacc = 4f;
            fx.add(f);
            x += 10 * Math.sin(Math.toRadians(hd)); y += 10 * Math.cos(Math.toRadians(hd));
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        TrackProcessor.Result w = TrackProcessor.process(fx, Profile.WALK, 25f);
        System.out.printf("dunes: climb truth %.0f m | DUNES profile %.0f m | WALK profile %.0f m | max alt %.0f (truth 620)%n",
                truthGain, r.gain, w.gain, r.maxAlt);
        assertTrue(Math.abs(r.gain - truthGain) / truthGain < 0.2);
    }

    @Test
    public void duneClimbsWithBarometer() {
        Random rnd = new Random(5);
        ArrayList<Fix> fx = new ArrayList<>();
        double x = 0, y = 0, ez = 0, truthGain = 0, prevAlt = 600;
        for (int t = 0; t < 400; t++) {
            double hd = 40 * Math.sin(t / 15.0);
            double alt = 600 + 20 * Math.sin(2 * Math.PI * t / 40.0);
            if (alt > prevAlt) truthGain += alt - prevAlt;
            prevAlt = alt;
            ez = 0.9 * ez + rnd.nextGaussian() * 1.0;
            Fix f = new Fix();
            f.t = t * 1000L; f.acc = 3f;
            f.lat = LAT0 + (y + rnd.nextGaussian() * 2) / KY; f.lon = LON0 + (x + rnd.nextGaussian() * 2) / KX;
            f.alt = alt + ez; f.vacc = 4f;
            f.speed = 10f; f.sacc = 0.3f; f.bearing = (float) ((hd + 360) % 360); f.bacc = 4f;
            double p = 1013.25 * Math.pow(1 - alt / 44330.0, 5.255);
            p += rnd.nextGaussian() * 0.03 + 0.04 * Math.sin(t / 7.0); // sensor jitter + AC fan
            p += 0.3 * t / 3600.0;                    // weather drift
            if (t > 200) p += 0.15;                   // window opened: ~1.2 m pressure step
            f.press = (float) p;
            fx.add(f);
            x += 10 * Math.sin(Math.toRadians(hd)); y += 10 * Math.cos(Math.toRadians(hd));
        }
        TrackProcessor.Result r = TrackProcessor.process(fx, Profile.DUNES, 25f);
        System.out.printf("dunes + barometer: climb truth %.0f m | measured %.0f m (baro=%b), descent %.0f m%n", truthGain, r.gain, r.baroClimb, r.loss);
        assertTrue(r.baroClimb);
        assertTrue(Math.abs(r.gain - truthGain) / truthGain < 0.08);
    }
}

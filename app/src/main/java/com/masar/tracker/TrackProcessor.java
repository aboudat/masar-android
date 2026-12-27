package com.masar.tracker;

import org.osmdroid.util.GeoPoint;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns raw GNSS fixes into the best estimate of the path actually walked.
 *
 * Pipeline (re-run over the whole track every time a fix arrives, so earlier
 * parts of the path are corrected as new evidence comes in):
 *  1. Hard rejects: no accuracy, accuracy worse than the user's limit, duplicate/backwards time.
 *  2. Forward Kalman filter, constant-velocity model, x/y in a local metric plane
 *     plus altitude. Measurement noise comes from each fix's own reported accuracy,
 *     so a ±3 m fix pulls hard and a ±20 m fix barely nudges.
 *  3. Doppler velocity: the chip's speed+bearing is far more precise than
 *     position differences, so it is fed in as a velocity measurement.
 *     Doppler speed ~0 => zero-velocity update (stops drift "stars" at rest).
 *  4. Outlier gate: a fix whose innovation is statistically impossible
 *     (Mahalanobis d^2 > 16, ~4 sigma) is rejected as a multipath jump.
 *     If the filter keeps rejecting for 5+ fixes over 4+ s, the filter was the
 *     one that was wrong: it restarts at the current fix.
 *  5. Rauch-Tung-Striebel backward smoother: every point is re-estimated using
 *     the fixes that came AFTER it too ("fix the path on best knowledge").
 *  6. Thinning: a point is drawn only after moving minStep metres, so standing
 *     still never draws a scribble.
 */
final class TrackProcessor {

    static final byte OK = 0, BAD_ACC = 1, JUMP = 2, DUP = 3;
    private static final double GATE = 16.0;
    private static final long NEW_BLOCK_GAP_MS = 300_000;
    private static final double M_PER_DEG = 111319.49;
    private static final double Q_ALT = 0.01;

    static final class Line {
        final int seg;
        final ArrayList<GeoPoint> pts = new ArrayList<>();
        final ArrayList<Long> times = new ArrayList<>();
        final ArrayList<Double> alts = new ArrayList<>(); // NaN = unknown
        Line(int seg) { this.seg = seg; }
    }

    static final class Result {
        final ArrayList<Line> lines = new ArrayList<>();
        byte[] status = new byte[0];
        double[] rawLat = new double[0], rawLon = new double[0];
        int accepted, rejected;
        double distance, gain, loss, maxSpeed, movingSec, totalSec;
        boolean hasCurrent, stationary;
        double curLat, curLon, curSpeed, curBearing, curSigma, curAlt = Double.NaN;
        long curTime;
        double minAlt = Double.NaN, maxAlt = Double.NaN;
        boolean baroClimb;      // climb/descent measured by the barometer instead of GPS
        boolean[] moving = new boolean[0]; // per fix: accepted and not inside a detected stop

        double avgMovingSpeed() { return movingSec > 0 ? distance / movingSec : 0; }
    }

    /** One axis of a constant-velocity Kalman filter: position p, velocity v, covariance P. */
    static final class Axis {
        double p, v, P00, P01, P11;

        Axis copy() {
            Axis a = new Axis();
            a.p = p; a.v = v; a.P00 = P00; a.P01 = P01; a.P11 = P11;
            return a;
        }

        void init(double pos, double vel, double varP, double varV) {
            p = pos; v = vel; P00 = varP; P01 = 0; P11 = varV;
        }

        void predict(double dt, double q) {
            p += v * dt;
            double n00 = P00 + 2 * dt * P01 + dt * dt * P11 + q * dt * dt * dt / 3.0;
            double n01 = P01 + dt * P11 + q * dt * dt / 2.0;
            double n11 = P11 + q * dt;
            P00 = n00; P01 = n01; P11 = n11;
        }

        void updatePos(double z, double r) {
            double s = P00 + r;
            double k0 = P00 / s, k1 = P01 / s;
            double y = z - p;
            p += k0 * y;
            v += k1 * y;
            double n00 = (1 - k0) * P00;
            double n01 = (1 - k0) * P01;
            double n11 = P11 - k1 * P01;
            P00 = n00; P01 = n01; P11 = n11;
        }

        void updateVel(double z, double r) {
            double s = P11 + r;
            double k0 = P01 / s, k1 = P11 / s;
            double y = z - v;
            p += k0 * y;
            v += k1 * y;
            double n00 = P00 - k0 * P01;
            double n01 = P01 - k0 * P11;
            double n11 = P11 - k1 * P11;
            P00 = n00; P01 = n01; P11 = n11;
        }
    }

    private static final class Step {
        long t;
        double dt;
        int fix;
        boolean still;
        float acc;
        final Axis[] pred = new Axis[3];
        final Axis[] filt = new Axis[3];
        final Axis[] sm = new Axis[3];
    }

    private static final class Block {
        final ArrayList<Step> steps = new ArrayList<>();
        Axis x, y, z;
        long lastT;
    }

    static Result process(List<Fix> fixes, Profile pr, float maxAcc) {
        Result r = new Result();
        int n = fixes.size();
        r.status = new byte[n];
        r.rawLat = new double[n];
        r.rawLon = new double[n];
        r.moving = new boolean[n];
        if (n == 0) return r;
        for (int i = 0; i < n; i++) {
            r.rawLat[i] = fixes.get(i).lat;
            r.rawLon[i] = fixes.get(i).lon;
        }
        Fix o = fixes.get(0);
        final double lat0 = o.lat, lon0 = o.lon;
        final double kx = Math.cos(Math.toRadians(lat0)) * M_PER_DEG, ky = M_PER_DEG;
        Step last = null;
        boolean endsStill = false;
        double anchorLat = 0, anchorLon = 0;

        int i = 0;
        while (i < n) {
            int seg = fixes.get(i).seg;
            int j = i;
            while (j < n && fixes.get(j).seg == seg) j++;
            r.totalSec += Math.max(0, (fixes.get(j - 1).t - fixes.get(i).t) / 1000.0);

            ArrayList<Block> blocks = filterSegment(fixes, i, j, pr, maxAcc, r.status, lat0, lon0, kx, ky);
            Line line = new Line(seg);
            double lx = Double.NaN, ly = Double.NaN;
            for (Block b : blocks) {
                if (b.steps.isEmpty()) continue;
                smooth(b.steps);
                int m = b.steps.size();
                // Stop detector: while stopped, GPS error wanders slowly (tens of metres
                // over half an hour). Lock the path to one anchor = mean of all fixes in
                // the stop, and only unlock after moving further than the noise allows.
                boolean still = false;
                double sx = 0, sy = 0, sz = 0;
                int sn = 0, szn = 0;
                long st0 = 0;
                for (int k = 0; k < m; k++) {
                    Step s = b.steps.get(k);
                    double x = s.sm[0].p, y = s.sm[1].p;
                    double alt = s.sm[2].P00 < 1e6 ? s.sm[2].p : Double.NaN;
                    double spd = Math.hypot(s.sm[0].v, s.sm[1].v);
                    if (still) {
                        double ax = sx / sn, ay = sy / sn;
                        double rExit = Math.max(2 * pr.minStep, 1.5 * s.acc);
                        if (!s.still && Math.hypot(x - ax, y - ay) > rExit) {
                            still = false;
                            double[] e = emit(line, r, lx, ly, ax, ay, szn > 0 ? sz / szn : Double.NaN, st0, true, pr, lat0, lon0, kx, ky);
                            lx = e[0]; ly = e[1];
                        }
                    } else if (s.still || spd < pr.stillSpeed) {
                        still = true;
                        sx = sy = sz = 0;
                        sn = szn = 0;
                        st0 = s.t;
                    }
                    last = s;
                    r.moving[s.fix] = !still;
                    if (still) {
                        sx += x; sy += y; sn++;
                        if (!Double.isNaN(alt)) { sz += alt; szn++; }
                        if (k == m - 1) {
                            double ax = sx / sn, ay = sy / sn;
                            double[] e = emit(line, r, lx, ly, ax, ay, szn > 0 ? sz / szn : Double.NaN, st0, true, pr, lat0, lon0, kx, ky);
                            lx = e[0]; ly = e[1];
                            anchorLat = lat0 + ay / ky;
                            anchorLon = lon0 + ax / kx;
                            endsStill = true;
                        }
                        continue;
                    }
                    endsStill = false;
                    if (k > 0) {
                        if (spd >= pr.movingSpeed && !s.still) r.movingSec += s.dt;
                        if (s.dt <= 5) r.maxSpeed = Math.max(r.maxSpeed, spd);
                    }
                    double[] e = emit(line, r, lx, ly, x, y, alt, s.t, k == m - 1, pr, lat0, lon0, kx, ky);
                    lx = e[0]; ly = e[1];
                }
            }
            if (!line.pts.isEmpty()) r.lines.add(line);
            i = j;
        }

        for (byte s : r.status) if (s == OK) r.accepted++; else r.rejected++;
        elevation(r, pr);
        baroClimb(fixes, r);

        if (last != null) {
            Axis x = last.filt[0], y = last.filt[1];
            r.hasCurrent = true;
            r.curTime = last.t;
            r.curLat = lat0 + y.p / ky;
            r.curLon = lon0 + x.p / kx;
            r.curSpeed = Math.hypot(x.v, y.v);
            r.curBearing = (Math.toDegrees(Math.atan2(x.v, y.v)) + 360) % 360;
            r.curSigma = Math.sqrt((x.P00 + y.P00) / 2.0) * 1.5;
            r.stationary = last.still || endsStill;
            if (endsStill) {
                r.curLat = anchorLat;
                r.curLon = anchorLon;
                r.curSpeed = 0;
            }
            if (last.filt[2].P00 < 1e6) r.curAlt = last.filt[2].p;
        }
        return r;
    }

    /** Append a drawn point if it is minStep away from the previous one (or forced). Returns the new last x,y. */
    private static double[] emit(Line line, Result r, double lx, double ly, double x, double y, double alt, long t,
                                 boolean force, Profile pr, double lat0, double lon0, double kx, double ky) {
        double d = Double.isNaN(lx) ? Double.MAX_VALUE : Math.hypot(x - lx, y - ly);
        if (d < pr.minStep && !force) return new double[]{lx, ly};
        if (d < 0.5 && !line.pts.isEmpty()) return new double[]{lx, ly};
        if (!Double.isNaN(lx)) r.distance += d;
        GeoPoint g = Double.isNaN(alt)
                ? new GeoPoint(lat0 + y / ky, lon0 + x / kx)
                : new GeoPoint(lat0 + y / ky, lon0 + x / kx, alt);
        line.pts.add(g);
        line.times.add(t);
        line.alts.add(alt);
        return new double[]{x, y};
    }

    private static ArrayList<Block> filterSegment(List<Fix> fixes, int from, int to, Profile pr, float maxAcc,
                                                  byte[] status, double lat0, double lon0, double kx, double ky) {
        ArrayList<Block> blocks = new ArrayList<>();
        Block cur = null;
        int rejectRun = 0;
        long rejectStart = 0;

        for (int k = from; k < to; k++) {
            Fix f = fixes.get(k);
            if (Float.isNaN(f.acc) || f.acc <= 0 || f.acc > maxAcc) { status[k] = BAD_ACC; continue; }
            if (cur != null && f.t <= cur.lastT) { status[k] = DUP; continue; }

            double mx = (f.lon - lon0) * kx, my = (f.lat - lat0) * ky;
            if (cur == null || f.t - cur.lastT > NEW_BLOCK_GAP_MS) {
                cur = newBlock(f, k, mx, my, pr);
                blocks.add(cur);
                status[k] = OK;
                rejectRun = 0;
                continue;
            }

            double dt = (f.t - cur.lastT) / 1000.0;
            Axis X = cur.x.copy(), Y = cur.y.copy(), Z = cur.z.copy();
            X.predict(dt, pr.q);
            Y.predict(dt, pr.q);
            Z.predict(dt, pr.qAlt);

            double sigma = posSigma(f), R = sigma * sigma;
            double ix = mx - X.p, iy = my - Y.p;
            double d2 = ix * ix / (X.P00 + R) + iy * iy / (Y.P00 + R);
            if (d2 > GATE) {
                status[k] = JUMP;
                if (rejectRun == 0) rejectStart = f.t;
                rejectRun++;
                if (rejectRun >= 5 && f.t - rejectStart >= 4000) {
                    // The filter, not the GPS, is wrong (e.g. a bad first fix). Restart here.
                    if (cur.steps.size() <= 2) {
                        for (Step s : cur.steps) status[s.fix] = JUMP;
                        blocks.remove(cur);
                    }
                    cur = newBlock(f, k, mx, my, pr);
                    blocks.add(cur);
                    status[k] = OK;
                    rejectRun = 0;
                }
                continue;
            }
            rejectRun = 0;
            status[k] = OK;

            Step s = new Step();
            s.t = f.t;
            s.dt = dt;
            s.fix = k;
            s.acc = f.acc;
            s.pred[0] = X.copy(); s.pred[1] = Y.copy(); s.pred[2] = Z.copy();

            X.updatePos(mx, R);
            Y.updatePos(my, R);
            if (!Float.isNaN(f.speed)) {
                if (f.speed < pr.stillSpeed) {
                    X.updateVel(0, 0.0625);
                    Y.updateVel(0, 0.0625);
                    s.still = true;
                } else if (f.speed >= 1.0 && !Float.isNaN(f.bearing)) {
                    double sv = Float.isNaN(f.sacc) ? 0.7 : Math.max(f.sacc, 0.2);
                    double sb = Math.toRadians(Float.isNaN(f.bacc) ? 15 : Math.max(f.bacc, 2));
                    double var = sv * sv + 0.5 * (f.speed * sb) * (f.speed * sb);
                    double b = Math.toRadians(f.bearing);
                    X.updateVel(f.speed * Math.sin(b), var);
                    Y.updateVel(f.speed * Math.cos(b), var);
                }
            }
            if (!Double.isNaN(f.alt)) {
                double sz = (!Float.isNaN(f.vacc) && f.vacc > 0) ? f.vacc : Math.max(f.acc * 1.5, 3);
                double iz = f.alt - Z.p;
                if (Z.P00 > 1e6 || iz * iz <= GATE * (Z.P00 + sz * sz)) Z.updatePos(f.alt, sz * sz);
            }
            s.filt[0] = X; s.filt[1] = Y; s.filt[2] = Z;
            cur.steps.add(s);
            cur.x = X; cur.y = Y; cur.z = Z;
            cur.lastT = f.t;
        }
        return blocks;
    }

    /** Android accuracy is a 68% radius; treat it as a per-axis sigma (deliberately
     *  conservative, because GNSS errors are correlated in time, not white). */
    private static double posSigma(Fix f) {
        return Math.max(f.acc, 2.0);
    }

    private static Block newBlock(Fix f, int k, double mx, double my, Profile pr) {
        Block b = new Block();
        double sigma = posSigma(f);
        double vx = 0, vy = 0, vvar = pr.initVelStd * pr.initVelStd;
        if (!Float.isNaN(f.speed) && !Float.isNaN(f.bearing) && f.speed >= 1.0) {
            double rad = Math.toRadians(f.bearing);
            vx = f.speed * Math.sin(rad);
            vy = f.speed * Math.cos(rad);
            vvar = 1.0;
        }
        b.x = new Axis(); b.x.init(mx, vx, sigma * sigma, vvar);
        b.y = new Axis(); b.y.init(my, vy, sigma * sigma, vvar);
        b.z = new Axis();
        if (Double.isNaN(f.alt)) b.z.init(0, 0, 1e8, 1);
        else {
            double sz = (!Float.isNaN(f.vacc) && f.vacc > 0) ? f.vacc : Math.max(f.acc * 1.5, 3);
            b.z.init(f.alt, 0, sz * sz, 0.25);
        }
        b.lastT = f.t;
        Step s = new Step();
        s.t = f.t;
        s.fix = k;
        s.acc = f.acc;
        for (int a = 0; a < 3; a++) {
            Axis ax = a == 0 ? b.x : a == 1 ? b.y : b.z;
            s.pred[a] = ax.copy();
            s.filt[a] = ax.copy();
        }
        b.steps.add(s);
        return b;
    }

    /** Rauch-Tung-Striebel fixed-interval smoother, independently per axis. */
    private static void smooth(ArrayList<Step> st) {
        int n = st.size();
        for (int a = 0; a < 3; a++) {
            st.get(n - 1).sm[a] = st.get(n - 1).filt[a].copy();
            for (int k = n - 2; k >= 0; k--) {
                Axis f = st.get(k).filt[a];
                Axis pN = st.get(k + 1).pred[a];
                Axis sN = st.get(k + 1).sm[a];
                double dt = st.get(k + 1).dt;
                double a00 = f.P00 + f.P01 * dt, a01 = f.P01, a10 = f.P01 + f.P11 * dt, a11 = f.P11;
                double det = pN.P00 * pN.P11 - pN.P01 * pN.P01;
                if (det <= 1e-12) { st.get(k).sm[a] = f.copy(); continue; }
                double i00 = pN.P11 / det, i01 = -pN.P01 / det, i11 = pN.P00 / det;
                double c00 = a00 * i00 + a01 * i01, c01 = a00 * i01 + a01 * i11;
                double c10 = a10 * i00 + a11 * i01, c11 = a10 * i01 + a11 * i11;
                double dp = sN.p - pN.p, dv = sN.v - pN.v;
                Axis s = new Axis();
                s.p = f.p + c00 * dp + c01 * dv;
                s.v = f.v + c10 * dp + c11 * dv;
                double e00 = sN.P00 - pN.P00, e01 = sN.P01 - pN.P01, e11 = sN.P11 - pN.P11;
                double t00 = c00 * e00 + c01 * e01, t01 = c00 * e01 + c01 * e11;
                double t10 = c10 * e00 + c11 * e01, t11 = c10 * e01 + c11 * e11;
                s.P00 = f.P00 + t00 * c00 + t01 * c01;
                s.P01 = f.P01 + t00 * c10 + t01 * c11;
                s.P11 = f.P11 + t10 * c10 + t11 * c11;
                st.get(k).sm[a] = s;
            }
        }
    }

    /** Climb/descent with a 5 m hysteresis so residual altitude noise doesn't add phantom metres. */
    /**
     * If the phone has a barometer, climb comes from pressure: ~0.3 m resolution, no
     * satellite geometry noise. Weather drift (~1 hPa / 3 h = 8 m) is far below climb rates.
     */
    private static void baroClimb(List<Fix> fixes, Result r) {
        int ok = 0, withP = 0;
        for (int i = 0; i < fixes.size(); i++) {
            if (r.status[i] != OK) continue;
            ok++;
            float p = fixes.get(i).press;
            if (!Float.isNaN(p) && p > 300 && p < 1100) withP++;
        }
        if (ok < 10 || withP < ok * 0.8) return;
        // 1 m: survives AC-fan and door pressure pulses while driving; per-peak loss is small.
        final double th = 1.0;
        double gain = 0, loss = 0, ref = Double.NaN, ema = Double.NaN;
        int seg = Integer.MIN_VALUE;
        for (int i = 0; i < fixes.size(); i++) {
            Fix f = fixes.get(i);
            if (r.status[i] != OK || Float.isNaN(f.press) || f.press <= 300 || f.press >= 1100) continue;
            // Only count while moving; restart the baseline after every stop so
            // pressure noise and weather drift during the stop never become "climb".
            if (!r.moving[i]) { ref = Double.NaN; ema = Double.NaN; continue; }
            if (f.seg != seg) { seg = f.seg; ref = Double.NaN; ema = Double.NaN; }
            double h = 44330.0 * (1 - Math.pow(f.press / 1013.25, 0.190295));
            ema = Double.isNaN(ema) ? h : ema + 0.5 * (h - ema);
            if (Double.isNaN(ref)) { ref = ema; continue; }
            if (ema - ref >= th) { gain += ema - ref; ref = ema; }
            else if (ref - ema >= th) { loss += ref - ema; ref = ema; }
        }
        r.gain = gain;
        r.loss = loss;
        r.baroClimb = true;
    }

    private static void elevation(Result r, Profile pr) {
        // Open desert sky gives cleaner altitude, and dunes reverse often: smaller threshold.
        final double th = pr == Profile.DUNES ? 3.0 : 5.0;
        for (Line ln : r.lines) {
            double ref = Double.NaN;
            for (double a : ln.alts) {
                if (Double.isNaN(a)) continue;
                r.minAlt = Double.isNaN(r.minAlt) ? a : Math.min(r.minAlt, a);
                r.maxAlt = Double.isNaN(r.maxAlt) ? a : Math.max(r.maxAlt, a);
                if (Double.isNaN(ref)) { ref = a; continue; }
                if (a - ref >= th) { r.gain += a - ref; ref = a; }
                else if (ref - a >= th) { r.loss += ref - a; ref = a; }
            }
        }
    }
}

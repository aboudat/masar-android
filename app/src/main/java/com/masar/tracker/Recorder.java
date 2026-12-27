package com.masar.tracker;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.GnssStatus;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Process-wide recording state. All methods run on the main thread. */
final class Recorder {
    enum State { IDLE, RECORDING, PAUSED }

    interface Listener { void onRecorderUpdate(); }

    private static Recorder inst;

    static Recorder get() {
        if (inst == null) inst = new Recorder();
        return inst;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ArrayList<Listener> listeners = new ArrayList<>();
    private final Set<String> holders = new HashSet<>();
    private LocationManager lm;

    State state = State.IDLE;
    final ArrayList<Fix> fixes = new ArrayList<>();
    int seg;
    Profile profile = Profile.WALK;
    float maxAcc = 25f;
    long startTime;
    private long accumMs, sinceElapsed;

    Location lastLoc;
    int satsUsed, satsVisible;
    boolean hasBarometer;
    private float press = Float.NaN;
    private long pressAt;
    private SensorManager sensors;

    private final SensorEventListener baro = new SensorEventListener() {
        @Override public void onSensorChanged(SensorEvent e) {
            float p = e.values[0];
            // Light smoothing: raw readings jitter by about 0.03 hPa (0.25 m).
            press = Float.isNaN(press) || SystemClock.elapsedRealtime() - pressAt > 5000 ? p : press + 0.3f * (p - press);
            pressAt = SystemClock.elapsedRealtime();
        }
        @Override public void onAccuracyChanged(Sensor s, int a) { }
    };
    TrackProcessor.Result result;

    private boolean procRunning, procPending;
    private BufferedWriter out;

    private final LocationListener ll = new LocationListener() {
        @Override public void onLocationChanged(Location l) { onLocation(l); }
        @Override public void onStatusChanged(String p, int s, Bundle b) { }
        @Override public void onProviderEnabled(String p) { }
        @Override public void onProviderDisabled(String p) { notifyListeners(); }
    };

    private final GnssStatus.Callback gnss = new GnssStatus.Callback() {
        @Override public void onSatelliteStatusChanged(GnssStatus s) {
            int used = 0;
            for (int i = 0; i < s.getSatelliteCount(); i++) if (s.usedInFix(i)) used++;
            satsUsed = used;
            satsVisible = s.getSatelliteCount();
        }
    };

    static boolean hasPerm(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    void acquire(Context ctx, String who) {
        Context app = ctx.getApplicationContext();
        if (!hasPerm(app) || holders.contains(who)) return;
        holders.add(who);
        if (holders.size() > 1) return;
        lm = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, ll, Looper.getMainLooper());
            lm.registerGnssStatusCallback(gnss, main);
            sensors = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
            Sensor ps = sensors == null ? null : sensors.getDefaultSensor(Sensor.TYPE_PRESSURE);
            hasBarometer = ps != null;
            if (ps != null) sensors.registerListener(baro, ps, 500_000, main);
        } catch (Exception e) {
            holders.clear();
        }
    }

    void release(String who) {
        if (holders.remove(who) && holders.isEmpty() && lm != null) {
            lm.removeUpdates(ll);
            lm.unregisterGnssStatusCallback(gnss);
            if (sensors != null) sensors.unregisterListener(baro);
            press = Float.NaN;
            satsUsed = satsVisible = 0;
        }
    }

    boolean gpsEnabled(Context c) {
        LocationManager m = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        return m != null && m.isProviderEnabled(LocationManager.GPS_PROVIDER);
    }

    private void onLocation(Location l) {
        long ageMs = (SystemClock.elapsedRealtimeNanos() - l.getElapsedRealtimeNanos()) / 1_000_000;
        if (ageMs > 10_000) return; // stale cached fix
        lastLoc = l;
        if (state == State.RECORDING) {
            Fix f = Fix.from(l, seg, satsUsed);
            if (SystemClock.elapsedRealtime() - pressAt < 3000) f.press = press;
            fixes.add(f);
            write(f);
            scheduleProcess();
        }
        notifyListeners();
    }

    // ---------- lifecycle ----------

    void start(Context ctx, Profile p, float acc) {
        closeWriter();
        TrackStore.deleteActive(ctx);
        fixes.clear();
        seg = 0;
        profile = p;
        maxAcc = acc;
        startTime = System.currentTimeMillis();
        accumMs = 0;
        sinceElapsed = SystemClock.elapsedRealtime();
        result = null;
        state = State.RECORDING;
        writeMeta(ctx);
        openWriter(ctx);
        acquire(ctx, "rec");
        notifyListeners();
    }

    void pause() {
        if (state != State.RECORDING) return;
        accumMs += SystemClock.elapsedRealtime() - sinceElapsed;
        state = State.PAUSED;
        notifyListeners();
    }

    void resume() {
        if (state != State.PAUSED) return;
        seg++;
        sinceElapsed = SystemClock.elapsedRealtime();
        state = State.RECORDING;
        notifyListeners();
    }

    /** Finish and save. Returns the saved track id, or null if there was nothing usable. */
    String stop(Context ctx) {
        if (state == State.IDLE) return null;
        closeWriter();
        String id = null;
        TrackProcessor.Result r = TrackProcessor.process(fixes, profile, maxAcc);
        if (r.accepted >= 2) id = TrackStore.finish(ctx, r, profile, startTime, maxAcc);
        else TrackStore.deleteActive(ctx);
        reset(ctx);
        return id;
    }

    void discard(Context ctx) {
        closeWriter();
        TrackStore.deleteActive(ctx);
        reset(ctx);
    }

    private void reset(Context ctx) {
        state = State.IDLE;
        fixes.clear();
        result = null;
        accumMs = 0;
        release("rec");
        notifyListeners();
    }

    /** Resume an unfinished recording left on disk (app killed, phone rebooted...). */
    void recover(Context ctx) {
        if (state != State.IDLE) return;
        Properties m = TrackStore.readProps(TrackStore.activeMeta(ctx));
        profile = Profile.parse(m.getProperty("profile", "WALK"));
        maxAcc = parseF(m.getProperty("maxAcc"), 25f);
        startTime = parseL(m.getProperty("start"), System.currentTimeMillis());
        fixes.clear();
        fixes.addAll(TrackStore.readFixes(TrackStore.activeCsv(ctx)));
        if (!fixes.isEmpty()) startTime = Math.min(startTime, fixes.get(0).t);
        seg = fixes.isEmpty() ? 0 : fixes.get(fixes.size() - 1).seg + 1;
        accumMs = segmentSpanMs(fixes);
        sinceElapsed = SystemClock.elapsedRealtime();
        state = State.RECORDING;
        writeMeta(ctx);
        openWriter(ctx);
        acquire(ctx, "rec");
        scheduleProcess();
        notifyListeners();
    }

    void setProfile(Context ctx, Profile p) {
        profile = p;
        if (state != State.IDLE) { writeMeta(ctx); scheduleProcess(); }
        notifyListeners();
    }

    void setMaxAcc(Context ctx, float a) {
        maxAcc = a;
        if (state != State.IDLE) { writeMeta(ctx); scheduleProcess(); }
        notifyListeners();
    }

    long elapsedMs() {
        if (state == State.RECORDING) return accumMs + SystemClock.elapsedRealtime() - sinceElapsed;
        return accumMs;
    }

    static long segmentSpanMs(List<Fix> fx) {
        long total = 0;
        int i = 0;
        while (i < fx.size()) {
            int j = i;
            while (j + 1 < fx.size() && fx.get(j + 1).seg == fx.get(i).seg) j++;
            total += fx.get(j).t - fx.get(i).t;
            i = j + 1;
        }
        return total;
    }

    // ---------- processing ----------

    private void scheduleProcess() {
        if (procRunning) { procPending = true; return; }
        procRunning = true;
        procPending = false;
        final List<Fix> snap = new ArrayList<>(fixes);
        final Profile p = profile;
        final float a = maxAcc;
        worker.execute(() -> {
            TrackProcessor.Result r = TrackProcessor.process(snap, p, a);
            // Long tracks: don't burn CPU reprocessing on every single fix.
            long hold = snap.size() > 5000 ? 3000 : 0;
            main.post(() -> {
                if (state != State.IDLE) result = r;
                notifyListeners();
                main.postDelayed(() -> {
                    procRunning = false;
                    if (procPending && state != State.IDLE) scheduleProcess();
                }, hold);
            });
        });
    }

    // ---------- listeners ----------

    void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }

    void removeListener(Listener l) { listeners.remove(l); }

    private void notifyListeners() {
        for (Listener l : new ArrayList<>(listeners)) l.onRecorderUpdate();
    }

    // ---------- crash-safe raw log ----------

    private void writeMeta(Context ctx) {
        Properties m = new Properties();
        m.setProperty("profile", profile.name());
        m.setProperty("maxAcc", String.valueOf(maxAcc));
        m.setProperty("start", String.valueOf(startTime));
        TrackStore.writeProps(m, TrackStore.activeMeta(ctx));
    }

    private void openWriter(Context ctx) {
        try {
            out = new BufferedWriter(new FileWriter(TrackStore.activeCsv(ctx), true));
        } catch (IOException e) {
            out = null;
        }
    }

    private void write(Fix f) {
        if (out == null) return;
        try {
            out.write(f.toCsv());
            out.write('\n');
            out.flush();
        } catch (IOException ignored) { }
    }

    private void closeWriter() {
        if (out != null) {
            try { out.close(); } catch (IOException ignored) { }
            out = null;
        }
    }

    static float parseF(String s, float d) {
        try { return Float.parseFloat(s); } catch (Exception e) { return d; }
    }

    static long parseL(String s, long d) {
        try { return Long.parseLong(s); } catch (Exception e) { return d; }
    }
}

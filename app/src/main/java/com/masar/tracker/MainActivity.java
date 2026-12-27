package com.masar.tracker;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.api.IGeoPoint;
import org.osmdroid.events.MapEventsReceiver;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.MapEventsOverlay;
import org.osmdroid.views.overlay.Polyline;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity implements Recorder.Listener {
    private static final int REQ_PERMS = 1;

    private Recorder rec;
    private MapView map;
    private Overlays.Position pos;
    private Overlays.Dots dots;
    private final ArrayList<Polyline> lines = new ArrayList<>();
    private TrackProcessor.Result shown;
    private boolean follow = true, centeredOnce, recoveryAsked;
    private float downX, downY;

    private TextView vDist, vTime, vSpeed, vGain, lGain, lSpeed, gpsText, chip, navText;
    private View gpsDot, navRow;
    private ImageView navArrow;
    private Waypoints.Layer wpLayer;
    private List<Waypoints.Wp> wps = new ArrayList<>();
    private ImageButton btnRecord, btnPause, btnStop, btnLocate, btnRaw;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateTime();
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);
        rec = Recorder.get();

        map = findViewById(R.id.map);
        MapUi.setup(map);
        MapUi.applyLayer(map, Prefs.layer(this));
        dots = new Overlays.Dots(this);
        pos = new Overlays.Position(this);
        wpLayer = new Waypoints.Layer(this);
        map.getOverlays().add(new MapEventsOverlay(new MapEventsReceiver() {
            @Override public boolean singleTapConfirmedHelper(GeoPoint p) { return false; }
            @Override public boolean longPressHelper(GeoPoint p) {
                askWaypointName(p, "Save this spot");
                return true;
            }
        }));
        map.getOverlays().add(dots);
        map.getOverlays().add(wpLayer);
        map.getOverlays().add(pos);
        MapUi.addChrome(map, this);
        wps = Waypoints.load(this);
        double[] v = Prefs.lastView(this);
        map.getController().setZoom(v[2]);
        map.getController().setCenter(new GeoPoint(v[0], v[1]));
        map.setOnTouchListener((view, e) -> {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) { downX = e.getX(); downY = e.getY(); }
            else if (e.getActionMasked() == MotionEvent.ACTION_MOVE
                    && (e.getPointerCount() > 1 || Math.hypot(e.getX() - downX, e.getY() - downY) > 24)) setFollow(false);
            return false;
        });

        vDist = stat(R.id.statDist, "Distance");
        vTime = stat(R.id.statTime, "Time");
        vSpeed = stat(R.id.statSpeed, "Speed");
        vGain = stat(R.id.statGain, "Climb");
        lSpeed = findViewById(R.id.statSpeed).findViewById(R.id.label);
        lGain = findViewById(R.id.statGain).findViewById(R.id.label);
        gpsText = findViewById(R.id.gpsText);
        gpsDot = findViewById(R.id.gpsDot);
        chip = findViewById(R.id.profileChip);
        navRow = findViewById(R.id.navRow);
        navArrow = findViewById(R.id.navArrow);
        navText = findViewById(R.id.navText);
        navRow.setOnClickListener(x -> chooseTarget());
        findViewById(R.id.btnMark).setOnClickListener(x -> {
            GeoPoint p = pos.get();
            if (p == null) { Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show(); return; }
            askWaypointName(p, "Save current position");
        });
        findViewById(R.id.btnMark).setOnLongClickListener(x -> { chooseTarget(); return true; });

        btnRecord = findViewById(R.id.btnRecord);
        btnPause = findViewById(R.id.btnPause);
        btnStop = findViewById(R.id.btnStop);
        btnLocate = findViewById(R.id.btnLocate);
        btnRaw = findViewById(R.id.btnRaw);

        btnRecord.setOnClickListener(x -> {
            if (rec.state == Recorder.State.PAUSED) rec.resume();
            else startRecording();
        });
        btnPause.setOnClickListener(x -> rec.pause());
        btnStop.setOnClickListener(x -> confirmStop());
        btnLocate.setOnClickListener(x -> {
            setFollow(true);
            GeoPoint p = pos.get();
            if (p != null) {
                if (map.getZoomLevelDouble() < 15) map.getController().setZoom(17.0);
                map.getController().animateTo(p);
            } else Toast.makeText(this, "Waiting for GPS…", Toast.LENGTH_SHORT).show();
        });
        btnRaw.setOnClickListener(x -> {
            boolean on = !Prefs.showRaw(this);
            Prefs.setShowRaw(this, on);
            applyRaw();
            Toast.makeText(this, on ? "Showing raw GPS fixes (grey = used, orange/red = rejected)" : "Raw GPS fixes hidden", Toast.LENGTH_SHORT).show();
        });
        findViewById(R.id.btnLayers).setOnClickListener(x -> chooseLayer());
        findViewById(R.id.btnTracks).setOnClickListener(x -> startActivity(new Intent(this, TracksActivity.class)));
        findViewById(R.id.btnSettings).setOnClickListener(x -> showSettings());
        chip.setOnClickListener(x -> chooseProfile());

        applyRaw();
        setFollow(true);
        askPermissions();
    }

    private TextView stat(int id, String label) {
        View v = findViewById(id);
        ((TextView) v.findViewById(R.id.label)).setText(label);
        return v.findViewById(R.id.value);
    }

    @Override
    protected void onResume() {
        super.onResume();
        map.onResume();
        rec.addListener(this);
        if (Recorder.hasPerm(this)) rec.acquire(this, "ui");
        if (Prefs.keepOn(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        checkRecovery();
        refresh();
        h.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        map.onPause();
        rec.removeListener(this);
        rec.release("ui");
        h.removeCallbacks(tick);
        IGeoPoint c = map.getMapCenter();
        Prefs.saveView(this, c.getLatitude(), c.getLongitude(), map.getZoomLevelDouble());
    }

    @Override
    public void onRecorderUpdate() { refresh(); }

    // ---------- permissions ----------

    private void askPermissions() {
        ArrayList<String> need = new ArrayList<>();
        if (!Recorder.hasPerm(this)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        if (Recorder.hasPerm(this)) {
            rec.acquire(this, "ui");
            checkRecovery();
        }
        refresh();
    }

    // ---------- recording ----------

    private void startRecording() {
        if (!Recorder.hasPerm(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Precise location needed")
                    .setMessage("Masar needs precise location (GPS) to draw your path. Choose \"Precise\" and \"While using the app\".")
                    .setPositiveButton("Allow", (d, w) -> askPermissions())
                    .setNeutralButton("App settings", (d, w) -> startActivity(
                            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        if (!rec.gpsEnabled(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("Location is off")
                    .setMessage("Turn on Location to record a track.")
                    .setPositiveButton("Open settings", (d, w) -> startActivity(new Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)))
                    .setNegativeButton("Cancel", null).show();
            return;
        }
        rec.start(this, Prefs.profile(this), Prefs.maxAcc(this));
        startForegroundService(new Intent(this, TrackService.class));
        setFollow(true);
        maybeAskBattery();
    }

    private void maybeAskBattery() {
        PowerManager pm = getSystemService(PowerManager.class);
        if (pm == null || pm.isIgnoringBatteryOptimizations(getPackageName()) || Prefs.batteryAsked(this)) return;
        Prefs.setBatteryAsked(this);
        new AlertDialog.Builder(this)
                .setTitle("Keep recording with the screen off")
                .setMessage("Some phones stop GPS apps in the background to save battery. Allow Masar to run unrestricted so long hikes are not cut short.")
                .setPositiveButton("Allow", (d, w) -> openBatterySettings())
                .setNegativeButton("Not now", null).show();
    }

    private void openBatterySettings() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
        }
    }

    private void confirmStop() {
        new AlertDialog.Builder(this)
                .setTitle("Finish recording?")
                .setMessage(rec.result != null ? Fmt.dist(rec.result.distance) + " · " + Fmt.dur(rec.elapsedMs() / 1000.0) : null)
                .setPositiveButton("Save", (d, w) -> {
                    String id = rec.stop(this);
                    stopService(new Intent(this, TrackService.class));
                    if (id != null) startActivity(new Intent(this, TrackViewActivity.class).putExtra("id", id));
                    else Toast.makeText(this, "Not enough good GPS points to save a track", Toast.LENGTH_LONG).show();
                })
                .setNeutralButton("Discard", (d, w) -> new AlertDialog.Builder(this)
                        .setMessage("Delete this recording?")
                        .setPositiveButton("Delete", (d2, w2) -> {
                            rec.discard(this);
                            stopService(new Intent(this, TrackService.class));
                        })
                        .setNegativeButton("Keep", null).show())
                .setNegativeButton("Cancel", null).show();
    }

    private void checkRecovery() {
        if (recoveryAsked || rec.state != Recorder.State.IDLE || !TrackStore.hasActive(this) || !Recorder.hasPerm(this)) return;
        recoveryAsked = true;
        new AlertDialog.Builder(this)
                .setTitle("Unfinished recording")
                .setMessage("A recording was interrupted (app closed or phone restarted). What do you want to do with it?")
                .setCancelable(false)
                .setPositiveButton("Continue", (d, w) -> {
                    rec.recover(this);
                    startForegroundService(new Intent(this, TrackService.class));
                })
                .setNeutralButton("Save it", (d, w) -> {
                    rec.recover(this);
                    String id = rec.stop(this);
                    if (id != null) startActivity(new Intent(this, TrackViewActivity.class).putExtra("id", id));
                })
                .setNegativeButton("Discard", (d, w) -> TrackStore.deleteActive(this))
                .show();
    }

    // ---------- UI ----------

    private void setFollow(boolean f) {
        follow = f;
        btnLocate.setColorFilter(f ? 0xFF1E88E5 : 0xFF333333);
    }

    private void applyRaw() {
        boolean on = Prefs.showRaw(this);
        dots.setEnabled(on);
        btnRaw.setColorFilter(on ? 0xFF1E88E5 : 0xFF333333);
        map.invalidate();
    }

    private void refresh() {
        Recorder.State s = rec.state;
        boolean active = s != Recorder.State.IDLE;
        btnRecord.setVisibility(s == Recorder.State.RECORDING ? View.GONE : View.VISIBLE);
        btnRecord.setImageResource(s == Recorder.State.PAUSED ? R.drawable.ic_play : R.drawable.ic_record);
        btnPause.setVisibility(s == Recorder.State.RECORDING ? View.VISIBLE : View.GONE);
        btnStop.setVisibility(active ? View.VISIBLE : View.GONE);
        chip.setText((active ? rec.profile : Prefs.profile(this)).label + " ▾");

        TrackProcessor.Result r = active ? rec.result : null;
        if (r != shown) {
            shown = r;
            MapUi.setLines(map, lines, r, pos);
            dots.set(r);
        }

        Location l = rec.lastLoc;
        GeoPoint p = null;
        float acc = 0, bearing = Float.NaN;
        boolean filtered = false;
        if (active && r != null && r.hasCurrent && l != null && l.getTime() - r.curTime < 5000) {
            p = new GeoPoint(r.curLat, r.curLon);
            acc = (float) r.curSigma;
            if (!r.stationary && r.curSpeed > 0.8) bearing = (float) r.curBearing;
            filtered = true;
        } else if (l != null) {
            p = new GeoPoint(l.getLatitude(), l.getLongitude());
            acc = l.getAccuracy();
            if (l.hasBearing() && l.getSpeed() > 1) bearing = l.getBearing();
        }
        pos.set(p, acc, bearing, filtered || !active);
        if (p != null) {
            if (!centeredOnce) {
                centeredOnce = true;
                if (map.getZoomLevelDouble() < 15) map.getController().setZoom(17.0);
                map.getController().setCenter(p);
            } else if (follow) {
                map.getController().animateTo(p);
            }
        }
        updateNav(p, r, active);
        map.invalidate();

        if (active) {
            lSpeed.setText("Speed");
            lGain.setText("Climb");
            vDist.setText(Fmt.dist(r != null ? r.distance : 0));
            vSpeed.setText(Fmt.speed(r != null && r.hasCurrent && !r.stationary ? r.curSpeed : 0));
            vGain.setText("+" + Math.round(r != null ? r.gain : 0) + " m");
        } else {
            lSpeed.setText("Speed");
            lGain.setText("Altitude");
            vDist.setText("0 m");
            vSpeed.setText(Fmt.speed(l != null && l.hasSpeed() ? l.getSpeed() : 0));
            vGain.setText(l != null && l.hasAltitude() ? Fmt.alt(l.getAltitude()) : "—");
        }
        updateTime();
        updateGps(l, r);
    }

    private void updateTime() {
        vTime.setText(Fmt.dur(rec.elapsedMs() / 1000.0));
    }

    private void updateGps(Location l, TrackProcessor.Result r) {
        int color;
        String txt;
        int limit = rec.state != Recorder.State.IDLE ? (int) rec.maxAcc : Prefs.maxAcc(this);
        if (!Recorder.hasPerm(this)) {
            color = 0xFF9E9E9E;
            txt = "Location permission needed";
        } else if (!rec.gpsEnabled(this)) {
            color = 0xFFE53935;
            txt = "Location is turned off";
        } else if (l == null) {
            color = 0xFF9E9E9E;
            txt = "Searching for GPS…";
        } else {
            float a = l.getAccuracy();
            color = a <= 8 ? 0xFF43A047 : a <= limit ? 0xFFFFA000 : 0xFFE53935;
            txt = String.format(Locale.US, "GPS ±%d m · %d/%d sats", Math.round(a), rec.satsUsed, rec.satsVisible);
            if (rec.state == Recorder.State.RECORDING && a > limit) txt += " · waiting for a better fix";
            else if (r != null && r.rejected > 0) txt += " · " + r.rejected + " bad fixes dropped";
        }
        if (rec.state == Recorder.State.PAUSED) txt = "PAUSED · " + txt;
        gpsText.setText(txt);
        ((GradientDrawable) gpsDot.getBackground().mutate()).setColor(color);
    }

    // ---------- waypoints & navigate back ----------

    private void updateNav(GeoPoint me, TrackProcessor.Result r, boolean active) {
        String t = Prefs.target(this);
        GeoPoint target = null;
        String name = null;
        if ("start".equals(t)) {
            if (active && r != null && !r.lines.isEmpty() && !r.lines.get(0).pts.isEmpty()) {
                target = r.lines.get(0).pts.get(0);
                name = "Start";
            }
        } else if (!"none".equals(t)) {
            Waypoints.Wp w = Waypoints.find(wps, Recorder.parseL(t, -1));
            if (w != null) { target = new GeoPoint(w.lat, w.lon); name = w.name; }
        }
        wpLayer.set(wps, target != null ? me : null, target);
        if (target == null || me == null) { navRow.setVisibility(View.GONE); return; }
        double[] db = Waypoints.distBearing(me.getLatitude(), me.getLongitude(), target.getLatitude(), target.getLongitude());
        navRow.setVisibility(View.VISIBLE);
        navArrow.setRotation((float) db[1]);
        String extra = "";
        if (active && r != null && r.hasCurrent && !r.stationary && r.curSpeed > 1.5) {
            // Relative to where you're driving: easier than compass degrees at the wheel.
            double rel = ((db[1] - r.curBearing) % 360 + 540) % 360 - 180;
            extra = Math.abs(rel) < 15 ? "  ·  ahead" : String.format(Locale.US, "  ·  %d° %s", Math.round(Math.abs(rel)), rel < 0 ? "left" : "right");
        }
        navText.setText(String.format(Locale.US, "%s  %s  ·  %s %d°%s", name, Fmt.dist(db[0]),
                Waypoints.compass(db[1]), Math.round(db[1]), extra));
    }

    private void askWaypointName(GeoPoint p, String title) {
        EditText et = new EditText(this);
        boolean hasCamp = false;
        for (Waypoints.Wp w : wps) if (w.name.equalsIgnoreCase("Camp")) hasCamp = true;
        et.setText(hasCamp ? "Point " + (wps.size() + 1) : "Camp");
        et.setSelectAllOnFocus(true);
        FrameLayout box = new FrameLayout(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(et);
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setPositiveButton("Save & navigate", (d, w) -> {
                    Waypoints.Wp wp = Waypoints.add(this, name(et), p.getLatitude(), p.getLongitude());
                    wps = Waypoints.load(this);
                    Prefs.setTarget(this, String.valueOf(wp.id));
                    refresh();
                })
                .setNeutralButton("Save", (d, w) -> {
                    Waypoints.add(this, name(et), p.getLatitude(), p.getLongitude());
                    wps = Waypoints.load(this);
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    private static String name(EditText et) {
        String n = et.getText().toString().trim();
        return n.isEmpty() ? "Point" : n;
    }

    private void chooseTarget() {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<String> keys = new ArrayList<>();
        labels.add("Don't navigate"); keys.add("none");
        labels.add("Back to track start"); keys.add("start");
        GeoPoint me = pos.get();
        for (Waypoints.Wp w : wps) {
            String dist = me == null ? "" : "  (" + Fmt.dist(Waypoints.distBearing(me.getLatitude(), me.getLongitude(), w.lat, w.lon)[0]) + ")";
            labels.add(w.name + dist);
            keys.add(String.valueOf(w.id));
        }
        int sel = Math.max(0, keys.indexOf(Prefs.target(this)));
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("Navigate to")
                .setSingleChoiceItems(labels.toArray(new String[0]), sel, (d, w) -> {
                    Prefs.setTarget(this, keys.get(w));
                    refresh();
                    d.dismiss();
                });
        if (!wps.isEmpty()) b.setNeutralButton("Delete spots…", (d, w) -> deleteWaypoints());
        b.setNegativeButton("Close", null).show();
        if (wps.isEmpty())
            Toast.makeText(this, "Tip: tap the pin to save where you are, or long-press the map to save any spot", Toast.LENGTH_LONG).show();
    }

    private void deleteWaypoints() {
        String[] names = new String[wps.size()];
        boolean[] checked = new boolean[wps.size()];
        for (int i = 0; i < names.length; i++) names[i] = wps.get(i).name;
        new AlertDialog.Builder(this)
                .setTitle("Delete spots")
                .setMultiChoiceItems(names, checked, (d, i, c) -> checked[i] = c)
                .setPositiveButton("Delete", (d, w) -> {
                    ArrayList<Waypoints.Wp> keep = new ArrayList<>();
                    for (int i = 0; i < checked.length; i++) if (!checked[i]) keep.add(wps.get(i));
                    Waypoints.save(this, keep);
                    wps = keep;
                    refresh();
                })
                .setNegativeButton("Cancel", null).show();
    }

    // ---------- dialogs ----------

    private void chooseLayer() {
        new AlertDialog.Builder(this)
                .setTitle("Map")
                .setSingleChoiceItems(MapUi.LAYER_NAMES, Prefs.layer(this), (d, w) -> {
                    Prefs.setLayer(this, w);
                    MapUi.applyLayer(map, w);
                    d.dismiss();
                }).show();
    }

    private void chooseProfile() {
        Profile[] ps = Profile.values();
        String[] names = new String[ps.length];
        for (int i = 0; i < ps.length; i++) names[i] = ps[i].label;
        Profile cur = rec.state != Recorder.State.IDLE ? rec.profile : Prefs.profile(this);
        new AlertDialog.Builder(this)
                .setTitle("Activity")
                .setSingleChoiceItems(names, cur.ordinal(), (d, w) -> {
                    Prefs.setProfile(this, ps[w]);
                    rec.setProfile(this, ps[w]);
                    refresh();
                    d.dismiss();
                }).show();
    }

    private void chooseAccuracy() {
        String[] names = new String[Prefs.ACC_CHOICES.length];
        int sel = 2;
        for (int i = 0; i < names.length; i++) {
            int v = Prefs.ACC_CHOICES[i];
            names[i] = "±" + v + " m" + (v == 10 ? "  (strict, open sky)" : v == 25 ? "  (recommended)" : v == 60 ? "  (forest, city canyons)" : "");
            if (v == Prefs.maxAcc(this)) sel = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("Ignore fixes worse than")
                .setSingleChoiceItems(names, sel, (d, w) -> {
                    Prefs.setMaxAcc(this, Prefs.ACC_CHOICES[w]);
                    rec.setMaxAcc(this, Prefs.ACC_CHOICES[w]);
                    d.dismiss();
                }).show();
    }

    private void showSettings() {
        String[] items = {
                "Activity: " + Prefs.profile(this).label,
                "GPS accuracy limit: ±" + Prefs.maxAcc(this) + " m",
                "Raw GPS fixes on map: " + (Prefs.showRaw(this) ? "On" : "Off"),
                "Keep screen on: " + (Prefs.keepOn(this) ? "On" : "Off"),
                "Battery: allow background recording",
                "How Masar cleans your path"
        };
        new AlertDialog.Builder(this)
                .setTitle("Settings")
                .setItems(items, (d, w) -> {
                    switch (w) {
                        case 0: chooseProfile(); break;
                        case 1: chooseAccuracy(); break;
                        case 2: btnRaw.performClick(); break;
                        case 3:
                            Prefs.setKeepOn(this, !Prefs.keepOn(this));
                            onResumeFlags();
                            break;
                        case 4: openBatterySettings(); break;
                        default: about();
                    }
                }).show();
    }

    private void onResumeFlags() {
        if (Prefs.keepOn(this)) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        Toast.makeText(this, Prefs.keepOn(this) ? "Screen stays on while Masar is open" : "Screen can turn off", Toast.LENGTH_SHORT).show();
    }

    private void about() {
        new AlertDialog.Builder(this)
                .setTitle("How Masar cleans your path")
                .setMessage("Every GPS fix comes with the phone's own accuracy estimate. Masar uses it:\n\n"
                        + "• Fixes worse than your accuracy limit are ignored (orange dots).\n"
                        + "• A motion model for your activity predicts where you should be. Fixes that are physically impossible jumps (multipath off cliffs, buildings) are rejected (red dots).\n"
                        + "• Good fixes are blended according to their accuracy: a ±3 m fix counts far more than a ±20 m one.\n"
                        + "• The satellite Doppler speed and heading are used too. They are much more precise than position.\n"
                        + "• When you stand still, the path stays still instead of drawing a scribble.\n"
                        + "• The whole path is re-smoothed backwards as new fixes arrive, so earlier sections get corrected with later knowledge.\n"
                        + "• Climb uses a 3 m threshold so GPS altitude noise doesn't inflate it.\n\n"
                        + "The raw fixes are always kept, so you can export them too.\n\nMasar 1.0 · Maps © OpenStreetMap contributors, OpenTopoMap (CC-BY-SA), Esri.")
                .setPositiveButton("OK", null).show();
    }
}

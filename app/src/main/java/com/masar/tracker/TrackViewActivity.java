package com.masar.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.View;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Polyline;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

public class TrackViewActivity extends Activity {
    private MapView map;
    private Overlays.Dots dots;
    private Overlays.Ends ends;
    private final ArrayList<Polyline> lines = new ArrayList<>();
    private TrackStore.Meta meta;
    private TrackProcessor.Result result;
    private List<Fix> fixes;
    private ImageButton btnRaw;
    private TextView[] vals = new TextView[8];

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_track);
        String id = getIntent().getStringExtra("id");
        if (id == null || !TrackStore.metaFile(this, id).exists()) { finish(); return; }
        meta = TrackStore.meta(this, id);

        map = findViewById(R.id.map);
        MapUi.setup(map);
        MapUi.applyLayer(map, Prefs.layer(this));
        dots = new Overlays.Dots(this);
        ends = new Overlays.Ends(this);
        map.getOverlays().add(dots);
        map.getOverlays().add(ends);
        MapUi.addChrome(map, this);
        map.getController().setZoom(15.0);

        ((TextView) findViewById(R.id.title)).setText(meta.name);
        ((TextView) findViewById(R.id.subtitle)).setText(Fmt.date(meta.start) + " · " + meta.profile.label + " · loading…");
        int[] ids = {R.id.s1, R.id.s2, R.id.s3, R.id.s4, R.id.s5, R.id.s6, R.id.s7, R.id.s8};
        String[] labels = {"Distance", "Moving", "Total", "Climb", "Avg speed", "Max speed", "Descent", "Highest"};
        for (int i = 0; i < 8; i++) {
            View v = findViewById(ids[i]);
            ((TextView) v.findViewById(R.id.label)).setText(labels[i]);
            vals[i] = v.findViewById(R.id.value);
        }

        btnRaw = findViewById(R.id.btnRaw);
        btnRaw.setOnClickListener(x -> {
            Prefs.setShowRaw(this, !Prefs.showRaw(this));
            applyRaw();
        });
        findViewById(R.id.btnLayers).setOnClickListener(x -> new AlertDialog.Builder(this)
                .setTitle("Map")
                .setSingleChoiceItems(MapUi.LAYER_NAMES, Prefs.layer(this), (d, w) -> {
                    Prefs.setLayer(this, w);
                    MapUi.applyLayer(map, w);
                    d.dismiss();
                }).show());
        findViewById(R.id.btnBack).setOnClickListener(x -> finish());
        findViewById(R.id.btnShare).setOnClickListener(x -> export());
        applyRaw();

        new Thread(() -> {
            List<Fix> fx = TrackStore.readFixes(TrackStore.csv(this, id));
            TrackProcessor.Result r = TrackProcessor.process(fx, meta.profile, meta.maxAcc);
            runOnUiThread(() -> show(fx, r));
        }).start();
    }

    private void applyRaw() {
        boolean on = Prefs.showRaw(this);
        dots.setEnabled(on);
        btnRaw.setColorFilter(on ? 0xFF1E88E5 : 0xFF333333);
        map.invalidate();
    }

    private void show(List<Fix> fx, TrackProcessor.Result r) {
        if (isFinishing()) return;
        fixes = fx;
        result = r;
        MapUi.setLines(map, lines, r, ends);
        dots.set(r);
        ArrayList<GeoPoint> all = new ArrayList<>();
        for (TrackProcessor.Line ln : r.lines) all.addAll(ln.pts);
        if (!all.isEmpty()) ends.set(all.get(0), all.get(all.size() - 1));

        vals[0].setText(Fmt.dist(r.distance));
        vals[1].setText(Fmt.dur(r.movingSec));
        vals[2].setText(Fmt.dur(r.totalSec));
        vals[3].setText("+" + Math.round(r.gain) + " m");
        vals[4].setText(Fmt.speed(r.avgMovingSpeed()));
        vals[5].setText(Fmt.speed(r.maxSpeed));
        vals[6].setText("−" + Math.round(r.loss) + " m");
        vals[7].setText(Fmt.alt(r.maxAlt));
        ((TextView) findViewById(R.id.subtitle)).setText(Fmt.date(meta.start) + " · " + meta.profile.label
                + " · " + r.accepted + " fixes used, " + r.rejected + " dropped" + (r.baroClimb ? " · climb by barometer" : ""));

        // Keep the list's summary in step with the latest algorithm.
        Properties p = TrackStore.readProps(TrackStore.metaFile(this, meta.id));
        TrackStore.writeStats(p, r);
        TrackStore.writeProps(p, TrackStore.metaFile(this, meta.id));

        if (all.isEmpty()) return;
        Runnable fit = () -> {
            BoundingBox bb = BoundingBox.fromGeoPoints(all);
            if (bb.getLatitudeSpan() < 0.0005 && bb.getLongitudeSpanWithDateLine() < 0.0005) {
                map.getController().setZoom(17.0);
                map.getController().setCenter(bb.getCenterWithDateLine());
            } else {
                int pad = (int) (48 * getResources().getDisplayMetrics().density);
                map.zoomToBoundingBox(bb.increaseByScale(1.35f), false, pad);
            }
        };
        if (map.getHeight() > 0) fit.run();
        else map.addOnFirstLayoutListener((v, l, t, rr, bt) -> fit.run());
    }

    private void export() {
        if (result == null) return;
        new AlertDialog.Builder(this)
                .setTitle("Export GPX")
                .setItems(new String[]{"Cleaned track (recommended)", "Raw GPS fixes (every point, with accuracy)"}, (d, w) -> {
                    try {
                        File f = TrackStore.writeGpx(this, meta.name, result, fixes, w == 1);
                        TrackStore.share(this, f);
                    } catch (Exception e) {
                        Toast.makeText(this, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                }).show();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (map != null) map.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (map != null) map.onPause();
    }
}

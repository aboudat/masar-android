package com.masar.tracker;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

public class TracksActivity extends Activity {
    private final List<TrackStore.Meta> items = new ArrayList<>();
    private BaseAdapter adapter;
    private TextView empty;
    private float d;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        if (getActionBar() != null) getActionBar().setDisplayHomeAsUpEnabled(true);

        FrameLayout root = new FrameLayout(this);
        ListView lv = new ListView(this);
        empty = new TextView(this);
        empty.setText("No tracks yet.\nPress the red button on the map to record one.");
        empty.setTextSize(15);
        empty.setTextColor(0xFF6B7A74);
        empty.setGravity(android.view.Gravity.CENTER);
        root.addView(lv, new FrameLayout.LayoutParams(-1, -1));
        root.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                LinearLayout row = (LinearLayout) v;
                if (row == null) {
                    row = new LinearLayout(TracksActivity.this);
                    row.setOrientation(LinearLayout.VERTICAL);
                    int p = (int) (16 * d);
                    row.setPadding(p, (int) (12 * d), p, (int) (12 * d));
                    TextView t = new TextView(TracksActivity.this);
                    t.setTextSize(16);
                    t.setTypeface(Typeface.DEFAULT_BOLD);
                    t.setTextColor(0xFF16211D);
                    TextView s = new TextView(TracksActivity.this);
                    s.setTextSize(13);
                    s.setTextColor(0xFF6B7A74);
                    row.addView(t);
                    row.addView(s);
                }
                TrackStore.Meta m = items.get(i);
                ((TextView) row.getChildAt(0)).setText(m.name);
                ((TextView) row.getChildAt(1)).setText(Fmt.dist(m.distance) + "  ·  " + Fmt.dur(m.movingSec)
                        + " moving  ·  +" + Math.round(m.gain) + " m");
                return row;
            }
        };
        lv.setAdapter(adapter);
        lv.setOnItemClickListener((p, v, i, id) ->
                startActivity(new Intent(this, TrackViewActivity.class).putExtra("id", items.get(i).id)));
        lv.setOnItemLongClickListener((p, v, i, id) -> {
            options(items.get(i));
            return true;
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        items.clear();
        items.addAll(TrackStore.list(this));
        adapter.notifyDataSetChanged();
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
    }

    private void options(TrackStore.Meta m) {
        new AlertDialog.Builder(this)
                .setTitle(m.name)
                .setItems(new String[]{"Export GPX (cleaned)", "Export GPX (raw fixes)", "Rename", "Delete"}, (dl, w) -> {
                    switch (w) {
                        case 0:
                        case 1:
                            try {
                                List<Fix> fx = TrackStore.readFixes(TrackStore.csv(this, m.id));
                                TrackProcessor.Result r = TrackProcessor.process(fx, m.profile, m.maxAcc);
                                File f = TrackStore.writeGpx(this, m.name, r, fx, w == 1);
                                TrackStore.share(this, f);
                            } catch (Exception e) {
                                Toast.makeText(this, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                            }
                            break;
                        case 2:
                            EditText et = new EditText(this);
                            et.setText(m.name);
                            et.setSelectAllOnFocus(true);
                            FrameLayout box = new FrameLayout(this);
                            int p = (int) (20 * d);
                            box.setPadding(p, (int) (8 * d), p, 0);
                            box.addView(et);
                            new AlertDialog.Builder(this).setTitle("Rename").setView(box)
                                    .setPositiveButton("Save", (a, bb) -> {
                                        String n = et.getText().toString().trim();
                                        if (!n.isEmpty()) TrackStore.rename(this, m.id, n);
                                        reload();
                                    })
                                    .setNegativeButton("Cancel", null).show();
                            break;
                        default:
                            new AlertDialog.Builder(this).setMessage("Delete \"" + m.name + "\"?")
                                    .setPositiveButton("Delete", (a, bb) -> {
                                        TrackStore.delete(this, m.id);
                                        reload();
                                    })
                                    .setNegativeButton("Cancel", null).show();
                    }
                }).show();
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) {
            finish();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }
}

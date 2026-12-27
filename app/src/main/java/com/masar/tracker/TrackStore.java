package com.masar.tracker;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import androidx.core.content.FileProvider;

import org.osmdroid.util.GeoPoint;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TimeZone;

/** Tracks on disk: tracks/<id>.csv (raw fixes) + tracks/<id>.properties (meta). */
final class TrackStore {

    static final class Meta {
        String id, name;
        long start;
        Profile profile;
        float maxAcc;
        double distance, totalSec, movingSec, gain;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "tracks");
        d.mkdirs();
        return d;
    }

    static File activeCsv(Context c) { return new File(c.getFilesDir(), "active.csv"); }

    static File activeMeta(Context c) { return new File(c.getFilesDir(), "active.properties"); }

    static boolean hasActive(Context c) { return activeCsv(c).length() > 0; }

    static void deleteActive(Context c) {
        activeCsv(c).delete();
        activeMeta(c).delete();
    }

    static File csv(Context c, String id) { return new File(dir(c), id + ".csv"); }

    static File metaFile(Context c, String id) { return new File(dir(c), id + ".properties"); }

    static String finish(Context c, TrackProcessor.Result r, Profile p, long start, float maxAcc) {
        String id = String.valueOf(start);
        File dst = csv(c, id);
        File src = activeCsv(c);
        if (!src.renameTo(dst)) {
            copy(src, dst);
            src.delete();
        }
        Properties m = new Properties();
        m.setProperty("name", p.label + " · " + Fmt.date(start));
        m.setProperty("start", String.valueOf(start));
        m.setProperty("profile", p.name());
        m.setProperty("maxAcc", String.valueOf(maxAcc));
        writeStats(m, r);
        writeProps(m, metaFile(c, id));
        activeMeta(c).delete();
        return id;
    }

    static void writeStats(Properties m, TrackProcessor.Result r) {
        m.setProperty("distance", String.valueOf(r.distance));
        m.setProperty("totalSec", String.valueOf(r.totalSec));
        m.setProperty("movingSec", String.valueOf(r.movingSec));
        m.setProperty("gain", String.valueOf(r.gain));
    }

    static Meta meta(Context c, String id) {
        Properties p = readProps(metaFile(c, id));
        Meta m = new Meta();
        m.id = id;
        m.name = p.getProperty("name", "Track");
        m.start = Recorder.parseL(p.getProperty("start"), 0);
        m.profile = Profile.parse(p.getProperty("profile", "WALK"));
        m.maxAcc = Recorder.parseF(p.getProperty("maxAcc"), 25f);
        m.distance = Recorder.parseF(p.getProperty("distance"), 0);
        m.totalSec = Recorder.parseF(p.getProperty("totalSec"), 0);
        m.movingSec = Recorder.parseF(p.getProperty("movingSec"), 0);
        m.gain = Recorder.parseF(p.getProperty("gain"), 0);
        return m;
    }

    static List<Meta> list(Context c) {
        ArrayList<Meta> out = new ArrayList<>();
        File[] files = dir(c).listFiles();
        if (files != null) for (File f : files) {
            String n = f.getName();
            if (n.endsWith(".properties")) out.add(meta(c, n.substring(0, n.length() - 11)));
        }
        out.sort((a, b) -> Long.compare(b.start, a.start));
        return out;
    }

    static void rename(Context c, String id, String name) {
        Properties p = readProps(metaFile(c, id));
        p.setProperty("name", name);
        writeProps(p, metaFile(c, id));
    }

    static void delete(Context c, String id) {
        csv(c, id).delete();
        metaFile(c, id).delete();
    }

    static List<Fix> readFixes(File f) {
        ArrayList<Fix> out = new ArrayList<>();
        if (!f.exists()) return out;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                Fix x = Fix.parse(line.trim());
                if (x != null) out.add(x);
            }
        } catch (IOException ignored) { }
        return out;
    }

    static Properties readProps(File f) {
        Properties p = new Properties();
        if (f.exists()) try (InputStream in = new FileInputStream(f)) { p.load(in); } catch (IOException ignored) { }
        return p;
    }

    static void writeProps(Properties p, File f) {
        try (OutputStream o = new FileOutputStream(f)) { p.store(o, "Masar"); } catch (IOException ignored) { }
    }

    private static void copy(File a, File b) {
        try (InputStream in = new FileInputStream(a); OutputStream o = new FileOutputStream(b)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) o.write(buf, 0, n);
        } catch (IOException ignored) { }
    }

    // ---------- GPX ----------

    static File writeGpx(Context c, String name, TrackProcessor.Result r, List<Fix> raw, boolean rawMode) throws IOException {
        File d = new File(c.getCacheDir(), "exports");
        d.mkdirs();
        String safe = name.replaceAll("[^\\p{L}\\p{N}._ -]", "_").trim();
        if (safe.isEmpty()) safe = "track";
        File f = new File(d, safe + (rawMode ? " (raw)" : "") + ".gpx");
        SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
            w.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
            w.write("<gpx version=\"1.1\" creator=\"Masar 1.0\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n");
            w.write(" <metadata><name>" + esc(name) + "</name><time>" + iso.format(new Date()) + "</time></metadata>\n");
            if (!raw.isEmpty()) {
                // Spots saved during the trip (or up to 12 h before it, e.g. the camp).
                long from = raw.get(0).t - 12 * 3600_000L, to = raw.get(raw.size() - 1).t + 3600_000L;
                for (Waypoints.Wp p : Waypoints.load(c)) {
                    if (p.id < from || p.id > to) continue;
                    w.write(String.format(Locale.US, " <wpt lat=\"%.7f\" lon=\"%.7f\"><time>%s</time><name>%s</name></wpt>\n",
                            p.lat, p.lon, iso.format(new Date(p.id)), esc(p.name)));
                }
            }
            w.write(" <trk><name>" + esc(name) + (rawMode ? " (raw GPS)" : "") + "</name>\n");
            if (!rawMode) {
                for (TrackProcessor.Line ln : r.lines) {
                    w.write("  <trkseg>\n");
                    for (int i = 0; i < ln.pts.size(); i++) {
                        GeoPoint g = ln.pts.get(i);
                        double alt = ln.alts.get(i);
                        w.write(String.format(Locale.US, "   <trkpt lat=\"%.7f\" lon=\"%.7f\">", g.getLatitude(), g.getLongitude()));
                        if (!Double.isNaN(alt)) w.write(String.format(Locale.US, "<ele>%.1f</ele>", alt));
                        w.write("<time>" + iso.format(new Date(ln.times.get(i))) + "</time></trkpt>\n");
                    }
                    w.write("  </trkseg>\n");
                }
            } else {
                int seg = Integer.MIN_VALUE;
                for (int i = 0; i < raw.size(); i++) {
                    Fix x = raw.get(i);
                    if (x.seg != seg) {
                        if (seg != Integer.MIN_VALUE) w.write("  </trkseg>\n");
                        w.write("  <trkseg>\n");
                        seg = x.seg;
                    }
                    w.write(String.format(Locale.US, "   <trkpt lat=\"%.7f\" lon=\"%.7f\">", x.lat, x.lon));
                    if (!Double.isNaN(x.alt)) w.write(String.format(Locale.US, "<ele>%.1f</ele>", x.alt));
                    w.write("<time>" + iso.format(new Date(x.t)) + "</time>");
                    String why = r.status.length > i ? reason(r.status[i]) : null;
                    w.write(String.format(Locale.US, "<cmt>acc %.1f m%s</cmt>", x.acc, why == null ? "" : ", rejected: " + why));
                    if (x.sats > 0) w.write("<sat>" + x.sats + "</sat>");
                    w.write("</trkpt>\n");
                }
                if (seg != Integer.MIN_VALUE) w.write("  </trkseg>\n");
            }
            w.write(" </trk>\n</gpx>\n");
        }
        return f;
    }

    static String reason(byte s) {
        switch (s) {
            case TrackProcessor.BAD_ACC: return "low accuracy";
            case TrackProcessor.JUMP: return "jump/outlier";
            case TrackProcessor.DUP: return "duplicate";
            default: return null;
        }
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static void share(Activity a, File f) {
        Uri u = FileProvider.getUriForFile(a, a.getPackageName() + ".files", f);
        Intent i = new Intent(Intent.ACTION_SEND)
                .setType("application/gpx+xml")
                .putExtra(Intent.EXTRA_STREAM, u)
                .putExtra(Intent.EXTRA_SUBJECT, f.getName())
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivity(Intent.createChooser(i, "Export GPX"));
    }
}

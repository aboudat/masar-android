package com.masar.tracker;

import android.location.Location;
import android.os.Build;

import java.util.Locale;

/** One raw GNSS fix exactly as the phone reported it. NaN = not reported. */
final class Fix {
    int seg;            // recording segment (a new one after every pause)
    long t;             // UTC ms
    double lat, lon;
    float acc = Float.NaN;      // horizontal accuracy, metres, 68% radius
    double alt = Double.NaN;    // metres (MSL when the phone offers it)
    float vacc = Float.NaN;     // vertical accuracy, metres
    float speed = Float.NaN;    // Doppler speed, m/s
    float sacc = Float.NaN;     // speed accuracy, m/s
    float bearing = Float.NaN;  // degrees
    float bacc = Float.NaN;     // bearing accuracy, degrees
    int sats;                   // satellites used in fix
    float press = Float.NaN;    // barometric pressure, hPa (phones with a barometer)

    static Fix from(Location l, int seg, int sats) {
        Fix f = new Fix();
        f.seg = seg;
        f.t = l.getTime();
        f.lat = l.getLatitude();
        f.lon = l.getLongitude();
        if (l.hasAccuracy()) f.acc = l.getAccuracy();
        if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) {
            f.alt = l.getMslAltitudeMeters();
            if (l.hasMslAltitudeAccuracy()) f.vacc = l.getMslAltitudeAccuracyMeters();
        } else if (l.hasAltitude()) {
            f.alt = l.getAltitude();
            if (l.hasVerticalAccuracy()) f.vacc = l.getVerticalAccuracyMeters();
        }
        if (l.hasSpeed()) f.speed = l.getSpeed();
        if (l.hasSpeedAccuracy()) f.sacc = l.getSpeedAccuracyMetersPerSecond();
        if (l.hasBearing()) f.bearing = l.getBearing();
        if (l.hasBearingAccuracy()) f.bacc = l.getBearingAccuracyDegrees();
        f.sats = sats;
        return f;
    }

    String toCsv() {
        return String.format(Locale.US, "%d,%d,%.7f,%.7f,%.1f,%.1f,%.1f,%.2f,%.2f,%.1f,%.1f,%d,%.3f",
                seg, t, lat, lon, acc, alt, vacc, speed, sacc, bearing, bacc, sats, press);
    }

    static Fix parse(String line) {
        String[] p = line.split(",");
        if (p.length < 12) return null;
        try {
            Fix f = new Fix();
            f.seg = Integer.parseInt(p[0]);
            f.t = Long.parseLong(p[1]);
            f.lat = Double.parseDouble(p[2]);
            f.lon = Double.parseDouble(p[3]);
            f.acc = Float.parseFloat(p[4]);
            f.alt = Double.parseDouble(p[5]);
            f.vacc = Float.parseFloat(p[6]);
            f.speed = Float.parseFloat(p[7]);
            f.sacc = Float.parseFloat(p[8]);
            f.bearing = Float.parseFloat(p[9]);
            f.bacc = Float.parseFloat(p[10]);
            f.sats = Integer.parseInt(p[11]);
            if (p.length > 12) f.press = Float.parseFloat(p[12]);
            return f;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}

package com.masar.tracker;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class Fmt {
    static String dist(double m) {
        if (m < 1000) return Math.round(m) + " m";
        return String.format(Locale.US, m < 10000 ? "%.2f km" : "%.1f km", m / 1000);
    }

    static String dur(double sec) {
        long s = Math.max(0, Math.round(sec));
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s / 60) % 60, s % 60);
    }

    static String speed(double mps) {
        return String.format(Locale.US, "%.1f km/h", mps * 3.6);
    }

    static String alt(double m) {
        return Double.isNaN(m) ? "—" : Math.round(m) + " m";
    }

    static String date(long t) {
        return new SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US).format(new Date(t));
    }
}

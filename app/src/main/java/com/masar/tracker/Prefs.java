package com.masar.tracker;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static final int[] ACC_CHOICES = {10, 15, 25, 40, 60};

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("masar", Context.MODE_PRIVATE);
    }

    static Profile profile(Context c) { return Profile.parse(sp(c).getString("profile", "DUNES")); }
    static void setProfile(Context c, Profile p) { sp(c).edit().putString("profile", p.name()).apply(); }

    static int maxAcc(Context c) { return sp(c).getInt("maxAcc", 25); }
    static void setMaxAcc(Context c, int v) { sp(c).edit().putInt("maxAcc", v).apply(); }

    static boolean showRaw(Context c) { return sp(c).getBoolean("showRaw", true); }
    static void setShowRaw(Context c, boolean v) { sp(c).edit().putBoolean("showRaw", v).apply(); }

    static boolean keepOn(Context c) { return sp(c).getBoolean("keepOn", false); }
    static void setKeepOn(Context c, boolean v) { sp(c).edit().putBoolean("keepOn", v).apply(); }

    static int layer(Context c) { return sp(c).getInt("layer", 0); }
    static void setLayer(Context c, int v) { sp(c).edit().putInt("layer", v).apply(); }

    static boolean batteryAsked(Context c) { return sp(c).getBoolean("batteryAsked", false); }
    static void setBatteryAsked(Context c) { sp(c).edit().putBoolean("batteryAsked", true).apply(); }

    /** "none", "start" or a waypoint id */
    static String target(Context c) { return sp(c).getString("target", "start"); }
    static void setTarget(Context c, String v) { sp(c).edit().putString("target", v).apply(); }

    static double[] lastView(Context c) {
        SharedPreferences s = sp(c);
        return new double[]{s.getFloat("vLat", 25f), s.getFloat("vLon", 42f), s.getFloat("vZoom", 4f)};
    }

    static void saveView(Context c, double lat, double lon, double zoom) {
        sp(c).edit().putFloat("vLat", (float) lat).putFloat("vLon", (float) lon).putFloat("vZoom", (float) zoom).apply();
    }
}

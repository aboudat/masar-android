package com.masar.tracker;

import android.app.Application;

import org.osmdroid.config.Configuration;
import org.osmdroid.config.IConfigurationProvider;

import java.io.File;

public class MasarApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        IConfigurationProvider c = Configuration.getInstance();
        c.load(this, getSharedPreferences("osmdroid", MODE_PRIVATE));
        c.setUserAgentValue(getPackageName() + "/" + BuildConfig.VERSION_NAME);
        File base = new File(getFilesDir(), "osmdroid");
        c.setOsmdroidBasePath(base);
        c.setOsmdroidTileCache(new File(base, "tiles"));
        // Every tile you look at is kept on the phone, so areas you previewed work offline.
        c.setTileFileSystemCacheMaxBytes(800L * 1024 * 1024);
        c.setTileFileSystemCacheTrimBytes(700L * 1024 * 1024);
    }
}

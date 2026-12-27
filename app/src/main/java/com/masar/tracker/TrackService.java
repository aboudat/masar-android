package com.masar.tracker;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.SystemClock;
import android.widget.Toast;

/** Keeps GPS recording alive with the screen off (foreground service, type=location). */
public class TrackService extends Service implements Recorder.Listener {
    static final String ACTION_PAUSE = "com.masar.tracker.PAUSE";
    static final String ACTION_RESUME = "com.masar.tracker.RESUME";
    static final String ACTION_STOP = "com.masar.tracker.STOP";
    private static final String CH = "recording";
    private static final int ID = 1;

    private long lastNotif;
    private Recorder.State lastState;

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationChannel ch = new NotificationChannel(CH, "Track recording", NotificationManager.IMPORTANCE_LOW);
        ch.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(ch);
        Recorder.get().addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Recorder r = Recorder.get();
        if (!goForeground()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent == null) {
            // Restarted by the system after the process was killed.
            if (r.state == Recorder.State.IDLE && TrackStore.hasActive(this) && Recorder.hasPerm(this)) r.recover(this);
        } else if (ACTION_PAUSE.equals(intent.getAction())) {
            r.pause();
        } else if (ACTION_RESUME.equals(intent.getAction())) {
            r.resume();
        } else if (ACTION_STOP.equals(intent.getAction())) {
            String id = r.stop(this);
            Toast.makeText(this, id != null ? "Track saved" : "Nothing recorded", Toast.LENGTH_SHORT).show();
        }
        if (r.state == Recorder.State.IDLE) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;
    }

    private boolean goForeground() {
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            else startForeground(ID, build());
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private Notification build() {
        Recorder r = Recorder.get();
        boolean paused = r.state == Recorder.State.PAUSED;
        String dist = r.result != null ? Fmt.dist(r.result.distance) : "0 m";
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_notif)
                .setContentTitle(paused ? "Recording paused" : "Recording track")
                .setContentText(dist + " · " + Fmt.dur(r.elapsedMs() / 1000.0))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setColor(0xFF1E6B52)
                .setContentIntent(open);
        if (!paused) {
            b.setUsesChronometer(true);
            b.setWhen(System.currentTimeMillis() - r.elapsedMs());
        } else {
            b.setShowWhen(false);
        }
        if (Build.VERSION.SDK_INT >= 31) b.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, paused ? R.drawable.ic_play : R.drawable.ic_pause_w),
                paused ? "Resume" : "Pause", action(paused ? ACTION_RESUME : ACTION_PAUSE, 1)).build());
        b.addAction(new Notification.Action.Builder(
                Icon.createWithResource(this, R.drawable.ic_stop), "Finish & save", action(ACTION_STOP, 2)).build());
        return b.build();
    }

    private PendingIntent action(String a, int code) {
        return PendingIntent.getService(this, code, new Intent(this, TrackService.class).setAction(a),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onRecorderUpdate() {
        Recorder r = Recorder.get();
        if (r.state == Recorder.State.IDLE) return;
        long now = SystemClock.elapsedRealtime();
        if (r.state != lastState || now - lastNotif > 5000) {
            lastState = r.state;
            lastNotif = now;
            getSystemService(NotificationManager.class).notify(ID, build());
        }
    }

    @Override
    public void onDestroy() {
        Recorder.get().removeListener(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

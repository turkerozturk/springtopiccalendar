package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.app.*;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;

public final class VisitService extends Service implements LocationListener {
    private static final String STOP = "stop";
    private static final String CHANNEL = "place-visits";
    private static final int NOTICE = 7806;
    private static VisitService current;
    private static boolean visible;
    private LocationManager manager;
    private Journal journal;
    private JSONObject prefs;
    private Visits visits;
    private long generation, interval, previous;
    private boolean background;
    private float lastAccuracy, acceptedAccuracy;
    private long lastSample;

    static String diagnostic(MainActivity a) {
        if (!running(a.journal)) return a.getString(R.string.geo_wait);
        VisitService s = current;
        if (s.lastSample == 0) return a.getString(R.string.geo_wait_fix);
        long age = (SystemClock.elapsedRealtime() - s.lastSample) / 1000;
        int label = s.lastAccuracy > s.prefs.optInt("accuracy", 50) ? R.string.geo_poor : R.string.geo_fix;
        return a.getString(label, Math.round(s.lastAccuracy), age);
    }
    private final List<String> providers = new ArrayList<>();

    static boolean permission(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    // null means unknown. Only a fresh, definite outside fix may select an outdoor routine.
    static java.util.Set<String> places(MainActivity a) {
        VisitService s = current;
        if (!running(a.journal) || s.visits == null || s.generation != Visits.catalogGeneration) return null;
        try {
            if (!permission(a) || !available(a, s.prefs.optBoolean("battery"))) return null;
            return s.visits.places(SystemClock.elapsedRealtime());
        } catch (RuntimeException unavailable) { return null; }
    }

    static boolean running(Journal j) {
        return current != null && current.journal.profile.equals(j.profile);
    }

    static boolean available(Context c, boolean battery) {
        LocationManager lm = c.getSystemService(LocationManager.class);
        return lm != null && (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                || (!battery && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)));
    }

    // Only an explicitly enabled profile can start, and only from a visible activity.
    static void resume(MainActivity a, boolean restart) {
        visible = true;
        try {
            JSONObject p = a.paired() ? Visits.settings(a.journal) : new JSONObject();
            if (!p.optBoolean("on") || !permission(a)) {
                if (current != null) current.finish();
                return;
            }
            if (current != null) {
                if (!restart && running(a.journal)) return;
                current.finish();
            }
            if (!available(a, p.optBoolean("battery"))) return;
            Intent intent = new Intent(a, VisitService.class).putExtra("profile", a.journal.profile);
            if (p.optBoolean("background")) a.startForegroundService(intent);
            else a.startService(intent);
        } catch (RuntimeException failure) { a.toast(a.getString(R.string.geo_failed)); }
    }

    static void hidden() {
        visible = false;
        if (current != null && !current.background) current.finish();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            Vault v = DeviceVault.open(this);
            String profile = Journal.active(v);
            if (STOP.equals(intent.getAction())) {
                if (profile.equals(intent.getStringExtra("profile"))) {
                    Visits.disable(new Journal(v, profile));
                    finish();
                }
                return START_NOT_STICKY;
            }
            if (current == this) detach();
            journal = new Journal(v, profile);
            prefs = Visits.settings(journal);
            background = prefs.optBoolean("background");
            if (profile.isEmpty() || !profile.equals(intent.getStringExtra("profile")) ||
                    !prefs.optBoolean("on") || !permission(this) || (!background && !visible)) {
                finish();
                return START_NOT_STICKY;
            }
            if (background) notifyTracking();
            else stopForeground(STOP_FOREGROUND_REMOVE);
            manager = getSystemService(LocationManager.class);
            interval = prefs.optInt("seconds", 60) * 1000L;
            previous = lastSample = 0;
            visits = null;
            reload();
            for (String provider : manager.getAllProviders()) {
                if (LocationManager.NETWORK_PROVIDER.equals(provider) ||
                        (!prefs.optBoolean("battery") && LocationManager.GPS_PROVIDER.equals(provider))) {
                    manager.requestLocationUpdates(provider, interval, 0, this);
                    providers.add(provider);
                }
            }
            if (providers.isEmpty()) throw new IllegalStateException();
            current = this;
        } catch (RuntimeException failure) { failed(); }
        return START_NOT_STICKY;
    }

    private void reload() {
        generation = Visits.catalogGeneration;
        Catalog data = new Catalog(journal.catalog());
        if (visits == null) visits = new Visits(journal, data, prefs);
        else visits.refresh(data);
    }

    private void notifyTracking() {
        Context c = AppLanguage.wrap(this);
        String title = c.getString(R.string.geo_title);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW));
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent stop = PendingIntent.getService(this, NOTICE,
                new Intent(this, VisitService.class).setAction(STOP).putExtra("profile", journal.profile), flags);
        startForeground(NOTICE, new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_topic)
                .setContentTitle(title).setContentText(c.getString(R.string.geo_tracking))
                .setContentIntent(PendingIntent.getActivity(this, NOTICE, new Intent(this, MainActivity.class), flags))
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOngoing(true)
                .addAction(new Notification.Action.Builder((android.graphics.drawable.Icon) null,
                        c.getString(R.string.geo_stop), stop).build()).build());
    }

    @Override public void onLocationChanged(Location fix) {
        if (current != this) return;
        try {
            if (!permission(this) || !journal.profile.equals(Journal.active(journal.vault))) { finish(); return; }
            long elapsed = fix.getElapsedRealtimeNanos() / 1000000;
            long age = SystemClock.elapsedRealtime() - elapsed;
            if (age < 0 || age > 30000 || !fix.hasAccuracy() || elapsed <= lastSample) return;
            lastSample = elapsed;
            lastAccuracy = fix.getAccuracy();
            if (lastAccuracy > prefs.optInt("accuracy", 50)
                    || (previous > 0 && elapsed - previous < interval * 9 / 10
                    && lastAccuracy >= acceptedAccuracy * .75f)) return;
            // A network fix must not suppress a much more precise GPS fix from the same interval.
            acceptedAccuracy = lastAccuracy;
            if (generation != Visits.catalogGeneration) reload();
            previous = elapsed;
            float[] result = new float[1];
            if (visits.accept(System.currentTimeMillis() - age, elapsed, fix.getAccuracy(), (lat, lon) -> {
                Location.distanceBetween(fix.getLatitude(), fix.getLongitude(), lat, lon, result);
                return result[0];
            })) {
                Sync.generation++;
                if (journal.config().optBoolean("auto")) SyncJob.schedule(this);
            }
        } catch (RuntimeException failure) { failed(); }
    }

    @Override public void onProviderDisabled(String provider) {
        if (current == this && !available(this, prefs.optBoolean("battery"))) visits.gap();
    }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}
    @Override public IBinder onBind(Intent intent) { return null; }

    private void detach() {
        if (current == this) current = null;
        if (manager != null) try { manager.removeUpdates(this); } catch (RuntimeException ignored) {}
        providers.clear();
    }
    private void failed() {
        finish();
        Toast.makeText(this, AppLanguage.wrap(this).getString(R.string.geo_failed), Toast.LENGTH_LONG).show();
    }
    private void finish() {
        detach();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }
    @Override public void onDestroy() {
        detach();
        super.onDestroy();
    }
}

package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.*;
import android.net.Uri;
import android.os.*;
import android.widget.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.regex.Pattern;

final class GpsNote implements LocationListener {
    private static final int REQUEST = 803;
    private static final Pattern POINT = Pattern.compile(
            "(?im)^\\h*gpscoordinates:\\h+(\\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d:\\d\\d)\\h+([+-]?\\d+(?:\\.\\d+)?)\\h+([+-]?\\d+(?:\\.\\d+)?)\\h*$");
    private final MainActivity a;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> stop(true);
    private EditText target;
    private long started;
    private Consumer<Location> receiver;
    private LocationManager manager;
    GpsNote(MainActivity activity) { a = activity; }

    void tools(LinearLayout body, EditText note) {
        a.pair(body, a.soft(a.getString(R.string.gps_add), () -> {
            capture(note, fix -> {
                String before = note.getText().toString();
                String next = append(before, LocalDateTime.now(), fix.getLatitude(), fix.getLongitude());
                if (next.length() > 65536) { a.toast(a.getString(R.string.note_limit)); return; }
                note.append(next.substring(before.length()) + (next.length() < 65536 ? "\n" : ""));
                note.requestFocus();
                note.setSelection(note.length());
            });
        }), a.soft(a.getString(R.string.gps_list), () -> list(note.getText().toString())));
        cancelOnDetach(note);
    }

    private boolean silent;

    private boolean allowed() {
        return VisitService.permission(a) ||
                a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    void capture(EditText note, Consumer<Location> callback) { capture(note, callback, false); }

    void capture(EditText note, Consumer<Location> callback, boolean automatic) {
        stop(false);
        if (automatic && !allowed()) return;
        silent = automatic;
        target = note;
        receiver = callback;
        if (allowed()) start();
        else a.requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                Manifest.permission.ACCESS_FINE_LOCATION}, REQUEST);
    }

    void cancelOnDetach(EditText note) {
        note.addOnAttachStateChangeListener(new android.view.View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(android.view.View v) {}
            public void onViewDetachedFromWindow(android.view.View v) { if (target == note) stop(false); }
        });
    }

    void permission(int code) {
        if (code != REQUEST || target == null) return;
        if (allowed()) start();
        else stop(true);
    }

    private void start() {
        try {
            manager = a.getSystemService(LocationManager.class);
            started = SystemClock.elapsedRealtimeNanos();
            boolean listening = false;
            Location recent = null;
            for (String id : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                if (LocationManager.GPS_PROVIDER.equals(id) && !VisitService.permission(a)) continue;
                try {
                    if (!manager.isProviderEnabled(id)) continue;
                    if (silent) {
                        // A quick camera launch may hide the activity before the next fix.
                        Location last = manager.getLastKnownLocation(id);
                        if (last != null && last.hasAccuracy() && last.getElapsedRealtimeNanos() > 0 &&
                                started - last.getElapsedRealtimeNanos() <= 10_000_000_000L &&
                                (recent == null || last.getAccuracy() < recent.getAccuracy())) recent = last;
                    }
                    manager.requestLocationUpdates(id, 0, 0, this);
                    listening = true;
                } catch (SecurityException | IllegalArgumentException unavailable) { /* Try the other provider. */ }
            }
            if (recent != null) {
                Consumer<Location> callback = receiver;
                stop(false);
                callback.accept(recent);
                return;
            }
            if (!listening) { stop(true); return; }
            if (!silent) a.toast(a.getString(R.string.gps_wait));
            handler.postDelayed(timeout, 25000);
        } catch (RuntimeException e) { stop(true); }
    }

    void stop(boolean error) {
        handler.removeCallbacks(timeout);
        if (manager != null) try { manager.removeUpdates(this); } catch (RuntimeException ignored) {}
        manager = null;
        target = null;
        receiver = null;
        if (error && !silent) a.toast(a.getString(R.string.gps_error));
    }

    static String append(String text, LocalDateTime now, double lat, double lon) {
        String stamp = DateTimeFormatter.ofPattern("yyyy-dd-MM HH:mm:ss", Locale.ROOT).format(now);
        return text + (text.isEmpty() || text.endsWith("\n") ? "" : "\n")
                + String.format(Locale.ROOT, "gpscoordinates: %s %.6f %.6f", stamp, lat, lon);
    }

    @Override public void onLocationChanged(Location fix) {
        if (target == null || manager == null || !target.isAttachedToWindow() ||
                fix.getElapsedRealtimeNanos() < started || !fix.hasAccuracy()) return;
        var callback = receiver;
        stop(false);
        callback.accept(fix);
        a.toast("GPS ±" + Math.round(fix.getAccuracy()) + " m");
    }
    @Override public void onProviderEnabled(String provider) {}
    @Override public void onProviderDisabled(String provider) {}
    @Override public void onStatusChanged(String provider, int status, Bundle extras) {}

    private void list(String text) {
        var matches = POINT.matcher(text);
        LinearLayout panel = a.inset(12);
        while (matches.find()) {
            String lat = matches.group(2), lon = matches.group(3);
            if (Math.abs(Double.parseDouble(lat)) > 90 || Math.abs(Double.parseDouble(lon)) > 180) continue;
            String label = matches.group(1) + "\n" + lat + "  " + lon;
            panel.addView(a.soft(label, () -> {
                String[] urls = {"https://www.google.com/maps/search/?api=1&query="+lat+"%2C"+lon,
                        "https://www.openstreetmap.org/?mlat="+lat+"&mlon="+lon+"#map=17/"+lat+"/"+lon,
                        "https://yandex.com/maps/?pt="+lon+","+lat+"&z=17"};
                a.showDialog(new android.app.AlertDialog.Builder(a).setTitle(label)
                        .setItems(new String[]{"Google Maps","OpenStreetMap","Yandex"}, (d,i) -> {
                            try { a.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(urls[i]))); }
                            catch (android.content.ActivityNotFoundException e) { a.toast(a.getString(R.string.gps_error)); }
                        }).create());
            }), -1, -2);
        }
        if (panel.getChildCount() == 0) a.toast(a.getString(R.string.gps_empty));
        else a.dialog(a.getString(R.string.gps_list), panel, null, null);
    }
}

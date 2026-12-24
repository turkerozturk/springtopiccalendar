package com.turkerozturk.dtt.mobile;

import android.annotation.SuppressLint;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.os.Build;
import android.provider.Settings;

import org.json.JSONObject;

import static com.turkerozturk.dtt.mobile.Json.set;

public final class IdleAlarm extends BroadcastReceiver {
    static final String CHANNEL = "dtt.idle";
    static final String OPEN = "com.turkerozturk.dtt.mobile.ADD_TIME";
    private static final String RING = "dtt.idle.RING";
    private static final String MUTE = "dtt.idle.MUTE";
    private static final int ID = 701;
    private static final int FLAGS = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;

    static void channel(Context context) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, context.getString(R.string.idle_channel), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(Settings.System.DEFAULT_NOTIFICATION_URI, new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT).build());
        channel.enableVibration(true);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    static boolean precise(Context context) {
        return Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager.class).canScheduleExactAlarms();
    }

    private static PendingIntent intent(Context context, String action) {
        return PendingIntent.getBroadcast(context, ID, new Intent(context, IdleAlarm.class).setAction(action), FLAGS);
    }

    static void mute(Context context, boolean mute) {
        Vault vault = DeviceVault.open(context);
        String key = "clock/" + Journal.active(vault);
        JSONObject clock = vault.get(key);
        set(clock, "muted", mute);
        vault.put(key, clock);
        reschedule(context);
    }

    static void reschedule(Context context) { schedule(context, false); }

    @SuppressLint({"ScheduleExactAlarm", "MissingPermission"})
    private static void schedule(Context context, boolean ringing) {
        context = context.getApplicationContext();
        Vault vault = DeviceVault.open(context);
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        NotificationManager notices = context.getSystemService(NotificationManager.class);
        PendingIntent intent = intent(context, RING);
        alarms.cancel(intent);
        if (!ringing) notices.cancel(ID);
        String profile = Journal.active(vault);
        JSONObject prefs = vault.get("alarm");
        if (profile.isEmpty() || !prefs.optBoolean("on") || !notices.areNotificationsEnabled()) return;
        Journal journal = new Journal(vault, profile);
        JSONObject clock = journal.clock();
        if (clock.optBoolean("muted")) return;
        long now = System.currentTimeMillis();
        long since = Journal.idleStart(clock.optLong("since"), now, journal.zone());
        long delay = prefs.optInt("minutes", 15) * 60000L;
        long due = Math.max(since + delay, clock.optLong("lastAlarm") + delay);
        if (ringing && now >= due) {
            Intent open = new Intent(context, MainActivity.class).setAction(OPEN)
                    .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            PendingIntent tap = PendingIntent.getActivity(context, ID, open, FLAGS);
            Context labels = AppLanguage.wrap(context);
            Notification notification = new Notification.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_alarm).setContentTitle(labels.getString(R.string.idle_channel))
                    .setContentText(labels.getString(R.string.idle_prompt))
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setCategory(Notification.CATEGORY_REMINDER)
                    .setAutoCancel(true).setContentIntent(tap)
                    .addAction(new Notification.Action.Builder(null, labels.getString(R.string.idle_add_action), tap).build())
                    .addAction(new Notification.Action.Builder(null, labels.getString(R.string.mute_action), intent(context, MUTE)).build())
                    .build();
            notices.notify(ID, notification);
            set(clock, "lastAlarm", now);
            vault.put("clock/" + profile, clock);
            due = now + delay;
        }
        due = Math.max(now + 1000, due);
        if (precise(context)) {
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, intent);
                return;
            } catch (SecurityException revoked) { /* Permission changed after the check. */ }
        }
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, intent);
    }

    @Override public void onReceive(Context context, Intent event) {
        if (MUTE.equals(event.getAction())) mute(context, true);
        else schedule(context, RING.equals(event.getAction()));
    }
}

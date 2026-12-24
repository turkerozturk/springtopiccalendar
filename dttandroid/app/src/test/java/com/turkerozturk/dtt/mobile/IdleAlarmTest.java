package com.turkerozturk.dtt.mobile;

import android.app.AlarmManager;
import android.app.Application;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.os.SystemClock;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class IdleAlarmTest {
    @Test public void notificationActionMutesOnlyThisCycle() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        DeviceVault vault = TestVault.fresh();
        SystemClock.setCurrentTimeMillis(1797926400000L);
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("zone", "Europe/Istanbul", "name", "Ev"));
        vault.put("clock/home", obj("since", System.currentTimeMillis() - 360000));
        vault.put("alarm", obj("on", true, "minutes", 2));
        IdleAlarm.channel(app);
        NotificationManager notices = app.getSystemService(NotificationManager.class);
        shadowOf(notices).setNotificationsEnabled(true);
        AlarmManager alarms = app.getSystemService(AlarmManager.class);
        IdleAlarm.reschedule(app);
        assertNotNull(shadowOf(alarms).peekNextScheduledAlarm());
        app.getSharedPreferences("display", 0).edit().putString("language", "tr").apply();
        new IdleAlarm().onReceive(app, new Intent("dtt.idle.RING"));
        Notification notification = shadowOf(notices).getNotification(701);
        assertNotNull(notification);
        assertEquals(2, notification.actions.length);
        assertEquals("Boşta geçen süre", notification.extras.getString(Notification.EXTRA_TITLE));
        assertEquals("Süre ekle", notification.actions[0].title.toString());
        Intent mute = shadowOf(notification.actions[1].actionIntent).getSavedIntent();
        new IdleAlarm().onReceive(app, mute);
        assertTrue(vault.get("clock/home").optBoolean("muted"));
        assertNull(shadowOf(notices).getNotification(701));
        assertNull(shadowOf(alarms).peekNextScheduledAlarm());
        IdleAlarm.mute(app, false);
        assertNotNull(shadowOf(alarms).peekNextScheduledAlarm());
    }
}

package com.turkerozturk.dtt.mobile;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.util.ReflectionHelpers;
import static com.turkerozturk.dtt.mobile.Json.obj;
import static com.turkerozturk.dtt.mobile.SoundState.*;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk={26,35})
public class SoundScreenTest {
    @Before public void reset() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
        RuntimeEnvironment.getApplication().getSharedPreferences("sound.options",0).edit().clear().commit();
        ReflectionHelpers.setStaticField(SoundService.class,"current",null);
    }

    private View find(View v, String label) {
        if (v instanceof TextView t && label.contentEquals(t.getText())) return v;
        if (v instanceof ViewGroup group) for (int i=0;i<group.getChildCount();i++) {
            View found = find(group.getChildAt(i),label);
            if (found != null) return found;
        }
        return null;
    }

    @Test public void opensFromTodayAndSavesLevelsWithoutChangingJournalOrIdleClock() throws Exception {
        var vault = TestVault.fresh();
        vault.put("server/home",obj("name","Home","zone","Europe/Istanbul"));
        vault.put("active",obj("profile","home"));
        long since = System.currentTimeMillis() - 120000;
        vault.put("clock/home",obj("since",since));
        var main = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = main.get();
        find(a.root,"♫").performClick();
        Intent launch = Shadows.shadowOf(a).getNextStartedActivity();
        assertEquals(SoundActivity.class.getName(),launch.getComponent().getClassName());
        var controller = Robolectric.buildActivity(SoundActivity.class,launch).setup();
        var page = controller.get();
        assertNotNull(find(page.root,"00:25:00"));
        assertEquals(16,page.getResources().getStringArray(R.array.clock_names).length);
        for (Key k : new Key[]{Key.TICK_LEVEL,Key.BEAT_LEVEL,Key.NOISE_LEVEL,Key.METRO_LEVEL,Key.BELL_LEVEL})
            SoundService.set(page,k,k.ordinal());
        for (int layer : new int[]{TIMER,BEATS,NOISE,METRO}) SoundService.toggle(page,layer);
        controller.pause().stop().destroy();
        assertTrue(SoundService.state(a).plays(TIMER));
        assertTrue(SoundService.state(a).plays(METRO));
        SoundService.state(a).stopAll(android.os.SystemClock.elapsedRealtime());
        ReflectionHelpers.setStaticField(SoundService.class,"current",null);
        assertFalse(SoundService.state(a).active(android.os.SystemClock.elapsedRealtime()));
        for (Key k : new Key[]{Key.TICK_LEVEL,Key.BEAT_LEVEL,Key.NOISE_LEVEL,Key.METRO_LEVEL,Key.BELL_LEVEL})
            assertEquals(k.ordinal(),SoundService.state(a).get(k));
        assertEquals(since,a.journal.clock().optLong("since"));
        assertTrue(a.journal.pending().isEmpty());
        main.pause().stop().destroy();
    }

    @Test public void mutedPomodoroUsesItsOwnForegroundNotificationAndStopsCleanly() throws Exception {
        TestVault.fresh();
        var controller = Robolectric.buildService(SoundService.class).create();
        var service = controller.get();
        var s = SoundService.state(service);
        s.set(Key.TICKS, 0, 0);
        s.toggle(TIMER, android.os.SystemClock.elapsedRealtime());
        service.onStartCommand(new Intent(service,SoundService.class),0,1);
        var shadow = Shadows.shadowOf(service);
        assertNotEquals(701,shadow.getLastForegroundNotificationId());
        assertEquals("dtt.focus",shadow.getLastForegroundNotification().getChannelId());
        assertTrue(s.plays(TIMER));
        service.onStartCommand(new Intent("dtt.focus.STOP"),0,2);
        assertTrue(shadow.isStoppedBySelf());
        assertFalse(s.plays(TIMER));
        controller.destroy();
        assertTrue(shadow.isForegroundStopped());
    }
}

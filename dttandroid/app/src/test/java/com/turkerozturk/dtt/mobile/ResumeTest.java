package com.turkerozturk.dtt.mobile;

import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.TextView;

import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class ResumeTest {
    @org.junit.Before public void disableAnimations() {
        // Keep window recreation and focus dispatch active, without advancing through endless frames.
        org.robolectric.util.ReflectionHelpers.callStaticMethod(android.animation.ValueAnimator.class,
                "setDurationScale", org.robolectric.util.ReflectionHelpers.ClassParameter.from(float.class, 0f));
    }

    private static View find(View view, String label) {
        if (view instanceof TextView text && label.contentEquals(text.getText())) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View match = find(group.getChildAt(i), label);
            if (match != null) return match;
        }
        return null;
    }

    private static Journal profile(DeviceVault vault) {
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("name", "Ev", "zone", "Europe/Istanbul"));
        vault.put("clock/home", obj("since", System.currentTimeMillis() - 60000));
        return new Journal(vault, "home");
    }

    @Test public void unreadableCatalogDoesNotBlockLaunchResumeOrReplacement() throws Exception {
        DeviceVault vault = TestVault.fresh();
        Journal journal = profile(vault);
        String date = journal.today();
        journal.edit(date, "1", "new", obj("kind", "SET", "note", "Bulaşık"));
        journal.attach(date, "1", "a.txt", new byte[]{7,8});
        vault.put("scratch", obj("text", "Deneme"));
        vault.put("catalog/home", obj("topics", new JSONArray()));
        vault.getWritableDatabase().execSQL("UPDATE vault SET data=zeroblob(64) WHERE k='catalog/home'");
        assertThrows(IllegalStateException.class, () -> vault.read("catalog/home"));

        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        controller.pause().resume();
        assertTrue(a.paired());
        assertTrue(a.catalog.unavailable);
        assertNotNull(find(a.root, a.getString(R.string.get_topics)));
        assertNotNull(find(a.root, "Topic #1"));
        assertNotNull(find(a.root, "Bulaşık"));
        assertThrows(IllegalStateException.class, () -> vault.read("catalog/home"));
        JSONArray topics = new JSONArray();
        for (int i = 1; i <= 1500; i++) topics.put(obj("id", i, "name", "Yürüyüş " + i));
        new CatalogCache(vault, "home").replace(obj("topics", topics));
        assertTrue(vault.keys("catalog-parts/home/").size() > 1);
        controller.pause().stop().destroy();

        var reopened = Robolectric.buildActivity(MainActivity.class).setup();
        assertEquals(1500, reopened.get().catalog.topics.size());
        assertNotNull(find(reopened.get().root, "Yürüyüş 1"));
        assertEquals(2, Journal.count(journal.day(date).optJSONObject("1")));
        assertArrayEquals(new byte[]{7,8}, vault.read(vault.keys("file/").get(0)));
        assertEquals("Deneme", vault.get("scratch").optString("text"));
        reopened.pause().stop().destroy();
    }

    @Test public void failedBindingDoesNotRunTodayOrClearStorageOnResume() throws Exception {
        DeviceVault vault = TestVault.fresh();
        profile(vault);
        vault.getWritableDatabase().execSQL("UPDATE vault SET data=zeroblob(64) WHERE k='active'");
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        controller.pause().resume();
        MainActivity a = controller.get();
        assertNull(a.journal);
        assertNotNull(find(a.root, a.getString(R.string.retry)));
        assertEquals("Ev", vault.get("server/home").optString("name"));
        controller.pause().stop().destroy();
    }

    @Test @Config(qualifiers = "tr-rTR")
    public void englishDefaultAndLocalLanguageSelectionSurviveRelaunch() throws Exception {
        DeviceVault vault = TestVault.fresh();
        var status = SyncStatus.failure(MobileApi.error(404, "info"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        assertEquals("Settings", a.getString(R.string.tab_settings));
        assertTrue(SyncStatus.describe(a, status).startsWith("Mobile API not found"));
        assertNotNull(find(a.root, "＋ Add server"));
        find(a.root, "Türkçe").performClick();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(AppLanguage.turkish(a));
        assertNotNull(find(controller.get().root, "＋ Sunucu ekle"));
        controller.pause().stop().destroy();

        var reopened = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity tr = reopened.get();
        assertNotNull(find(tr.root, "＋ Sunucu ekle"));
        assertTrue(SyncStatus.describe(tr, status).startsWith("Mobil API bulunamadı"));
        assertEquals("Boşta geçen süre", AppLanguage.wrap(tr.getApplication()).getString(R.string.idle_channel));
        find(tr.root, "English").performClick();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertFalse(AppLanguage.turkish(tr));
        assertNotNull(find(reopened.get().root, "＋ Add server"));
        assertTrue(vault.keys("server/").isEmpty());
        reopened.pause().stop().destroy();
    }

    @Test @Config(sdk = 35)
    public void stepPermissionIsOnlyRequestedByOptInAndDenialKeepsEntriesUsable() throws Exception {
        DeviceVault vault = TestVault.fresh();
        Journal journal = profile(vault);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.show(MainActivity.SETTINGS);
        var shadow = org.robolectric.Shadows.shadowOf(a);
        assertNull(shadow.getLastRequestedPermission());
        find(a.root, a.getString(R.string.health_toggle)).performClick();
        var request = shadow.getLastRequestedPermission();
        assertEquals(SamsungSteps.REQUEST, request.requestCode);
        assertArrayEquals(new String[]{"android.permission.health.READ_STEPS"}, request.requestedPermissions);
        a.onRequestPermissionsResult(request.requestCode, request.requestedPermissions,
                new int[]{android.content.pm.PackageManager.PERMISSION_DENIED});
        a.show(MainActivity.TODAY);
        assertNotNull(find(a.root, a.getString(R.string.health_no_permission)));
        assertNotNull(find(a.root, a.getString(R.string.new_entry)));
        a.show(MainActivity.SETTINGS);
        find(a.root, a.getString(R.string.health_toggle)).performClick();
        a.show(MainActivity.TODAY);
        assertFalse(SamsungSteps.enabled(a));
        assertNull(find(a.root, "Samsung Health"));
        assertTrue(journal.pending().isEmpty());
        controller.pause().stop().destroy();
    }

    @Test public void stepsAreOffByDefaultAndUnavailableOnOreo() throws Exception {
        DeviceVault vault = TestVault.fresh();
        profile(vault);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        assertFalse(SamsungSteps.enabled(a));
        assertNull(find(a.root, "Samsung Health"));
        a.show(MainActivity.SETTINGS);
        CheckBox toggle = (CheckBox) find(a.root, a.getString(R.string.health_toggle));
        assertFalse(toggle.isChecked());
        assertEquals(android.os.Build.VERSION.SDK_INT >= 34, toggle.isEnabled());
        controller.pause().stop().destroy();
    }
}

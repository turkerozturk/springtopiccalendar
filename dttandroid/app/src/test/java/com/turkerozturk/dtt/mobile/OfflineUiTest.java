package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.view.View;
import android.view.WindowManager;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.widget.Button;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import org.json.JSONArray;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;

import java.util.Random;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {26, 35})
public class OfflineUiTest {
    @org.junit.Before public void controlFrames() {
        // Stop cursor and ripple animations from advancing Robolectric’s clock indefinitely.
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16));
    }

    private static View find(View view, String label) {
        if (view instanceof TextView text && text.getText().toString().equals(label)) return view;
        if (view instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            View result = find(group.getChildAt(i), label);
            if (result != null) return result;
        }
        return null;
    }

    private static void click(View parent, String label) {
        View button = find(parent, label);
        assertNotNull("Missing " + label, button);
        button.performClick();
    }

    private static AlertDialog dialog() { return ShadowAlertDialog.getLatestAlertDialog(); }
    private static void ok() { dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); }

    private static EditText editor(View v) {
        if (v instanceof EditText field) return field;
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++) {
            EditText field = editor(group.getChildAt(i));
            if (field != null) return field;
        }
        return null;
    }

    private static EditText checkFilter() {
        var window = dialog().getWindow();
        assertEquals(0, window.getAttributes().flags & WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        View root = window.getDecorView();
        EditText filter = editor(root);
        assertNotNull(filter);
        assertTrue(filter.onCheckIsTextEditor());
        assertTrue(filter.getShowSoftInputOnFocus());
        assertTrue(filter.requestFocus());
        filter.setText("yuruyus");
        assertNotNull(find(root, "Yürüyüş"));
        assertNull(find(root, "İş"));
        return filter;
    }

    @Test public void offlineEntryAndSplit() throws Exception {
        DeviceVault vault = TestVault.fresh();
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("display", 0)
                .edit().putString("language", "tr").apply();
        byte[] bytes = new byte[256 * 1024 * 9];
        new Random(3).nextBytes(bytes);
        vault.write("blob", bytes);
        assertArrayEquals(bytes, vault.read("blob"));

        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        assertNotNull(find(a.root, "＋ Sunucu ekle"));
        click(a.root, "Not");
        assertNotNull(find(a.root, "Hızlı not"));
        EditText scratch = ReflectionHelpers.getField(a, "scratch");
        scratch.setText("Sadece burada");
        click(a.root, "Ayarlar");
        assertEquals("Sadece burada", vault.get("scratch").optString("text"));

        vault.put("server/demo", obj("name", "Ev", "url", "http://127.0.0.1:8081", "zone", "Europe/Istanbul", "http", true));
        vault.put("catalog/demo", obj("topics", new JSONArray()
                .put(obj("name", "Yürüyüş", "id", "1", "categoryId", "1"))
                .put(obj("name", "İş", "id", "2", "categoryId", "1"))));
        vault.put("active", obj("profile", "demo"));
        android.os.SystemClock.setCurrentTimeMillis(1797926400000L);
        vault.put("clock/demo", obj("since", System.currentTimeMillis() - 120000));
        a.bind();
        a.show(MainActivity.TODAY);
        Button counter = ReflectionHelpers.getField(a, "counter");
        Spanned text = (Spanned) counter.getText();
        RelativeSizeSpan span = text.getSpans(0, text.length(), RelativeSizeSpan.class)[0];
        assertTrue(span.getSizeChange() >= 1.6f);
        assertEquals("00:02:00", text.subSequence(text.getSpanStart(span), text.getSpanEnd(span)).toString());
        click(a.root, "＋ Kayıt");
        checkFilter();
        click(dialog().getWindow().getDecorView(), "＋");
        ok();
        click(a.root, "✓ Bitir");
        assertNotNull(find(a.root, "✓ Bitti"));
        ((Button) ReflectionHelpers.getField(a, "counter")).performClick();
        checkFilter().setText("");
        View choices = dialog().getWindow().getDecorView();
        for (String name : new String[]{"Yürüyüş", "İş"}) {
            ((View) find(choices, name).getParent().getParent()).performClick();
        }
        ok();
        ok();
        assertEquals(2, a.journal.pending().size());
        click(a.root, "Ayarlar");
        click(a.root, "Güvenlik durumu");
        dialog().dismiss();
        controller.pause().stop().destroy();
    }

    @Test public void createWithoutNetworkFilterTodayAndOpenGridWithCompactHeader() throws Exception {
        DeviceVault vault = TestVault.fresh();
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("name", "Home", "zone", "Europe/Istanbul"));
        vault.put("clock/home", obj("since", System.currentTimeMillis() - 120000));
        JSONArray topics = new JSONArray();
        for (int i = 1; i <= 12; i++) topics.put(obj("name", "Shelf " + i, "id", i));
        vault.put("catalog/home", obj("topics", topics));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root, a.getString(R.string.new_entry));
        AlertDialog picker = dialog();
        View body = picker.getWindow().getDecorView();
        editor(body).setText("Table");
        click(body, a.getString(R.string.create_topic));
        ok();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        AlertDialog edit = dialog();
        assertFalse(picker.isShowing());
        assertTrue(edit.isShowing());
        ok();
        assertEquals(1, a.journal.pending().size());
        assertTrue(a.journal.pending().get(0).topic.startsWith("-"));
        assertNotNull(find(a.root, "Table"));
        EditText filter = editor(a.root);
        filter.setText("shelf");
        assertNull(find(a.root, "Table"));
        filter.setText("");
        click(a.root, "⌃");
        controller.pause().resume();
        assertNotNull(find(a.root, "⌄"));
        click(a.root, a.getString(R.string.grid_view));
        assertNotNull(find(a.root, "Table"));
        click(a.root, "Shelf 11");
        assertTrue(dialog().isShowing());
        dialog().dismiss();
        click(a.root, a.getString(R.string.list_view));
        assertNull(find(a.root, "Shelf 11"));
        controller.pause().stop().destroy();
    }

    @Test public void compactClockCanBeSetWhileServerIsOffOnlyAfterConfirmation() throws Exception {
        DeviceVault vault = TestVault.fresh();
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("name", "Home", "zone", "Europe/Istanbul"));
        long old = System.currentTimeMillis() - 120000;
        vault.put("clock/home", obj("since", old));
        vault.put("catalog/home", obj("topics", new JSONArray().put(obj("name", "Walk", "id", 1))));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        if (find(a.root, "⌃") != null) click(a.root, "⌃");
        click(a.root, "⇄");
        AlertDialog transfer = dialog();
        View body = transfer.getWindow().getDecorView();
        assertNotNull(find(body, a.getString(R.string.idle_to_web)));
        assertFalse(new PhoneClock(a.journal).enabled);
        click(body, a.getString(R.string.idle_manual));
        View manual = dialog().getWindow().getDecorView();
        editor(manual).setText("23:55");
        click(manual, a.getString(R.string.idle_yesterday));
        long expected = new PhoneClock(a.journal).manualStart("23:55", true, System.currentTimeMillis());
        ok();
        assertEquals(old, a.journal.clock().optLong("since"));
        ok();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertEquals(expected, a.journal.clock().optLong("since"));
        transfer.dismiss();
        controller.pause().resume();
        assertEquals(expected, (long) ReflectionHelpers.getField(a, "since"));
        assertTrue(a.journal.pending().isEmpty());
        controller.pause().stop().destroy();
    }
}

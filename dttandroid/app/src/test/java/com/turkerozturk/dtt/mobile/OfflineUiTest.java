package com.turkerozturk.dtt.mobile;

import android.app.AlertDialog;
import android.view.View;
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

    @Test public void offlineEntryAndSplit() throws Exception {
        DeviceVault vault = TestVault.fresh();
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
        click(a.root, "＋ Kayıt");
        click(dialog().getWindow().getDecorView(), "＋");
        ok();
        click(a.root, "✓ Bitir");
        assertNotNull(find(a.root, "✓ Bitti"));
        a.editor.split();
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
}

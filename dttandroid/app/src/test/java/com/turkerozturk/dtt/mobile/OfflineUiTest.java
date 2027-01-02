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
import org.robolectric.shadows.ShadowDialog;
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
        EditText filter = dialogInput();
        filter.setText("yuruyus");
        assertNotNull(find(body(), "Yürüyüş"));
        assertNull(find(body(), "İş"));
        return filter;
    }

    private static EditText dialogInput() {
        var window = dialog().getWindow();
        assertEquals(0, window.getAttributes().flags & WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        View root = window.getDecorView();
        EditText filter = editor(root);
        assertNotNull(filter);
        assertTrue(filter.onCheckIsTextEditor());
        assertTrue(filter.getShowSoftInputOnFocus());
        assertTrue(filter.requestFocus());
        return filter;
    }

    @Test @Config(sdk={26,27,35}) public void offlineTopicPhotoAndScanTools() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active", obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.show(MainActivity.TOPICS);
        editor(a.root).setText("Cocoa");
        click(a.root, a.getString(R.string.pic_new));
        ok();
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        View choice = dialog().getWindow().getDecorView();
        assertNotNull(find(choice, a.getString(R.string.te_camera)));
        assertTrue(a.journal.pending().isEmpty());
        dialog().dismiss();
        click(a.root,"📎");
        assertNotNull(find(dialog().getWindow().getDecorView(),a.getString(R.string.te_file)));
        dialog().dismiss();
        click(a.root,"✎");
        click(dialog().getWindow().getDecorView(), "#food");
        View fields = dialog().getWindow().getDecorView();
        assertNotNull(find(fields, a.getString(R.string.pic_barcode)));
        click(fields, a.getString(R.string.scan_code));
        assertNotNull(find(dialog().getWindow().getDecorView(), a.getString(R.string.scan_image)));
        dialog().dismiss();
        controller.pause().stop().destroy();
    }

    @Test public void lightningKeepsTextLocalAcrossPauseAndReopen() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active", obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        var bar = (ViewGroup) a.root.getChildAt(0);
        assertEquals(a.getString(R.string.cap_title),bar.getChildAt(1).getContentDescription());
        assertEquals(a.getString(R.string.stat_title),bar.getChildAt(2).getContentDescription());
        bar.getChildAt(1).performClick();
        editor(a.content).setText("road");
        controller.pause().resume();
        assertEquals("road",editor(a.content).getText().toString());
        click(a.content,a.getString(R.string.save));
        var drafts = new Captures(a.journal);
        assertEquals(1,drafts.list().size());
        assertEquals(0,a.journal.pendingCount());
        click(a.content,drafts.list().get(0).optString("stamp")+"   📎 0");
        editor(a.content).setText("revised");
        a.onBackPressed();
        assertEquals("revised",drafts.list().get(0).optString("text"));
        click(a.content,a.getString(R.string.cap_new));
        a.onBackPressed();
        assertEquals(1,drafts.list().size());
        controller.pause().stop().destroy();
    }

    public static final class CallProvider extends android.content.ContentProvider {
        long at;
        public boolean onCreate() { return true; }
        public String getType(android.net.Uri uri) { return null; }
        public android.net.Uri insert(android.net.Uri uri, android.content.ContentValues v) { throw new AssertionError(); }
        public int update(android.net.Uri uri, android.content.ContentValues v, String where, String[] args) { throw new AssertionError(); }
        public int delete(android.net.Uri uri, String where, String[] args) { throw new AssertionError(); }
        public android.database.Cursor query(android.net.Uri uri, String[] columns, String where, String[] args, String order) {
            assertEquals("date >= ? AND date < ?",where);
            assertEquals(at,Long.parseLong(args[0]));
            var cursor = new android.database.MatrixCursor(columns);
            cursor.addRow(new Object[]{7,at,2,"+999","Test",75});
            return cursor;
        }
    }

    @Test public void callPreviewUsesActualGpsTimeAndRequiresExplicitSelection() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        a.captures.list();
        var drafts = new Captures(a.journal);
        var day = java.time.LocalDate.now(a.journal.zone());
        var provider = Robolectric.buildContentProvider(CallProvider.class).create("call_log").get();
        provider.at = day.atStartOfDay(a.journal.zone()).toInstant().toEpochMilli();
        String gps = GpsNote.append("",day.atStartOfDay().plusSeconds(35),41,29);
        drafts.update(drafts.create(provider.at-120000),"gps",gps);
        org.robolectric.Shadows.shadowOf(a.getApplication()).grantPermissions(android.Manifest.permission.READ_CALL_LOG);
        click(a.content,a.getString(R.string.comm_title));
        var preview = dialog().getWindow().getDecorView();
        click(preview,a.getString(R.string.comm_location));
        click(preview,a.getString(R.string.comm_calls));
        flushImport();
        assertFalse(dialog().getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertEquals(1,drafts.list().size());
        String note = a.getString(R.string.comm_out)+" · Test (+999) · 00:01:15";
        click(preview,day+" 00:00:00\n"+note+"\n"+gps);
        ok();
        flushImport();
        assertEquals(2,drafts.list().size());
        assertEquals(gps,drafts.list().get(0).optString("gps"));
        assertEquals(note+"\n"+a.getString(R.string.comm_estimate),drafts.list().get(0).optString("text"));
        assertEquals(0,a.journal.pendingCount());
        controller.pause().stop().destroy();
    }

    private static void flushImport() throws Exception {
        CapturePage.io.submit(() -> {}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        // Let the window traversal remove its sync barrier before the UI callback.
        org.robolectric.shadows.ShadowChoreographer.setPaused(false);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
    }

    @Test public void smsBodyIsOptInAndSharedBetweenSettingsAndPreview() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        assertFalse(a.communications.smsText());
        a.show(MainActivity.SETTINGS);
        click(a.content,a.getString(R.string.comm_body));
        assertTrue(a.communications.smsText());
        a.captures.list();
        click(a.content,a.getString(R.string.comm_title));
        var toggle = (android.widget.CheckBox)find(body(),a.getString(R.string.comm_body));
        assertTrue(toggle.isChecked());
        toggle.performClick();
        assertFalse(a.communications.smsText());
        dialog().dismiss();
        controller.pause().stop().destroy();
    }

    private static void flushChat() throws Exception {
        CapturePage.io.submit(() -> {}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        // Advance a bounded number of frames. The focused text field blinks indefinitely on API 26.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
    }

    private void flushShare() throws Exception {
        ShareSheet.io.submit(() -> {}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100));
    }

    @Test public void shareSheetAcceptsAnUnknownSizeAndReorderedColumns() throws Exception {
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            String id = "abcdef0123456789abcdef0123456789";
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            server.enqueue(new okhttp3.mockwebserver.MockResponse().setHeader("Content-Type","application/json").setBody(
                    obj("version",1,"database",id,"zone","Europe/Istanbul","transferMaxMiB",100).toString()));
            server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody("{\"id\":\"ok\"}"));
            var vault = TestVault.fresh();
            vault.put("active",obj("profile","home"));
            vault.put("server/home",obj("zone","Europe/Istanbul","name","home","database",id,
                    "token",id,"url","http://127.0.0.1:"+server.getPort(),"http",true));
            var controller = Robolectric.buildActivity(MainActivity.class).setup();
            var a = controller.get();
            a.show(MainActivity.SETTINGS);
            click(a.content,a.getString(R.string.chat_enable));
            var uri = android.net.Uri.parse("content://documents/downloads/42");
            var resolver = org.robolectric.Shadows.shadowOf(a.getContentResolver());
            var cursor = new org.robolectric.fakes.RoboCursor();
            cursor.setColumnNames(java.util.Arrays.asList("_id","_size","_display_name"));
            cursor.setResults(new Object[][]{{42,null,"\u200eÇağrı (1).txt"}});
            resolver.setCursor(uri,cursor);
            byte[] content = ChatExportTest.CHAT.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            resolver.registerInputStream(uri,new java.io.ByteArrayInputStream(content));
            a.grantUriPermission(a.getPackageName(),uri,android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            var send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                    .setType("application/octet-stream").putExtra(android.content.Intent.EXTRA_STREAM,uri)
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.onNewIntent(send);
            flushShare();
            assertNotNull(find(body(),"Çağrı (1).txt"));
            assertNotNull(find(body(),a.getString(R.string.share_chat)));
            assertNotNull(find(body(),a.getString(R.string.share_local)));
            click(body(),a.getString(R.string.share_send));
            assertEquals(0,server.getRequestCount());
            ok();
            // AlertDialog posts its confirmation callback before the worker starts.
            flushShare();
            flushShare();
            assertEquals(2,server.getRequestCount());
            server.takeRequest();
            var upload = server.takeRequest();
            assertArrayEquals(content,upload.getBody().readByteArray());
            assertEquals("Çağrı (1).txt",new String(java.util.Base64.getUrlDecoder()
                    .decode(upload.getHeader("X-DTT-Filename")),java.nio.charset.StandardCharsets.UTF_8));
            assertFalse(new Captures(a.journal).any());
            controller.pause().stop().destroy();
        }
    }

    @Test public void sharedTextCanBeSavedWithoutAPairedServer() throws Exception {
        TestVault.fresh();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        click(a.content,a.getString(R.string.chat_enable));
        String text = "Şehir\nİstanbul";
        var send = new android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT,text);
        a.onNewIntent(send);
        flushShare();
        assertNull(find(body(),a.getString(R.string.share_send)));
        click(body(),a.getString(R.string.share_local));
        var picker = org.robolectric.Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,picker.intent.getAction());
        assertEquals("DTT.txt",picker.intent.getStringExtra(android.content.Intent.EXTRA_TITLE));
        var target = android.net.Uri.parse("content://test/saved");
        var bytes = new java.io.ByteArrayOutputStream();
        org.robolectric.Shadows.shadowOf(a.getContentResolver()).registerOutputStream(target,bytes);
        a.onActivityResult(picker.requestCode,android.app.Activity.RESULT_OK,new android.content.Intent().setData(target));
        flushShare();
        flushShare();
        assertEquals(text,bytes.toString("UTF-8"));
        controller.pause().stop().destroy();
    }

    @Test public void manualChatImportRequiresSelectionAndStaysLocal() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        assertFalse(a.chatFiles.enabled());
        a.show(MainActivity.SETTINGS);
        click(a.content,a.getString(R.string.chat_enable));
        assertTrue(a.chatFiles.enabled());
        a.captures.list();
        click(a.content,a.getString(R.string.chat_open));
        var picker = org.robolectric.Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,picker.intent.getAction());
        var uri = android.net.Uri.parse("content://test/chat.txt");
        org.robolectric.Shadows.shadowOf(a.getContentResolver()).registerInputStream(uri,
                new java.io.ByteArrayInputStream(ChatExportTest.CHAT.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        a.onActivityResult(picker.requestCode,android.app.Activity.RESULT_OK,new android.content.Intent().setData(uri));
        flushChat();
        flushChat();
        editor(body()).setText("Gezi");
        click(body(),a.getString(R.string.chat_choose));
        flushChat();
        var drafts = new Captures(a.journal);
        assertFalse(drafts.any());
        assertFalse(dialog().getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        click(body(),"09:00:00\nWhatsApp · Gezi · Ben\n│ Selam!");
        ok();
        flushChat();
        assertEquals("2027-01-01 09:00:00",drafts.list().get(0).optString("stamp"));
        assertEquals(0,a.journal.pendingCount());
        controller.pause().stop().destroy();
    }

    @Test public void importRequiresActionAndHandlesDeniedPermission() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        a.captures.list();
        click(a.content,a.getString(R.string.comm_title));
        var preview = dialog().getWindow().getDecorView();
        assertFalse(dialog().getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        assertFalse(((android.widget.CheckBox)find(preview,a.getString(R.string.comm_location))).isChecked());
        org.robolectric.Shadows.shadowOf(a.getApplication()).denyPermissions(android.Manifest.permission.READ_SMS);
        click(preview,a.getString(R.string.comm_sms));
        a.onRequestPermissionsResult(832,new String[]{android.Manifest.permission.READ_SMS},new int[]{-1});
        assertNotNull(find(preview,a.getString(R.string.comm_settings)));
        assertFalse(new Captures(a.journal).any());
        assertEquals(0,a.journal.pendingCount());
        dialog().dismiss();
        controller.pause().stop().destroy();
    }

    @Test public void bulkPickerCreatesTopicOnlyOnFinalConfirmation() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var j = new Journal(vault,"home");
        var c = new Captures(j);
        long now = System.currentTimeMillis();
        c.update(c.create(now-4000),"text","park");
        c.update(c.create(now),"text","station");
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        a.captures.list();
        click(a.root,a.getString(R.string.cap_all));
        click(a.root,a.getString(R.string.cap_move,2));
        var picker = dialog().getWindow().getDecorView();
        editor(picker).setText("Gezi");
        click(picker,a.getString(R.string.create_topic));
        assertEquals(0,j.drafts().length());
        assertEquals(2,c.list().size());
        ok();
        settle();
        assertEquals(1,j.drafts().length());
        assertFalse(c.any());
        assertNotNull(find(a.root,a.getString(R.string.cap_empty)));
        controller.pause().stop().destroy();
    }

    @Test public void captureGetsFixAndMovesToAnOfflineTopic() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active", obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul","name","home"));
        var j = new Journal(vault,"home");
        String topic = j.draft("Road");
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        var a = controller.get();
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication())
                .grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION);
        org.robolectric.Shadows.shadowOf(a.getSystemService(android.location.LocationManager.class))
                .setProviderEnabled("gps", true);
        a.captures.create();
        settle();
        editor(a.content).setText("test memo");
        var fix = new android.location.Location("gps");
        fix.setElapsedRealtimeNanos(android.os.SystemClock.elapsedRealtimeNanos());
        fix.setTime(System.currentTimeMillis());
        fix.setAccuracy(5);
        fix.setLatitude(40.125);
        fix.setLongitude(29.25);
        a.gps.onLocationChanged(fix);
        click(a.content,a.getString(R.string.te_camera));
        java.io.File photo = ReflectionHelpers.getField(a.topicFiles,"capture");
        assertNotNull(photo);
        java.nio.file.Files.write(photo.toPath(),new byte[]{(byte)255,(byte)216,(byte)255,4});
        a.onActivityResult(815,android.app.Activity.RESULT_OK,null);
        CapturePage.io.submit(() -> {}).get(5,java.util.concurrent.TimeUnit.SECONDS);
        settle();
        assertEquals(1,new Captures(j).list().get(0).optJSONObject("files").length());
        assertEquals(0,j.pendingCount());
        click(a.content,a.getString(R.string.cap_assign));
        click(dialog().getWindow().getDecorView(),"＋");
        ok();
        settle();
        var entry = Journal.view(j.day(j.today()).optJSONObject(topic));
        assertNotNull(entry);
        assertEquals(1,entry.optInt("attachments"));
        assertTrue(entry.optString("note").contains("gpscoordinates: "));
        assertTrue(entry.optString("note").endsWith("40.125000 29.250000\ntest memo"));
        assertFalse(new Captures(j).any());
        controller.pause().stop().destroy();
    }

    @Test public void photoCropUndoAndScale() {
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        var source = android.graphics.Bitmap.createBitmap(800,400,android.graphics.Bitmap.Config.ARGB_8888);
        var view = new PhotoEditor(app, source);
        view.layout(0,0,400,400);
        view.draw(new android.graphics.Canvas(android.graphics.Bitmap.createBitmap(400,400,android.graphics.Bitmap.Config.ARGB_8888)));
        Object tool = ReflectionHelpers.getField(view, "tool");
        for (Object option : tool.getClass().getEnumConstants()) {
            ReflectionHelpers.setField(view,"tool",option);
            view.onTouchEvent(android.view.MotionEvent.obtain(0,0,0,350,250,0));
            view.onTouchEvent(android.view.MotionEvent.obtain(0,1,1,50,150,0));
        }
        assertEquals(600, view.render(2048).getWidth());
        assertEquals(100, view.render(300).getHeight());
        view.onTouchEvent(android.view.MotionEvent.obtain(0,0,0,200,200,0));
        view.onTouchEvent(android.view.MotionEvent.obtain(0,1,1,220,185,0));
        assertEquals(600,view.render(2048).getWidth());
        view.onTouchEvent(android.view.MotionEvent.obtain(0,0,0,70,135,0));
        view.onTouchEvent(android.view.MotionEvent.obtain(0,1,1,100,145,0));
        assertEquals(540,view.render(2048).getWidth());
        assertEquals(180,view.render(2048).getHeight());
        ReflectionHelpers.callInstanceMethod(view,"commit");
        ReflectionHelpers.callInstanceMethod(view,"undo");
        assertEquals(400, view.render(2048).getHeight());
        assertEquals(800, source.getWidth());
    }

    @Test @Config(sdk={26,27,35}) public void editOfflineDraftAndListGps() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("zone", "Europe/Istanbul", "name", "home"));
        Journal j = new Journal(vault,"home");
        String id = j.draft("draft");
        j.edit(j.today(), id, "new", obj("kind","SET","note","gpscoordinates: 2026-28-12 15:45:00 41.000000 29.000000"));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.show(MainActivity.TOPICS);
        click(a.root, "✎");
        AlertDialog outer = dialog();
        View form = outer.getWindow().getDecorView();
        ((EditText)find(form, "draft")).setText("New name");
        click(form, "#place");
        ok();
        outer.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals("#place",j.drafts().optJSONObject(id).optJSONObject("fields").optString("description"));
        assertEquals("New name",j.drafts().optJSONObject(id).optString("name"));
        a.editor.edit(id,j.today());
        View entry = dialog().getWindow().getDecorView();
        var app = org.robolectric.RuntimeEnvironment.getApplication();
        org.robolectric.Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION);
        var lm = a.getSystemService(android.location.LocationManager.class);
        org.robolectric.Shadows.shadowOf(lm).setProviderEnabled("gps", true);
        settle();
        assertTrue("permission",VisitService.permission(a));
        assertTrue("location provider",lm.isProviderEnabled("gps"));
        assertTrue("attached",editor(entry).isAttachedToWindow());
        click(entry, a.getString(R.string.gps_add));
        assertNotNull(ReflectionHelpers.getField(a.gps,"manager"));
        var fix = new android.location.Location("gps");
        fix.setElapsedRealtimeNanos(android.os.SystemClock.elapsedRealtimeNanos());
        fix.setAccuracy(8);
        fix.setLatitude(40.125);
        fix.setLongitude(29.25);
        a.gps.onLocationChanged(fix);
        assertTrue(editor(entry).getText().toString(),editor(entry).getText().toString().endsWith("40.125000 29.250000\n"));
        assertEquals(editor(entry).length(),editor(entry).getSelectionStart());
        click(entry, a.getString(R.string.gps_list));
        assertNotNull(find(dialog().getWindow().getDecorView(),"2026-28-12 15:45:00\n41.000000  29.000000"));
        controller.pause().stop().destroy();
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
        assertFalse(PhoneClock.sharing(a.journal));
        click(body, a.getString(R.string.idle_shared));
        assertTrue(new PhoneClock(a.journal).shared);
        assertFalse(find(body, a.getString(R.string.idle_receive)).isEnabled());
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
        assertFalse(PhoneClock.sharing(a.journal));
        transfer.dismiss();
        controller.pause().resume();
        assertEquals(expected, (long) ReflectionHelpers.getField(a, "since"));
        assertTrue(a.journal.pending().isEmpty());
        controller.pause().stop().destroy();
    }

    private static void settle() {
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(360, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    private static boolean protectedWindow(android.view.Window window) {
        return (window.getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE) != 0;
    }

    private static void setupMenu() throws Exception {
        var vault = TestVault.fresh();
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("name", "Home", "zone", "Europe/Istanbul"));
        vault.put("clock/home", obj("since", System.currentTimeMillis() - 120000));
        vault.put("catalog/home", FoodTest.menu());
    }

    @Test public void screenshotsAndFiltersArePersistentAndOnlyHidePickers() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        assertTrue(protectedWindow(a.getWindow()));
        click(a.root, a.getString(R.string.new_entry));
        AlertDialog picker = dialog();
        assertTrue(protectedWindow(picker.getWindow()));
        click(picker.getWindow().getDecorView(), a.getString(R.string.filters_active));
        View settings = dialog().getWindow().getDecorView();
        assertTrue(((android.widget.CheckBox) find(settings, a.getString(R.string.title_only))).isChecked());
        click(settings, a.getString(R.string.title_only));
        click(settings, a.getString(R.string.starts_with));
        click(settings, a.getString(R.string.include_food));
        ok();
        assertNull(find(picker.getWindow().getDecorView(), "Yoğurt"));
        assertNotNull(find(picker.getWindow().getDecorView(), "Walk"));
        picker.dismiss();
        a.show(MainActivity.SETTINGS);
        click(a.root, a.getString(R.string.screenshots));
        assertFalse(protectedWindow(a.getWindow()));
        controller.pause().stop().destroy();
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        a = controller.get();
        assertFalse(protectedWindow(a.getWindow()));
        ((Button) ReflectionHelpers.getField(a, "counter")).performClick();
        picker = dialog();
        assertFalse(protectedWindow(picker.getWindow()));
        assertNull(find(picker.getWindow().getDecorView(), "Yoğurt"));
        click(picker.getWindow().getDecorView(), a.getString(R.string.filters_active));
        settings = dialog().getWindow().getDecorView();
        assertFalse(((android.widget.CheckBox) find(settings, a.getString(R.string.title_only))).isChecked());
        assertTrue(((android.widget.CheckBox) find(settings, a.getString(R.string.starts_with))).isChecked());
        assertFalse(((android.widget.CheckBox) find(settings, a.getString(R.string.include_food))).isChecked());
        dialog().dismiss();
        picker.dismiss();
        a.show(MainActivity.SETTINGS);
        click(a.root, a.getString(R.string.screenshots));
        assertTrue(protectedWindow(a.getWindow()));
        controller.pause().stop().destroy();
    }

    @Test public void quickListReviewsBeforeWritingAndDoesNotTouchThePlan() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root, a.getString(R.string.food_tab));
        editor(a.root).setText("yoğurt 100");
        click(a.root, a.getString(R.string.qf_title));
        var sheet = dialog();
        dialogInput().setText("Çikolata\nYoğurt 40");
        settle();
        click(body(), "Çikolata\n" + a.getString(R.string.qf_new) + " · " + a.getString(R.string.qf_only));
        click(body(), "+10");
        click(body(), "+0.1");
        ok();
        settle();
        assertEquals("Çikolata 10.1\nYoğurt 40", a.journal.quickList());
        sheet.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertTrue(a.journal.pending().isEmpty());
        ok();
        settle();
        assertEquals("",a.journal.quickList());
        assertEquals("yoğurt 100", a.journal.foodPlan());
        assertEquals(2,a.journal.pending().size());
        assertEquals(50.1,FoodPlan.recorded(a.catalog,a.journal.day(a.journal.today())).grams,.001);
        controller.pause().stop().destroy();
    }

    @Test public void categorySearchMatchesGroupAndSavesPath() throws Exception {
        setupMenu();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var menu = FoodTest.menu();
        Json.set(menu,"groups",new JSONArray().put(obj("id",1,"name","İş")).put(obj("id",2,"name","Home")));
        Json.set(menu,"categories",new JSONArray().put(obj("id",1,"groupId",1,"name","Banka"))
                .put(obj("id",2,"groupId",2,"name","Kitchen")));
        vault.put("catalog/home",menu);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root,a.getString(R.string.new_entry));
        click(body(),a.getString(R.string.filters_active));
        var settings = dialog();
        click(body(),a.getString(R.string.category_all));
        dialogInput().setText("is ba");
        assertNull(find(body(),"Home  /  Kitchen"));
        click(body(),"İş  /  Banka");
        settings.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        assertEquals("İş  /  Banka",a.journal.filters().optString("category"));
        controller.pause().stop().destroy();
    }

    @Test public void typePlanSwitchTabsCommitAndAddMoreFromRegularEntry() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root, a.getString(R.string.food_tab));
        String lines = "yogurt a40\nyoğurt b50";
        editor(a.root).setText(lines);
        click(a.root, a.getString(R.string.tab_today));
        assertTrue(a.journal.pending().isEmpty());
        click(a.root, a.getString(R.string.food_tab));
        assertEquals(lines, editor(a.root).getText().toString());
        settle();
        click(a.root, a.getString(R.string.food_commit));
        assertTrue(a.journal.pending().isEmpty());
        ok();
        settle();
        String date = a.journal.today();
        assertEquals("", a.journal.foodPlan());
        assertEquals("a40+b50", Journal.view(a.journal.day(date).optJSONObject("1")).optString("note"));
        assertEquals(1, a.journal.pending().size());
        a.show(MainActivity.TODAY);
        a.editor.edit("1", date);
        View body = dialog().getWindow().getDecorView();
        editor(body).setText("15");
        ok();
        assertEquals("a40+b50+15", Journal.view(a.journal.day(date).optJSONObject("1")).optString("note"));
        controller.pause().stop().destroy();
    }

    @Test public void foodPickerResolvesDuplicateNamesAndCommitsJustOneLine() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root, a.getString(R.string.food_tab));
        editor(a.root).setText("elma 100\nyoğurt 40");
        settle();
        assertFalse(find(a.root, a.getString(R.string.food_commit)).isEnabled());
        click(a.root, a.getString(R.string.food_fix));
        View results = body();
        click(results, "Elma · #3");
        assertEquals("100", editor(dialog().getWindow().getDecorView()).getText().toString());
        ok();
        settle();
        assertTrue(find(a.root, a.getString(R.string.food_commit)).isEnabled());
        click(a.root, "＋");
        ok();
        settle();
        assertEquals("yoğurt 40", a.journal.foodPlan());
        assertEquals("3", a.journal.pending().get(0).topic);
        assertEquals(1, a.journal.pending().size());
        controller.pause().stop().destroy();
    }

    private static View body() { return ShadowDialog.getLatestDialog().getWindow().getDecorView(); }

    private static FavoriteGrid.Tile tile(MainActivity a, String label) {
        View v = find(a.root, label);
        assertNotNull("Missing tile for " + label, v);
        return (FavoriteGrid.Tile) v.getParent().getParent();
    }

    private static <T extends View> T child(View v, Class<T> type, int index) {
        java.util.ArrayList<T> matches = new java.util.ArrayList<>();
        collect(v, type, matches);
        return matches.get(index);
    }

    private static <T extends View> void collect(View v, Class<T> type, java.util.List<T> matches) {
        if (type.isInstance(v)) matches.add(type.cast(v));
        if (v instanceof ViewGroup group) for (int i = 0; i < group.getChildCount(); i++)
            collect(group.getChildAt(i), type, matches);
    }

    private static void setupFavorites() throws Exception {
        DeviceVault vault = TestVault.fresh();
        android.os.SystemClock.setCurrentTimeMillis(1797926400000L);
        vault.put("active", obj("profile", "home"));
        vault.put("server/home", obj("name", "Home", "zone", "Europe/Istanbul"));
        vault.put("clock/home", obj("since", System.currentTimeMillis() - 120000));
        vault.put("catalog/home", obj("topics", new JSONArray().put(obj("id", 1, "name", "Yürüyüş"))
                .put(obj("id", 2, "name", "İş")).put(obj("id", 3, "name", "Apple")),
                "emoji", obj("1", "🚶"), "foods", obj("3", obj("kcal", 60))));
    }

    @Test @Config(sdk = {26, 27, 35})
    public void localDocumentRoundTripAfterAnotherCatalogReusesTheId() throws Exception {
        setupFavorites();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var journal = new Journal(vault, "home");
        Favorites first = Favorites.load(journal);
        first.add("1");
        first.font = 24;
        first.save(journal);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var file = android.net.Uri.parse("content://documents/dtt.json");
        var resolver = org.robolectric.Shadows.shadowOf(a.getContentResolver());
        var out = new java.io.ByteArrayOutputStream();
        resolver.registerOutputStream(file, out);
        click(a.root, "★");
        click(a.root, "⚙");
        click(body(), a.getString(R.string.layout_export));
        var save = org.robolectric.Shadows.shadowOf(a).getNextStartedActivityForResult();
        assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT, save.intent.getAction());
        a.onActivityResult(save.requestCode, android.app.Activity.RESULT_OK, new android.content.Intent().setData(file));
        Sync.worker.submit(() -> {}).get(10, java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle();
        assertTrue(out.toString("UTF-8").contains("Yürüyüş"));
        controller.pause().stop().destroy();

        // An offline relaunch with a fresh catalog and completely different topic numbers.
        JSONArray topics = new JSONArray();
        for (int i = 1; i <= 1800; i++) topics.put(obj("id", i, "name", i == 51 ? "Yürüyüş" : "Konu " + i));
        new CatalogCache(vault, "home").replace(obj("topics", topics));
        Favorites.storage(vault, "home").replace(obj());
        var reopened = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity b = reopened.get();
        assertEquals(1800, b.catalog.topics.size());
        assertEquals("Yürüyüş", b.editor.name("51"));
        org.robolectric.Shadows.shadowOf(b.getContentResolver())
                .registerInputStream(file, new java.io.ByteArrayInputStream(out.toByteArray()));
        click(b.root, "★");
        click(b.root, "⚙");
        click(body(), b.getString(R.string.layout_restore));
        var open = org.robolectric.Shadows.shadowOf(b).getNextStartedActivityForResult();
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, open.intent.getAction());
        b.onActivityResult(open.requestCode, android.app.Activity.RESULT_OK, new android.content.Intent().setData(file));
        Sync.worker.submit(() -> {}).get(10, java.util.concurrent.TimeUnit.SECONDS);
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
                .idleFor(100, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertNotNull(org.robolectric.shadows.ShadowToast.getTextOfLatestToast(),
                find(body(), b.getString(R.string.layout_keep)));
        assertFalse(Favorites.load(journal).contains("51"));
        ok();
        assertFalse(Favorites.load(journal).contains("51"));
        Routines pages = new Routines(journal);
        assertEquals(2, pages.pages().size());
        Favorites restored = pages.load(pages.active(java.time.LocalDateTime.now(),null).id);
        assertEquals(24, restored.font);
        assertTrue(restored.contains("51"));
        assertFalse(restored.contains("1"));
        assertTrue(journal.pending().isEmpty());
        reopened.pause().stop().destroy();
    }

    @Test @Config(sdk={26,27,35}) public void localReportsNavigateWithoutAddingOperations() throws Exception {
        setupFavorites();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var journal = new Journal(vault,"home");
        var catalog = journal.catalog();
        catalog.put("reports",obj("tags",obj("1",new JSONArray().put("Outdoor")),
                "goals",new JSONArray().put(obj("name","Go outside","scope","TOPIC","target",1,"rule","ALL","done",1))));
        new CatalogCache(vault,"home").replace(catalog);
        journal.edit(journal.today(),"1","new",obj("kind","SET","status",1,"seconds",65));
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        for (int page : new int[]{MainActivity.TODAY, MainActivity.FAVORITES}) {
            a.show(page);
            var buttons = new java.util.ArrayList<Button>();
            collect(a.root,Button.class,buttons);
            buttons.stream().filter(b->a.getString(R.string.stat_title).equals(b.getContentDescription()))
                    .findFirst().orElseThrow(AssertionError::new).performClick();
            for (int title : new int[]{R.string.stat_goals,R.string.stat_tags,R.string.stat_coverage}) {
                var label = find(a.content,a.getString(title));
                assertNotNull(label);
                ((View)label.getParent().getParent()).performClick();
                if (title == R.string.stat_goals) {
                    assertNotNull(find(a.content,"Go outside"));
                    click(a.content,a.getString(R.string.stat_members,1));
                    assertNotNull(find(dialog().getWindow().getDecorView(),"Yürüyüş"));
                    dialog().dismiss();
                } else if (title == R.string.stat_tags) {
                    assertNotNull(find(a.content,"Outdoor"));
                    click(a.content,a.getString(R.string.stat_choose)+"  ·  1/1");
                    click(dialog().getWindow().getDecorView(),a.getString(R.string.stat_none));
                    ok();
                    assertNull(find(a.content,"Outdoor"));
                } else assertNotNull(find(a.content,a.getString(R.string.stat_missing,1)));
                a.onBackPressed();
            }
        }
        assertEquals(1,journal.pendingCount());
        controller.pause().stop().destroy();
    }

    @Test @Config(sdk={26,27,35}) public void timelinePreviewAndCancelLeaveEntriesAndQueueAlone() throws Exception {
        setupFavorites();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var journal = new Journal(vault,"home");
        long t=System.currentTimeMillis()-900000;
        var rows=new JSONArray();
        for (int topic=1;topic<=2;topic++) {
            long from=topic==1 ? t : t+720000;
            long seconds=topic==1 ? 720 : 60;
            rows.put(obj("topicId",topic,"id",topic+20,"revision","base","seconds",seconds,"count",1,
                    "intervals",new JSONArray().put(new JSONArray().put(from).put(from+seconds*1000))));
        }
        journal.acceptDay(journal.today(),rows);
        var controller=Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a=controller.get();
        a.show(MainActivity.STATS);
        ((View)find(a.content,a.getString(R.string.stat_coverage)).getParent().getParent()).performClick();
        ((View)find(a.content,"Yürüyüş").getParent().getParent()).performClick();
        var popup=dialog();
        View root=popup.getWindow().getDecorView();
        click(root,"−"+a.getString(R.string.line_step_m,1));
        var labels=new java.util.ArrayList<TextView>();
        collect(root,TextView.class,labels);
        assertTrue(labels.stream().anyMatch(v->v.getText().toString().startsWith("Yürüyüş · 00:11:00")));
        assertTrue(labels.stream().anyMatch(v->v.getText().toString().contains("İş · 00:02:00")));
        assertTrue(popup.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        click(root,a.getString(R.string.line_undo));
        click(root,a.getString(R.string.line_down));
        assertNotNull(find(root,a.getString(R.string.line_swap)));
        click(root,a.getString(R.string.line_undo));
        click(root,a.getString(R.string.line_reset));
        dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
        popup.dismiss();
        assertEquals(720,Journal.view(journal.day(journal.today()).optJSONObject("1")).optLong("seconds"));
        assertTrue(journal.pending().isEmpty());
        controller.pause().stop().destroy();
    }

    private void routineMenu(MainActivity a) {
        var buttons = new java.util.ArrayList<Button>();
        collect(a.root,Button.class,buttons);
        for (var b : buttons) if (b.getText().toString().startsWith("☰")) { b.performClick(); return; }
        fail("Routine selector missing");
    }

    @Test @Config(sdk={26,27,35}) public void routinesAndHomeChoiceSurviveRestart() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var board = Favorites.load(a.journal);
        board.add("1");
        board.save(a.journal);
        click(a.root,"★");
        routineMenu(a);
        click(body(),a.getString(R.string.r_copy));
        editor(body()).setText("Office");
        click(body(),a.getString(R.string.r_week));
        ok();
        assertEquals(2,new Routines(a.journal).pages().size());
        assertNotNull(tile(a,"Yürüyüş"));
        routineMenu(a);
        click(body(),a.getString(R.string.r_new));
        editor(body()).setText("Gym");
        ok();
        assertNotNull(tile(a,a.getString(R.string.fav_add)));
        click(a.root,"‹");
        assertNotNull(tile(a,"Yürüyüş"));
        click(a.root,"›");
        click(a.root,a.getString(R.string.tab_settings));
        click(a.root,a.getString(R.string.r_home));
        controller.pause().stop().destroy();
        var reopened = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity b = reopened.get();
        assertEquals(MainActivity.FAVORITES,b.homePage());
        assertNotNull(tile(b,b.getString(R.string.fav_add)));
        routineMenu(b);
        click(body(),b.getString(R.string.r_auto));
        assertTrue(new Routines(b.journal).following());
        click(b.root,"›");
        assertFalse(new Routines(b.journal).following());
        routineMenu(b);
        click(body(),b.getString(R.string.r_resume));
        assertTrue(new Routines(b.journal).following());
        click(b.root,b.getString(R.string.tab_today));
        assertNotNull(find(b.root,"★"));
        click(b.root,b.getString(R.string.tab_settings));
        click(b.root,b.getString(R.string.r_home));
        assertEquals(MainActivity.TODAY,b.homePage());
        reopened.pause().stop().destroy();
    }

    @Test public void allPagesRoundTripThroughDocumentPickerAddsCopies() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var f = Favorites.load(a.journal);
        f.add("1");
        String id = new Routines(a.journal).add("Walk",new Routines.Rule(31,300,420,""),f);
        var file = android.net.Uri.parse("content://documents/routines.json");
        var resolver = org.robolectric.Shadows.shadowOf(a.getContentResolver());
        var out = new java.io.ByteArrayOutputStream();
        resolver.registerOutputStream(file,out);
        click(a.root,"★");
        routineMenu(a);
        click(body(),a.getString(R.string.r_export_all));
        var shadow = org.robolectric.Shadows.shadowOf(a);
        var save = shadow.getNextStartedActivityForResult();
        a.onActivityResult(save.requestCode, android.app.Activity.RESULT_OK, new android.content.Intent().setData(file));
        var main = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper());
        Sync.worker.submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        main.idleFor(100,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(out.toString("UTF-8").contains("dtt-routines"));
        resolver.registerInputStream(file,new java.io.ByteArrayInputStream(out.toByteArray()));
        routineMenu(a);
        click(body(),a.getString(R.string.layout_restore));
        var open = shadow.getNextStartedActivityForResult();
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,open.intent.getAction());
        a.onActivityResult(open.requestCode,android.app.Activity.RESULT_OK,new android.content.Intent().setData(file));
        Sync.worker.submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        main.idleFor(100,java.util.concurrent.TimeUnit.MILLISECONDS);
        assertTrue(dialog().isShowing());
        assertNotNull(find(body(),a.getString(R.string.r_added)));
        ok();
        Sync.worker.submit(()->{}).get(10,java.util.concurrent.TimeUnit.SECONDS);
        main.idleFor(100,java.util.concurrent.TimeUnit.MILLISECONDS);
        var after = new Routines(a.journal);
        assertEquals(4,after.pages().size());
        assertFalse(after.load("").contains("1"));
        assertTrue(after.load(id).contains("1"));
        assertEquals("Walk (2)",after.pages().get(3).name);
        assertEquals(300,after.pages().get(3).rule.start);
        controller.pause().stop().destroy();
    }

    @Test public void quickNumberKeepsIdleStatusAndNotesAndChecksTheRevision() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var j = a.journal;
        var favorites = Favorites.load(j);
        favorites.font = 26;
        favorites.add("2");
        favorites.save(j);
        var date = j.today();
        var clock = j.clock().toString();
        j.edit(date,"2","new",obj("kind","SET","seconds",61,"status",2,"note","12,30\nmemo"));
        a.show(MainActivity.FAVORITES);
        tile(a,"İş").performClick();
        var related = (Button)find(body(),a.getString(R.string.qf_related));
        assertEquals(26f,related.getTextSize()/a.getResources().getDisplayMetrics().scaledDensity,.1f);
        click(body(),a.getString(R.string.amount_open));
        click(body(),a.getString(R.string.amount_plus));
        click(body(),"4");
        click(body(),"⌫");
        click(body(),"3");
        ok();
        settle();
        var slot = j.day(date).optJSONObject("2");
        var value = Journal.view(slot);
        assertEquals("15,30\nmemo",value.optString("note"));
        assertEquals(61,value.optInt("seconds"));
        assertEquals(2,value.optInt("status"));
        tile(a,"İş").performClick();
        click(body(),a.getString(R.string.amount_open));
        click(body(),"5");
        j.edit(date,"2",Journal.version(slot),obj("kind","SET","note","updated elsewhere"));
        ok();
        assertEquals("updated elsewhere",Journal.view(j.day(date).optJSONObject("2")).optString("note"));
        assertEquals(clock,j.clock().toString());
        controller.pause().stop().destroy();
    }

    @Test public void foodTilesAddTwoServingsWithoutCommittingThePlan() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.journal.savePlan("Elma 50");
        a.show(MainActivity.FOOD);
        click(a.root,a.getString(R.string.tiles_food_today));
        var chooser = ShadowDialog.getLatestDialog();
        click(body(),"Yoğurt");
        click(body(),"a");
        click(body(),"2");
        click(body(),"0");
        ok();
        settle();
        assertTrue(chooser.isShowing());
        click(chooser.getWindow().getDecorView(),"Yoğurt");
        click(body(),"b");
        click(body(),"5");
        click(body(),"×");
        click(body(),"2");
        ok();
        settle();
        assertEquals("a20+b5x2", Journal.view(a.journal.day(a.journal.today()).optJSONObject("1")).optString("note"));
        assertEquals("Elma 50",a.journal.foodPlan());
        click(chooser.getWindow().getDecorView(),a.getString(R.string.tiles_add));
        editor(body()).setText("Snack 70 g");
        click(body(),"3");
        click(body(),"0");
        ok();
        settle();
        var id = new FoodPlan.Index(a.catalog).matches("snack 70 g").get(0);
        assertEquals("30",Journal.view(a.journal.day(a.journal.today()).optJSONObject(id)).optString("note"));
        controller.pause().stop().destroy();
    }

    @Test @Config(sdk={26,27,35}, qualifiers="w360dp-h720dp")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void tileRowsRespectHeightAndWrapLabelsInTwoColumns() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var prefs = a.getSharedPreferences("display",0);
        String longName = "Badem ve fındık içeren sütlü çikolata kaplamalı tahıllı bisküvi";
        var choices = new java.util.LinkedHashMap<String,String>();
        choices.put("1","A");
        choices.put("2",longName);
        choices.put("3","C");
        for (int count : new int[]{2,1,3}) {
            int height = count == 1 ? 144 : 88;
            prefs.edit().putInt("tileColumns",count).putInt("tileHeight",height).putInt("tileFont",20).apply();
            var picker = new ChoiceTiles(a).show("Foods",choices,"",id -> {},null);
            View screen = picker.getWindow().getDecorView();
            Button first = (Button)find(screen,"A");
            Button second = (Button)find(screen,longName);
            View third = find(screen,"C");
            View row = (View)first.getParent();
            int exact = View.MeasureSpec.EXACTLY;
            row.measure(View.MeasureSpec.makeMeasureSpec(a.dp(336),exact),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            row.layout(0,0,row.getMeasuredWidth(),row.getMeasuredHeight());
            assertTrue("columns=" + count + " tile height=" + first.getHeight() + " minimum=" + a.dp(height),
                    first.getHeight() >= a.dp(height));
            if (count > 1) {
                assertSame(row,second.getParent());
                assertEquals(first.getHeight(),second.getHeight());
                assertTrue(second.getLineCount() > 1);
                assertTrue(second.getHeight() >= second.getLayout().getHeight() + second.getPaddingTop() + second.getPaddingBottom());
                assertTrue(second.getLeft() >= first.getRight());
            }
            if (count == 3) assertSame(row,third.getParent());
            else assertNotSame(row,third.getParent());
            picker.dismiss();
        }
        controller.pause().stop().destroy();
    }

    @Test @Config(sdk = 35, qualifiers="tr-w360dp-h720dp-mdpi")
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void tilePickerUsesTheWindowAndSearchIsOptIn() throws Exception {
        setupMenu();
        org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences("display",0)
                .edit().putString("language","tr").apply();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var choices = new java.util.LinkedHashMap<String,String>();
        for (String s : new String[]{"100 g Susamlı Simit","7 Çeşit Baharat, Kahvaltılık","Adaçayı","Ahududu",
                "Antep Fıstığı","Armut","Badem","Beyaz Peynir","Ceviz","Çikolata","Domates","Ekmek"})
            choices.put(""+choices.size(),s);
        for (int i=0;i<330;i++) choices.put("x"+i,"Z"+i);
        var picker = new ChoiceTiles(a).show(a.getString(R.string.tiles_food_today),choices,"",id -> {},name -> {});
        var window = picker.getWindow();
        assertFalse(window.isFloating());
        assertEquals(-1,window.getAttributes().width);
        assertEquals(-1,window.getAttributes().height);
        assertTrue(protectedWindow(window));
        assertEquals(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN,
                window.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE);
        assertFalse(picker.search.hasFocus());
        View page = (View) picker.panel.getParent().getParent();
        int exact = View.MeasureSpec.EXACTLY;
        page.measure(View.MeasureSpec.makeMeasureSpec(a.dp(360),exact),View.MeasureSpec.makeMeasureSpec(a.dp(720),exact));
        page.layout(0,0,page.getMeasuredWidth(),page.getMeasuredHeight());
        assertTrue(find(page,"100 g Susamlı Simit").getWidth() >= a.dp(160));
        assertTrue(((View)picker.panel.getParent()).getHeight() > a.dp(550));
        assertEquals("Ada göre ara",picker.search.getHint().toString());
        assertTrue(picker.search.requestFocus());
        picker.search.setText("ciko");
        assertFalse(find(page,"Ç").isShown());
        assertNotNull(find(page,"Çikolata"));
        assertNull(find(page,"Adaçayı"));
        picker.search.onEditorAction(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        assertEquals("ciko",picker.search.getText().toString());
        assertFalse(picker.search.hasFocus());
        click(page,"×");
        assertNotNull(find(page,"Adaçayı"));
        assertTrue(find(page,"Ç").isShown());
        click(page,"‹");
        assertFalse(picker.isShowing());
        controller.pause().stop().destroy();
    }

    @Test public void alphabetFiltersLongBoardsAndGivesWayToTypedSearch() throws Exception {
        setupMenu();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        var choices = new java.util.LinkedHashMap<String,String>();
        for (int i=0;i<80;i++) choices.put(""+i,"A"+i);
        choices.put("z","Çay");
        new ChoiceTiles(a).show("Foods",choices,"",id -> {},null);
        assertNull(find(body(),"Çay"));
        click(body(),"Ç");
        assertNotNull(find(body(),"Çay"));
        assertNull(find(body(),"A0"));
        click(body(),"Ç");
        assertNotNull(find(body(),"A0"));
        click(body(),"Ç");
        editor(body()).setText("a7");
        assertNotNull(find(body(),"A7"));
        assertNull(find(body(),"Çay"));
        controller.pause().stop().destroy();
    }

    @Test public void groupToCategoryToTopicTilesWorkOffline() throws Exception {
        setupFavorites();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var data = vault.get("catalog/home");
        Json.set(data,"groups",new JSONArray().put(obj("id",1,"name","Finance")));
        Json.set(data,"categories",new JSONArray().put(obj("id",2,"name","Bank","groupId",1)));
        Json.set(data.optJSONArray("topics").optJSONObject(1),"categoryId",2);
        vault.put("catalog/home",data);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.show(MainActivity.TOPICS);
        click(a.root,a.getString(R.string.tiles_browse));
        click(body(),"Finance");
        click(body(),"Bank");
        click(body(),"İş");
        click(body(),a.getString(R.string.amount_open));
        click(body(),"5");
        ok();
        settle();
        var value = Journal.view(a.journal.day(a.journal.today()).optJSONObject("2"));
        assertEquals("5",value.optString("note"));
        assertEquals(0,value.optInt("seconds"));
        assertFalse(Favorites.load(a.journal).contains("2"));
        controller.pause().stop().destroy();
    }

    @Test public void temporaryFavoriteTargetDoesNotChangeTheTile() throws Exception {
        setupFavorites();
        var vault = DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication());
        var journal = new Journal(vault,"home");
        var menu = journal.catalog();
        Json.set(menu,"reports",obj("tags",obj("2",new JSONArray().put("yürüyüş"))));
        vault.put("catalog/home",menu);
        var favorites = Favorites.load(journal);
        favorites.add("1");
        favorites.save(journal);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root,"★");
        tile(a,"Yürüyüş").performClick();
        click(body(), a.getString(R.string.qf_related));
        click(body(),"İş");
        click(body(),a.getString(R.string.finish));
        assertTrue(journal.day(journal.today()).has("2"));
        assertFalse(journal.day(journal.today()).has("1"));
        assertTrue(Favorites.load(journal).contains("1"));
        assertFalse(Favorites.load(journal).contains("2"));
        tile(a,"Yürüyüş").performClick();
        assertNotNull(find(body(),a.getString(R.string.finish)));
        controller.pause().stop().destroy();
    }

    @Test public void favoritesPickerNotesStatusAndIdleStayOnFavorites() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        a.journal.filters(true, false, "", false);
        click(a.root, "★");
        tile(a, a.getString(R.string.fav_add)).performClick();
        assertTrue(protectedWindow(dialog().getWindow()));
        EditText filter = checkFilter();
        ((View) find(body(), "Yürüyüş").getParent().getParent()).performClick();
        filter.setText("apple");
        ((View) find(body(), "Apple").getParent().getParent()).performClick();
        ok();
        assertFalse(a.journal.filters().optBoolean("food"));
        assertTrue(a.journal.pending().isEmpty());
        tile(a, "Yürüyüş").performClick();
        click(body(), a.getString(R.string.finish));
        var j = a.journal;
        String date = j.today();
        assertEquals(1, Journal.view(j.day(date).optJSONObject("1")).optInt("status"));
        tile(a, "Yürüyüş").performClick();
        click(body(), a.getString(R.string.fav_entry));
        editor(body()).setText("park");
        ok();
        tile(a, "Yürüyüş").performClick();
        assertNotNull(find(body(), "park"));
        var actions = new java.util.ArrayList<Button>();
        collect(body(),Button.class,actions);
        actions.stream().filter(b -> b.getText().toString().startsWith(a.getString(R.string.add_time)))
                .findFirst().orElseThrow().performClick();
        ok();
        settle();
        var latest = Journal.view(j.day(date).optJSONObject("1"));
        assertEquals("park", latest.optString("note"));
        assertEquals(1, latest.optInt("status"));
        assertTrue(latest.optLong("seconds") >= 120);
        tile(a, "Yürüyüş").performClick();
        var slot = j.day(date).optJSONObject("1");
        j.edit(date, "1", Journal.version(slot), obj("kind", "SET", "note", "changed elsewhere"));
        click(body(), a.getString(R.string.fav_reopen));
        assertEquals(1, Journal.view(j.day(date).optJSONObject("1")).optInt("status"));
        controller.pause().resume();
        tile(a, "Apple").performClick();
        click(body(), a.getString(R.string.fav_entry));
        editor(body()).setText("b50");
        ok();
        assertEquals("b50", Journal.view(j.day(date).optJSONObject("3")).optString("note"));
        tile(a, "Apple").performLongClick();
        click(body(), a.getString(R.string.fav_remove));
        ok();
        settle();
        assertNull(find(a.root, "Apple"));
        assertNotNull(Journal.view(j.day(date).optJSONObject("3")));
        controller.pause().stop().destroy();
    }

    @Test public void tileSettingsResizeAndReorderSurviveRestartWithoutEditingTopics() throws Exception {
        setupFavorites();
        Journal journal = new Journal(DeviceVault.open(org.robolectric.RuntimeEnvironment.getApplication()), "home");
        Favorites favorites = Favorites.load(journal);
        favorites.add("1");
        favorites.add("2");
        favorites.save(journal);
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        click(a.root, "★");
        click(a.root, "⚙");
        child(body(), android.widget.Spinner.class, 0).setSelection(4);
        child(body(), android.widget.Spinner.class, 1).setSelection(8);
        click(body(), a.getString(R.string.fav_icons));
        editor(body()).setText("#eeeeee");
        ok();
        tile(a, "Yürüyüş").performLongClick();
        editor(body()).setText("Park");
        child(body(), android.widget.Spinner.class, 0).setSelection(0);
        child(body(), android.widget.Spinner.class, 1).setSelection(0);
        EditText hex = child(body(), EditText.class, 2);
        hex.setText("oops");
        ok();
        assertTrue(dialog().isShowing());
        hex.setText("#135791");
        ok();
        var grid = child(a.root, FavoriteGrid.class, 0);
        View scroll = (View) grid.getParent();
        for (int width : new int[]{320, 720}) {
            scroll.measure(View.MeasureSpec.makeMeasureSpec(a.dp(width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(a.dp(500), View.MeasureSpec.EXACTLY));
            scroll.layout(0, 0, a.dp(width), a.dp(500));
            var t = tile(a, "Park");
            assertEquals(a.dp(width) - 2 * a.dp(8), t.getWidth());
            assertEquals(a.dp(500) - 2 * a.dp(8), t.getHeight());
            assertTrue(t.getBottom() < tile(a, "İş").getTop());
        }
        click(a.root, "⇅");
        tile(a, "Park").performClick();
        tile(a, "İş").performClick();
        a.onBackPressed();
        assertNotNull(find(a.root, "Park"));
        controller.pause().stop().destroy();
        controller = Robolectric.buildActivity(MainActivity.class).setup();
        a = controller.get();
        click(a.root, "★");
        assertEquals("Yürüyüş", a.editor.name("1"));
        assertTrue(a.journal.pending().isEmpty());
        favorites = Favorites.load(a.journal);
        assertFalse(favorites.icons);
        assertEquals(0xffeeeeee, favorites.background);
        assertEquals(5, favorites.columns);
        assertEquals(22, favorites.font);
        assertEquals(Favorites.MANUAL, favorites.order);
        assertEquals(0xff135791, favorites.sorted(a.catalog, java.util.Locale.ENGLISH).get(1).color);
        assertEquals(tile(a, "İş"), child(a.root, FavoriteGrid.class, 0).getChildAt(0));
        controller.pause().stop().destroy();
    }

    @Test public void largeFavoriteListRendersInBatchesAndSurvivesMissingCatalog() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        Favorites favorites = Favorites.load(a.journal);
        for (int i = 1; i <= 75; i++) favorites.add(String.valueOf(i));
        favorites.save(a.journal);
        click(a.root, "★");
        var grid = child(a.root, FavoriteGrid.class, 0);
        assertEquals(61, grid.getChildCount());
        tile(a, a.getString(R.string.more)).performClick();
        assertEquals(76, grid.getChildCount());
        tile(a, a.editor.name("75")).performClick();
        assertNotNull(find(body(), a.getString(R.string.fav_missing)));
        dialog().dismiss();
        assertTrue(a.journal.pending().isEmpty());
        assertTrue(Favorites.load(a.journal).contains("75"));
        controller.pause().stop().destroy();
    }

    @Test @Config(sdk = 35) @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    public void longNamesKeepTheirFontAndFullTextInTheActionDialog() throws Exception {
        setupFavorites();
        var controller = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = controller.get();
        String longName = "A very long topic name with several words and a detailed description";
        a.catalog = new Catalog(obj("topics", new JSONArray().put(obj("id", 1, "name", longName))
                .put(obj("id", 2, "name", "Tea")), "emoji", obj("1", "🚶", "2", "☕")));
        Favorites favorites = Favorites.load(a.journal);
        favorites.add("1");
        favorites.add("2");
        favorites.save(a.journal);
        click(a.root, "★");
        var grid = child(a.root, FavoriteGrid.class, 0);
        View scroll = (View) grid.getParent();
        scroll.measure(View.MeasureSpec.makeMeasureSpec(a.dp(360), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(a.dp(600), View.MeasureSpec.EXACTLY));
        scroll.layout(0, 0, a.dp(360), a.dp(600));
        var title = (TextView) find(a.root, longName);
        assertTrue(title.getLineCount() > 1);
        assertEquals(((TextView) find(a.root, "Tea")).getTextSize(), title.getTextSize(), 0.1);
        assertEquals(View.GONE, find(a.root, "🚶").getVisibility());
        assertEquals(View.VISIBLE, find(a.root, "☕").getVisibility());
        tile(a, longName).performClick();
        assertNotNull(find(body(), longName));
        dialog().dismiss();
        controller.pause().stop().destroy();
    }

    @Test public void multipleOfflineWatchesInTheCompactBarSurviveRelaunch() throws Exception {
        DeviceVault vault = TestVault.fresh();
        vault.put("server/home", obj("name", "Home", "zone", "Europe/Istanbul"));
        vault.put("active", obj("profile", "home"));
        long idle = System.currentTimeMillis() - 50000;
        vault.put("clock/home", obj("since", idle));
        vault.put("catalog/home", obj("topics", new JSONArray()
                .put(obj("name", "Walk", "id", "1")).put(obj("name", "Reader", "id", "2"))));
        var activity = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = activity.get();
        click(a.root, "⏱  " + a.getString(R.string.watch_title) + "  ＋");
        click(dialog().getWindow().getDecorView(), a.getString(R.string.watch_add));
        View select = dialog().getWindow().getDecorView();
        editor(select).setText("Walk");
        click(select, "＋");
        click(dialog().getWindow().getDecorView(), "▶ " + a.getString(R.string.watch_parallel));
        a.watches.choose("2");
        click(dialog().getWindow().getDecorView(), "▶ " + a.getString(R.string.watch_parallel));
        assertEquals(2, new TimerBook(a.journal).waiting());
        assertEquals(idle, a.journal.clock().optLong("since"));
        activity.pause().stop().destroy();
        var reopened = Robolectric.buildActivity(MainActivity.class).setup();
        a = reopened.get();
        a.show(MainActivity.FAVORITES);
        a.watches.open();
        View view = dialog().getWindow().getDecorView();
        assertNotNull(find(view, "Walk"));
        assertNotNull(find(view, "Reader"));
        click(view, a.getString(R.string.watch_stop));
        int count = 0;
        var rows = new TimerBook(a.journal).runs();
        for (String id : Journal.keys(rows)) if (rows.optJSONObject(id).has("stoppedAt")) count++;
        assertEquals(1, count);
        assertEquals(idle, a.journal.clock().optLong("since"));
        dialog().dismiss();
        reopened.pause().stop().destroy();
    }
}

package com.turkerozturk.dtt.mobile;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.MultiFormatWriter;
import com.google.zxing.EncodeHintType;
import java.io.IOException;
import java.util.HashMap;
import java.util.Collections;
import org.junit.Test;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class TopicOutboxTest {
    private final Vault store = new JournalTest.Memory();
    private final Journal j = new Journal(store, "home");
    private final byte[] photo = {1,2,3};

    @Test public void multipleAttachmentsWithoutAnEntrySurviveResolutionAndLostAcknowledgement() throws Exception {
        store.put("active", obj("profile", "home"));
        String local = j.draft("Taksim");
        var files = j.photos();
        String op = files.add(local, "one.jpg", photo);
        String other = files.add(local, "two.jpg", photo);
        assertTrue(j.pending().isEmpty());
        assertEquals(2, j.pendingCount());
        assertFalse(files.send(files.list().get(0), (meta,data) -> { throw new AssertionError(); }));
        assertEquals(0, new Journal(store, "work").pendingCount());
        j.sending(local,true);
        j.resolveDraft(local,42);
        assertTrue(files.has("42"));
        assertTrue(files.remove(other));
        assertNull(files.bytes(other));
        assertFalse(files.remove(other));
        assertThrows(IOException.class, () -> files.send(files.list().get(0), (meta,data) -> {
            assertEquals(op,meta.optString("operation"));
            assertEquals(42,meta.optLong("id"));
            throw new IOException();
        }));
        assertArrayEquals(photo,files.bytes(op));
        files.problem(op,obj("http",403));
        assertFalse(files.retryPending());
        var restored = new Journal(store, "home").photos();
        assertEquals(403,restored.list().get(0).optJSONObject("error").optInt("http"));
        assertTrue(restored.send(restored.list().get(0), (meta,data) -> {
            assertEquals(op,meta.optString("operation"));
            assertEquals("one.jpg",meta.optString("filename"));
            assertEquals(42,meta.optLong("id"));
            assertArrayEquals(photo,data);
            return 10;
        }));
        assertNull(files.bytes(op));
        assertEquals(0,j.pendingCount());
    }

    @Test public void pickerCanFinishAfterEntrySyncAndCannotCrossProfiles() {
        store.put("active",obj("profile","home"));
        String id = j.draft("Milk");
        j.edit("2026-12-28",id,"new",obj("kind","SET","note","50"));
        j.resolveDraft(id,31);
        j.attach("2026-12-28",id,"entry.jpg",photo);
        j.photos().add(id,"topic.jpg",photo);
        assertTrue(j.photos().has("31"));
        assertEquals(1,j.pending().size());
        assertEquals("31",j.pending().get(0).topic);
        store.put("active",obj("profile","other"));
        assertThrows(IllegalStateException.class, () -> j.photos().add(id,"bad.jpg",photo));
        assertEquals(1,j.photos().list().size());
    }

    @Test public void syncPublishesOnlyTheDraftWithFilesAndRetriesAfterPermissionChange() throws Exception {
        String db = "abcdef0123456789abcdef0123456789";
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            var info = obj("version",1,"database",db,"zone","Europe/Istanbul");
            for (String response : new String[]{info.toString(), "{\"id\":86}",
                    "{\"topics\":[{\"id\":86,\"name\":\"Chocolate\"}],\"categories\":[],\"groups\":[]}",
                    "[]", "denied", info.toString(), "[]", "{\"id\":102}"}) {
                server.enqueue(new okhttp3.mockwebserver.MockResponse()
                        .setResponseCode(response.equals("denied") ? 403 : 200)
                        .setHeader("Content-Type","application/json").setBody(response));
            }
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            String url = "http://127.0.0.1:" + server.getPort();
            store.put("active",obj("profile","home"));
            store.put("server/home",obj("url",url,"http",true,"zone","Europe/Istanbul","token",db,"database",db));
            String local = j.draft("Chocolate");
            String untouched = j.draft("Other");
            String op = j.photos().add(local,"photo.jpg",photo);
            assertEquals(1,Sync.run(j,false,true,()->false).optInt("pendingCount"));
            assertEquals(403,j.photos().list().get(0).optJSONObject("error").optInt("http"));
            assertEquals("TOPIC_PERMISSION",j.photos().list().get(0).optJSONObject("error").optString("issue"));
            assertEquals(0,Sync.run(j,false,true,()->false).optInt("pendingCount"));
            assertTrue(j.drafts().has(untouched));
            assertEquals(8,server.getRequestCount());
            for (String path : new String[]{"info","topic","catalog","day","topic/upload","info","day","topic/upload"}) {
                var request = server.takeRequest();
                assertEquals("/api/mobile/v1/"+path,request.getRequestUrl().encodedPath());
                if (!path.equals("topic/upload")) continue;
                String meta = request.getHeader("X-DTT-Change");
                var file = parse(new String(java.util.Base64.getDecoder().decode(meta),java.nio.charset.StandardCharsets.UTF_8));
                assertEquals(op,file.optString("operation"));
                assertEquals(86,file.optInt("id"));
                assertArrayEquals(photo,request.getBody().readByteArray());
            }
        }
    }

    @Test public void actualEanAndQrDecodeLocally() throws Exception {
        checkCode(BarcodeFormat.EAN_13,"4006381333931");
        checkCode(BarcodeFormat.QR_CODE,"İstanbul\nhttps://example.org/");
    }

    private void checkCode(BarcodeFormat format,String value) throws Exception {
        var bits = new MultiFormatWriter().encode(value,format,512,320,
                Collections.singletonMap(EncodeHintType.CHARACTER_SET,"UTF-8"));
        int[] pixels = new int[512*320];
        for (int i=0;i<pixels.length;i++) pixels[i] = bits.get(i%512,i/512) ? 0xff000000 : 0xffffffff;
        var result = Codes.decode(pixels,512,320);
        assertEquals(format,result.getBarcodeFormat());
        assertEquals(value,result.getText());
    }

    @Test public void codesDoNotInjectGpsOrReplaceNutrients() {
        String text = Codes.append("a20+b50x2","a\r\ngpscoordinates: 2026-28-12 15:45:00 41 29\u2028#place",true,true);
        assertEquals("a20+b50x2\n\nqrcode: a\\ngpscoordinates: 2026-28-12 15:45:00 41 29\\n#place",text);
        String note = Codes.append("","0012345",false,true);
        Food.check(note,"50");
        assertEquals("50\n\nbarcode: 0012345",Food.append(note,"50"));
        String original = "#food\r\n120\r\nfat 2\r\n\r\n**label**";
        var wizard = new TopicWizard(original,"#food");
        var fields = new HashMap<>(wizard.values);
        fields.put("barcode","00123456789");
        var changed = new TopicWizard(wizard.apply(fields),"#food");
        assertEquals("120",changed.values.get("kcal"));
        assertEquals("00123456789",changed.values.get("barcode"));
        assertEquals(original,changed.apply(wizard.values));
        fields.put("barcode","1\nfat 5");
        assertThrows(IllegalArgumentException.class, () -> wizard.apply(fields));
    }
}

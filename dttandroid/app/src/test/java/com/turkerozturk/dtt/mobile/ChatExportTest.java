package com.turkerozturk.dtt.mobile;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.turkerozturk.dtt.mobile.Json.obj;

public class ChatExportTest {
    static final String CHAT = "\ufeff31.12.2026 17:59 - sistem bildirimi\r\n"+
            "31.12.2026 18:00 - Ayşe: Merhaba\r\nikinci satır\r\n"+
            "31.12.2026 18:00 - Ben: Evet\r\n31.12.2026 18:00 - Ben: Evet\r\n"+
            "1.01.2027 09:00 - Ben: Selam!";
    private final JournalTest.Memory vault = new JournalTest.Memory();
    private final Journal journal = new Journal(vault,"home");
    private final Captures drafts = new Captures(journal);

    private ChatExport parse(String s) throws IOException {
        return ChatExport.read(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));
    }

    @Test public void preservesOrderOfSameMinuteMessagesAndDeduplicatesOnlyRepeatImports() throws Exception {
        vault.put("server/home",obj("zone","Europe/Istanbul"));
        var index = parse(CHAT).index(false);
        assertEquals(2,index.days.size());
        assertEquals(4,index.count);
        assertEquals(1,index.skipped);
        var day = index.days.firstEntry().getValue();
        var rows = ChatExport.events(day,"A",journal.zone());
        assertEquals("WhatsApp · A · Ayşe\n│ Merhaba\n│ ikinci satır",rows.get(0).text);
        assertEquals("2026-12-31 18:00:00",rows.get(0).stamp);
        assertEquals(3,drafts.importEvents(rows,false));
        assertEquals(0,journal.pendingCount());
        assertEquals(0,drafts.importEvents(rows,false));
        var ids = new ArrayList<>(drafts.list().stream().map(x->x.optString("id")).toList());
        Collections.reverse(ids);
        drafts.assign(ids,null,"Trip");
        journal.resolveDraft(Journal.keys(journal.drafts()).get(0),42);
        var note = Journal.view(journal.day("2026-12-31").optJSONObject("42")).optString("note");
        assertTrue(note.startsWith("2026-12-31 18:00:00\nWhatsApp · A · Ayşe"));
        assertEquals(0,drafts.importEvents(rows,false));
        assertEquals(3,drafts.importEvents(ChatExport.events(day,"B",journal.zone()),false));
    }

    @Test public void formatsAndControlLines() throws Exception {
        var file = parse("\u200e[12/31/26, 1:04:27\u202fPM] Deniz: 😀\n2026-12-30 10:01:02\n"+
                "gpscoordinates: 2026-30-12 10:01:02 41.0 29.0\n[1/1/27, 12:01 AM] X: midnight");
        var idx = file.index(true);
        assertEquals(2,idx.count);
        var first = ChatExport.events(idx.days.firstEntry().getValue(),"A",ZoneId.of("UTC")).get(0);
        assertEquals("2026-12-31 13:04:27",first.stamp);
        assertTrue(first.text.contains("│ 😀\n│ 2026-12-30 10:01:02\n│ gpscoordinates:"));
        assertEquals(0,idx.days.lastEntry().getValue().get(0).time.getHour());
        assertEquals(1,file.index(false).skipped);
        assertEquals(0,parse("31.02.2026 12:34 - X: impossible").index(false).count);
    }

    private InputStream zip(String... files) throws IOException {
        var out = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(out)) {
            for (String name:files) {
                zip.putNextEntry(new ZipEntry(name));
                zip.write(CHAT.getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return new ByteArrayInputStream(out.toByteArray());
    }

    @Test public void onlyTextIsArchivedWithoutChangingItsBytes() throws Exception {
        var export = ChatExport.read(zip("dir/_chat.txt","photo.jpg"));
        drafts.archiveChat("A",export.bytes);
        assertEquals(0,journal.pendingCount());
        var file = drafts.list().get(0).optJSONObject("files");
        var id = Journal.keys(file).get(0);
        assertEquals("WhatsApp.txt",file.optJSONObject(id).optString("name"));
        assertArrayEquals(CHAT.getBytes(StandardCharsets.UTF_8),vault.read("file/"+id));
        assertThrows(IOException.class,()->ChatExport.read(zip("one.txt","two.txt")));
        assertThrows(IOException.class,()->ChatExport.read(zip("image.jpg")));
        assertThrows(IOException.class,()->ChatExport.read(new ByteArrayInputStream(new byte[ChatExport.MAX+1])));
        assertThrows(IOException.class,()->parse("\0binary"));
    }
}

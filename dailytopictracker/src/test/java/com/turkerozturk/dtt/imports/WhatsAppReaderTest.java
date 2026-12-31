package com.turkerozturk.dtt.imports;

import org.junit.jupiter.api.Test;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.*;
import java.util.zip.*;

import static com.turkerozturk.dtt.imports.WhatsAppReader.*;
import static org.junit.jupiter.api.Assertions.*;

class WhatsAppReaderTest {
    static Batch parse(String body, Order order) throws IOException {
        var r = new WhatsAppReader(order);
        byte[] content = body.getBytes(StandardCharsets.UTF_8);
        r.add("WhatsApp Chat with Ada.txt",new ByteArrayInputStream(content),content.length);
        return r.finish();
    }

    @Test void androidAndIosUseTheMobileNoteFormatAndPreserveMultilineMessages() throws Exception {
        var chat = parse("\ufeff31.12.26 09:00 - notification\r\n"+
                "31.12.26 10:15 - Ayşe: Birinci\r\ngpscoordinates: 2026-31-12 10:12:00 41 29\r\n"+
                "31.12.26 10:15 - Ben: İkinci\r\n[30.12.2026, 12:05:01 ÖS] Ali: Önceki",Order.DMY).chats().get(0);
        assertEquals(1,chat.skipped());
        assertEquals("Ada",chat.name());
        assertEquals("Ali",chat.messages().get(0).sender());
        assertEquals("2026-12-31 10:15:00\nWhatsApp · Ada · Ayşe\n│ Birinci\n│ gpscoordinates: 2026-31-12 10:12:00 41 29",
                chat.messages().get(1).block("Ada"));
        assertEquals("İkinci",chat.messages().get(2).body());
    }

    @Test void respectsSelectedOrderAndRejectsInvalidDates() throws Exception {
        var chat = parse("[12/31/26, 1:01:02\u202fPM] Ada: hello\n[2/29/25, 9:00 AM] Ada: invalid",Order.MDY).chats().get(0);
        assertEquals(1,chat.skipped());
        assertEquals(LocalDateTime.of(2026,12,31,13,1,2),chat.messages().get(0).at());
        assertThrows(Invalid.class,()->parse("not a chat",Order.YMD));
        assertThrows(Invalid.class,()->parse("31/12/26, 14:00 - X: hello",Order.MDY));
        assertEquals(7,parse("26/07/31, 14:00 - X: hello",Order.YMD).chats().get(0).messages().get(0).at().getMonthValue());
    }

    @Test void separatesGroupFilesAndDisclosesUnrecognizedText() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (String entry: List.of("Park/_chat.txt","Mert ile WhatsApp Sohbeti.txt","readme.txt","photo.jpg")) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write((entry.equals("readme.txt")?"none":"2026-12-31 12:30 - Katılımcı: A").getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        var r = new WhatsAppReader(Order.DMY);
        r.add("group.zip",new ByteArrayInputStream(bytes.toByteArray()),bytes.size());
        assertEquals(List.of("Park","Mert"),r.finish().chats().stream().map(Chat::name).toList());
        assertEquals(List.of("group.zip / readme.txt"),r.finish().ignored());
    }

    @Test void rejectsExpansionBeyondTheCombinedLimitEvenForSkippedMedia() throws Exception {
        var data = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(data)) {
            zip.putNextEntry(new ZipEntry("image.jpg"));
            byte[] zeroes = new byte[1024*1024];
            for (int i=0;i<25;i++) zip.write(zeroes);
        }
        var reader = new WhatsAppReader(Order.DMY);
        assertThrows(Invalid.class,()->reader.add("test.zip",new ByteArrayInputStream(data.toByteArray()),data.size()));
    }
}

package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.MarkdownService;
import com.turkerozturk.dtt.service.TripJournal.Media;
import org.junit.jupiter.api.Test;
import java.time.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class TripJournalTest {
    private final ZoneId zone = ZoneId.of("Europe/Istanbul");
    private Media file(String name) { return new Media(1,name,"image/jpeg",false); }
    private Media old(String time) {
        long ms = LocalDateTime.parse(time).atZone(zone).toInstant().toEpochMilli();
        return file("photo-"+ms+".jpg");
    }

    @Test void sortsCapturesButKeepsPlainNotesAndLinkedAttachments() {
        var journal = TripJournal.read("""
                Previous note
                2026-12-31 20:15:30
                gpscoordinates: 2026-31-12 20:15:35 41.000 -12
                end
                2026-12-31 17:00:00
                first
                second
                """,List.of(file("dtt-20261231-201530--example.jpg"),file("manual.png")),zone);
        assertEquals(3,journal.stops().size());
        assertEquals("Previous note",journal.stops().get(0).text());
        assertEquals("first\nsecond",journal.stops().get(1).text());
        var stop = journal.stops().get(2);
        assertEquals(-12,stop.point().lon());
        assertEquals("20:15:35",stop.point().time());
        assertEquals(List.of(file("example.jpg")),stop.files());
        assertEquals(List.of(file("manual.png")),journal.other());
    }

    @Test void distinguishesLegacyEstimatesFromAmbiguousAndUnmatchedFiles() {
        var journal = TripJournal.read("""
                2026-12-31 09:00:00
                2026-12-31 09:20:00
                2026-12-31 09:20:00
                2026-12-31 23:55:00
                """,List.of(old("2026-12-31T09:00:06"),old("2026-12-31T09:21:00"),
                file("dtt-20261231-092000--a.png"),old("2027-01-01T00:00:00"),
                old("2026-12-31T08:59:59"),file("dtt-20261231-111213--a.jpg")),zone);
        assertTrue(journal.stops().get(0).files().get(0).estimated());
        assertEquals(5,journal.other().size());
        var late = TripJournal.read("2026-12-31 09:00:00",List.of(old("2026-12-31T10:00:06")),zone);
        assertEquals(1,late.other().size());
    }

    @Test void keepsInvalidCoordinatesVisibleAndAllowsMultiplePoints() {
        var journal = TripJournal.read("a\r\ngpscoordinates: 2026-12-31 10:15:00 99 45\r\n"
                +"gpscoordinates: 2026-31-12 10:15:00 0 0\ngpscoordinates: 2026-31-12 10:16:00 -90 180", List.of(),zone);
        assertEquals(2,journal.pointCount());
        assertTrue(journal.stops().get(0).text().contains("99 45"));
        assertEquals(1,TripJournal.read(null,List.of(file("stray")),zone).other().size());
    }

    @Test void preservesLineBreaksAndSanitizationWithoutChangingTopicRendering() {
        var service = new MarkdownService();
        String note = "2026-12-31 08:00:00\nline one\n**line two**\n<script>alert(1)</script>";
        String html = service.renderNote(note);
        assertEquals(2,org.jsoup.Jsoup.parse(html).select("br").size());
        assertTrue(html.contains("<strong>line two</strong>"));
        assertFalse(html.contains("alert"));
        assertFalse(service.render(note).contains("<br"));
    }
}

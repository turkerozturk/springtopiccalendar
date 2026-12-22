package com.turkerozturk.dtt.commands;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TurkishCommandsTest {
    private final CommandParser parser = new CommandParser();
    private final LocalDate today = LocalDate.of(2026, 12, 31);

    private CommandParser.Line line(String input) {
        var batch = parser.parse(input, today, true);
        assertEquals(List.of(), batch.problems(), input);
        assertEquals(1, batch.lines().size());
        return batch.lines().get(0);
    }

    @Test
    void durationIsDoneAndRelativeToTheSelectedDay() {
        var walk = line("D\u00fcn 45 dakika y\u00fcr\u00fcd\u00fcm.");
        assertEquals(today.minusDays(1), walk.date());
        assertEquals(1, walk.status());
        assertEquals(2700, walk.seconds());
        assertEquals("Y\u00fcr\u00fcy\u00fc\u015f", walk.topics().get(0).name());
        var project = line("Bug\u00fcn SweetCherry ile 2 saat u\u011fra\u015ft\u0131m");
        assertEquals(7200, project.seconds());
        assertEquals("SweetCherry", project.topics().get(0).name());
    }

    @Test
    void spokenNumbersWorkWithoutRewritingNotes() {
        assertEquals(line("D\u00fcn 45 dakika y\u00fcr\u00fcd\u00fcm"), line("d\u00fcn k\u0131rk be\u015f dakika y\u00fcr\u00fcd\u00fcm"));
        assertEquals(3600, line("bir saat ko\u015ftum").seconds());
        assertEquals(900, line("on be\u015f dakika ko\u015ftum").seconds());
        assertEquals(line("3 g\u00fcn sonra kargoyu kontrol et"), line("\u00fc\u00e7 g\u00fcn sonra kargoyu kontrol et"));
        assertEquals("14:00", line("yar\u0131n saat on d\u00f6rtte servisi ara").topics().get(0).note());
        assertEquals("iki saat ay\u0131r", line("Ev i\u015fi sonraki ad\u0131m: iki saat ay\u0131r").nextStep());
    }

    @Test
    void clockIsANoteAndFutureEntriesAreUnmarked() {
        var call = line("Yar\u0131n saat 14'te servisi ara");
        assertEquals(today.plusDays(1), call.date());
        assertEquals("Servisi ara", call.topics().get(0).name());
        assertEquals("14:00", call.topics().get(0).note());
        assertEquals(0, call.status());
        assertEquals(0, call.seconds());
        assertNull(call.nextStep());
        assertEquals(today.plusDays(3), line("3 g\u00fcn sonra kargoyu kontrol et").date());
    }

    @Test
    void resumeNotesAndExplicitTopicIds() {
        var book = line("Kitap okumaya 127. sayfadan devam et");
        assertEquals("Kitap okuma", book.topics().get(0).name());
        assertEquals("127. sayfadan devam et", book.nextStep());
        assertEquals(book.nextStep(), book.topics().get(0).note());
        var ref = line("*{#37|SweetCherry} i\u00e7in sonraki ad\u0131m: PDF testini yap");
        assertEquals(37L, ref.topics().get(0).topicId());
        assertEquals("PDF testini yap", ref.nextStep());
    }

    @Test
    void ambiguousOrInvalidSentencesFailOnTheRightLine() {
        for (var input : List.of("0 dakika Y\u00fcr\u00fcy\u00fc\u015f", "25 saat spor", "saat 24:20 ara",
                "Yar\u0131n 30 dk spor", "1 saat 15 dakika spor", "iki saat on dakika spor",
                "10 dk", "D\u00fcn bug\u00fcn spor", "D\u00fcn spor sonraki ad\u0131m: kontrol", "SweetCherry")) {
            var result = parser.parse("\n" + input, today, true);
            assertTrue(result.lines().isEmpty(), input);
            assertEquals(2, result.problems().get(0).line(), input);
        }
    }

    @Test
    void classicModeDoesNotAddTime() {
        var batch = parser.parse("D\u00fcn 45 dakika y\u00fcr\u00fcd\u00fcm", today);
        assertEquals(0, batch.lines().get(0).seconds());
        assertEquals(today, batch.lines().get(0).date());
    }
}

package com.turkerozturk.dtt.commands;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CommandParserTest {
    private final CommandParser parser = new CommandParser();
    private final LocalDate today = LocalDate.of(2026, 11, 28);

    @Test
    void fansOutTopicsAndKeepsMeasurementWithItsQuotedTopic() {
        var batch = parser.parse("'today' Taksim'den Sirkeci'ye \"3 km Yürüyüş\" yaptım.", today);
        assertTrue(batch.problems().isEmpty());
        var line = batch.lines().get(0);
        assertEquals(today, line.date());
        assertEquals(1, line.status());
        assertEquals(List.of(new CommandParser.Mention("Taksim", ""), new CommandParser.Mention("Sirkeci", ""),
                new CommandParser.Mention("Yürüyüş", "3 km")), line.topics());
        assertEquals(List.of(new CommandParser.Measurement(new BigDecimal("3"), "km")),
                CommandParser.measurements(line.topics().get(2).note()));
    }

    @Test
    void supportsExplicitNamesCamelCaseAndIndependentDates() {
        var batch = parser.parse("'yesterday' \"700 tl ParaHarcama\"!\n*{türk kahvesi} \"1,5 fincan\"\n"
                + "'tomorrow' *uyku.", today);
        assertTrue(batch.problems().isEmpty());
        assertEquals(List.of(today.minusDays(1), today, today.plusDays(1)),
                batch.lines().stream().map(CommandParser.Line::date).toList());
        assertEquals(List.of(2, 0, 1), batch.lines().stream().map(CommandParser.Line::status).toList());
        assertEquals("Para Harcama", batch.lines().get(0).topics().get(0).name());
        assertEquals(new CommandParser.Mention("türk kahvesi", "1,5 fincan"), batch.lines().get(1).topics().get(0));
        assertEquals(CommandParser.titleKey("IŞIK Takibi"), CommandParser.titleKey("ışık takibi"));
        assertEquals(CommandParser.titleKey("İşTakibi"), CommandParser.titleKey("I\u0307ş takibi"));
    }

    @Test
    void usesReferenceDateForRelativeCommandsAndKeepsFixedDates() {
        var reference = LocalDate.of(2030, 1, 1);
        var batch = parser.parse("Uyku.\n'yesterday' Uyku.\n'tomorrow' Uyku.\n"
                + "'today' Uyku.\n'2024-02-29' Uyku.", reference);
        assertTrue(batch.problems().isEmpty());
        assertEquals(List.of(reference, reference.minusDays(1), reference.plusDays(1),
                        reference, LocalDate.of(2024, 2, 29)),
                batch.lines().stream().map(CommandParser.Line::date).toList());
        assertFalse(parser.parse("'yesterday' Uyku.", LocalDate.of(1, 1, 1)).problems().isEmpty());
        assertFalse(parser.parse("'tomorrow' Uyku.", LocalDate.of(9999, 12, 31)).problems().isEmpty());
    }

    @Test
    void readsIdReferencesEvenWithQuotesBracesAndBackslashesInTheirLabels() {
        var batch = parser.parse("\"200 ml *{#35|Jacobs, \"Cronat\" Gold %100 \\} Kahve\\\\, Kafein}\"!", today);
        assertTrue(batch.problems().isEmpty());
        assertEquals(2, batch.lines().get(0).status());
        assertEquals(List.of(new CommandParser.Mention("Jacobs, \"Cronat\" Gold %100 } Kahve\\, Kafein", "200 ml", 35L)),
                batch.lines().get(0).topics());
    }

    @Test
    void rejectsAnOutOfRangeTopicReferenceWithoutCreatingALiteralTopic() {
        var batch = parser.parse("*{#99999999999999999999|Coffee}.", today);
        assertEquals("Invalid topic reference.", batch.problems().get(0).message());
        assertTrue(batch.lines().isEmpty());
    }

    @Test
    void reportsLineNumbersWithoutSilentlyAcceptingInvalidSyntax() {
        var batch = parser.parse("'2026-02-30' Uyku\n\nTaksim \"açık not\n*yürüyüş.", today);
        assertEquals(List.of(1, 3), batch.problems().stream().map(CommandParser.Problem::line).toList());
        assertEquals(4, batch.lines().get(0).number());
    }
}

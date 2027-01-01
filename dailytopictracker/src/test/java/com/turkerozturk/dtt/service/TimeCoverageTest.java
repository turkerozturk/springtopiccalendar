package com.turkerozturk.dtt.service;

import org.junit.jupiter.api.Test;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TimeCoverageTest {
    @Test
    void keepsEachAdditionAndCountsOverlappingEntriesOnceWithoutFillingGaps() {
        var report = TimeCoverage.summarize(List.of(
                new TimeCoverage.Span(1L, "First", 10_000, 25_000),
                new TimeCoverage.Span(1L, "First", 25_000, 40_000),
                new TimeCoverage.Span(1L, "First", 50_000, 55_000),
                new TimeCoverage.Span(2L, "Second", 20_000, 45_000)),
                0, 60_000, DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC));

        assertEquals(40, report.recordedSeconds());
        assertEquals(20, report.unrecordedSeconds());
        assertEquals(List.of(false, true, false, true, false),
                report.blocks().stream().map(TimeCoverage.Block::recorded).toList());
        assertEquals(List.of(10L, 15L, 25L, 15L, 5L, 5L, 5L),
                report.rows().stream().map(TimeCoverage.Row::seconds).toList());
    }
}

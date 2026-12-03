package com.turkerozturk.dtt.dto;

import com.turkerozturk.dtt.entity.Topic;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public record TrackerRowStats(Prediction prediction, Day lastDone, Day firstWarn, Day neutral) {
    public static TrackerRowStats from(Topic topic, LocalDate today, LocalDate start, LocalDate end) {
        return new TrackerRowStats(prediction(topic, today, start, end),
                day(topic.getLastPastEntryDate(), today, "Last done", "Mark an entry Done on or before today."),
                day(topic.getFirstWarningEntryDate(), today, "First warning", "Mark an entry Warning to show its date."),
                day(topic.getFirstNeutralEntryDate(), today, "First not marked", "A Not marked entry is required."));
    }

    private static Prediction prediction(Topic topic, LocalDate today, LocalDate start, LocalDate end) {
        LocalDate date = topic.getPredictionDate();
        if (date == null) {
            return new Prediction(null, "ℹ️", "", "Set the prediction interval in topic settings.");
        }
        String title = date + " (every " + topic.getSomeTimeLater() + " days)";
        if (date.isBefore(start)) return new Prediction(-2, "🔥🔥", "status-3", title);
        if (date.isAfter(end)) return new Prediction(2, "💧💧", "status-3", title);
        if (date.isBefore(today)) return new Prediction(-1, "🔥", "status-5", title);
        if (date.isAfter(today)) return new Prediction(1, "💧", "status-5", title);
        return new Prediction(0, "🔔", "status-5", title);
    }

    private static Day day(LocalDate date, LocalDate today, String label, String emptyTitle) {
        if (date == null) return new Day(null, null, emptyTitle);
        return new Day(ChronoUnit.DAYS.between(today, date), date, label + ": " + date);
    }

    public record Prediction(Integer code, String label, String style, String title) {}
    public record Day(Long offset, LocalDate date, String title) {}
}

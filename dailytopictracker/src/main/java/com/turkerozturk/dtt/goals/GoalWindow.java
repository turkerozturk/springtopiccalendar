package com.turkerozturk.dtt.goals;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;

/** Calendar dates in the database time zone, inclusive at both ends. */
public record GoalWindow(LocalDate from, LocalDate through) {
    public static GoalWindow week(LocalDate day) {
        var monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        return new GoalWindow(monday, monday.plusDays(6).getYear() > 9999
                ? LocalDate.of(9999, 12, 31) : monday.plusDays(6));
    }

    public static GoalWindow month(LocalDate day) {
        return new GoalWindow(day.withDayOfMonth(1), day.with(TemporalAdjusters.lastDayOfMonth()));
    }

    public long days() { return ChronoUnit.DAYS.between(from, through) + 1; }
    public long left(LocalDate today) {
        return today.isAfter(through) ? 0 : today.isBefore(from) ? days() : ChronoUnit.DAYS.between(today, through) + 1;
    }
    public long elapsed(LocalDate today) {
        return today.isBefore(from) ? 0 : today.isAfter(through) ? days() : ChronoUnit.DAYS.between(from, today) + 1;
    }

    public GoalWindow shift(int step, boolean calendarMonth) {
        var start = calendarMonth ? from.plusMonths(step) : from.plusDays(step * days());
        var end = calendarMonth ? start.with(TemporalAdjusters.lastDayOfMonth()) : through.plusDays(step * days());
        return start.getYear() < 1 || end.getYear() > 9999 ? null : new GoalWindow(start, end);
    }

    static GoalWindow active(DailyGoal goal, GoalWindow filter, boolean period) {
        if (period) return new GoalWindow(goal.starts(), goal.ends());
        return new GoalWindow(goal.starts() == null || goal.starts().isBefore(filter.from) ? filter.from : goal.starts(),
                goal.ends() == null || goal.ends().isAfter(filter.through) ? filter.through : goal.ends());
    }
}

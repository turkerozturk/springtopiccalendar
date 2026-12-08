package com.turkerozturk.dtt.schedule;

import org.springframework.scheduling.support.CronExpression;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

record CronSchedule(String expression, CronExpression first, CronExpression alternative) {
    static final int MAX_LENGTH = 160;
    private static final Pattern FIELD = Pattern.compile("[0-9A-Z*,/\\-]+");

    static CronSchedule parse(String value) {
        if (value.length() > MAX_LENGTH) throw invalid();
        String[] fields = value.strip().toUpperCase(Locale.ROOT).split("\\s+");
        if (fields.length != 5) throw invalid();
        for (String field : fields) {
            if (!FIELD.matcher(field).matches()) throw invalid();
        }
        String expression = String.join(" ", fields);
        CronExpression both = CronExpression.parse("0 " + expression);
        if (fields[2].startsWith("*") || fields[4].startsWith("*")) {
            return new CronSchedule(expression, both, null);
        }
        // In a five-field crontab the two restricted day fields are alternatives.
        String time = "0 " + fields[0] + " " + fields[1] + " ";
        return new CronSchedule(expression,
                CronExpression.parse(time + fields[2] + " " + fields[3] + " *"),
                CronExpression.parse(time + "* " + fields[3] + " " + fields[4]));
    }

    ZonedDateTime next(ZonedDateTime after) {
        ZonedDateTime primary = first.next(after);
        if (alternative == null) return primary;
        ZonedDateTime second = alternative.next(after);
        if (primary == null || (second != null && second.isBefore(primary))) return second;
        return primary;
    }

    List<LocalDate> matchingDays(List<LocalDate> days, ZoneId zone) {
        var result = new ArrayList<LocalDate>();
        ZonedDateTime match = null;
        for (LocalDate day : days) {
            if (match == null || match.toLocalDate().isBefore(day)) {
                match = next(day.atStartOfDay(zone).minusNanos(1));
            }
            if (match == null) break;
            if (match.toLocalDate().equals(day)) result.add(day);
        }
        return result;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Use five fields: minute, hour, day of month, month, and weekday.");
    }
}

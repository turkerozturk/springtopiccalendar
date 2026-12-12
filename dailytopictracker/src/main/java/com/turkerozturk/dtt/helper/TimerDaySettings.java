package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;

@Component
@RequiredArgsConstructor
public class TimerDaySettings {
    private static final String KEY = "timers.dayBoundary";
    private final SettingHelper settings;
    private final SettingService writer;
    private final AppTimeZoneProvider clock;

    public LocalTime cutoff() {
        try {
            return LocalTime.parse(settings.get(KEY, "00:00"));
        } catch (DateTimeParseException invalid) {
            return LocalTime.MIDNIGHT;
        }
    }

    public void save(String value) {
        if (!value.matches("[0-9]{2}:[0-9]{2}")) throw invalid();
        try {
            writer.setValue(KEY, LocalTime.parse(value).toString());
        } catch (DateTimeParseException invalid) {
            throw invalid();
        }
    }

    public DayBoundary current() {
        return new DayBoundary(clock.getZoneId(), cutoff());
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a timer day boundary in HH:mm format.");
    }

    public record DayBoundary(ZoneId zone, LocalTime cutoff) {
        public long start(LocalDate date) {
            return date.atTime(cutoff).atZone(zone).toInstant().toEpochMilli();
        }

        public LocalDate calendarDate(long millis) {
            return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate();
        }

        public LocalDate date(long millis) {
            var date = calendarDate(millis);
            return millis < start(date) ? date.minusDays(1) : date;
        }

        public boolean crosses(long from, long until) {
            return until > from && !date(from).equals(date(until - 1));
        }
    }
}

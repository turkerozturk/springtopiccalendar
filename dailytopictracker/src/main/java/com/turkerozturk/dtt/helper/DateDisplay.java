package com.turkerozturk.dtt.helper;

import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAccessor;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class DateDisplay {
    public static final String SETTING = "display.dateFormat";
    public static final String DEFAULT = "yyyy-dd-MM";
    private static final List<String> PATTERNS = List.of(DEFAULT, "yyyy-MM-dd", "dd-MM-yyyy", "dd.MM.yyyy", "MM/dd/yyyy");

    private final SettingHelper settings;

    public List<String> patterns() {
        return PATTERNS;
    }

    public String pattern() {
        String value = settings.get(SETTING, DEFAULT);
        return PATTERNS.contains(value) ? value : DEFAULT;
    }

    public String format(TemporalAccessor date) {
        return date == null ? "" : DateTimeFormatter.ofPattern(pattern()).format(date);
    }
}

package com.turkerozturk.dtt.helper;

import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class DurationDisplay {
    public String format(Long seconds) {
        if (seconds == null) return "—";
        return String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }
}

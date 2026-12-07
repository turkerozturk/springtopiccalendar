package com.turkerozturk.dtt.helper;

import java.math.BigInteger;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class DurationDisplay {
    public String format(Long seconds) {
        if (seconds == null) return "—";
        return formatTotal(BigInteger.valueOf(seconds));
    }

    public static String formatTotal(BigInteger seconds) {
        var hours = seconds.divideAndRemainder(BigInteger.valueOf(3600));
        long remainder = hours[1].longValueExact();
        return String.format(Locale.ROOT, "%02d:%02d:%02d", hours[0], remainder / 60, remainder % 60);
    }
}

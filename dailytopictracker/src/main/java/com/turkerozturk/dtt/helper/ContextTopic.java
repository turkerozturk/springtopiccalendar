package com.turkerozturk.dtt.helper;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.regex.Pattern;

/** A marker occupies the entire first line. Everything after the first blank line is free text. */
public final class ContextTopic {
    private ContextTopic() {}

    private static final Pattern FIELD = Pattern.compile(
            "^\\s*(latitude|longitude)\\s*(?:[:=]\\s*|\\s+)(.*?)\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:\\d+(?:[.,]\\d+)?|[.,]\\d+)");

    public static String kind(String description) {
        if (description == null) return null;
        int end = description.indexOf('\n');
        String first = end < 0 ? description : description.substring(0, end);
        return switch (first.strip().toLowerCase(Locale.ROOT)) {
            case "#place" -> "place";
            case "#contact" -> "contact";
            default -> null;
        };
    }

    private static String coordinate(String raw, int limit) {
        if (raw.length() > 32 || !NUMBER.matcher(raw).matches()) return null;
        BigDecimal number = new BigDecimal(raw.replace(',', '.'));
        return number.abs().compareTo(BigDecimal.valueOf(limit)) <= 0
                ? number.stripTrailingZeros().toPlainString() : null;
    }

    public static String mapsUrl(String description) {
        if (!"place".equals(kind(description))) return null;
        String latitude = null, longitude = null;
        var lines = description.lines().skip(1).iterator();
        while (lines.hasNext()) {
            String line = lines.next();
            if (line.isBlank()) break;
            var field = FIELD.matcher(line);
            if (!field.matches()) continue;
            if ("latitude".equalsIgnoreCase(field.group(1))) {
                if (latitude != null || (latitude = coordinate(field.group(2), 90)) == null) return null;
            } else if (longitude != null || (longitude = coordinate(field.group(2), 180)) == null) return null;
        }
        if (latitude == null || longitude == null) return null;
        return "https://www.google.com/maps/search/?api=1&query=" + latitude + "%2C" + longitude;
    }
}

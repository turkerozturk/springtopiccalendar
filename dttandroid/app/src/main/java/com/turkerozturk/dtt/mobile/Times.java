package com.turkerozturk.dtt.mobile;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class Times {
    static String hms(long s) {
        return String.format(Locale.ROOT, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
    }

    static long duration(String raw) {
        String value = raw.trim();
        if (value.matches("[0-9]{1,7}")) return Long.parseLong(value) * 60;
        if (!value.matches("[0-9]{1,5}:[0-5][0-9](:[0-5][0-9])?")) {
            throw new IllegalArgumentException("Dakika veya saat:dakika:saniye gir.");
        }
        String[] parts = value.split(":");
        return Long.parseLong(parts[0]) * 3600 + Long.parseLong(parts[1]) * 60
                + (parts.length == 3 ? Long.parseLong(parts[2]) : 0);
    }

    static String stamp(long ms) {
        return ms <= 0 ? "Henüz eşitlenmedi" : DateTimeFormatter.ofPattern("dd.MM HH:mm")
                .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms));
    }
}

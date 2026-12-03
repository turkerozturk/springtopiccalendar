package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class CountdownSettings {
    private static final String DEFAULT_KEY = "countdown.defaultSeconds";
    private static final int DEFAULT_SECONDS = 450;
    private static final String ALARM_ENABLED_KEY = "countdown.alarmEnabled";
    private static final String ALARM_SECONDS_KEY = "countdown.alarmSeconds";
    private static final int DEFAULT_ALARM_SECONDS = 5;
    private static final String ALARM_GAP_KEY = "countdown.alarmGapSeconds";
    private static final int DEFAULT_ALARM_GAP_SECONDS = 1;
    public static final int MAX_ALARM_GAP_SECONDS = 30;
    public static final int MAX_ALARM_SECONDS = 60;
    public static final int MAX_SECONDS = 24 * 60 * 60;
    private static final BigDecimal SECONDS_PER_MINUTE = BigDecimal.valueOf(60);
    private static final Pattern MINUTES = Pattern.compile("(?:\\d{1,4}(?:[.,]\\d{1,9})?|[.,]\\d{1,9})");

    private final SettingHelper settings;
    private final SettingService settingService;

    @Value("${spring.datasource.url}")
    private String datasource;

    public String browserScope() {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(datasource.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public int defaultSeconds() {
        int value = settings.getInt(DEFAULT_KEY, DEFAULT_SECONDS);
        return value >= 1 && value <= MAX_SECONDS ? value : DEFAULT_SECONDS;
    }

    public void saveDefault(String minutes) {
        settingService.setValue(DEFAULT_KEY, Integer.toString(parseMinutes(minutes)));
    }

    public boolean alarmEnabled() {
        return settings.getBoolean(ALARM_ENABLED_KEY, true);
    }

    public int alarmSeconds() {
        int value = settings.getInt(ALARM_SECONDS_KEY, DEFAULT_ALARM_SECONDS);
        return value >= 1 && value <= MAX_ALARM_SECONDS ? value : DEFAULT_ALARM_SECONDS;
    }

    public int alarmGapSeconds() {
        int value = settings.getInt(ALARM_GAP_KEY, DEFAULT_ALARM_GAP_SECONDS);
        return value >= 0 && value <= MAX_ALARM_GAP_SECONDS ? value : DEFAULT_ALARM_GAP_SECONDS;
    }

    @Transactional
    public void saveAlarm(boolean enabled, int seconds, int gapSeconds) {
        if (seconds < 1 || seconds > MAX_ALARM_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an alarm from 1 to 60 seconds");
        }
        if (gapSeconds < 0 || gapSeconds > MAX_ALARM_GAP_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an alarm gap from 0 to 30 seconds");
        }
        settingService.setValue(ALARM_GAP_KEY, Integer.toString(gapSeconds));
        settingService.setValue(ALARM_ENABLED_KEY, Boolean.toString(enabled));
        settingService.setValue(ALARM_SECONDS_KEY, Integer.toString(seconds));
    }

    public static int parseMinutes(String minutes) {
        String value = minutes.strip();
        if (MINUTES.matcher(value).matches()) {
            BigDecimal seconds = new BigDecimal(value.replace(',', '.')).multiply(SECONDS_PER_MINUTE);
            int rounded = seconds.setScale(0, RoundingMode.HALF_UP).intValueExact();
            if (rounded >= 1 && seconds.compareTo(BigDecimal.valueOf(MAX_SECONDS)) <= 0) return rounded;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a countdown from 1 second to 24 hours using decimal minutes.");
    }

    public static String formatMinutes(int seconds) {
        return BigDecimal.valueOf(seconds).divide(SECONDS_PER_MINUTE, 4, RoundingMode.HALF_UP)
                .stripTrailingZeros().toPlainString();
    }

    public String displayMinutes(Integer seconds) {
        return seconds == null ? "" : formatMinutes(seconds).replace('.', ',');
    }
}

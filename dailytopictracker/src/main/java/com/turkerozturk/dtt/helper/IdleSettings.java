package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import com.turkerozturk.dtt.voice.VoiceSettings;
import lombok.RequiredArgsConstructor;
import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
public class IdleSettings {
    private static final String MINUTES = "idle.reminder.minutes";
    private static final String ALARM = "idle.reminder.alarm";
    private static final String VOLUME = "idle.reminder.volume";
    private static final String SPEECH = "idle.reminder.speech";
    private static final String TEXT = "idle.reminder.text";
    private static final int DEFAULT_MINUTES = 15;
    public static final int MAX_MINUTES = 1440;
    public static final int MAX_TEXT = 500;
    private final SettingHelper settings;
    private final SettingService writer;
    private final MessageSource messages;
    private final VoiceSettings voice;

    public record Sounds(boolean alarm, boolean speech, int alarmVolume, int speechVolume, int musicVolume,
                         boolean speechAvailable) {}

    public Sounds sounds() {
        return new Sounds(alarm(), speech(), Math.max(0, Math.min(100, settings.getInt(VOLUME, 100))),
                voice.speechVolume(), voice.musicVolume(), voice.speechEnabled());
    }

    @Transactional
    public Sounds saveSounds(boolean alarm, boolean speech, int alarmVolume, int speechVolume, int musicVolume) {
        for (int value : new int[]{alarmVolume, speechVolume, musicVolume}) {
            if (value < 0 || value > 100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid volume");
        }
        writer.setValue(ALARM, Boolean.toString(alarm));
        writer.setValue(SPEECH, Boolean.toString(speech));
        writer.setValue(VOLUME, Integer.toString(alarmVolume));
        voice.saveVolume(speechVolume, musicVolume);
        return sounds();
    }

    public int minutes() {
        int value = settings.getInt(MINUTES, DEFAULT_MINUTES);
        return value >= 1 && value <= MAX_MINUTES ? value : DEFAULT_MINUTES;
    }

    public boolean alarm() {
        return settings.getBoolean(ALARM, false);
    }

    public boolean speech() {
        return settings.getBoolean(SPEECH, false);
    }

    public String text() {
        return text(LocaleContextHolder.getLocale());
    }

    public String text(Locale locale) {
        return settings.get(TEXT, message("idle.reminder.default", locale));
    }

    public String message(String key, Locale locale) {
        return messages.getMessage(key, null, locale);
    }

    @Transactional
    public void save(int minutes, boolean alarm, boolean speech, String text, Integer alarmVolume) {
        String message = text.strip();
        if (minutes < 1 || minutes > MAX_MINUTES || (speech && message.isBlank()) || message.length() > MAX_TEXT
                || (alarmVolume != null && (alarmVolume < 0 || alarmVolume > 100))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message("idle.reminder.invalid", LocaleContextHolder.getLocale()));
        }
        if (alarmVolume != null) writer.setValue(VOLUME, alarmVolume.toString());
        writer.setValue(MINUTES, Integer.toString(minutes));
        writer.setValue(ALARM, Boolean.toString(alarm));
        writer.setValue(SPEECH, Boolean.toString(speech));
        writer.setValue(TEXT, message.equals(message("idle.reminder.default", LocaleContextHolder.getLocale())) ? "" : message);
    }
}

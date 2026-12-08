package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class VoiceSettings {
    public static final int MAX_MESSAGE_LENGTH = 10_000;
    private static final int DEFAULT_MESSAGE_LENGTH = 500;
    private final SettingHelper settings;
    private final SettingService writer;

    public boolean dictationEnabled() {
        return settings.getBoolean("voice.stt.enabled", false);
    }

    public boolean speechEnabled() {
        return settings.getBoolean("voice.tts.enabled", false);
    }

    public String voskModel() {
        return settings.get("voice.vosk.model", "technology/stt/vosk/models/tr");
    }

    public String piperModel() {
        return settings.get("voice.piper.model", "technology/tts/piper/models/tr_TR-dfki-medium.onnx");
    }

    public String musicRoot() {
        return settings.get("voice.timer.musicRoot", "timer-music");
    }

    public record DefaultMessages(boolean enabled, String start, String end, String musicFolder,
                                  boolean includeSubfolders, TimerMessages.Playback playback) {}

    public boolean defaultMessagesEnabled() {
        return settings.getBoolean("voice.timer.defaults.enabled", true);
    }

    public DefaultMessages defaultMessages() {
        return new DefaultMessages(defaultMessagesEnabled(), defaultStartMessage(), defaultEndMessage(), defaultMusicFolder(),
                defaultMusicIncludesSubfolders(), defaultMusicPlayback());
    }

    public String defaultStartMessage() {
        return settings.get("voice.timer.defaults.start", "Süren başladı");
    }

    public String defaultEndMessage() {
        return settings.get("voice.timer.defaults.end", "Süren doldu. Yapılan iş bitti mi?");
    }

    public String defaultMusicFolder() {
        return settings.get("voice.timer.defaults.musicFolder", "timer-music");
    }

    public boolean defaultMusicIncludesSubfolders() {
        return settings.getBoolean("voice.timer.defaults.includeSubfolders", true);
    }

    public TimerMessages.Playback defaultMusicPlayback() {
        return settings.getEnum("voice.timer.defaults.playback", TimerMessages.Playback.class, TimerMessages.Playback.SHUFFLE);
    }

    @Transactional
    public void saveDefaultMessages(DefaultMessages values) {
        writer.setValue("voice.timer.defaults.enabled", Boolean.toString(values.enabled()));
        writer.setValue("voice.timer.defaults.start", values.start());
        writer.setValue("voice.timer.defaults.end", values.end());
        writer.setValue("voice.timer.defaults.musicFolder", values.musicFolder());
        writer.setValue("voice.timer.defaults.includeSubfolders", Boolean.toString(values.includeSubfolders()));
        writer.setValue("voice.timer.defaults.playback", values.playback().name());
    }

    public int messageLength() {
        int length = settings.getInt("voice.timer.messageLength", DEFAULT_MESSAGE_LENGTH);
        return length >= 1 && length <= MAX_MESSAGE_LENGTH ? length : DEFAULT_MESSAGE_LENGTH;
    }

    public int speechVolume() {
        return volume("voice.tts.volume", 100);
    }

    public int musicVolume() {
        return volume("voice.timer.musicVolume", 25);
    }

    private int volume(String key, int fallback) {
        int value = settings.getInt(key, fallback);
        return value >= 0 && value <= 100 ? value : fallback;
    }

    @Transactional
    public void saveVolume(int speech, int music) {
        writer.setValue("voice.tts.volume", Integer.toString(speech));
        writer.setValue("voice.timer.musicVolume", Integer.toString(music));
    }

    @Transactional
    public void save(boolean dictation, boolean speech, String vosk, String piper, String music, int messageLength) {
        writer.setValue("voice.stt.enabled", Boolean.toString(dictation));
        writer.setValue("voice.tts.enabled", Boolean.toString(speech));
        writer.setValue("voice.vosk.model", vosk.strip());
        writer.setValue("voice.piper.model", piper.strip());
        writer.setValue("voice.timer.musicRoot", music.strip());
        writer.setValue("voice.timer.messageLength", Integer.toString(messageLength));
    }
}

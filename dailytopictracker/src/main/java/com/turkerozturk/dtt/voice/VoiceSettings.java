package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class VoiceSettings {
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

    @Transactional
    public void save(boolean dictation, boolean speech, String vosk, String piper, String music) {
        writer.setValue("voice.stt.enabled", Boolean.toString(dictation));
        writer.setValue("voice.tts.enabled", Boolean.toString(speech));
        writer.setValue("voice.vosk.model", vosk.strip());
        writer.setValue("voice.piper.model", piper.strip());
        writer.setValue("voice.timer.musicRoot", music.strip());
    }
}

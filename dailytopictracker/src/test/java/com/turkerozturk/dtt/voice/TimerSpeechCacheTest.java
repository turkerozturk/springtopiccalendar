package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.helper.IdleSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class TimerSpeechCacheTest {
    @TempDir
    Path directory;

    @Test
    void reusesAudioAcrossRestartsAndRebuildsOnlyForNewTextOrVoice() throws Exception {
        Path model = Files.writeString(directory.resolve("test.onnx"), "model");
        Path config = Files.writeString(directory.resolve("test.onnx.json"), "config");
        var defaultsEnabled = new AtomicBoolean(true);
        var settings = new VoiceSettings(null, null) {
            @Override public boolean speechEnabled() { return true; }
            @Override public boolean defaultMessagesEnabled() { return defaultsEnabled.get(); }
            @Override public String defaultStartMessage() { return "Süren başladı"; }
            @Override public String defaultEndMessage() { return "Süren doldu."; }
            @Override public String piperModel() { return model.toString(); }
        };
        var countdown = new CountdownSettings(null, null) {
            @Override public String browserScope() { return "test-db"; }
        };
        var syntheses = new AtomicInteger();
        var piper = new PiperTtsService() {
            @Override byte[] synthesize(PiperVoiceModel model, String text) {
                syntheses.incrementAndGet();
                return new byte[]{1, 2, 3};
            }
        };
        var first = new TimerMessages.Message(1, "Opening", TimerMessages.Kind.TEXT, "Başla", false);
        var catalog = new AtomicReference<>(List.of(first));
        var messages = new TimerMessages(null, settings) {
            @Override public List<Message> catalog() { return catalog.get(); }
        };
        var defaultStart = messages.spokenCatalog().get(1);
        String root = directory.resolve("cache").toString();
        var idle = new IdleSettings(null, null, null, settings) {
            @Override public boolean speech() { return false; }
        };
        var cache = new TimerSpeechCache(settings, piper, messages, countdown, idle, root);
        var restarted = new TimerSpeechCache(settings, piper, messages, countdown, idle, root);
        try {
            assertTrue(cache.ready(first).isEmpty());
            cache.prepare();
            Path original = cache.ready(first).orElseThrow();
            assertArrayEquals(new byte[]{1, 2, 3}, Files.readAllBytes(original));
            Path originalDefault = cache.ready(defaultStart).orElseThrow();

            restarted.prepare();
            assertEquals(3, syntheses.get());
            assertEquals(originalDefault, restarted.ready(defaultStart).orElseThrow());
            assertEquals(original, restarted.ready(first).orElseThrow());

            var revised = new TimerMessages.Message(1, "Opening", TimerMessages.Kind.TEXT, "Şimdi başla", false);
            catalog.set(List.of(revised));
            assertTrue(restarted.ready(revised).isEmpty());
            restarted.prepare();
            Path withNewText = restarted.ready(revised).orElseThrow();
            assertNotEquals(original, withNewText);
            assertFalse(Files.exists(original));

            Files.writeString(config, "different voice config");
            assertTrue(restarted.ready(revised).isEmpty());
            restarted.prepare();
            Path withNewVoice = restarted.ready(revised).orElseThrow();
            assertNotEquals(withNewText, withNewVoice);
            assertFalse(Files.exists(withNewText));
            assertEquals(7, syntheses.get());
            assertFalse(Files.exists(originalDefault));
            Path rebuiltDefault = restarted.ready(defaultStart).orElseThrow();

            catalog.set(List.of());
            restarted.prepare();
            assertFalse(Files.exists(withNewVoice));
            assertTrue(Files.isRegularFile(rebuiltDefault));

            defaultsEnabled.set(false);
            restarted.prepare();
            assertFalse(Files.exists(rebuiltDefault));
        } finally {
            cache.stop();
            restarted.stop();
        }
    }

    @Test
    void idleDiagnosticsDistinguishMissingDisabledAndReadyAndTestsDoNotReplaceSavedSpeech() throws Exception {
        Path model = directory.resolve("idle.onnx");
        var enabled = new AtomicBoolean(false);
        var scheduled = new AtomicBoolean(false);
        var text = new AtomicReference<>("Mola zamanı");
        var voice = new VoiceSettings(null, null) {
            @Override public boolean speechEnabled() { return enabled.get(); }
            @Override public String piperModel() { return model.toString(); }
        };
        var piper = new PiperTtsService() {
            @Override byte[] synthesize(PiperVoiceModel voice, String value) {
                return value.getBytes(StandardCharsets.UTF_8);
            }
        };
        var idle = new IdleSettings(null, null, null, voice) {
            @Override public boolean speech() { return scheduled.get(); }
            @Override public String message(String key, Locale locale) { return key; }
            @Override public String text(Locale locale) { return text.get(); }
        };
        var messages = new TimerMessages(null, voice) {
            @Override public List<Message> spokenCatalog() { return List.of(); }
        };
        var scope = new CountdownSettings(null, null) {
            @Override public String browserScope() { return "local"; }
        };
        var cache = new TimerSpeechCache(voice, piper, messages, scope, idle, directory.toString());
        Locale tr = Locale.forLanguageTag("tr");
        try {
            assertEquals("off", cache.idleStatus(tr));
            assertThrows(IllegalStateException.class, () -> cache.previewIdle("Test"));
            enabled.set(true);
            Files.writeString(model, "voice");
            assertEquals("missing", cache.idleStatus(tr));
            Files.writeString(directory.resolve("idle.onnx.json"), "config");
            assertEquals("available", cache.idleStatus(tr));
            assertTrue(cache.readyIdle(tr).isEmpty());
            scheduled.set(true);
            assertEquals("preparing", cache.idleStatus(tr));
            cache.prepare();
            assertEquals("ready", cache.idleStatus(tr));
            assertEquals("Test", new String(cache.previewIdle("Test"), StandardCharsets.UTF_8));
            assertEquals("Mola zamanı", Files.readString(cache.readyIdle(tr).orElseThrow()));
            text.set("Yeni metin");
            assertTrue(cache.readyIdle(tr).isEmpty());
            assertEquals("preparing", cache.idleStatus(tr));
            cache.prepare();
            assertEquals("Yeni metin", Files.readString(cache.readyIdle(tr).orElseThrow()));
            scheduled.set(false);
            assertTrue(cache.readyIdle(tr).isEmpty());
        } finally {
            cache.stop();
        }
    }
}

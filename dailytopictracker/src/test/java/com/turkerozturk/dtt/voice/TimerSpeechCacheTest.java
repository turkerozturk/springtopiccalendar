package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.helper.IdleSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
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
}

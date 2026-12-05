package com.turkerozturk.dtt.voice;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.jna.Function;
import com.sun.jna.Native;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.vosk.LibVosk;
import org.vosk.Model;
import org.vosk.Recognizer;

/** TODABO's Vosk recognition and completed-segment collection for browser PCM recordings. */
@Service
public class VoskDictation {
    public static final int SAMPLE_RATE = 16_000;
    public static final int MAX_SECONDS = 60;

    private final ObjectMapper mapper;
    private Model model;
    private Path loadedPath;
    private Function result;
    private Function finalResult;

    public VoskDictation(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public synchronized String recognize(Path path, byte[] pcm) throws IOException {
        if (!Files.isDirectory(path)) throw new IOException("Missing Vosk model");
        if (!path.equals(loadedPath)) {
            close();
            model = new Model(path.toString());
            loadedPath = path;
        }
        if (result == null || finalResult == null) {
            // Use the same library instance (including its extracted Windows DLL) as Recognizer.
            var library = Native.getNativeLibrary(LibVosk.class);
            result = library.getFunction("vosk_recognizer_result");
            finalResult = library.getFunction("vosk_recognizer_final_result");
        }

        StringBuilder text = new StringBuilder();
        try (Recognizer recognizer = new Recognizer(model, SAMPLE_RATE)) {
            // Vosk reports finalized phrases at silence boundaries within the recording.
            var buffer = new java.io.ByteArrayInputStream(pcm);
            byte[] chunk = new byte[4096];
            int size;
            while ((size = buffer.read(chunk)) > 0) {
                if (recognizer.acceptWaveForm(chunk, size)) append(text, readUtf8(result, recognizer));
            }
            append(text, readUtf8(finalResult, recognizer));
        }
        if (text.isEmpty()) return "";
        Locale language = Locale.forLanguageTag(path.getFileName().toString());
        String sentence = text.substring(0, 1).toUpperCase(language) + text.substring(1);
        return sentence.matches("(?s).*[.!?]$") ? sentence : sentence + ".";
    }

    private static String readUtf8(Function function, Recognizer recognizer) {
        // Vosk returns a UTF-8 C string. JNA's default String decoding can use the Windows code page.
        var pointer = function.invokePointer(new Object[]{recognizer.getPointer()});
        return pointer == null ? "{}" : pointer.getString(0, StandardCharsets.UTF_8.name());
    }

    private void append(StringBuilder text, String json) throws IOException {
        String phrase = mapper.readTree(json).path("text").asText("").strip();
        if (phrase.isEmpty()) return;
        if (!text.isEmpty()) text.append(' ');
        text.append(phrase);
    }

    @PreDestroy
    synchronized void close() {
        loadedPath = null;
        if (model != null) {
            model.close();
            model = null;
        }
    }
}

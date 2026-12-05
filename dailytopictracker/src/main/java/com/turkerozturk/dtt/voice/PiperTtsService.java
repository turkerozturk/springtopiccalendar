package com.turkerozturk.dtt.voice;

import io.github.jvoiceproject.piperjni.PiperJNI;
import io.github.jvoiceproject.piperjni.PiperVoice;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** TODABO's Piper JNI synthesis and PCM-to-WAV encoding, loaded on demand. */
@Service
public class PiperTtsService {
    private PiperJNI piper;
    private PiperVoice voice;
    private Path loadedPath;

    public synchronized byte[] synthesize(Path path, String text) throws Exception {
        if (!path.equals(loadedPath)) {
            Path config = path.resolveSibling(path.getFileName() + ".json");
            if (!Files.isRegularFile(path) || !Files.isRegularFile(config)) {
                throw new IOException("Missing Piper voice or configuration");
            }
            if (piper == null) {
                PiperJNI candidate = new PiperJNI();
                try {
                    candidate.initialize();
                } catch (Exception | LinkageError failure) {
                    candidate.close();
                    throw failure;
                }
                piper = candidate;
            }
            PiperVoice replacement = piper.loadVoice(path, config);
            if (voice != null) voice.close();
            voice = replacement;
            loadedPath = path;
        }
        return pcm16ToWav(piper.textToAudio(voice, text), voice.getSampleRate());
    }

    public static byte[] pcm16ToWav(short[] samples, int sampleRate) {
        int dataLength = samples.length * 2;
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + dataLength);

        writeAscii(out, "RIFF");
        writeIntLE(out, 36 + dataLength);
        writeAscii(out, "WAVE");
        writeAscii(out, "fmt ");
        writeIntLE(out, 16);
        writeShortLE(out, 1);
        writeShortLE(out, 1);
        writeIntLE(out, sampleRate);
        writeIntLE(out, sampleRate * 2);
        writeShortLE(out, 2);
        writeShortLE(out, 16);
        writeAscii(out, "data");
        writeIntLE(out, dataLength);

        for (short sample : samples) {
            writeShortLE(out, sample);
        }

        return out.toByteArray();
    }

    private static void writeAscii(ByteArrayOutputStream out, String value) {
        out.writeBytes(value.getBytes(StandardCharsets.US_ASCII));
    }

    private static void writeIntLE(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
        out.write((value >>> 16) & 0xff);
        out.write((value >>> 24) & 0xff);
    }

    private static void writeShortLE(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
    }

    @PreDestroy
    synchronized void close() {
        try {
            if (voice != null) voice.close();
        } finally {
            if (piper != null) piper.close();
        }
    }
}

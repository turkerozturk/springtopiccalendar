package com.turkerozturk.dtt.controller;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.concurrent.*;
import static java.nio.charset.StandardCharsets.*;
import static org.springframework.http.HttpStatus.*;

/** Optional local OCR. No shell, user-supplied paths, image decoders or temporary files. */
@RestController
@RequestMapping("/food-topics/ocr")
public class FoodOcrController {
    private static final int MAX_TEXT = 65536;
    private static final Set<String> LANGUAGES = Set.of("eng", "tur", "tur+eng");
    private final Semaphore slot = new Semaphore(1);
    private final Path executable;

    public FoodOcrController(@Value("${dtt.food.tesseract:}") String configured) {
        boolean windows = System.getProperty("os.name").startsWith("Windows");
        executable = !configured.isBlank() ? Path.of(configured) : windows
                ? Path.of(System.getenv().getOrDefault("ProgramFiles", "C:\\Program Files"), "Tesseract-OCR", "tesseract.exe")
                : Path.of("/usr/bin/tesseract");
    }

    @PostMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public ResponseEntity<String> read(@RequestParam int width, @RequestParam int height,
                                       @RequestParam("ocrLanguage") String lang, HttpServletRequest request) throws IOException {
        int length = pixels(width, height, lang);
        if (!executable.isAbsolute() || !Files.isRegularFile(executable) || !Files.isExecutable(executable))
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        if (request.getContentLengthLong() != length) throw new ResponseStatusException(BAD_REQUEST);
        byte[] crop = request.getInputStream().readNBytes(length);
        if (crop.length != length) throw new ResponseStatusException(BAD_REQUEST);
        String text = recognize(width, height, lang, crop);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "plain", UTF_8)).body(text);
    }

    static int pixels(int width, int height, String lang) {
        if (!LANGUAGES.contains(lang) || width < 8 || height < 8 || width > 6000 || height > 6000
                || (long) width * height > 4_000_000) throw new ResponseStatusException(BAD_REQUEST);
        return width * height;
    }

    String recognize(int width, int height, String lang, byte[] crop) {
        if (pixels(width, height, lang) != crop.length) throw new ResponseStatusException(BAD_REQUEST);
        if (!slot.tryAcquire()) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        try {
            var builder = new ProcessBuilder(executable.toString(), "stdin", "stdout", "-l", lang, "--psm", "6");
            builder.environment().put("OMP_THREAD_LIMIT", "2");
            Process process = builder.redirectError(ProcessBuilder.Redirect.DISCARD).start();
            var io = new FutureTask<>(() -> {
                try (var out = process.getOutputStream()) {
                    out.write(("P5\n" + width + " " + height + "\n255\n").getBytes(US_ASCII));
                    out.write(crop);
                }
                try (var in = process.getInputStream()) {
                    return in.readNBytes(MAX_TEXT + 1);
                }
            });
            try {
                var thread = new Thread(io, "food-ocr");
                thread.setDaemon(true);
                thread.start();
                byte[] result = io.get(20, TimeUnit.SECONDS);
                if (result.length > MAX_TEXT || !process.waitFor(2, TimeUnit.SECONDS) || process.exitValue() != 0)
                    throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
                return new String(result, UTF_8).strip();
            } finally {
                if (process.isAlive()) process.destroyForcibly();
                io.cancel(true);
            }
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        } catch (IOException | ExecutionException | TimeoutException failure) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        } finally {
            slot.release();
        }
    }
}

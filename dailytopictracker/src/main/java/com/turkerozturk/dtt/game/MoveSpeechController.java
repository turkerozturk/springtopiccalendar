package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.voice.PiperTtsService;
import com.turkerozturk.dtt.voice.VoiceSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.file.Path;
import java.util.Locale;

@RestController
@RequiredArgsConstructor
public class MoveSpeechController {
    private final VoiceSettings settings;
    private final PiperTtsService piper;
    private final JdbcTemplate db;

    @PostMapping("/game/speech")
    public ResponseEntity<byte[]> speak(@RequestParam long topicId, @RequestParam long revision,
                                        @RequestParam boolean small, @RequestParam boolean active) {
        if (!settings.speechEnabled()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        String path = settings.piperModel();
        boolean tr = Path.of(path).getFileName().toString().toLowerCase(Locale.ROOT).startsWith("tr");
        var lines = db.query("SELECT name, next_step FROM topics WHERE id=? AND move_revision=?",
                (r, n) -> prompt(r.getString(1), r.getString(2), small, active, tr), topicId, revision);
        if (lines.isEmpty()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        String text = lines.get(0).replaceAll("\\s+", " ").strip();
        int limit = Math.min(settings.messageLength(), 900);
        if (text.length() > limit) text = text.substring(0, limit);
        try {
            byte[] wav = piper.synthesize(Path.of(path), text);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .contentType(MediaType.parseMediaType("audio/wav"))
                    .header("X-Countdown-Volume", Integer.toString(settings.speechVolume())).body(wav);
        } catch (Exception | LinkageError unavailable) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Check the local Piper model.");
        }
    }

    static String prompt(String topic, String step, boolean small, boolean active, boolean tr) {
        String opening = active ? (tr ? "Ba\u015flad\u0131n. " : "You started. ") : (tr ? "\u00d6nerim. " : "How about ");
        String hint = small ? (tr ? "\u0130lk iki dakikaya odaklan. " : "Focus on the first two minutes. ") : "";
        String action = step.isBlank() ? "" : (tr ? "Sonraki ad\u0131m. " : "Next step. ") + step + ". ";
        String question = active ? (tr ? "Nas\u0131l gitti?" : "How did it go?")
                : (tr ? "Ba\u015flamak ister misin, ba\u015fka bir \u015fey mi \u00f6nereyim?" : "Start now or try another suggestion?");
        return opening + topic + ". " + hint + action + question;
    }
}

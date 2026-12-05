package com.turkerozturk.dtt.voice;

import com.turkerozturk.dtt.repository.TopicRepository;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.io.FileSystemResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequiredArgsConstructor
public class VoiceController {
    private static final Logger LOG = LoggerFactory.getLogger(VoiceController.class);
    private static final int MAX_PCM_BYTES = VoskDictation.SAMPLE_RATE * VoskDictation.MAX_SECONDS * 2;

    private final VoiceSettings settings;
    private final VoskDictation vosk;
    private final PiperTtsService piper;
    private final TimerMessages messages;
    private final TopicRepository topics;

    @GetMapping("/settings/voice")
    public String settings(Model model) {
        model.addAttribute("messages", messages.catalog());
        model.addAttribute("kinds", TimerMessages.Kind.values());
        return "settings/voice";
    }

    @PostMapping("/settings/voice")
    public String saveSettings(@RequestParam(defaultValue = "false") boolean dictation,
                               @RequestParam(defaultValue = "false") boolean speech,
                               @RequestParam String voskModel, @RequestParam String piperModel,
                               @RequestParam String musicRoot) {
        for (String path : new String[]{voskModel, piperModel, musicRoot}) {
            if (path.isBlank() || path.length() > 1000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a path for each setting");
            try {
                Path.of(path.strip());
            } catch (IllegalArgumentException invalidPath) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid filesystem path");
            }
        }
        settings.save(dictation, speech, voskModel, piperModel, musicRoot);
        return "redirect:/settings/voice";
    }

    @PostMapping("/settings/voice/messages")
    public String saveMessage(@RequestParam(defaultValue = "0") long id, @RequestParam String name,
                              @RequestParam TimerMessages.Kind kind, @RequestParam String content) {
        messages.save(id, name, kind, content);
        return "redirect:/settings/voice#timer-messages";
    }

    @PostMapping("/settings/voice/messages/{id}/delete")
    public String deleteMessage(@PathVariable long id) {
        messages.delete(id);
        return "redirect:/settings/voice#timer-messages";
    }

    @GetMapping("/topics/{id}/timer-messages")
    public String topicMessages(@PathVariable long id, Model model) {
        model.addAttribute("topic", topics.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("messages", messages.catalog());
        model.addAttribute("phases", TimerMessages.Phase.values());
        model.addAttribute("assignments", messages.assignments(id));
        return "topics/timer-messages";
    }

    @PostMapping("/topics/{id}/timer-messages")
    public String assign(@PathVariable long id, @RequestParam long start, @RequestParam long during,
                         @RequestParam long end) {
        if (!topics.existsById(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        messages.assign(id, Map.of(TimerMessages.Phase.START, start, TimerMessages.Phase.DURING, during, TimerMessages.Phase.END, end));
        return "redirect:/topics/" + id + "/timer-messages";
    }

    @PostMapping(value = "/voice/dictate", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @ResponseBody
    public ResponseEntity<Map<String, String>> dictate(jakarta.servlet.http.HttpServletRequest request) throws IOException {
        if (!settings.dictationEnabled()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        byte[] pcm = request.getInputStream().readNBytes(MAX_PCM_BYTES + 1);
        if (pcm.length > MAX_PCM_BYTES) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        if (pcm.length == 0 || pcm.length % 2 != 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            String transcript = vosk.recognize(Path.of(settings.voskModel()).toAbsolutePath().normalize(), pcm);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of("text", transcript));
        } catch (Exception | LinkageError unavailable) {
            LOG.warn("Vosk dictation unavailable", unavailable);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Check the Vosk model in Settings");
        }
    }

    @GetMapping("/voice/timer/{topicId}/{phase}")
    public ResponseEntity<?> timerAudio(@PathVariable long topicId, @PathVariable TimerMessages.Phase phase) {
        var message = messages.find(topicId, phase).orElse(null);
        if (message == null || (message.kind() == TimerMessages.Kind.TEXT && !settings.speechEnabled())) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        try {
            if (message.kind() == TimerMessages.Kind.TEXT) {
                byte[] wav = piper.synthesize(Path.of(settings.piperModel()).toAbsolutePath().normalize(), message.content());
                return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.parseMediaType("audio/wav")).body(wav);
            }
            Path path = messages.sound(message.kind(), message.content());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .contentType(MediaType.parseMediaType(TimerMessages.mediaType(path))).body(new FileSystemResource(path));
        } catch (Exception | LinkageError unavailable) {
            LOG.warn("Countdown audio unavailable for topic {} at {}", topicId, phase, unavailable);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Countdown audio is unavailable");
        }
    }
}

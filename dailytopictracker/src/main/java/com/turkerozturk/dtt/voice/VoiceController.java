package com.turkerozturk.dtt.voice;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.helper.IdleSettings;
import com.turkerozturk.dtt.controller.web.PageReturnPath;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Locale;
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
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequiredArgsConstructor
public class VoiceController {
    private static final Logger LOG = LoggerFactory.getLogger(VoiceController.class);
    private static final int MAX_PCM_BYTES = VoskDictation.SAMPLE_RATE * VoskDictation.MAX_SECONDS * 2;

    private final VoiceSettings settings;
    private final IdleSettings idle;
    private final VoskDictation vosk;
    private final TimerSpeechCache speechCache;
    private final TimerMessages messages;
    private final TopicRepository topics;

    @GetMapping("/settings/voice")
    public String settings(Model model) {
        var catalog = messages.catalog();
        model.addAttribute("messages", catalog);
        model.addAttribute("readyMessages", speechCache.readyMessages(catalog));
        model.addAttribute("speechEnabled", settings.speechEnabled());
        model.addAttribute("kinds", TimerMessages.Kind.values());
        model.addAttribute("maxMessageLength", VoiceSettings.MAX_MESSAGE_LENGTH);
        model.addAttribute("defaultMessages", settings.defaultMessages());
        model.addAttribute("maxAudioPathLength", TimerMessages.MAX_AUDIO_PATH_LENGTH);
        return "settings/voice";
    }

    @PostMapping("/settings/voice")
    public String saveSettings(@RequestParam(defaultValue = "false") boolean dictation,
                               @RequestParam(defaultValue = "false") boolean speech,
                               @RequestParam String voskModel, @RequestParam String piperModel,
                               @RequestParam String musicRoot,
                               @RequestParam(defaultValue = "500") int messageLength,
                               RedirectAttributes redirect) {
        if (messageLength < 1 || messageLength > VoiceSettings.MAX_MESSAGE_LENGTH) {
            redirect.addFlashAttribute("voiceError", "Choose a spoken message limit between 1 and " + VoiceSettings.MAX_MESSAGE_LENGTH + ".");
            return "redirect:/settings/voice";
        }
        for (String path : new String[]{voskModel, piperModel, musicRoot}) {
            if (path.isBlank() || path.length() > 1000) {
                redirect.addFlashAttribute("voiceError", "Enter a path for each voice setting.");
                return "redirect:/settings/voice";
            }
            try {
                Path.of(path.strip());
            } catch (IllegalArgumentException invalidPath) {
                redirect.addFlashAttribute("voiceError", "One of the voice settings contains an invalid filesystem path.");
                return "redirect:/settings/voice";
            }
        }
        settings.save(dictation, speech, voskModel, piperModel, musicRoot, messageLength);
        speechCache.refresh();
        redirect.addFlashAttribute("voiceStatus", "Voice settings saved.");
        return "redirect:/settings/voice";
    }

    @PostMapping("/settings/voice/default-timer-messages")
    public String saveDefaultTimerMessages(@RequestParam(defaultValue = "false") boolean enabled,
                                           @RequestParam String start, @RequestParam String end,
                                           @RequestParam String musicFolder,
                                           @RequestParam(defaultValue = "false") boolean includeSubfolders,
                                           @RequestParam TimerMessages.Playback playback, RedirectAttributes redirect) {
        start = start.strip();
        end = end.strip();
        musicFolder = musicFolder.strip();
        if (musicFolder.length() >= 2 && musicFolder.startsWith("\"") && musicFolder.endsWith("\"")) {
            musicFolder = musicFolder.substring(1, musicFolder.length() - 1);
        }
        var values = new VoiceSettings.DefaultMessages(enabled, start, end, musicFolder, includeSubfolders, playback);
        try {
            if (start.isBlank() || end.isBlank() || start.length() > VoiceSettings.MAX_MESSAGE_LENGTH
                    || end.length() > VoiceSettings.MAX_MESSAGE_LENGTH) {
                throw new IllegalArgumentException("Enter opening and completion messages up to "
                        + VoiceSettings.MAX_MESSAGE_LENGTH + " characters each.");
            }
            if (musicFolder.isBlank() || musicFolder.length() > TimerMessages.MAX_AUDIO_PATH_LENGTH) {
                throw new IllegalArgumentException("Enter a music folder path of 1–1,000 characters.");
            }
            Path.of(musicFolder);
            settings.saveDefaultMessages(values);
            speechCache.refresh();
            redirect.addFlashAttribute("defaultsStatus", "Default countdown messages saved.");
        } catch (java.nio.file.InvalidPathException invalidPath) {
            redirect.addFlashAttribute("defaultsError", "Enter a valid music folder path.");
            redirect.addFlashAttribute("defaultMessagesDraft", values);
        } catch (IllegalArgumentException invalid) {
            redirect.addFlashAttribute("defaultsError", invalid.getMessage());
            redirect.addFlashAttribute("defaultMessagesDraft", values);
        }
        return "redirect:/settings/voice#default-timer-messages";
    }

    @PostMapping("/settings/voice/idle")
    public String saveIdle(@RequestParam int minutes, @RequestParam(defaultValue = "false") boolean alarm,
                           @RequestParam(defaultValue = "false") boolean speech, @RequestParam String text,
                           @RequestParam(required = false) Integer alarmVolume,
                           Locale locale, RedirectAttributes redirect) {
        try {
            idle.save(minutes, alarm, speech, text, alarmVolume);
            speechCache.refresh();
            redirect.addFlashAttribute("idleStatus", idle.message("idle.reminder.saved", locale));
        } catch (ResponseStatusException invalid) {
            redirect.addFlashAttribute("idleError", invalid.getReason());
        }
        return "redirect:/settings/voice#idle-reminder";
    }

    // Preserve the original flat JSON fields used by already-open tabs.
    public record IdleOptions(@JsonUnwrapped IdleSettings.Sounds sounds, int minutes, String text, String speechState) {}

    @GetMapping("/voice/idle-sounds")
    public ResponseEntity<IdleOptions> idleSounds(Locale locale) {
        var data = new IdleOptions(idle.sounds(), idle.minutes(), idle.text(locale), speechCache.idleStatus(locale));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);
    }

    @PostMapping("/voice/idle-sounds")
    public ResponseEntity<IdleOptions> saveIdleSounds(@RequestParam boolean alarm, @RequestParam boolean speech,
                                                      @RequestParam int alarmVolume, @RequestParam int speechVolume,
                                                      @RequestParam int musicVolume, Locale locale) {
        var saved = idle.saveSounds(alarm, speech, alarmVolume, speechVolume, musicVolume);
        if (speech && saved.speechAvailable()) speechCache.refresh();
        return idleSounds(locale);
    }

    @PostMapping("/voice/idle-preview")
    public ResponseEntity<byte[]> previewIdle(@RequestParam(required = false) String text, Locale locale) {
        String phrase = text == null ? idle.text(locale) : text.strip();
        if (phrase.isEmpty() || phrase.length() > IdleSettings.MAX_TEXT)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        String state = speechCache.idleStatus(locale);
        if (!state.equals("off") && !state.equals("missing")) {
            try {
                byte[] wav = speechCache.previewIdle(phrase);
                if (wav.length > 44) return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .contentType(MediaType.parseMediaType("audio/wav")).body(wav);
            } catch (Exception | LinkageError error) {
                LOG.warn("Could not preview idle speech ({})", error.getClass().getSimpleName());
            }
            state = "failed";
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).header("X-Idle-Voice", state).build();
    }

    // Only opaque track keys cross the wire. Re-check the configured music directory when streaming.
    @GetMapping("/voice/idle-music")
    public ResponseEntity<?> idleMusic(@RequestParam(required = false) String previous,
                                       @RequestParam(required = false) String track) {
        try {
            var selected = messages.shuffleTrack(track, previous);
            if (track == null) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(Map.of(
                        "key", selected.key(), "name", selected.file().getFileName().toString()));
            }
            if (!track.equals(selected.key())) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .contentType(MediaType.parseMediaType(TimerMessages.mediaType(selected.file())))
                    .body(new FileSystemResource(selected.file()));
        } catch (IOException | IllegalArgumentException unavailable) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No playable music in the configured folders");
        }
    }

    @GetMapping("/voice/idle-reminder")
    public ResponseEntity<FileSystemResource> idleSpeech(Locale locale) {
        try {
            var wav = speechCache.readyIdle(locale);
            if (wav.isPresent()) {
                return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .header("X-Countdown-Volume", Integer.toString(settings.speechVolume()))
                        .contentType(MediaType.parseMediaType("audio/wav")).body(new FileSystemResource(wav.get()));
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            // Piper is optional.
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore())
                .header("X-Idle-Voice", speechCache.idleStatus(locale)).build();
    }

    @PostMapping("/settings/voice/volume")
    public String saveVolume(@RequestParam int speechVolume, @RequestParam int musicVolume, RedirectAttributes redirect) {
        if (speechVolume < 0 || speechVolume > 100 || musicVolume < 0 || musicVolume > 100) {
            redirect.addFlashAttribute("volumeError", "Set each volume to a value between 0 and 100.");
        } else {
            settings.saveVolume(speechVolume, musicVolume);
            redirect.addFlashAttribute("volumeStatus", "Playback volume saved.");
        }
        return "redirect:/settings/voice#playback-volume";
    }

    @PostMapping("/settings/voice/messages")
    public String saveMessage(@RequestParam(defaultValue = "0") long id,
                              @RequestParam(defaultValue = "") String name,
                              @RequestParam(defaultValue = "TEXT") String kind,
                              @RequestParam(defaultValue = "") String content,
                              @RequestParam(defaultValue = "false") boolean includeSubfolders,
                              RedirectAttributes redirect) {
        var type = TimerMessages.Kind.TEXT;
        try {
            try {
                type = TimerMessages.Kind.valueOf(kind);
            } catch (IllegalArgumentException invalidType) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose spoken text, audio file, or audio folder.");
            }
            messages.save(id, name, type, content, includeSubfolders);
            speechCache.refresh();
            redirect.addFlashAttribute("messageStatus", "Message saved.");
        } catch (ResponseStatusException invalid) {
            long draftId = invalid.getStatusCode() == HttpStatus.NOT_FOUND ? 0 : id;
            redirect.addFlashAttribute("messageDraft", new TimerMessages.Message(draftId,
                    name.substring(0, Math.min(120, name.length())), type,
                    content.substring(0, Math.min(VoiceSettings.MAX_MESSAGE_LENGTH, content.length())), includeSubfolders));
            redirect.addFlashAttribute("messageError", draftId != id
                    ? "This message was removed. You can save the draft as a new message."
                    : invalid.getReason());
        }
        return "redirect:/settings/voice#timer-messages";
    }

    @PostMapping("/settings/voice/messages/{id}/delete")
    public String deleteMessage(@PathVariable long id, RedirectAttributes redirect) {
        messages.delete(id);
        speechCache.refresh();
        redirect.addFlashAttribute("messageStatus", "Message deleted.");
        return "redirect:/settings/voice#timer-messages";
    }

    @GetMapping("/topics/{id}/timer-messages")
    public String topicMessages(@PathVariable long id, @RequestParam(required = false) String editReturn, Model model) {
        model.addAttribute("topic", topics.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("messages", messages.catalog());
        model.addAttribute("phases", TimerMessages.Phase.values());
        model.addAttribute("editReturn", PageReturnPath.topicEditBack(editReturn, id));
        model.addAttribute("assignments", messages.assignments(id));
        model.addAttribute("useDefaults", messages.usesDefaults(id));
        model.addAttribute("defaultsEnabled", settings.defaultMessagesEnabled());
        model.addAttribute("duringPlayback", messages.find(id, TimerMessages.Phase.DURING)
                .map(TimerMessages.Assignment::playback).orElse(TimerMessages.Playback.ONCE));
        return "topics/timer-messages";
    }

    @PostMapping("/topics/{id}/timer-messages")
    public String assign(@PathVariable long id, @RequestParam(defaultValue = "false") boolean useDefaults,
                         @RequestParam(required = false) Long start, @RequestParam(required = false) Long during,
                         @RequestParam(required = false) Long end,
                         @RequestParam(defaultValue = "ONCE") TimerMessages.Playback duringPlayback,
                         @RequestParam(required = false) String editReturn, RedirectAttributes redirect) {
        String back = PageReturnPath.topicEditBack(editReturn, id);
        if (back != null) redirect.addAttribute("editReturn", back);
        if (!topics.existsById(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        try {
            var selections = start == null || during == null || end == null ? Map.<TimerMessages.Phase, Long>of()
                    : Map.of(TimerMessages.Phase.START, start, TimerMessages.Phase.DURING, during, TimerMessages.Phase.END, end);
            messages.saveTopicSettings(id, useDefaults, selections, duringPlayback);
            redirect.addFlashAttribute("assignmentStatus", "Countdown messages saved.");
        } catch (ResponseStatusException invalid) {
            redirect.addFlashAttribute("assignmentError", "A selected message is no longer available. Review the selections and save again.");
        }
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
    public ResponseEntity<?> timerAudio(@PathVariable long topicId, @PathVariable TimerMessages.Phase phase,
                                        @RequestParam(required = false) String track,
                                        @RequestParam(required = false) String previousTrack) {
        var assignment = messages.forPlayback(topicId, phase).orElse(null);
        if (assignment == null || (assignment.message().kind() == TimerMessages.Kind.TEXT && !settings.speechEnabled())) {
            return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
        }
        var message = assignment.message();
        try {
            if (message.kind() == TimerMessages.Kind.TEXT) {
                var wav = speechCache.ready(message);
                if (wav.isEmpty()) {
                    return (message.isDefault() ? ResponseEntity.noContent() : ResponseEntity.accepted())
                            .cacheControl(CacheControl.noStore()).build();
                }
                return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                        .header("X-Countdown-Loop", Boolean.toString(assignment.playback() == TimerMessages.Playback.LOOP))
                        .header("X-Countdown-Volume", Integer.toString(settings.speechVolume()))
                        .contentType(MediaType.parseMediaType("audio/wav")).body(new FileSystemResource(wav.get()));
            }
            var selected = messages.sound(message, track, previousTrack);
            Path path = selected.file();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .header("X-Countdown-Loop", Boolean.toString(assignment.playback() == TimerMessages.Playback.LOOP))
                    .header("X-Countdown-Shuffle", Boolean.toString(assignment.playback() == TimerMessages.Playback.SHUFFLE))
                    .header("X-Countdown-Track", selected.key())
                    .header("X-Countdown-Volume", Integer.toString(settings.musicVolume()))
                    .contentType(MediaType.parseMediaType(TimerMessages.mediaType(path))).body(new FileSystemResource(path));
        } catch (Exception | LinkageError unavailable) {
            if (message.isDefault()) {
                return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
            }
            LOG.warn("Countdown audio unavailable for topic {} at {}", topicId, phase, unavailable);
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Countdown audio is unavailable");
        }
    }
}

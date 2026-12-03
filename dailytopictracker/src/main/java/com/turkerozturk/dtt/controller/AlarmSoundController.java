package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.AlarmSoundService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.io.IOException;
import java.util.List;

@Controller
@RequestMapping("/alarm-sounds")
@RequiredArgsConstructor
public class AlarmSoundController {
    private final AlarmSoundService sounds;

    @GetMapping
    public String library(Model model) throws IOException {
        model.addAttribute("soundNames", sounds.library());
        return "settings/alarm-sounds";
    }

    @GetMapping("/options")
    @ResponseBody
    public List<String> options() throws IOException {
        return sounds.library();
    }

    @PostMapping
    public String upload(@RequestParam MultipartFile audio, RedirectAttributes redirect) {
        try {
            redirect.addFlashAttribute("uploadedSound", sounds.upload(audio));
        } catch (ResponseStatusException invalid) {
            redirect.addFlashAttribute("uploadError", invalid.getReason());
        } catch (IOException failure) {
            redirect.addFlashAttribute("uploadError", "The alarm sound could not be saved.");
        }
        return "redirect:/alarm-sounds";
    }

    @GetMapping("/clip/{key}")
    public ResponseEntity<Resource> clip(@PathVariable String key) {
        var clip = sounds.clip(key);
        // A Resource response lets Spring serve byte ranges for the browser's audio player.
        return ResponseEntity.ok().contentType(clip.mediaType()).cacheControl(CacheControl.noCache())
                .body(clip.resource());
    }
}

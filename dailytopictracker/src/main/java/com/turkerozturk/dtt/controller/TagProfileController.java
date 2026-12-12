package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.TagProfileService;
import com.turkerozturk.dtt.service.TopicTagService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;

@Controller
@RequestMapping("/tag-profiles")
@RequiredArgsConstructor
public class TagProfileController {
    private final TagProfileService profiles;
    private final TopicTagService topicTags;

    public record Range(@DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through) {
        void copyTo(RedirectAttributes redirect) {
            if (from != null) redirect.addAttribute("from", from.toString());
            if (through != null) redirect.addAttribute("through", through.toString());
        }
    }

    @GetMapping
    public String page(@RequestParam(required = false) Long edit,
                       @RequestParam(defaultValue = "false") boolean returnToReport,
                       @RequestParam MultiValueMap<String, String> params, @ModelAttribute("range") Range range, Model model) {
        var profile = edit == null ? null : profiles.find(edit)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Tag profile not found."));
        var selected = profile == null ? params.getOrDefault("tag", List.of()).stream()
                .filter(tag -> !tag.isBlank()).distinct().toList() : profile.tags();
        return form(profile == null ? null : profile.id(), profile == null ? "" : profile.name(), selected, returnToReport, model);
    }

    @PostMapping
    public String save(@RequestParam(required = false) Long edit, @RequestParam String name,
                       @RequestParam(defaultValue = "false") boolean returnToReport,
                       @RequestParam MultiValueMap<String, String> params, @ModelAttribute("range") Range range,
                       Model model, RedirectAttributes redirect) {
        var selected = params.getOrDefault("tag", List.of());
        long id;
        try {
            id = profiles.save(edit, name, selected);
        } catch (ResponseStatusException problem) {
            if (problem.getStatusCode() == HttpStatus.NOT_FOUND) throw problem;
            model.addAttribute("profileError", problem.getReason());
            return form(edit, name, selected, returnToReport, model);
        }
        range.copyTo(redirect);
        if (returnToReport) {
            redirect.addAttribute("profileId", id);
            return "redirect:/reports/time/by-tag";
        }
        redirect.addAttribute("edit", id);
        redirect.addFlashAttribute("profileNotice", "Tag profile saved.");
        return "redirect:/tag-profiles";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable long id, @ModelAttribute("range") Range range, RedirectAttributes redirect) {
        profiles.delete(id);
        range.copyTo(redirect);
        redirect.addFlashAttribute("profileNotice", "Tag profile deleted.");
        return "redirect:/tag-profiles";
    }

    private String form(Long edit, String name, List<String> selected, boolean returnToReport, Model model) {
        var existing = new LinkedHashSet<>(topicTags.allTags());
        var options = new LinkedHashSet<>(existing);
        options.addAll(selected);
        model.addAttribute("profiles", profiles.choices());
        model.addAttribute("profileId", edit);
        model.addAttribute("profileName", name);
        model.addAttribute("tagOptions", options);
        model.addAttribute("existingTags", existing);
        model.addAttribute("selectedTags", selected);
        model.addAttribute("returnToReport", returnToReport);
        return "reports/tag-profiles";
    }
}

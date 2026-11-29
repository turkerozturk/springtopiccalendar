package com.turkerozturk.dtt.controller.web;

import com.turkerozturk.dtt.service.TopicMergeService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/topics/merge")
@RequiredArgsConstructor
public class TopicMergeController {
    private final TopicMergeService service;

    @GetMapping
    public String page(@ModelAttribute("selection") TopicMergeService.Selection selection, Model model) {
        try {
            if (selection.sourceId() != null && selection.targetId() != null) {
                var preview = service.preview(selection);
                model.addAttribute("preview", preview);
                model.addAttribute("source", preview.source());
                model.addAttribute("target", preview.target());
            } else {
                model.addAttribute("source", service.label(selection.sourceId()));
                model.addAttribute("target", service.label(selection.targetId()));
            }
        } catch (ResponseStatusException e) {
            model.addAttribute("mergeError", e.getReason());
        }
        return "topics/topic-merge";
    }

    @PostMapping
    public String merge(@ModelAttribute("selection") TopicMergeService.Selection selection,
                        @RequestParam String revision, @RequestParam(defaultValue = "false") boolean confirmed,
                        RedirectAttributes redirect) {
        if (!confirmed) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Confirm the merge first.");
        try {
            var result = service.merge(selection, revision);
            redirect.addFlashAttribute("mergeMessage",
                    "Topic merge complete. %d entries moved and %d collisions archived."
                            .formatted(result.moved(), result.collisions()));
            return "redirect:/topics/" + result.target().id();
        } catch (ResponseStatusException e) {
            redirect.addFlashAttribute("mergeError", e.getReason());
            redirect.addAttribute("sourceId", selection.sourceId());
            redirect.addAttribute("targetId", selection.targetId());
            redirect.addAttribute("from", selection.from());
            redirect.addAttribute("through", selection.through());
            return "redirect:/topics/merge";
        }
    }
}

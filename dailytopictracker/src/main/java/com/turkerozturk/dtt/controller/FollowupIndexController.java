package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.EntryEventService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
@RequiredArgsConstructor
public class FollowupIndexController {
    private static final int PAGE_SIZE = 50;
    private final EntryEventService events;

    @GetMapping("/entries/follow-ups")
    public String index(@RequestParam(required = false) Long before, Model model) {
        var pairs = events.followupsBefore(before == null ? Long.MAX_VALUE : before, PAGE_SIZE + 1);
        model.addAttribute("pairs", pairs.stream().limit(PAGE_SIZE).toList());
        model.addAttribute("before", before);
        if (pairs.size() > PAGE_SIZE) model.addAttribute("older", pairs.get(PAGE_SIZE - 1).id());
        return "entries/follow-up-index";
    }
}

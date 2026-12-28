package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.commands.CommandCaptureService;
import com.turkerozturk.dtt.service.TopicListService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDate;
import java.util.List;

@Controller
@RequestMapping("/quick-commands")
@RequiredArgsConstructor
public class CommandCaptureController {
    private final CommandCaptureService commands;
    private final TopicListService topics;

    @GetMapping
    public String page(Model model) {
        model.addAttribute("commandToday", commands.today());
        return "entries/quick-commands";
    }

    @GetMapping("/topics")
    @ResponseBody
    public List<TopicListService.TopicRow> lookup(@RequestParam(defaultValue = "") String q) {
        String query = q.strip();
        return query.isEmpty() || query.length() > 512 ? List.of() : topics.quickSearch(query);
    }

    @GetMapping("/value-topics")
    @ResponseBody
    public List<CommandCaptureService.ValueTopic> valueTopics() {
        return commands.valueTopics();
    }

    @PostMapping("/preview")
    @ResponseBody
    public CommandCaptureService.Preview preview(@RequestBody Input input) {
        return commands.preview(input.raw(), input.referenceDate(), input.sentences(), input.values());
    }

    @PostMapping("/save")
    @ResponseBody
    public CommandCaptureService.Saved save(@RequestBody Input input) {
        LocalDate expected = input.expectedReferenceDate() == null ? input.expectedToday() : input.expectedReferenceDate();
        return commands.capture(input.raw(), input.referenceDate(), expected, input.sentences(), input.values(), input.approved());
    }

    public record Input(String raw, LocalDate referenceDate, LocalDate expectedReferenceDate, LocalDate expectedToday,
                        boolean sentences, boolean values, CommandCaptureService.Preview approved) {}
}

package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.commands.CommandCaptureService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseBody;

import java.time.LocalDate;

@Controller
@RequestMapping("/quick-commands")
@RequiredArgsConstructor
public class CommandCaptureController {
    private final CommandCaptureService commands;

    @GetMapping
    public String page() {
        return "entries/quick-commands";
    }

    @PostMapping("/preview")
    @ResponseBody
    public CommandCaptureService.Preview preview(@RequestBody Input input) {
        return commands.preview(input.raw());
    }

    @PostMapping("/save")
    @ResponseBody
    public CommandCaptureService.Saved save(@RequestBody Input input) {
        return commands.capture(input.raw(), input.expectedToday());
    }

    public record Input(String raw, LocalDate expectedToday) {}
}

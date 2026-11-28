package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.EntryEventService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;

@Controller
@RequestMapping("/entry-network")
@RequiredArgsConstructor
public class EntryNetworkController {
    private final EntryEventService events;
    private final TopicService topics;

    @GetMapping
    public String page(@RequestParam(required = false) Long topicId,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                       Model model) {
        validateRange(from, to);
        if (topicId != null) {
            var topic = topics.getTopicById(topicId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            model.addAttribute("focusTopic", topic);
        }
        model.addAttribute("from", from);
        model.addAttribute("to", to);
        return "entries/entry-network";
    }

    @GetMapping("/data")
    @ResponseBody
    public EntryEventService.Network data(@RequestParam(required = false) Long topicId,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                          @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        validateRange(from, to);
        return events.network(topicId, from, to);
    }

    @GetMapping("/events")
    @ResponseBody
    public EntryEventService.EventHistory shared(@RequestParam long first, @RequestParam long second,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                                 @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        validateRange(from, to);
        if (first == second || first <= 0 || second <= 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return events.sharedEvents(first, second, from, to);
    }

    private static void validateRange(LocalDate from, LocalDate to) {
        if ((from != null && (from.getYear() < 1 || from.getYear() > 9999))
                || (to != null && (to.getYear() < 1 || to.getYear() > 9999))
                || (from != null && to != null && from.isAfter(to))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date range");
        }
    }
}

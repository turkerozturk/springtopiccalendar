package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.service.TripTimeline;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class TripController {
    private final TripTimeline timeline;
    private final TopicTagService tagService;
    private final AppTimeZoneProvider clock;

    @GetMapping("/trips/topics")
    @ResponseBody
    public TripTimeline.Suggestions topics(@RequestParam(defaultValue="") String q,
                                          @RequestParam(defaultValue="0") int page) {
        if (q.length()>255 || page<0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return timeline.search(q,page,clock.getZoneId());
    }

    private static boolean invalidDay(LocalDate date) {
        return date != null && (date.getYear() < 1 || date.getYear() > 9999);
    }

    @GetMapping("/trips")
    public String trips(@RequestParam(required=false) Long entry, @RequestParam(required=false) Long topic,
                        @RequestParam(required=false) LocalDate from, @RequestParam(required=false) LocalDate to,
                        @RequestParam(defaultValue="0") int page, @RequestParam MultiValueMap<String,String> params,
                        Model model) {
        var zone = clock.getZoneId();
        var tags = params.getOrDefault("tag",List.of()).stream().filter(s -> !s.isBlank()).distinct().toList();
        if (page<0 || tags.size()>500 || invalidDay(from) || invalidDay(to))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (entry != null) {
            var source = timeline.source(entry,zone).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
            topic = source.topic();
            from = to = source.day().isEmpty() ? LocalDate.now(zone) : LocalDate.parse(source.day());
            tags = List.of();
            page = 0;
        } else if (from==null && to==null && topic==null && tags.isEmpty()) {
            from = to = timeline.latest(zone);
        } else if (from!=null && to==null) to=from;
        if (from!=null && to!=null && from.isAfter(to)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (topic!=null) model.addAttribute("title",timeline.title(topic)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        model.addAttribute("topic",topic);
        model.addAttribute("single",entry);
        model.addAttribute("from",from);
        model.addAttribute("to",to);
        model.addAttribute("today",LocalDate.now(zone));
        model.addAttribute("tags",tags);
        model.addAttribute("allTags",tagService.allTags());
        model.addAttribute("page",page);
        model.addAttribute("journal",timeline.read(entry,topic,from,to,tags,page,zone));
        return "entries/trips";
    }
}

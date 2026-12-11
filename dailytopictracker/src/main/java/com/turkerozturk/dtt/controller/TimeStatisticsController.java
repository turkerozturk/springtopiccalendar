package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.TimeReportSettings;
import com.turkerozturk.dtt.service.EntryTimeStatistics;
import com.turkerozturk.dtt.service.TopicTagService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class TimeStatisticsController {
    private static final String PATH = "/reports/time";
    private static final LocalDate EARLIEST = LocalDate.of(1, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(9999, 12, 31);

    private final AppTimeZoneProvider clock;
    private final EntryTimeStatistics statistics;
    private final TopicTagService topicTags;
    private final TimeReportSettings settings;

    @GetMapping(PATH)
    public String page(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                       @RequestParam MultiValueMap<String, String> query, Model model) {
        LocalDate today = LocalDate.now(clock.getZoneId());
        var start = from != null ? from : through != null ? through : today;
        var end = through != null ? through : start;
        var tags = query.getOrDefault("tag", List.of()).stream().filter(tag -> !tag.isBlank()).distinct().toList();

        var tagOptions = new LinkedHashSet<>(topicTags.allTags());
        tagOptions.addAll(tags);
        model.addAttribute("tagOptions", tagOptions);
        model.addAttribute("selectedTags", tags);
        model.addAttribute("from", start);
        model.addAttribute("through", end);
        if (start.isBefore(EARLIEST) || end.isAfter(LATEST) || end.isBefore(start)) {
            model.addAttribute("rangeError", "Choose an end date on or after the start date.");
            return "reports/time";
        }

        long days = ChronoUnit.DAYS.between(start, end) + 1;
        int limit = settings.chartTopicLimit();
        model.addAttribute("chartTopicLimit", limit);
        model.addAttribute("report", statistics.between(start, end, tags, limit == 0));
        model.addAttribute("days", days);
        if (!start.minusDays(days).isBefore(EARLIEST)) {
            model.addAttribute("previous", link(start.minusDays(days), end.minusDays(days), tags));
        }
        if (!end.plusDays(days).isAfter(LATEST)) {
            model.addAttribute("next", link(start.plusDays(days), end.plusDays(days), tags));
        }
        return "reports/time";
    }

    private static String link(LocalDate from, LocalDate through, List<String> tags) {
        var url = UriComponentsBuilder.fromPath(PATH).queryParam("from", from).queryParam("through", through);
        tags.forEach(tag -> url.queryParam("tag", UriUtils.encode(tag, StandardCharsets.UTF_8)));
        return url.build(true).toUriString();
    }
}

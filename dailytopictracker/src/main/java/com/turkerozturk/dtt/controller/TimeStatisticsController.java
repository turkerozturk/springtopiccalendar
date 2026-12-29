package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.TimeReportSettings;
import com.turkerozturk.dtt.service.EntryTimeStatistics;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.service.TagProfileService;
import jakarta.servlet.http.HttpServletRequest;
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
    private static final String TAG_PATH = PATH + "/by-tag";
    private static final LocalDate EARLIEST = LocalDate.of(1, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(9999, 12, 31);

    private final AppTimeZoneProvider clock;
    private final EntryTimeStatistics statistics;
    private final TopicTagService topicTags;
    private final TimeReportSettings settings;
    private final TagProfileService tagProfiles;

    @GetMapping({PATH, TAG_PATH})
    public String page(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                       @RequestParam(required = false) Long profileId,
                       @RequestParam MultiValueMap<String, String> query, HttpServletRequest request, Model model) {
        LocalDate today = LocalDate.now(clock.getZoneId());
        var start = from != null ? from : through != null ? through : today;
        var end = through != null ? through : start;
        var tags = query.getOrDefault("tag", List.of()).stream().filter(tag -> !tag.isBlank()).distinct().toList();

        boolean byTag = TAG_PATH.equals(request.getServletPath());
        boolean explicit = query.containsKey("tag") || query.containsKey("selection");
        var profile = byTag && profileId != null ? tagProfiles.find(profileId).orElse(null) : null;
        if (byTag) {
            model.addAttribute("tagProfiles", tagProfiles.choices());
            model.addAttribute("tagProfile", profile);
            if (profileId != null && profile == null) model.addAttribute("missingProfile", true);
        }
        String template = byTag ? "reports/time-by-tag" : "reports/time";
        String path = byTag ? TAG_PATH : PATH;
        model.addAttribute("from", start);
        model.addAttribute("through", end);
        if (start.isBefore(EARLIEST) || end.isAfter(LATEST) || end.isBefore(start)) {
            model.addAttribute("explicitTagSelection", explicit);
            model.addAttribute("selectedTags", tags);
            model.addAttribute("tagOptions", topicTags.allTags());
            model.addAttribute("rangeError", "Choose an end date on or after the start date.");
            return template;
        }

        long days = ChronoUnit.DAYS.between(start, end) + 1;
        if (byTag) {
            var result = statistics.byTag(start, end, profile != null ? profile.tags() : tags, explicit || profile != null);
            model.addAttribute("existingTags", new LinkedHashSet<>(topicTags.allTags()));
            var tagOptions = new LinkedHashSet<>(result.options());
            tagOptions.addAll(result.selected());
            model.addAttribute("explicitTagSelection", explicit);
            model.addAttribute("tagOptions", tagOptions);
            model.addAttribute("selectedTags", result.selected());
            model.addAttribute("tagReport", result);
            for (int span : new int[]{7,30}) {
                if (!end.minusDays(span-1).isBefore(EARLIEST))
                    model.addAttribute("trend" + span, link(path,end.minusDays(span-1),end,tags,explicit,
                            profile == null ? null : profile.id()));
            }
        } else {
            var tagOptions = new LinkedHashSet<>(topicTags.allTags());
            tagOptions.addAll(tags);
            model.addAttribute("tagOptions", tagOptions);
            model.addAttribute("selectedTags", tags);
            int limit = settings.chartTopicLimit();
            model.addAttribute("chartTopicLimit", limit);
            model.addAttribute("report", statistics.between(start, end, tags, limit == 0));
        }
        model.addAttribute("days", days);
        if (!start.minusDays(days).isBefore(EARLIEST)) {
            model.addAttribute("previous", link(path, start.minusDays(days), end.minusDays(days), tags, byTag && explicit, profile == null ? null : profile.id()));
        }
        if (!end.plusDays(days).isAfter(LATEST)) {
            model.addAttribute("next", link(path, start.plusDays(days), end.plusDays(days), tags, byTag && explicit, profile == null ? null : profile.id()));
        }
        return template;
    }

    private static String link(String path, LocalDate from, LocalDate through, List<String> tags, boolean explicit, Long profileId) {
        var url = UriComponentsBuilder.fromPath(path).queryParam("from", from).queryParam("through", through);
        if (profileId != null) {
            url.queryParam("profileId", profileId);
        } else {
            if (explicit) url.queryParam("selection", 1);
            tags.forEach(tag -> url.queryParam("tag", UriUtils.encode(tag, StandardCharsets.UTF_8)));
        }
        return url.build(true).toUriString();
    }
}

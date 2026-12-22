package com.turkerozturk.dtt.reports;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.reports.HistoryPatterns.Mode;
import com.turkerozturk.dtt.reports.HistoryPatterns.Rule;
import com.turkerozturk.dtt.service.TopicTagService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.LocalDate;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class ReviewController {
    private final TimerDaySettings days;
    private final TopicTagService tags;
    private final WeeklyReview weekly;
    private final HistoryPatterns history;

    @GetMapping("/reports/time/review")
    public String review(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate week,
                         @RequestParam(required = false) String rest, Model model) {
        var boundary = days.current();
        long now = System.currentTimeMillis();
        var today = boundary.date(now);
        if (week == null || week.isAfter(today) || week.getYear() < 1) week = today;
        var choices = tags.allTags();
        if (rest == null) rest = choices.stream().filter(s -> s.equalsIgnoreCase("dinlenme") || s.equalsIgnoreCase("rest"))
                .findFirst().orElse("");
        if (!choices.contains(rest)) rest = "";
        model.addAttribute("rest", rest);
        model.addAttribute("tags", choices);
        model.addAttribute("today", today);
        model.addAttribute("report", weekly.build(week, boundary, now, rest));
        return "reports/weekly-review";
    }

    public record Query(LocalDate from, LocalDate through, Long a, Long b, Mode modeA, Mode modeB,
                        int minutesA, int minutesB, int lag) {
        public String link(int offset, int page) {
            return UriComponentsBuilder.fromPath("/reports/time/patterns").queryParam("from", from)
                    .queryParam("through", through).queryParam("a", a).queryParam("b", b)
                    .queryParam("modeA", modeA).queryParam("modeB", modeB)
                    .queryParam("minutesA", minutesA).queryParam("minutesB", minutesB)
                    .queryParam("lag", offset).queryParam("page", page).fragment("detail").toUriString();
        }
    }

    @GetMapping("/reports/time/patterns")
    public String patterns(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                           @RequestParam(required = false) Long a, @RequestParam(required = false) Long b,
                           @RequestParam(defaultValue = "ACTIVITY") Mode modeA,
                           @RequestParam(defaultValue = "ACTIVITY") Mode modeB,
                           @RequestParam(defaultValue = "15") int minutesA, @RequestParam(defaultValue = "15") int minutesB,
                           @RequestParam(defaultValue = "0") int lag, @RequestParam(defaultValue = "1") int page,
                           Model model) {
        var zone = days.current().zone();
        var today = LocalDate.now(zone);
        if (through == null) through = today;
        if (from == null) from = through.minusDays(89);
        var topics = history.topics();
        model.addAttribute("today", today);
        model.addAttribute("topics", topics);
        model.addAttribute("modes", Mode.values());
        model.addAttribute("query", new Query(from, through, a, b, modeA, modeB, minutesA, minutesB, lag));
        if (from.getYear() < 1 || through.isBefore(from) || through.isAfter(today)) {
            model.addAttribute("problem", "Choose an ordered range ending no later than today.");
        } else if (minutesA < 1 || minutesA > 1440 || minutesB < 1 || minutesB > 1440 || !List.of(0, 1, 3).contains(lag)) {
            model.addAttribute("problem", "Use 1 to 1440 minutes and one of the available day offsets.");
        } else if (a != null && b != null) {
            var first = topics.stream().filter(t -> t.id() == a).findFirst();
            var second = topics.stream().filter(t -> t.id() == b).findFirst();
            if (a.equals(b) || first.isEmpty() || second.isEmpty()) {
                model.addAttribute("problem", "Choose two different topics from the list.");
            } else {
                model.addAttribute("topicA", first.get());
                model.addAttribute("topicB", second.get());
                model.addAttribute("report", history.compare(new Rule(a, modeA, minutesA), new Rule(b, modeB, minutesB),
                        from, through, lag, page, zone));
            }
        }
        return "reports/history-patterns";
    }
}

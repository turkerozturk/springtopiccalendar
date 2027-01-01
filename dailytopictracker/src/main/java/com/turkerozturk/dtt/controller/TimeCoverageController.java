package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.service.TimeCoverage;
import com.turkerozturk.dtt.service.CoverageTable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.http.ResponseEntity;
import com.turkerozturk.dtt.service.TimelineEdits;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.time.LocalDate;

@Controller
@RequiredArgsConstructor
public class TimeCoverageController {
    private final TimerDaySettings time;
    private final TimeCoverage coverage;
    private final TimelineEdits edits;
    private final CoverageTable table;

    public record Move(long entry, long topic, Long original, long category) {}

    @PostMapping("/reports/time/coverage/category")
    public ResponseEntity<Void> category(@RequestBody Move move) {
        return table.move(move.entry(), move.topic(), move.original(), move.category())
                ? ResponseEntity.noContent().build() : ResponseEntity.status(409).build();
    }

    @org.springframework.transaction.annotation.Transactional(readOnly = true)
    @GetMapping({"/reports/time/coverage", "/time/coverage"})
    public String report(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                         Model model) {
        var boundary = time.current();
        var today = boundary.date(System.currentTimeMillis());
        var day = date == null || date.getYear() < 1 || date.getYear() > 9999 ? today : date;
        model.addAttribute("day", day);
        model.addAttribute("previous", day.getYear() == 1 && day.getDayOfYear() == 1 ? null : day.minusDays(1));
        model.addAttribute("next", day.getYear() == 9999 && day.getMonthValue() == 12 && day.getDayOfMonth() == 31
                ? null : day.plusDays(1));
        var report = coverage.report(day, boundary);
        model.addAttribute("report", report);
        model.addAttribute("coverageRows", table.rows(day, boundary, report));
        var categories = table.categories();
        model.addAttribute("coverageCategories", categories);
        model.addAttribute("categoryNames", categories.stream().collect(java.util.stream.Collectors.toMap(
                CoverageTable.Category::id, CoverageTable.Category::name)));
        model.addAttribute("availableThrough", coverage.availableThrough());
        // Pass the server's UTC offsets. The browser may use a different time zone.
        var start = Instant.ofEpochMilli(boundary.start(day));
        var rules = boundary.zone().getRules();
        var transition = rules.nextTransition(start);
        long last = boundary.start(day.plusDays(1));
        model.addAttribute("dayStart", start.toEpochMilli());
        model.addAttribute("dayEnd", last);
        model.addAttribute("snapshots", edits.snapshots(start.toEpochMilli(), last));
        model.addAttribute("offsetMs", rules.getOffset(start).getTotalSeconds() * 1000);
        model.addAttribute("transitionMs", transition == null ? last + 1 : transition.getInstant().toEpochMilli());
        model.addAttribute("endOffsetMs", rules.getOffset(Instant.ofEpochMilli(last)).getTotalSeconds() * 1000);
        model.addAttribute("zone", boundary.zone().getId());
        return "reports/time-coverage";
    }
}

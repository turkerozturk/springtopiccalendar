package com.turkerozturk.dtt.schedule;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.controller.web.PageReturnPath;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.DateDisplay;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.format.DateTimeFormatter;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class TopicScheduleController {
    private static final String TOPIC_SCHEDULES = "/topics/{topicId}/schedules";
    private static final int PREVIEW_COUNT = 5;
    private final TopicScheduleService schedules;
    private final TopicService topics;
    private final AppTimeZoneProvider timeZone;
    private final DateDisplay dateDisplay;

    @GetMapping("/schedules")
    public String all(@RequestParam(defaultValue = "") String q, Model model) {
        String search = q.strip();
        if (search.length() > 120) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        model.addAttribute("search", search);
        model.addAttribute("catalog", schedules.catalog(search));
        model.addAttribute("scheduleZone", timeZone.getZoneId().getId());
        return "topics/all-schedules";
    }

    private static String defaultName(Topic topic) {
        String label = java.util.Objects.toString(topic.getName(), "Topic").replaceAll("\s+", " ").strip();
        String suffix = " (#" + topic.getId() + ")";
        return label.substring(0, Math.min(label.length(), TopicScheduleService.MAX_NAME_LENGTH - suffix.length())) + suffix;
    }

    @GetMapping(TOPIC_SCHEDULES)
    public String show(@PathVariable long topicId, @RequestParam(required = false) Long ruleId,
                       @RequestParam(required = false) String editReturn, Model model) {
        var topic = topic(topicId);
        var rule = ruleId == null ? new TopicScheduleService.Rule(0, topicId, defaultName(topic), "* * * * *", true)
                : schedules.find(topicId, ruleId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        populate(model, topic, rule, PageReturnPath.topicEditBack(editReturn, topicId));
        return "topics/schedules";
    }

    @PostMapping(TOPIC_SCHEDULES)
    public String save(@PathVariable long topicId, @RequestParam(defaultValue = "0") long ruleId,
                       @RequestParam String name, @RequestParam String expression,
                       @RequestParam(defaultValue = "false") boolean enabled, @RequestParam(required = false) String editReturn,
                       Model model, RedirectAttributes redirect) {
        var topic = topic(topicId);
        String back = PageReturnPath.topicEditBack(editReturn, topicId);
        try {
            if (!schedules.save(topicId, ruleId, name, expression, enabled)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
        } catch (IllegalArgumentException invalid) {
            populate(model, topic, new TopicScheduleService.Rule(ruleId, topicId, name, expression, enabled), back);
            model.addAttribute("error", invalid.getMessage());
            return "topics/schedules";
        }
        redirect.addFlashAttribute("feedback", "Schedule saved.");
        return redirectToSchedules(topicId, back, redirect);
    }

    @PostMapping(TOPIC_SCHEDULES + "/{ruleId}/delete")
    public String delete(@PathVariable long topicId, @PathVariable long ruleId,
                         @RequestParam(required = false) String editReturn, RedirectAttributes redirect) {
        String back = PageReturnPath.topicEditBack(editReturn, topicId);
        if (!schedules.delete(topicId, ruleId)) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        redirect.addFlashAttribute("feedback", "Schedule deleted.");
        return redirectToSchedules(topicId, back, redirect);
    }

    @GetMapping(TOPIC_SCHEDULES + "/preview")
    @ResponseBody
    public ResponseEntity<Preview> preview(@PathVariable long topicId, @RequestParam String expression) {
        topic(topicId);
        try {
            var format = DateTimeFormatter.ofPattern(dateDisplay.pattern() + " HH:mm z");
            var times = schedules.nextOccurrences(expression, PREVIEW_COUNT).stream().map(format::format).toList();
            return ResponseEntity.ok(new Preview(times, null));
        } catch (IllegalArgumentException invalid) {
            return ResponseEntity.badRequest().body(new Preview(List.of(), invalid.getMessage()));
        }
    }

    public record Preview(List<String> times, String error) {}

    private Topic topic(long topicId) {
        return topics.findById(topicId).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    private void populate(Model model, Topic topic, TopicScheduleService.Rule rule, String editReturn) {
        model.addAttribute("topic", topic);
        model.addAttribute("draft", rule);
        model.addAttribute("scheduleSummaries", schedules.summaries(topic.getId()));
        model.addAttribute("editReturn", editReturn);
        model.addAttribute("maxNameLength", TopicScheduleService.MAX_NAME_LENGTH);
        model.addAttribute("maxExpressionLength", CronSchedule.MAX_LENGTH);
        model.addAttribute("scheduleZone", timeZone.getZoneId().getId());
    }

    private static String redirectToSchedules(long topicId, String back, RedirectAttributes redirect) {
        if (back != null) redirect.addAttribute("editReturn", back);
        return "redirect:/topics/" + topicId + "/schedules";
    }
}

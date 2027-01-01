package com.turkerozturk.dtt.goals;

import com.turkerozturk.dtt.goals.DailyGoal.*;
import com.turkerozturk.dtt.service.TopicTagManagementService;
import com.turkerozturk.dtt.service.TopicTagService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.util.MultiValueMap;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;

import static org.springframework.format.annotation.DateTimeFormat.ISO.DATE;

@Controller
@RequestMapping("/goals")
@RequiredArgsConstructor
public class DailyGoalController {
    private final DailyGoals goals;
    private final GoalPeriods periods;
    private final TopicTagManagementService catalog;
    private final TopicTagService tags;

    private LocalDate select(LocalDate date) {
        if (date == null) return goals.today();
        if (date.getYear() < 1 || date.getYear() > 9999) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        return date;
    }

    @GetMapping
    public String page(@RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate date, Model model) {
        var day = select(date);
        var today = goals.today();
        model.addAttribute("day", day);
        model.addAttribute("today", today);
        model.addAttribute("previous", day.minusDays(1).getYear() < 1 ? null : day.minusDays(1));
        model.addAttribute("next", day.plusDays(1).getYear() > 9999 ? null : day.plusDays(1));
        model.addAttribute("report", goals.report(day, today));
        return "goals/index";
    }

    @GetMapping("/summary")
    public String summary(@RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate date,
                          @RequestParam(defaultValue = "week") String span,
                          @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate from,
                          @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate through, Model model) {
        var day = select(date);
        GoalWindow window;
        if (from != null || through != null || span.equals("custom")) {
            if (from == null || through == null || through.isBefore(from)) {
                model.addAttribute("rangeError", true);
                model.addAttribute("from", from);
                model.addAttribute("through", through);
                model.addAttribute("day", day);
                model.addAttribute("period", false);
                model.addAttribute("span", "custom");
                return "goals/periods";
            }
            span = "custom";
            day = select(from);
            window = new GoalWindow(day, select(through));
        } else if (span.equals("week")) window = GoalWindow.week(day);
        else if (span.equals("month")) window = GoalWindow.month(day);
        else throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        model.addAttribute("span", span);
        model.addAttribute("from", window.from());
        model.addAttribute("through", window.through());
        model.addAttribute("previous", window.shift(-1, span.equals("month")));
        model.addAttribute("next", window.shift(1, span.equals("month")));
        return overview(day, window, false, model);
    }

    @GetMapping("/periods")
    public String periods(@RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate date, Model model) {
        var day = select(date);
        return overview(day, new GoalWindow(day, day), true, model);
    }

    private String overview(LocalDate day, GoalWindow window, boolean period, Model model) {
        var today = goals.today();
        model.addAttribute("day", day);
        model.addAttribute("period", period);
        model.addAttribute("today", today);
        model.addAttribute("report", periods.report(window, today, period));
        return "goals/periods";
    }

    public record Mark(long id, String title, State state, List<Long> topics) {
        static Mark from(Progress result) {
            var description = result.measures().stream().map(m -> m.label() + " " + m.ratio())
                    .collect(Collectors.joining(" " + result.joiner() + " "));
            return new Mark(result.goal().id(), result.goal().name() + " \u00b7 " + result.state().label()
                    + " \u00b7 " + description, result.state(), result.topicIds());
        }
    }

    public record Summary(int total, long earned, long over, List<Mark> marks) {}

    @GetMapping("/tracker")
    @ResponseBody
    public Summary tracker(@RequestParam @DateTimeFormat(iso = DATE) LocalDate date) {
        var report = goals.report(select(date), goals.today());
        var marks = report.goals().stream()
                .filter(p -> p.earned() || p.state() == State.AT_LIMIT || p.state() == State.OVER
                        || p.state() == State.OPEN || p.state() == State.MISSED)
                .map(Mark::from).toList();
        return new Summary(report.goals().size(), report.earned(), report.over(), marks);
    }

    @GetMapping("/new")
    public String create(@RequestParam(defaultValue = "TAGS") Scope scope, @RequestParam(required = false) Long target,
                         @RequestParam MultiValueMap<String, String> params,
                         @RequestParam(defaultValue = "false") boolean period,
                         @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate date, Model model) {
        var day = select(date);
        var week = GoalWindow.week(day);
        var goal = new DailyGoal(null, "", scope, target, params.getOrDefault("tag", List.of()),
                Rule.ANY, null, null, null, 0, "", period ? week.from() : null, period ? week.through() : null);
        return editor(goal, day, period, model);
    }

    @GetMapping("/{id}/edit")
    public String edit(@PathVariable long id, @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate date,
                       @RequestParam(defaultValue = "false") boolean period,
                       @RequestParam(defaultValue = "false") boolean copyNext, Model model) {
        var goal = goals.find(id, period);
        if (period && copyNext) {
            var window = new GoalWindow(goal.starts(), goal.ends());
            var next = window.shift(1, window.equals(GoalWindow.month(window.from())));
            if (next == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            goal = new DailyGoal(null, goal.name(), goal.scope(), goal.target(), goal.tags(), goal.rule(),
                    goal.done(), goal.minutes(), goal.additions(), 0, "", next.from(), next.through());
        }
        return editor(goal, select(date), period, model);
    }

    private String editor(DailyGoal goal, LocalDate date, boolean period, Model model) {
        model.addAttribute("period", period);
        model.addAttribute("week", GoalWindow.week(date));
        model.addAttribute("month", GoalWindow.month(date));
        var options = new LinkedHashSet<>(goal.tags());
        var current = new LinkedHashSet<>(tags.allTags());
        options.addAll(current);
        model.addAttribute("goal", goal);
        model.addAttribute("day", date);
        model.addAttribute("topics", goals.topics());
        model.addAttribute("groups", catalog.groups());
        model.addAttribute("categories", catalog.categories());
        model.addAttribute("options", options);
        model.addAttribute("currentTags", current);
        return "goals/editor";
    }

    @PostMapping
    public String save(@RequestParam(required = false) Long id, @RequestParam String name,
                       @RequestParam Scope scope, @RequestParam(required = false) Long target,
                       @RequestParam MultiValueMap<String, String> params, @RequestParam Rule rule,
                       @RequestParam(required = false) Integer done, @RequestParam(required = false) Integer minutes,
                       @RequestParam(required = false) Integer hours, @RequestParam(defaultValue = "false") boolean period,
                       @RequestParam(required = false) Integer additions, @RequestParam(defaultValue = "0") int points,
                       @RequestParam(defaultValue = "") String badge,
                       @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate starts,
                       @RequestParam(required = false) @DateTimeFormat(iso = DATE) LocalDate ends,
                       @RequestParam @DateTimeFormat(iso = DATE) LocalDate date, HttpServletResponse response,
                       Model model, RedirectAttributes redirect) {
        var day = select(date);
        long total = (hours == null ? 0L : hours * 60L) + (minutes == null ? 0L : minutes);
        boolean invalidTime = hours != null && (!period || hours < 0 || total > Integer.MAX_VALUE
                || minutes != null && minutes < 0);
        if (hours != null && !invalidTime) minutes = (int) total;
        var goal = new DailyGoal(id, name, scope, target, params.getOrDefault("tag", List.of()), rule,
                done, minutes, additions, period ? 0 : points, period ? "" : badge, starts, ends);
        try {
            if (invalidTime) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Check the hours and minutes.");
            long saved = goals.save(goal, period);
            redirect.addAttribute("date", period && !goal.applies(day) ? starts.toString() : day.toString());
            if (period) {
                redirect.addFlashAttribute("periodSaved", true);
                return "redirect:/goals/periods#goal-" + saved;
            }
            redirect.addFlashAttribute("goalNotice", goal.applies(day) ? "Goal saved." : "Goal saved for other dates.");
            return "redirect:/goals#goal-" + saved;
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() != HttpStatus.BAD_REQUEST) throw error;
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            model.addAttribute("problem", error.getReason());
            return editor(goal, day, period, model);
        }
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable long id, @RequestParam @DateTimeFormat(iso = DATE) LocalDate date,
                         @RequestParam(defaultValue = "false") boolean period, RedirectAttributes redirect) {
        redirect.addAttribute("date", select(date).toString());
        goals.delete(id, period);
        if (period) {
            redirect.addFlashAttribute("periodDeleted", true);
            return "redirect:/goals/periods";
        }
        redirect.addFlashAttribute("goalNotice", "Goal removed. Entries are unchanged.");
        return "redirect:/goals";
    }
}

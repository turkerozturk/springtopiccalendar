package com.turkerozturk.dtt.followup;

import com.turkerozturk.dtt.controller.web.PageReturnPath;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;
import java.util.Map;
import java.util.function.Supplier;

@Controller
@RequiredArgsConstructor
public class FollowupController {
    private final EntryFollowups followups;
    private final TopicService topics;

    @GetMapping("/topics/{id}/follow-up-rules")
    public String rules(@PathVariable long id, @RequestParam(required = false) Long ruleId,
                        @RequestParam(required = false) String editReturn, Model model) {
        model.addAttribute("topic", topics.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        var rules = followups.rules(id);
        model.addAttribute("rules", rules);
        model.addAttribute("incoming", followups.incoming(id));
        model.addAttribute("editReturn", PageReturnPath.topicEditBack(editReturn, id));
        if (ruleId != null) {
            model.addAttribute("rule", rules.stream().filter(rule -> rule.id() == ruleId).findFirst()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND)));
        }
        return "topics/follow-up-rules";
    }

    @PostMapping("/topics/{id}/follow-up-rules")
    public String save(@PathVariable long id, @RequestParam(defaultValue = "0") long ruleId,
                       @RequestParam(required = false) Long topicId, @RequestParam(required = false) Integer days,
                       @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
                       @RequestParam(required = false) String editReturn, RedirectAttributes redirect) {
        String back = PageReturnPath.topicEditBack(editReturn, id);
        try {
            followups.saveRule(id, ruleId, new EntryFollowups.Destination(topicId, days, date));
            redirect.addFlashAttribute("feedback", "Rule saved.");
        } catch (ResponseStatusException invalid) {
            redirect.addFlashAttribute("error", invalid.getReason());
            if (ruleId != 0) redirect.addAttribute("ruleId", ruleId);
        }
        return rulesRedirect(id, back, redirect);
    }

    @PostMapping("/topics/{id}/follow-up-rules/{ruleId}/delete")
    public String delete(@PathVariable long id, @PathVariable long ruleId, @RequestParam(required = false) String editReturn,
                         RedirectAttributes redirect) {
        String back = PageReturnPath.topicEditBack(editReturn, id);
        followups.deleteRule(id, ruleId);
        redirect.addFlashAttribute("feedback", "Rule deleted.");
        return rulesRedirect(id, back, redirect);
    }

    @GetMapping("/entries/{id}/follow-ups")
    @ResponseBody
    public ResponseEntity<?> draft(@PathVariable long id) {
        return response(() -> followups.draft(id));
    }

    @PostMapping("/entries/{id}/follow-ups/preview")
    @ResponseBody
    public ResponseEntity<?> preview(@PathVariable long id, @RequestBody EntryFollowups.Selection selection) {
        return response(() -> followups.preview(id, selection));
    }

    @PostMapping("/entries/{id}/follow-ups")
    @ResponseBody
    public ResponseEntity<?> apply(@PathVariable long id, @RequestBody EntryFollowups.Selection selection) {
        return response(() -> followups.apply(id, selection));
    }

    private static ResponseEntity<?> response(Supplier<?> action) {
        try {
            return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore()).body(action.get());
        } catch (ResponseStatusException error) {
            return ResponseEntity.status(error.getStatusCode()).body(Map.of("message", error.getReason()));
        } catch (org.springframework.dao.ConcurrencyFailureException busy) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("message", "Another change is in progress. Preview again."));
        }
    }

    private static String rulesRedirect(long id, String back, RedirectAttributes redirect) {
        if (back != null) redirect.addAttribute("editReturn", back);
        return "redirect:/topics/" + id + "/follow-up-rules";
    }
}

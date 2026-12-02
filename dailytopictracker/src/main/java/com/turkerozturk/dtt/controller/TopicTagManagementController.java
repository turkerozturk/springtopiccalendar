package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.TopicTagManagementService;
import com.turkerozturk.dtt.service.TopicTagManagementService.Operation;
import com.turkerozturk.dtt.service.TopicTagService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

@Controller
@RequestMapping("/topics/tags")
@RequiredArgsConstructor
public class TopicTagManagementController {
    private static final String PENDING_KEY = TopicTagManagementController.class.getName() + ".preview";
    private static final Duration PREVIEW_LIFETIME = Duration.ofMinutes(10);

    private final TopicTagManagementService management;
    private final TopicTagService tags;

    @GetMapping
    public String index(@RequestParam(defaultValue = "") String q, @RequestParam(required = false) String tag,
                        @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("browse", management.browse(q, tag, page));
        model.addAttribute("q", q);
        model.addAttribute("tag", tag);
        return "topic-tags/index";
    }

    @GetMapping("/manage")
    public String manage(@RequestParam(required = false) Long topicId,
                         @RequestParam(required = false) String tag, Model model) {
        var form = new Form(tag == null ? Operation.ADD : Operation.RENAME, tag, "", List.of(), List.of());
        if (topicId != null) {
            var topic = management.topic(topicId);
            form = new Form(Operation.REPLACE, String.join("\n", topic.tags()), "", List.of(), List.of());
        }
        return showForm(topicId, form, model);
    }

    @PostMapping("/manage/preview")
    public String preview(@RequestParam Operation operation,
                          @RequestParam(defaultValue = "") String tagLines,
                          @RequestParam(defaultValue = "") String destination,
                          @RequestParam(required = false) Long topicId,
                          @RequestParam(required = false) List<Long> categoryIds,
                          @RequestParam(required = false) List<Long> groupIds,
                          HttpSession session, HttpServletResponse response, Model model) {
        session.removeAttribute(PENDING_KEY);
        var form = new Form(operation, tagLines, destination, categoryIds == null ? List.of() : categoryIds,
                groupIds == null ? List.of() : groupIds);
        try {
            if (topicId != null) management.topic(topicId);
            var request = management.request(operation, tagLines, destination, topicId, form.categories(), form.groups());
            var preview = management.preview(request);
            if (preview.affected() > 0) {
                var pending = new Pending(UUID.randomUUID().toString(), request, preview.fingerprint(),
                        Instant.now().plus(PREVIEW_LIFETIME), new AtomicBoolean());
                session.setAttribute(PENDING_KEY, pending);
                model.addAttribute("token", pending.token());
            }
            model.addAttribute("preview", preview);
            model.addAttribute("request", request);
            model.addAttribute("selectedCategories", management.categories().stream()
                    .filter(option -> request.categoryIds().contains(option.id())).toList());
            model.addAttribute("selectedGroups", management.groups().stream()
                    .filter(option -> request.groupIds().contains(option.id())).toList());
            return "topic-tags/preview";
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() != HttpStatus.BAD_REQUEST) throw error;
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            model.addAttribute("error", error.getReason());
            return showForm(topicId, form, model);
        }
    }

    @PostMapping("/manage/apply")
    public String apply(@RequestParam String token, HttpSession session, RedirectAttributes redirect) {
        var pending = pending(token, session);
        if (pending == null || Instant.now().isAfter(pending.expires()) || !pending.used().compareAndSet(false, true)) {
            redirect.addFlashAttribute("error", "This preview has expired or was already used. Preview the operation again.");
            return "redirect:/topics/tags/manage";
        }
        try {
            int affected = management.apply(pending.request(), pending.fingerprint());
            redirect.addFlashAttribute("notice", affected + " topic(s) updated.");
            return "redirect:/topics/tags";
        } catch (ResponseStatusException error) {
            if (error.getStatusCode() != HttpStatus.CONFLICT) throw error;
            redirect.addFlashAttribute("error", error.getReason());
            if (pending.request().topicId() != null) redirect.addAttribute("topicId", pending.request().topicId());
            return "redirect:/topics/tags/manage";
        }
    }

    @PostMapping("/manage/cancel")
    public String cancel(@RequestParam String token, HttpSession session, RedirectAttributes redirect) {
        var pending = pending(token, session);
        if (pending != null) {
            pending.used().set(true);
            if (pending.request().topicId() != null) redirect.addAttribute("topicId", pending.request().topicId());
        }
        return "redirect:/topics/tags/manage";
    }

    private static Pending pending(String token, HttpSession session) {
        return session.getAttribute(PENDING_KEY) instanceof Pending preview && preview.token().equals(token)
                ? preview : null;
    }

    private String showForm(Long topicId, Form form, Model model) {
        if (topicId != null) model.addAttribute("single", management.topic(topicId));
        model.addAttribute("form", form);
        model.addAttribute("tagOptions", tags.allTags());
        model.addAttribute("categories", management.categories());
        model.addAttribute("groups", management.groups());
        return "topic-tags/manage";
    }

    public record Form(Operation operation, String tagLines, String destination, List<Long> categories, List<Long> groups) {}
    private record Pending(String token, TopicTagManagementService.Request request, String fingerprint,
                           Instant expires, AtomicBoolean used) {}
}

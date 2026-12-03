package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.TrackerQuickAddService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/entry-filter/quick-add")
@RequiredArgsConstructor
public class TrackerQuickAddController {
    private final TrackerQuickAddService quickAdd;

    @GetMapping
    public List<TrackerQuickAddService.Match> search(@RequestParam String q) {
        return quickAdd.search(q);
    }

    @GetMapping("/categories")
    public List<TrackerQuickAddService.CategoryChoice> categories() {
        return quickAdd.categories();
    }

    @PostMapping
    public TrackerQuickAddService.Result add(@RequestBody Selection selection) {
        return quickAdd.add(selection.topicId(), selection.name(), selection.categoryId(), selection.listId());
    }

    public record Selection(Long topicId, String name, Long categoryId, Long listId) {}
}

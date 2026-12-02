package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.service.CustomTopicListService;
import com.turkerozturk.dtt.service.TopicListCriteria;
import com.turkerozturk.dtt.service.TopicListService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.List;

@Controller
@RequestMapping("/topic-lists")
@RequiredArgsConstructor
public class CustomTopicListController {
    private final CustomTopicListService lists;
    private final TopicListService topics;

    @GetMapping
    public String page(@RequestParam(required = false) Long listId,
                       @RequestParam(defaultValue = "") String q,
                       @RequestParam(defaultValue = "0") int searchPage,
                       @RequestParam(defaultValue = "0") int memberPage, Model model) {
        var available = lists.lists();
        model.addAttribute("availableLists", available);
        model.addAttribute("listTree", CustomTopicListService.tree(available));
        if (listId != null) {
            var selected = lists.require(listId);
            var branch = lists.branchIds(listId);
            model.addAttribute("selectedList", selected);
            model.addAttribute("siblingPosition", CustomTopicListService.position(available, selected));
            model.addAttribute("parentChoices", available.stream().filter(list -> !branch.contains(list.id())).toList());
            var criteria = new TopicListCriteria(q, null, searchPage, null, null, null, null, null,
                    null, null, null, null, null);
            var results = topics.browse(TopicListService.ALL_CATEGORIES, criteria, null);
            model.addAttribute("search", results);
            model.addAttribute("q", criteria.q());
            model.addAttribute("matchedMembers", lists.existingMembers(listId,
                    results.stream().map(TopicListService.TopicRow::id).toList()));
            model.addAttribute("members", lists.members(listId, memberPage));
        }
        return "topic-lists/manage";
    }

    @PostMapping
    public String create(@RequestParam String name, @RequestParam(required = false) String iconKey,
                         @RequestParam(required = false) Long parentId, RedirectAttributes redirect) {
        redirect.addAttribute("listId", lists.create(name, iconKey, parentId));
        redirect.addFlashAttribute("notice", "List created.");
        return "redirect:/topic-lists";
    }

    @PostMapping("/{id}/edit")
    public String update(@PathVariable long id, @RequestParam String name, @RequestParam(required = false) String iconKey,
                         @RequestParam(required = false) Long parentId, RedirectAttributes redirect) {
        lists.update(id, name, iconKey, parentId);
        redirect.addAttribute("listId", id);
        redirect.addFlashAttribute("notice", "List updated.");
        return "redirect:/topic-lists";
    }

    @PostMapping("/{id}/order")
    public String reorder(@PathVariable long id, @RequestParam CustomTopicListService.Direction direction,
                          RedirectAttributes redirect) {
        lists.reorder(id, direction);
        redirect.addAttribute("listId", id);
        return "redirect:/topic-lists";
    }

    @PostMapping("/{id}/delete")
    public String delete(@PathVariable long id, RedirectAttributes redirect) {
        var deleted = lists.delete(id);
        if (deleted.parentId() != null) redirect.addAttribute("listId", deleted.parentId());
        redirect.addFlashAttribute("notice", "List deleted. Its topics and sublists are still available.");
        return "redirect:/topic-lists";
    }

    @PostMapping("/{id}/members")
    public String add(@PathVariable long id, @RequestParam(required = false) List<Long> topicIds,
                      @RequestParam(defaultValue = "") String q, @RequestParam(defaultValue = "0") int searchPage,
                      RedirectAttributes redirect) {
        if (topicIds != null) {
            lists.add(id, topicIds);
            redirect.addFlashAttribute("notice", "List membership updated.");
        }
        redirect.addAttribute("listId", id);
        if (!q.isBlank()) redirect.addAttribute("q", q);
        if (searchPage > 0) redirect.addAttribute("searchPage", searchPage);
        return "redirect:/topic-lists";
    }

    @PostMapping("/{id}/members/remove")
    public String remove(@PathVariable long id, @RequestParam(required = false) List<Long> topicIds,
                         @RequestParam(defaultValue = "0") int memberPage, RedirectAttributes redirect) {
        if (topicIds != null) {
            lists.remove(id, topicIds);
            redirect.addFlashAttribute("notice", "Selected topics removed from this list.");
        }
        redirect.addAttribute("listId", id);
        if (memberPage > 0) redirect.addAttribute("memberPage", memberPage);
        return "redirect:/topic-lists";
    }
}

/*
 * This file is part of the DailyTopicTracker project.
 * Please refer to the project's README.md file for additional details.
 * https://github.com/turkerozturk/springtopiccalendar
 *
 * Copyright (c) 2025 Turker Ozturk
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.en.html>.
 */
package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.MarkdownService;
import com.turkerozturk.dtt.controller.web.PageReturnPath;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.schedule.TopicScheduleService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import com.turkerozturk.dtt.service.TopicService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller
@RequestMapping("/topics")
@RequiredArgsConstructor
public class TopicInfoController {

    private final TopicService topicService;
    private final MarkdownService markdownService;

    private final EntryRepository entries;
    private final TopicTagService tags;
    private final TopicScheduleService schedules;

    @GetMapping("/info/{id}")
    public String getTopicInfo(@PathVariable Long id, @RequestParam(required = false) String trackerReturn, Model model) {
        var topic = topicService.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found"));
        model.addAttribute("topic", topic);
        model.addAttribute("markdownDescription", markdownService.render(topic.getDescription() == null ? "" : topic.getDescription()));
        model.addAttribute("entryCount", entries.countByTopicId(id));
        model.addAttribute("topicTags", tags.tagsForTopic(id));
        model.addAttribute("scheduleSummaries", schedules.summaries(id));
        model.addAttribute("trackerReturn", trackerReturn == null || trackerReturn.isBlank() ? null : PageReturnPath.trackerTopics(trackerReturn));
        return "fragments/topicInfoContent :: content";
    }
}

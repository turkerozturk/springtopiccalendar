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



import com.turkerozturk.dtt.dto.ActivityLevel;
import com.turkerozturk.dtt.dto.Gender;
import com.turkerozturk.dtt.entity.Setting;
import com.turkerozturk.dtt.commands.CommandCaptureService;
import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.helper.DateDisplay;
import com.turkerozturk.dtt.attachments.AttachmentSettings;
import com.turkerozturk.dtt.helper.EntityIcons;
import com.turkerozturk.dtt.helper.TrackerAppearance;
import com.turkerozturk.dtt.helper.TimeReportSettings;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Transactional;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@Controller
@RequestMapping("/settings")
@RequiredArgsConstructor
public class SettingController {

    private final SettingService settingService;
    private final SettingHelper settingHelper;
    private final TrackerAppearance trackerAppearance;
    private final TimeReportSettings timeReportSettings;
    private final EntryTimeMove entryTimeMove;
    private final TimerDaySettings timerDaySettings;
    private final CountdownSettings countdownSettings;
    private final DateDisplay dateDisplay;
    private final AttachmentSettings attachmentSettings;

    @PostMapping("/mobile-topics")
    @Transactional
    public String mobileTopics(@RequestParam(defaultValue = "false") boolean edit,
                               @RequestParam(defaultValue = "false") boolean delete,
                               @RequestParam(defaultValue = "false") boolean upload) {
        settingService.setValue("mobile.topic.edit", Boolean.toString(edit));
        settingService.setValue("mobile.topic.delete", Boolean.toString(delete));
        settingService.setValue("mobile.topic.upload", Boolean.toString(upload));
        return "redirect:/settings#mobile-topics";
    }

    @GetMapping
    public String page(Model model) {

        model.addAttribute("settings", settingService.findAll());
        model.addAttribute("mobileEdit", settingHelper.getBoolean("mobile.topic.edit", false));
        model.addAttribute("mobileDelete", settingHelper.getBoolean("mobile.topic.delete", false));
        model.addAttribute("mobileUpload", settingHelper.getBoolean("mobile.topic.upload", false));
        model.addAttribute("trackerPastShade", trackerAppearance.pastShade());
        model.addAttribute("trackerMaxShade", TrackerAppearance.MAX_SHADE);
        model.addAttribute("trackerPastColor", trackerAppearance.pastColor());
        model.addAttribute("entryStatusColors", trackerAppearance.statusColors());
        model.addAttribute("scheduleThickness", trackerAppearance.scheduleThickness());
        model.addAttribute("maxScheduleThickness", TrackerAppearance.MAX_SCHEDULE_THICKNESS);
        model.addAttribute("rawCommandsTopic", settingHelper.get(CommandCaptureService.ARCHIVE_SETTING,
                CommandCaptureService.DEFAULT_ARCHIVE));
        model.addAttribute("showTreeDate", settingHelper.getBoolean(TopicTreeController.SHOW_DATE, true));
        model.addAttribute("showTreeTags", settingHelper.getBoolean(TopicTreeController.SHOW_TAGS, true));

        model.addAttribute("genders", Gender.values());
        model.addAttribute("activityLevels", ActivityLevel.values());

        return "settings/index";
    }

    @PostMapping("/date-display")
    public String setDateDisplay(@RequestParam String pattern) {
        if (!dateDisplay.patterns().contains(pattern)) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid date format");
        }
        settingService.setValue(DateDisplay.SETTING, pattern);
        return "redirect:/settings";
    }

    @PostMapping("/entity-icons")
    public String setEntityIcons(@RequestParam(defaultValue = "false") boolean enabled) {
        settingService.setValue(EntityIcons.ENABLED_KEY, Boolean.toString(enabled));
        return "redirect:/settings";
    }

    @PostMapping("/topic-tree")
    @Transactional
    public String setTopicTreePreferences(@RequestParam(defaultValue = "false") boolean showLastEntryDate,
                                          @RequestParam(defaultValue = "false") boolean showTags) {
        settingService.setValue(TopicTreeController.SHOW_DATE, Boolean.toString(showLastEntryDate));
        settingService.setValue(TopicTreeController.SHOW_TAGS, Boolean.toString(showTags));
        return "redirect:/settings";
    }

    @PostMapping("/entry-time-move")
    public String setEntryTimeMove(@RequestParam EntryTimeMove.Policy policy) {
        entryTimeMove.save(policy);
        return "redirect:/settings";
    }

    @PostMapping("/time-report")
    public String setTimeReport(@RequestParam int chartTopicLimit) {
        timeReportSettings.saveChartTopicLimit(chartTopicLimit);
        return "redirect:/settings#timeReportLimit";
    }

    @PostMapping("/tracker-form-surface")
    public String setTrackerFormSurface(@RequestParam String color,
                                        @RequestParam(defaultValue = "false") boolean defaults) {
        trackerAppearance.saveFormSurface(color, defaults);
        return "redirect:/settings";
    }

    @PostMapping("/tracker-shading")
    public String setTrackerShading(@RequestParam int percent, @RequestParam(defaultValue = "#000000") String color) {
        trackerAppearance.savePastShade(percent, color);
        return "redirect:/settings";
    }

    @PostMapping("/entry-colors")
    public String setEntryColors(@RequestParam String neutral, @RequestParam String done,
                                 @RequestParam String warning, @RequestParam String prediction,
                                 @RequestParam(defaultValue = "#f7c8e7") String schedule,
                                 @RequestParam(required = false) Integer scheduleThickness,
                                 @RequestParam(defaultValue = "false") boolean defaults) {
        trackerAppearance.saveStatusColors(neutral, done, warning, prediction, schedule, scheduleThickness, defaults);
        return "redirect:/settings";
    }

    @PostMapping("/timer-day-boundary")
    public String setTimerDayBoundary(@RequestParam String cutoff) {
        timerDaySettings.save(cutoff);
        return "redirect:/settings#timer-day-boundary";
    }

    @PostMapping("/countdown")
    public String setCountdownDefault(@RequestParam String minutes) {
        countdownSettings.saveDefault(minutes);
        return "redirect:/settings";
    }

    @PostMapping("/countdown-alarm")
    public String setCountdownAlarm(@RequestParam(defaultValue = "false") boolean enabled,
                                    @RequestParam int seconds, @RequestParam int gapSeconds) {
        countdownSettings.saveAlarm(enabled, seconds, gapSeconds);
        return "redirect:/settings";
    }

    @PostMapping("/attachments")
    public String setAttachmentSettings(@RequestParam String directory, @RequestParam int limitMiB) {
        attachmentSettings.save(directory, limitMiB);
        return "redirect:/settings";
    }

    @PostMapping("/raw-commands-topic")
    public String setRawCommandsTopic(@RequestParam String topicName) {
        String name = topicName.strip();
        if (name.isBlank() || name.length() > 255 || name.lines().count() != 1) {
            throw new org.springframework.web.server.ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter one topic name");
        }
        settingService.setValue(CommandCaptureService.ARCHIVE_SETTING, name);
        return "redirect:/settings";
    }

    @PostMapping("/save")
    @ResponseBody
    public ResponseEntity<String> save(@RequestParam(required = false) Long id,
                                       @RequestParam String key, @RequestParam String value) {
        if (key.isBlank()) {
            return ResponseEntity.badRequest().body("Enter a setting key.");
        }

        Setting setting = id == null ? new Setting() : settingService.findById(id).orElse(null);
        if (setting == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("This setting no longer exists.");
        }

        setting.setKey(key);
        setting.setValue(value);

        try {
            settingService.save(setting);
        } catch (SettingService.DuplicateKeyException | DataIntegrityViolationException exception) {
            return ResponseEntity.status(HttpStatus.CONFLICT).body("A setting with this key already exists.");
        }
        return ResponseEntity.ok().build();
    }

    @PostMapping("/delete/{id}")
    @ResponseBody
    public ResponseEntity<?> delete(@PathVariable Long id) {

        settingService.deleteById(id);

        return ResponseEntity.ok().build();
    }
}
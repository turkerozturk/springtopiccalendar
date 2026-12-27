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


import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.dto.*;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.service.FoodService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

@Controller
@RequiredArgsConstructor
public class FoodController {

    private final TopicService topicService;
    private final FoodService foodService;
    private final AppTimeZoneProvider timeZoneProvider;

    @Value("${app.locale:en}")
    private String appLocale;

    @RequestMapping(value = "/food", method = {RequestMethod.GET, RequestMethod.POST})
    public String getFoodPage(
            @RequestParam(required = false) Long dateMillisYmd,
            Model model
    ) {
        ZoneId zoneId = timeZoneProvider.getZoneId(); // olusturdugumuz component. application.properties'den zone ceker.

        if (dateMillisYmd == null) {
            // default: bugün (senin formatına göre ayarlarsın)

            dateMillisYmd = LocalDate.now()
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli();
        }

        return report(dateMillisYmd, foodService.getDailyFoodSummary(dateMillisYmd), false, model);
    }

    @GetMapping("/food-plan")
    public String plan(@RequestParam(required = false) Long dateMillisYmd,
                       @RequestParam(required = false) LocalDate day, Model model) {
        ZoneId zone = timeZoneProvider.getZoneId();
        if (day == null) day = dateMillisYmd == null ? LocalDate.now(zone)
                : Instant.ofEpochMilli(dateMillisYmd).atZone(zone).toLocalDate();
        long date = day.atStartOfDay(zone).toInstant().toEpochMilli();
        var choices = foodService.planChoices();
        model.addAttribute("choices", choices);
        return report(date, foodService.plan(date, List.of()), true, model);
    }

    @PostMapping("/food-plan")
    public String preview(@RequestParam LocalDate day, @RequestBody List<FoodService.PlanRow> rows, Model model) {
        long date = day.atStartOfDay(timeZoneProvider.getZoneId()).toInstant().toEpochMilli();
        report(date, foodService.plan(date, rows), true, model);
        return "food :: report";
    }

    private String report(long date, FoodSummaryDto summary, boolean planning, Model model) {
        ZoneId zone = timeZoneProvider.getZoneId();
        LocalDate day = Instant.ofEpochMilli(date).atZone(zone).toLocalDate();
        model.addAttribute("planning", planning);
        model.addAttribute("planDay", day.toString());
        model.addAttribute("summary", summary);
        model.addAttribute("dateMillisYmd", date);
        model.addAttribute("zoneId", zone);
        model.addAttribute("prevDayDateMillis", day.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        model.addAttribute("nextDayDateMillis", day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());
        model.addAttribute("appLocale", appLocale);
        model.addAttribute("sleepDurationDto", summary.getFsd().getSleepDurationDto());
        model.addAttribute("categoryIdForANewFoodTopic", summary.getItems().isEmpty() ? null
                : summary.getItems().get(0).getCategoryId());
        var activityTopicDtos = new ArrayList<TopicDto2>();
        for (Topic t : topicService.getActivityTopics()) {
            activityTopicDtos.add(new TopicDto2(t.getId(), t.getName(), t.getCategory().getId()));
        }
        model.addAttribute("activityTopicDtos", activityTopicDtos);
        return "food";
    }

    @GetMapping("/food-date-range")
    public String getFoodDateRangePage(
            @RequestParam(required = false) Long firstDateMillis,
            @RequestParam(required = false) Long lastDateMillis,
            Model model
    ) {
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate lastDate;
        LocalDate firstDate;

        if (lastDateMillis == null) {
            lastDate = LocalDate.now(zoneId);
        } else {
            lastDate = Instant.ofEpochMilli(lastDateMillis)
                    .atZone(zoneId)
                    .toLocalDate();
        }

        if (firstDateMillis == null) {
            firstDate = lastDate.minusDays(6);
        } else {
            firstDate = Instant.ofEpochMilli(firstDateMillis)
                    .atZone(zoneId)
                    .toLocalDate();
        }

        if (lastDate.isBefore(firstDate)) {
            firstDate = lastDate;
        }

        long firstMillis = firstDate.atStartOfDay(zoneId).toInstant().toEpochMilli();
        long lastMillis = lastDate.atStartOfDay(zoneId).toInstant().toEpochMilli();

        DateRangeFoodSummaryDto summary =
                foodService.getDateRangeSummary(firstMillis, lastMillis);

        model.addAttribute("summary", summary);
        model.addAttribute("zoneId", zoneId);
        model.addAttribute("firstDateMillis", firstMillis);
        model.addAttribute("lastDateMillis", lastMillis);

        model.addAttribute("gr", "g");
        model.addAttribute("kcal", "kc");
        model.addAttribute("kg", "kg");



        return "food-date-range";
    }

    @Value("${food.db.url:}")
    private String foodDbUrl;


    @GetMapping("/food-parser")
    public String getFoodDateRangePage(Model model) {

        model.addAttribute("foodDbUrl", foodDbUrl);
        return "food-parser";

    }

    @GetMapping("/food-list-by-date-range")
    public String getFoodListByDateRangePage(
            @RequestParam(required = false) Long firstDateMillis,
            @RequestParam(required = false) Long lastDateMillis,
            Model model
    ) {
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate lastDate;
        LocalDate firstDate;

        if (lastDateMillis == null) {
            lastDate = LocalDate.now(zoneId);
        } else {
            lastDate = Instant.ofEpochMilli(lastDateMillis)
                    .atZone(zoneId)
                    .toLocalDate();
        }

        if (firstDateMillis == null) {
            firstDate = lastDate.minusDays(6);
        } else {
            firstDate = Instant.ofEpochMilli(firstDateMillis)
                    .atZone(zoneId)
                    .toLocalDate();
        }

        if (lastDate.isBefore(firstDate)) {
            firstDate = lastDate;
        }

        long firstMillis = firstDate.atStartOfDay(zoneId).toInstant().toEpochMilli();
        long lastMillis = lastDate.atStartOfDay(zoneId).toInstant().toEpochMilli();

        DateRangeFoodSummaryDto summary =
                foodService.getDateRangeSummary(firstMillis, lastMillis);

        model.addAttribute("summary", summary);
        model.addAttribute("zoneId", zoneId);
        model.addAttribute("firstDateMillis", firstMillis);
        model.addAttribute("lastDateMillis", lastMillis);

        model.addAttribute("gr", "g");
        model.addAttribute("kcal", "kc");
        model.addAttribute("kg", "kg");



        return "food-date-range";
    }

}

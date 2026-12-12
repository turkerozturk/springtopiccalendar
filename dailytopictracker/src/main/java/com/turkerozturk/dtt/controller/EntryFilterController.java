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

import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;

import com.turkerozturk.dtt.entity.CategoryGroup;
import com.turkerozturk.dtt.helper.DateDisplay;
import com.turkerozturk.dtt.helper.UpcomingTrackerSettings;
import com.turkerozturk.dtt.service.CategoryService;
import com.turkerozturk.dtt.service.CategoryProfileService;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.service.CustomTopicListService;
import com.turkerozturk.dtt.service.TrackerTopicService;
import com.turkerozturk.dtt.service.TopicService;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.util.MultiValueMap;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.web.util.UriUtils;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.dto.FilterDto;
import com.turkerozturk.dtt.dto.TopicDto;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.service.FilterService;
import com.turkerozturk.dtt.schedule.TopicScheduleService;

import java.nio.charset.StandardCharsets;
import java.text.Collator;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Controller
@RequestMapping("/entry-filter")
public class EntryFilterController {
    private static final LocalDate LAST_DATE = LocalDate.of(9999, 12, 31);

    // topiclist satirlarini dile gore dogru siralamak icin
    @Value("${app.locale:en}")
    private String appLocale;

    private final AppTimeZoneProvider timeZoneProvider;

    private final TopicService topicService;
    private final FilterService filterService;

    private final CategoryService categoryService;
    private final CategoryProfileService profiles;
    private final TopicTagService tags;
    private final TrackerTopicService trackerTopics;
    private final CustomTopicListService customLists;
    private final UpcomingTrackerSettings upcomingSettings;
    private final DateDisplay dateDisplay;
    private final TopicScheduleService schedules;
    private final AttachmentStorage attachments;

    public EntryFilterController(AppTimeZoneProvider timeZoneProvider,
                                 TopicService topicService,
                                 FilterService filterService, CategoryService categoryService,
                                 CategoryProfileService profiles, TopicTagService tags, TrackerTopicService trackerTopics,
                                 CustomTopicListService customLists, UpcomingTrackerSettings upcomingSettings, DateDisplay dateDisplay,
                                 TopicScheduleService schedules, AttachmentStorage attachments) {
        this.timeZoneProvider = timeZoneProvider;
        this.topicService = topicService;
        this.filterService = filterService;
        this.categoryService = categoryService;
        this.profiles = profiles;
        this.tags = tags;
        this.trackerTopics = trackerTopics;
        this.customLists = customLists;
        this.upcomingSettings = upcomingSettings;
        this.dateDisplay = dateDisplay;
        this.schedules = schedules;
        this.attachments = attachments;
    }

    @Value("${week.start.day:MONDAY}")
    private String startDayOfWeek;

    @Value("${tracker.date-range.before-days:7}")
    private int previousRangeDays;

    @Value("${tracker.date-range.after-days:7}")
    private int nextRangeDays;

    private static final int MAX_UPCOMING_RANGE = 366;

    public record UpcomingCriteria(Long categoryId, List<Long> topicIds, List<Integer> statuses,
                                   Integer minimumEntries) {
        public UpcomingCriteria {
            topicIds = topicIds == null ? List.of() : topicIds.stream().distinct().toList();
            statuses = statuses == null ? List.of() : statuses.stream().distinct().toList();
            minimumEntries = minimumEntries == null ? 0 : minimumEntries;
        }

        void validate() {
            if (minimumEntries < 0 || statuses.stream().anyMatch(status -> status == null || status < 0 || status > 2)
                    || topicIds.stream().anyMatch(id -> id == null || id <= 0)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tracker filter criteria");
            }
        }

        void appendTo(UriComponentsBuilder url) {
            if (categoryId != null) url.queryParam("categoryId", categoryId);
            if (minimumEntries > 0) url.queryParam("minimumEntries", minimumEntries);
            topicIds.forEach(id -> url.queryParam("topicIds", id));
            statuses.forEach(status -> url.queryParam("statuses", status));
        }
    }

    private static void validateUpcomingRange(LocalDate start, LocalDate end) {
        if (end != null && (start == null || end.isBefore(start) || end.isAfter(LAST_DATE)
                || ChronoUnit.DAYS.between(start, end) >= MAX_UPCOMING_RANGE)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a start and end date within a 366-day tracker range");
        }
    }

    @PostMapping("/upcoming")
    public String applyUpcoming(@RequestParam(required = false) Integer size,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate shownRangeStart,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                                @ModelAttribute("criteria") UpcomingCriteria criteria,
                                @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate referenceDate,
                                @RequestParam(defaultValue = "0") int referenceStep,
                                @RequestParam(defaultValue = "false") boolean includePredictions,
                                @RequestParam int predictionDays,
                                @RequestParam(defaultValue = "false") boolean includeSchedules,
                                @RequestParam(defaultValue = "30") int scheduleDays,
                                @RequestParam MultiValueMap<String, String> query) {
        if (Math.abs((long) referenceStep) > 1 || predictionDays < 0 || predictionDays > UpcomingTrackerSettings.MAX_DAYS
                || scheduleDays < 0 || scheduleDays > UpcomingTrackerSettings.MAX_DAYS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid upcoming window or reference step");
        }
        criteria.validate();
        validateUpcomingRange(from, through);
        if (referenceStep != 0) {
            LocalDate base = referenceDate == null ? LocalDate.now(timeZoneProvider.getZoneId()) : referenceDate;
            referenceDate = base.plusDays(referenceStep);
            if (through == null && Objects.equals(from, shownRangeStart)) from = null;
        }
        if (referenceDate != null && (referenceDate.getYear() < 1 || referenceDate.getYear() > 9999)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reference date");
        }
        int pageSize = size == null ? upcomingSettings.pageSize() : Math.max(1, Math.min(100, size));
        upcomingSettings.save(includePredictions, predictionDays, includeSchedules, scheduleDays, pageSize);
        var url = UriComponentsBuilder.fromPath("/entry-filter/upcoming")
                .queryParam("size", pageSize).queryParam("tags", 1);
        if (from != null) url.queryParam("from", from);
        if (through != null) url.queryParam("through", through);
        criteria.appendTo(url);
        if (referenceDate != null) url.queryParam("referenceDate", referenceDate);
        for (String key : List.of("includeTag", "excludeTag")) {
            query.getOrDefault(key, List.of()).forEach(tag -> url.queryParam(key, UriUtils.encode(tag, StandardCharsets.UTF_8)));
        }
        return "redirect:" + url.build(true).toUriString();
    }

    @GetMapping("/{view:upcoming|all-topics|list}")
    public String browseTopics(@PathVariable String view, Model model,
                               @RequestParam(defaultValue = "1") int page,
                               @RequestParam(name = "size", required = false) Integer requestedSize,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate referenceDate,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate through,
                               @ModelAttribute("criteria") UpcomingCriteria criteria,
                               @RequestParam(required = false) Long listId,
                               @RequestParam(required = false) Long addedTopic,
                               @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate addedDate,
                               @RequestParam(defaultValue = "false") boolean upcomingOnly,
                               @RequestParam(defaultValue = "false") boolean useProfile,
                               @RequestParam MultiValueMap<String, String> query) {
        int size = requestedSize == null ? (view.equals("upcoming") ? upcomingSettings.pageSize() : 30) : requestedSize;
        boolean listView = view.equals("list");
        if (listView && listId == null) {
            return customLists.firstRootId().map(id -> "redirect:/entry-filter/list?listId=" + id)
                    .orElse("redirect:/topic-lists");
        }
        var list = listView ? customLists.require(listId) : null;
        boolean upcomingView = view.equals("upcoming");
        boolean upcoming = upcomingView || (listView && upcomingOnly);
        LocalDate chosenEnd = upcomingView ? through : null;
        if (upcomingView) criteria.validate();
        validateUpcomingRange(from, chosenEnd);
        boolean referenceControls = upcoming || listView;
        ZoneId zone = timeZoneProvider.getZoneId();
        LocalDate today = LocalDate.now(zone);
        LocalDate reference = referenceControls && referenceDate != null ? referenceDate : today;
        if (reference.getYear() < 1 || reference.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid reference date");
        }
        LocalDate week = filterService.getStartOfWeek(reference, DayOfWeek.valueOf(startDayOfWeek.toUpperCase()));
        int defaultDays = Math.max(1, previousRangeDays + 7 + nextRangeDays);
        int days = chosenEnd == null ? defaultDays : (int) ChronoUnit.DAYS.between(from, chosenEnd) + 1;
        LocalDate defaultStart = week.minusDays(previousRangeDays);
        LocalDate firstDay = LocalDate.of(1, 1, 1);
        LocalDate lastStart = LocalDate.of(9999, 12, 31).minusDays(days - 1L);
        if (defaultStart.isBefore(firstDay)) defaultStart = firstDay;
        if (defaultStart.isAfter(lastStart)) defaultStart = lastStart;
        LocalDate start = from == null ? defaultStart : from;
        if (start.getYear() < 1 || start.getYear() > 9999 || start.plusDays(days - 1L).getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tracker date range");
        }
        var include = query.getOrDefault("includeTag", List.of()).stream().filter(tag -> !tag.isBlank()).distinct().toList();
        var exclude = query.getOrDefault("excludeTag", List.of()).stream().filter(tag -> !tag.isBlank()).distinct().toList();
        var profile = !listView || useProfile ? profiles.getActiveProfile().orElse(null) : null;
        Long entryFrom = upcoming ? reference.atStartOfDay(zone).toInstant().toEpochMilli() : null;
        int predictionDays = listView || !upcoming ? 0 : upcomingSettings.days();
        boolean includePredictions = !listView && upcoming && upcomingSettings.enabled();
        LocalDate predictionStart = includePredictions ? reference : null;
        LocalDate predictionEnd = predictionStart == null ? null : predictionStart.plusDays(predictionDays);
        if (predictionEnd != null && predictionEnd.isAfter(LAST_DATE)) predictionEnd = LAST_DATE;
        Long predictionFrom = predictionStart == null ? null : predictionStart.atStartOfDay(zone).toInstant().toEpochMilli();
        Long predictionThrough = predictionEnd == null ? null : predictionEnd.atStartOfDay(zone).toInstant().toEpochMilli();
        boolean includeSchedules = !listView && upcoming && upcomingSettings.schedulesEnabled();
        int scheduleDays = upcomingSettings.scheduleDays();
        LocalDate scheduleEnd = reference.plusDays(scheduleDays);
        List<Long> scheduleIds = includeSchedules ? schedules.nextDays(null, reference).entrySet().stream()
                .filter(entry -> !entry.getValue().isAfter(scheduleEnd)).map(Map.Entry::getKey).toList() : List.of();
        var selection = upcomingView ? new TrackerTopicService.Criteria(criteria.categoryId(), criteria.topicIds(),
                criteria.statuses(), criteria.minimumEntries(), rangeMillis(start, zone),
                rangeMillis(start.plusDays(days - 1L), zone)) : null;
        var topics = trackerTopics.browse(listView ? listId : null, profile == null ? null : profile.getId(), entryFrom,
                predictionFrom, predictionThrough, scheduleIds, include, exclude, selection,
                Math.max(1, page) - 1, Math.max(1, Math.min(100, size)));

        List<Topic> rows = new ArrayList<>(topics.getContent());
        boolean quickAdd = listView || view.equals("upcoming");
        if (quickAdd && addedTopic != null) {
            var added = rows.stream().filter(topic -> addedTopic.equals(topic.getId())).findFirst();
            if (added.isEmpty()) {
                added = topicService.getTopicById(addedTopic);
                added.ifPresent(rows::add);
                model.addAttribute("quickAddExtraRow", added.isPresent());
            }
            if (added.isPresent()) {
                model.addAttribute("quickAddedTopic", addedTopic);
                LocalDate date = addedDate == null || addedDate.getYear() < 1 || addedDate.getYear() > 9999 ? today : addedDate;
                model.addAttribute("quickAddedDate", date);
                if (date.isBefore(start) || date.isAfter(start.plusDays(days - 1L))) {
                    start = date.minusDays(Math.min(days - 1L, Math.max(0, previousRangeDays)));
                    if (start.isAfter(lastStart)) start = lastStart;
                    from = start;
                }
            }
        }
        model.addAttribute("trackerQuickAdd", quickAdd);

        var filter = new FilterDto();
        filter.setStartDate(start);
        filter.setEndDate(start.plusDays(days - 1L));
        filter.setTopicIds(rows.stream().map(Topic::getId).toList());
        // The legacy entry filter interprets an empty ID list as all topics.
        var entries = rows.isEmpty() ? List.<Entry>of() : filterService.filterEntries(filter);
        var dateRange = filterService.buildDateRangeList(start, filter.getEndDate());
        var pivot = buildPivotData(entries, dateRange, rows, null, true);

        var path = "/entry-filter/" + view;
        BiFunction<LocalDate, LocalDate, UriComponentsBuilder> link = (day, cutoff) -> {
            var builder = UriComponentsBuilder.fromPath(path)
                    .queryParam("size", topics.getSize()).queryParam("tags", 1);
            if (listView) {
                if (upcomingOnly) builder.queryParam("upcomingOnly", true);
                if (useProfile) builder.queryParam("useProfile", true);
            }
            if (day != null) {
                builder.queryParam("from", day);
                if (chosenEnd != null) builder.queryParam("through", day.plusDays(days - 1L));
            }
            if (upcomingView) criteria.appendTo(builder);
            if (cutoff != null) builder.queryParam("referenceDate", cutoff);
            include.forEach(tag -> builder.queryParam("includeTag", UriUtils.encode(tag, StandardCharsets.UTF_8)));
            exclude.forEach(tag -> builder.queryParam("excludeTag", UriUtils.encode(tag, StandardCharsets.UTF_8)));
            return builder;
        };
        LocalDate cutoff = referenceControls ? referenceDate : null;
        BiFunction<LocalDate, Integer, String> url = (day, number) -> {
            var builder = link.apply(day, cutoff).queryParam("page", number);
            if (listView) builder.queryParam("listId", listId);
            return builder.build(true).toUriString();
        };
        var reset = link.apply(null, null);
        if (listView) {
            reset.queryParam("listId", listId);
            var available = customLists.lists();
            var treeLinks = new HashMap<Long, String>();
            for (var item : available) {
                treeLinks.put(item.id(), link.apply(from, cutoff).queryParam("listId", item.id()).build(true).toUriString());
            }
            model.addAttribute("listTree", CustomTopicListService.tree(available));
            model.addAttribute("listLinks", treeLinks);
            model.addAttribute("selectedList", list);
            model.addAttribute("listUpcomingOnly", upcomingOnly);
            model.addAttribute("listUseProfile", useProfile);
        }

        int currentPage = topics.getNumber() + 1;
        model.addAttribute("trackerMode", view);
        model.addAttribute("trackerPath", path);
        model.addAttribute("trackerTitle", listView ? list.name() : upcoming ? "Tracker · Upcoming Entries" : "Tracker · All Topics");
        model.addAttribute("trackerProfile", profile);
        model.addAttribute("trackerPage", topics);
        model.addAttribute("trackerDatePrevious", start.minusDays(days).getYear() >= 1
                ? url.apply(start.minusDays(days), currentPage) : null);
        model.addAttribute("trackerDateNext", start.plusDays(2L * days - 1).getYear() <= 9999
                ? url.apply(start.plusDays(days), currentPage) : null);
        model.addAttribute("trackerDateToday", referenceControls ? reset.build(true).toUriString()
                : url.apply(defaultStart, currentPage));
        model.addAttribute("trackerReferenceDate", referenceControls ? reference : null);
        model.addAttribute("trackerUpcomingFrom", upcoming ? reference : null);
        model.addAttribute("trackerPredictionStart", predictionStart);
        model.addAttribute("trackerPredictionEnd", predictionEnd);
        model.addAttribute("trackerPredictionDays", predictionDays);
        model.addAttribute("trackerIncludeSchedules", includeSchedules);
        model.addAttribute("trackerScheduleTopicIds", new HashSet<>(scheduleIds));
        model.addAttribute("trackerScheduleDays", scheduleDays);
        model.addAttribute("trackerPredictionMaxDays", UpcomingTrackerSettings.MAX_DAYS);
        model.addAttribute("trackerRangeStart", referenceControls ? from : start);
        model.addAttribute("trackerRangeEnd", chosenEnd == null ? null : filter.getEndDate());
        if (upcomingView) {
            var categories = categoryService.findAllByArchivedIsFalseOrderByCategoryGroup_PriorityDescNameAsc();
            if (criteria.categoryId() != null && categories.stream().noneMatch(c -> criteria.categoryId().equals(c.getId()))) {
                categoryService.findById(criteria.categoryId()).ifPresent(categories::add);
            }
            model.addAttribute("criteriaCategories", categories);
            model.addAttribute("criteriaTopics", criteria.categoryId() == null ? List.of() : getTopicsByCategory(criteria.categoryId()));
            model.addAttribute("criteriaActive", chosenEnd != null || criteria.categoryId() != null || !criteria.topicIds().isEmpty()
                    || !criteria.statuses().isEmpty() || criteria.minimumEntries() > 0);
        }
        model.addAttribute("trackerMaxRangeStart", lastStart);
        model.addAttribute("trackerPagePrevious", topics.hasPrevious() ? url.apply(from, currentPage - 1) : null);
        model.addAttribute("trackerPageNext", topics.hasNext() ? url.apply(from, currentPage + 1) : null);
        model.addAttribute("trackerReturn", url.apply(from, currentPage));
        model.addAttribute("trackerTags", tags.allTags());
        model.addAttribute("includeTags", include);
        model.addAttribute("excludeTags", exclude);
        model.addAttribute("filterDto", filter);
        model.addAttribute("pivotData", pivot);
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        model.addAttribute("startOfWeek", week);
        model.addAttribute("today", today);
        model.addAttribute("zoneId", zone);
        return "view-tracker/filter-form";
    }

    private static long rangeMillis(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /**
     * Filtre formunu ilk kez açarken varsayılan değerleri doldurup
     * otomatik olarak filtre sorgusunu çalıştırıp ekrana sonuçları gönderir.
     */
    @GetMapping("/form")
    public String filterForm(Model model,
                             HttpSession session,
                             @RequestParam(value = "reportType", required = false, defaultValue = "pivot") String reportType,
                             @RequestParam(value = "categoryId", required = false) Long categoryId,
                             @RequestParam(required = false) Long focusTopicId,
                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate focusDate,
                             @RequestParam(required = false) Long addedTopic) {

        FilterDto filterDto;
        if (focusTopicId != null) {
            var topic = topicService.getTopicById(focusTopicId)
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found"));
            categoryId = topic.getCategory().getId();
            if (focusDate == null && addedTopic == null) model.addAttribute("focusedTopicId", focusTopicId);
            if (focusTopicId.equals(addedTopic)) {
                model.addAttribute("quickAddedTopic", addedTopic);
                model.addAttribute("quickAddedDate", focusDate);
            }
            // An explicit topic destination shows the entire category, even after a narrower tracker search.
            filterDto = new FilterDto();
        } else {
            filterDto = (FilterDto) session.getAttribute("currentFilterDto");
        }
        if (filterDto == null) {
            filterDto = new FilterDto();
        }


        // 2) Bu haftanın başı ve sonu (örneğin pazartesi - pazar)
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        LocalDate today = LocalDate.now(zoneId);       // Şu anki tarih ve saat dilimini kullan
        // Özellikten gelen değeri DayOfWeek'e dönüştür
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        LocalDate anchor = focusTopicId != null && focusDate != null ? focusDate : today;
        if (anchor.getYear() < 1 || anchor.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid focus date");
        }
        LocalDate startOfWeek = filterService.getStartOfWeek(anchor, startDay);
        model.addAttribute("startOfWeek", startOfWeek);

        // By default, the initial date range is 3 weeks(21 days);
        // This week (7 days of date range)
        LocalDate endOfWeek = startOfWeek.plusDays(6);
        // I decided to add previous week to the date range too:
        filterDto.setStartDate(startOfWeek.minusDays(previousRangeDays));
        // I decided to add next week to the date range too:
        filterDto.setEndDate(endOfWeek.plusDays(nextRangeDays));

        // topicIds/statuses boş => “hepsi” gibi davranacak

        List<Entry> filteredEntries;
        if(categoryId!=null) {
            filterDto.setCategoryId(categoryId);
            Optional<Category> categoryOpt = categoryService.findById(categoryId);
            if(categoryOpt.isPresent()) {
                filterDto.setCategoryGroupId(categoryOpt.get().getCategoryGroup().getId());
            }
        } else {

            List<Category> cats = categoryService.findAllByArchivedIsFalseOrderByCategoryGroup_PriorityDescNameAsc();

            if (!cats.isEmpty()) {
                categoryId = cats.get(0).getId();
                filterDto.setCategoryId(categoryId);
                CategoryGroup categoryGroup = cats.get(0).getCategoryGroup();
                filterDto.setCategoryGroupId(categoryGroup.getId());
            }
        }
        List<Topic> topicsOfTheCategory = topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId());

        List<Long> topicIds = new ArrayList<>();
        for (Topic topic : topicsOfTheCategory) {
            topicIds.add(topic.getId());
        }
        filterDto.setTopicIds(topicIds);

            // 3) Filter sorgusunu çalıştır (ilk açılışta da verileri gösterelim)
            // 1) Filtre ile gelen kayıtlardan "entries" listesi
            filteredEntries = filterService.filterEntries(filterDto);




        // 2) dateRange listesi (örneğin startDate -> endDate arası)
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());



        // === ✅ Session'a kaydet (ilk açılışta da) ===
        session.setAttribute("currentFilterDto", filterDto);

        // 4) Model’e ekle

        model.addAttribute("filterDto", filterDto);
        if(reportType.equals("normal")) {
           // TODO bunun Thymeleaf kodlarini da kaldir model.addAttribute("entries", filteredEntries);  // Normal tablo
        } else if(reportType.equals("pivot")){
            // 3) Pivot Data hazırla
            // seçili tüm topicId’leri DB’den entity olarak yükleyelim
            List<Topic> selectedTopics = topicService.findAllById(filterDto.getTopicIds());

            // PivotData’yı oluştururken selectedTopics’u da geçiyoruz
            PivotData pivotData = buildPivotData(filteredEntries, dateRange, selectedTopics,
                    filterDto.getEntriesThreshold());
            model.addAttribute("pivotData", pivotData);      // Pivot tablo
        }
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Bugünün tarihini modele ekleyelim


        model.addAttribute("today", today);

        model.addAttribute("allTopics", topicService.findAll());

        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

        model.addAttribute("allCategories", allCategories);
        if(categoryId != null) {
            model.addAttribute("topicsForSelectedCategory",
                    topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));
        } else {
            model.addAttribute("topicsForSelectedCategory", List.of()); // bu satiri birakmamin sebebi,
            // mevcut kodlarda hala tracker tablosu aslinda sadece bir kategori icin degil, topicIdler icin yapilmis
            // olmasi ve eskiden ilk gelen gorunumde tabloda category sutunu da gorunurdu, bu durumda filter criteria
            // kutusunda secili bir topic listesi olmamaliydi ve hata vermemeliydi.
        }


        model.addAttribute("zoneId", zoneId);

        // we need this to get the "archived" value
        Category selectedCategory = categoryService.findById(filterDto.getCategoryId()).get();
        model.addAttribute("selectedCategory", selectedCategory);

        return "view-tracker/filter-form";




    }

    /**
     * JSON olarak bir kategorideki topiclerin id ve name degerlerini dondurur.
     * Bu metodu filtre seceneklerinde bir kategori secince seceneklerin altinda
     * topic listesi gorunmesi icin kullaniyorum. Fakat artik fragment donduren diger
     * metod sayfanin sol tarafinda daha kullanisli bir gorunum icinde ortaya cikiyor, onu
     * kullaniyorum.
     * @param categoryId
     * @return
     */
    @ResponseBody
    @GetMapping("/topics-by-category")
    public List<TopicDto> getTopicsByCategory(@RequestParam("categoryId") Long categoryId) {
        if (categoryId == null) {
            return List.of();
        }
        List<Topic> topics = topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId);

        // Entity -> DTO dönüştürme
        return topics.stream()
                .map(t -> new TopicDto(t.getId(), t.getName()))
                .toList();
    }


    /**
     * There is a thymeleaf fragment named "topicList" inside the filter-form.html template.
     * This method returns data to fill it.
     * a button with htmx code is calling this method. To show the topics list inside a offcanvas
     * on the left side of webpage.
     * @param categoryId
     * @param model
     * @return
     */
    @GetMapping("/fragment-topics-by-category")
    public String topicsByCategory(
            @RequestParam Long categoryId,
            Model model) {
        List<Topic> topics = topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId);
        model.addAttribute("topics", topics);
        model.addAttribute("categoryId", categoryId);
        return "entries/fragments/_topics-by-category :: topicList";
    }




    /**
     * Filtre formunda 'Filtrele' butonuna tıklayınca çalışır.
     * Validasyon hatası yoksa sonuçları gösterir.
     */
    @PostMapping("/apply")
    public String applyCategoryShiftingFilter(@Valid @ModelAttribute("filterDto") FilterDto filterDto,
                                              BindingResult bindingResult,
                                              Model model,
                                              HttpSession session,
                                              @RequestParam(value = "reportType", required = false, defaultValue = "pivot") String reportType) {
        if (bindingResult.hasErrors()) {

            List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

            model.addAttribute("allCategories", allCategories);

            // Eğer isterseniz tekrar topics çekebilirsiniz (seçili kategoriye göre)
            model.addAttribute("topicsForSelectedCategory",
                    topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));
            return "view-tracker/filter-form";
        }
        /*
        StringBuilder sb = new StringBuilder();
        sb.append("FILTERDTO: \r\n");
        sb.append(filterDto.getCategoryId());
        sb.append("\r\n");
        sb.append(filterDto.getTopicIds().size());
        sb.append("\r\n");

        System.out.println(sb);
        */


        // Aynı filtre sorgusunu çalıştır
        List<Entry> filteredEntries = filterService.filterEntries(filterDto);

        // 3) Date range listesi oluştur
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());




        // === (1) Session'a filtre bilgisini saklayalım ===
        session.setAttribute("currentFilterDto", filterDto);


        if(reportType.equals("normal")) {
            model.addAttribute("entries", filteredEntries);  // Normal tablo
        } else if(reportType.equals("pivot")){
            // 3) Pivot Data hazırla
            // seçili tüm topicId’leri DB’den entity olarak yükleyelim
            List<Topic> selectedTopics = topicService.findAllById(filterDto.getTopicIds());

            // PivotData’yı oluştururken selectedTopics’u da geçiyoruz
            PivotData pivotData = buildPivotData(filteredEntries, dateRange, selectedTopics,
                    filterDto.getEntriesThreshold());

            model.addAttribute("pivotData", pivotData);      // Pivot tablo
        }
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Bugünün tarihini modele ekleyelim
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        LocalDate today = LocalDate.now(zoneId);       // Şu anki tarih ve saat dilimini kullan
        // Özellikten gelen değeri DayOfWeek'e dönüştür
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        LocalDate startOfWeek = filterService.getStartOfWeek(today, startDay);
        model.addAttribute("startOfWeek", startOfWeek);

        model.addAttribute("today", today);

        model.addAttribute("filterDto", filterDto);
        model.addAttribute("allTopics", topicService.findAll());

        // Tekrar form gösterirseniz, seçili kategori vs. kaybolmasın
        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

        model.addAttribute("allCategories", allCategories);

        model.addAttribute("topicsForSelectedCategory",
                topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));


        model.addAttribute("zoneId", zoneId);

        // we need this to get the "archived" value
        if(filterDto.getCategoryId() != null) {
            Optional<Category> selectedCategoryOpt = categoryService.findById(filterDto.getCategoryId());
            selectedCategoryOpt.ifPresent(category -> model.addAttribute("selectedCategory", category));
        }
        return "view-tracker/filter-form";
    }

    /**
     * Tarih aralığını 'önceki periyot' kadar kaydırıp sonuçları tekrar gösterir.
     * Yani 'Filtrele' butonuna basmaya gerek kalmadan veriler listelenecek.
     */
    @PostMapping("/previous")
    public String previousRange(@ModelAttribute("filterDto") FilterDto filterDto,
                                Model model,
                                HttpSession session,
                                @RequestParam(value = "reportType", required = false, defaultValue = "pivot") String reportType) {

        // 1) Tarih aralığını kaydır
        int rangeLength = filterService.getRangeLength(filterDto);
        filterDto.setStartDate(filterDto.getStartDate().minusDays(rangeLength));
        filterDto.setEndDate(filterDto.getEndDate().minusDays(rangeLength));

        // 2) Filtreye uyan entries'leri çek
        List<Entry> filteredEntries = filterService.filterEntries(filterDto);

        // 3) Date range listesi oluştur
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());



        // === (1) Session'a filtre bilgisini saklayalım ===
        session.setAttribute("currentFilterDto", filterDto);

        // 5) Modele ekle
        if(reportType.equals("normal")) {
            model.addAttribute("entries", filteredEntries);  // Normal tablo
        } else if(reportType.equals("pivot")){
            // 3) Pivot Data hazırla
            // seçili tüm topicId’leri DB’den entity olarak yükleyelim
            List<Topic> selectedTopics = topicService.findAllById(filterDto.getTopicIds());

            // PivotData’yı oluştururken selectedTopics’u da geçiyoruz
            PivotData pivotData = buildPivotData(filteredEntries, dateRange, selectedTopics,
                    filterDto.getEntriesThreshold());
            model.addAttribute("pivotData", pivotData);      // Pivot tablo
        }
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Bugünün tarihini modele ekleyelim
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        LocalDate today = LocalDate.now(zoneId);       // Şu anki tarih ve saat dilimini kullan
        // Özellikten gelen değeri DayOfWeek'e dönüştür
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        LocalDate startOfWeek = filterService.getStartOfWeek(today, startDay);
        model.addAttribute("startOfWeek", startOfWeek);

        model.addAttribute("today", today);

        model.addAttribute("filterDto", filterDto);
        model.addAttribute("allTopics", topicService.findAll());


        // Tekrar form gösterirseniz, seçili kategori vs. kaybolmasın
        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

        model.addAttribute("allCategories", allCategories);

        model.addAttribute("topicsForSelectedCategory",
                topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));

        model.addAttribute("zoneId", zoneId);

        // we need this to get the "archived" value
        Category selectedCategory = categoryService.findById(filterDto.getCategoryId()).get();
        model.addAttribute("selectedCategory", selectedCategory);

        CategoryGroup categoryGroup = selectedCategory.getCategoryGroup();
        filterDto.setCategoryGroupId(categoryGroup.getId());

        return "redirect:/entry-filter/return"; // To prevent document expired error https://en.wikipedia.org/wiki/Post/Redirect/Get
        // return "view-tracker/filter-form"; // gives Document Expired error Bu sorunun standart cozumu PRG (Post-Redirect-Get) desenidir.

    }


    /**
     * Tarih aralığını 'sonraki periyot' kadar kaydırıp sonuçları tekrar gösterir.
     */
    @PostMapping("/next")
    public String nextRange(@ModelAttribute("filterDto") FilterDto filterDto,
                            Model model,
                            HttpSession session,
                            @RequestParam(value = "reportType", required = false, defaultValue = "pivot") String reportType) {


        // Kaç günlük aralık?
        int rangeLength = filterService.getRangeLength(filterDto);
        // Tarihi ileri kaydır
        filterDto.setStartDate(filterDto.getStartDate().plusDays(rangeLength));
        filterDto.setEndDate(filterDto.getEndDate().plusDays(rangeLength));

        // Aynı filtre sorgusunu çalıştır
        List<Entry> filteredEntries = filterService.filterEntries(filterDto);

        // 3) Date range listesi oluştur
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());


        // === (1) Session'a filtre bilgisini saklayalım ===
        session.setAttribute("currentFilterDto", filterDto);

        if(reportType.equals("normal")) {
            model.addAttribute("entries", filteredEntries);  // Normal tablo
        } else if(reportType.equals("pivot")){
            // 3) Pivot Data hazırla
            // seçili tüm topicId’leri DB’den entity olarak yükleyelim
            List<Topic> selectedTopics = topicService.findAllById(filterDto.getTopicIds());

            // PivotData’yı oluştururken selectedTopics’u da geçiyoruz
            PivotData pivotData = buildPivotData(filteredEntries, dateRange, selectedTopics,
                    filterDto.getEntriesThreshold());
            model.addAttribute("pivotData", pivotData);      // Pivot tablo
        }
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Bugünün tarihini modele ekleyelim
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        LocalDate today = LocalDate.now(zoneId);       // Şu anki tarih ve saat dilimini kullan
        // Özellikten gelen değeri DayOfWeek'e dönüştür
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        LocalDate startOfWeek = filterService.getStartOfWeek(today, startDay);
        model.addAttribute("startOfWeek", startOfWeek);


        model.addAttribute("today", today);

        model.addAttribute("filterDto", filterDto);
        model.addAttribute("allTopics", topicService.findAll());

        // Tekrar form gösterirseniz, seçili kategori vs. kaybolmasın
        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();
        model.addAttribute("allCategories", allCategories);

        model.addAttribute("topicsForSelectedCategory",
                topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));

        model.addAttribute("zoneId", zoneId);

        // we need this to get the "archived" value
        Category selectedCategory = categoryService.findById(filterDto.getCategoryId()).get();
        model.addAttribute("selectedCategory", selectedCategory);

        CategoryGroup categoryGroup = selectedCategory.getCategoryGroup();
        filterDto.setCategoryGroupId(categoryGroup.getId());

        return "redirect:/entry-filter/return"; // To prevent document expired error https://en.wikipedia.org/wiki/Post/Redirect/Get
        // return "view-tracker/filter-form"; // gives Document Expired error Bu sorunun standart cozumu PRG (Post-Redirect-Get) desenidir.

    }

    /**
     * Filtreyi temizle => varsayılan değerlere dön (yani /form endpointine yönlendir).
     * Orada sayfa açılırken otomatik filtre sorgusu yapıyor zaten.
     */
    @PostMapping("/clear")
    public String clearFilter() {
        return "redirect:/entry-filter/form";
    }












    /**
     * filteredEntries içinden pivotMap oluşturur.
     * @param filteredEntries   entries already globally filtered
     * @param dateRange         list of all LocalDates in the period
     * @param selectedTopics    all Topics the user selected
     * @param entriesThreshold  if >0, only topics with at least this many entries will be shown
     */
    private PivotData buildPivotData(
            List<Entry> filteredEntries,
            List<LocalDate> dateRange,
            List<Topic> selectedTopics,
            Integer entriesThreshold
    ) {
        return buildPivotData(filteredEntries, dateRange, selectedTopics, entriesThreshold, false);
    }

    private PivotData buildPivotData(List<Entry> filteredEntries, List<LocalDate> dateRange,
                                    List<Topic> selectedTopics, Integer entriesThreshold, boolean keepTopicOrder) {
        // --- 1) pre-count entries per topic ---
        Map<Long, Integer> preCount = new HashMap<>();
        for (Topic t : selectedTopics) {
            preCount.put(t.getId(), 0);
        }
        for (Entry e : filteredEntries) {
            if (e.getTopic() == null) continue;
            Long tid = e.getTopic().getId();
            preCount.computeIfPresent(tid, (k, c) -> c + 1);
        }

        // --- 2) only include topics meeting threshold ---
        Map<Long, Topic> topicMap = keepTopicOrder ? new LinkedHashMap<>() : new HashMap<>();
        Map<Long, Map<LocalDate, List<Entry>>> pivotMap = new HashMap<>();
        Map<Long, Integer> topicEntryCount = new HashMap<>();

        for (Topic t : selectedTopics) {
            Long tid = t.getId();
            int count = preCount.getOrDefault(tid, 0);
            if (entriesThreshold != null
                    && entriesThreshold > 0
                    && count < entriesThreshold) {
                continue;
            }
            topicMap.put(tid, t);
            pivotMap.put(tid, new HashMap<>());
            topicEntryCount.put(tid, count);
        }

        // --- 3) distribute entries into the pivotMap only for kept topics ---
        for (Entry e : filteredEntries) {
            if (e.getTopic() == null) continue;
            Long tid = e.getTopic().getId();
            Map<LocalDate, List<Entry>> dayMap = pivotMap.get(tid);
            if (dayMap == null) continue;

            LocalDate entryDate = convertMillisToLocalDate(e.getDateMillisYmd());
            dayMap.computeIfAbsent(entryDate, d -> new ArrayList<>())
                    .add(e);
        }

        // --- 4b) inject synthetic "predictionDate" entries if no entry on that date ---
        for (Map.Entry<Long, Topic> me : topicMap.entrySet()) {
            Long tid = me.getKey();
            Topic topic = me.getValue();
            LocalDate predDate = topic.getPredictionDate();  // your @Transient hesaplanan tarih
            if (predDate == null) continue;

            Map<LocalDate, List<Entry>> dayMap = pivotMap.get(tid);
            List<Entry> entriesAtPred = dayMap.get(predDate);
            // o tarihte hiç entry (gerçek ya da synthetic) yoksa ekle
            if (entriesAtPred != null && !entriesAtPred.isEmpty()) continue;

            ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz

            Entry syntheticPred = new Entry();
            syntheticPred.setTopic(topic);
            syntheticPred.setStatus(3);
            syntheticPred.setDateMillisYmd(
                    predDate.atStartOfDay(zoneId)
                            .toInstant().toEpochMilli()
            );

            dayMap.computeIfAbsent(predDate, d -> new ArrayList<>())
                    .add(syntheticPred);
        }

        // --- 5) sorted topic list for the UI ---
        var scheduledDays = schedules.matchingDays(topicMap.keySet(), dateRange);
        var nextScheduleDays = schedules.nextDays(topicMap.keySet(), java.time.ZonedDateTime.now(timeZoneProvider.getZoneId()));
        List<Topic> topicList = new ArrayList<>(topicMap.values());
        var attachmentCounts = attachments.counts(AttachmentOwner.TOPIC, topicMap.keySet());
        var topicTagLists = tags.tagsForTopics(topicMap.keySet());
        if (keepTopicOrder) {
            return new PivotData(dateRange, topicList, pivotMap, topicEntryCount, scheduledDays, nextScheduleDays, attachmentCounts, topicTagLists);
        }

        // 1) Locale nesnesi
        Locale locale = Locale.forLanguageTag(appLocale);

        // 2) Collator: case-insensitive ve aksansız karşılaştırma
        Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.PRIMARY);

        // 3) Listeyi ada göre sıralayıp tekrar set edin
        List<Topic> sortedTopics = topicList.stream()
                .sorted(Comparator.comparing(Topic::getName, collator))
                .collect(Collectors.toList());


        // Önce pinned = 1 olanlar (true/int 1) -> sonra pinned = 0
        // Her iki grubun içinde de name A→Z
        sortedTopics.sort(
                // eğer pinned bir boolean ise:
                Comparator.comparing(Topic::isPinned).reversed()
                       // .thenComparing(Topic::getName)

                /* eğer pinned bir int/Integer ise, şu satırı kullanın:
                Comparator.comparingInt(Topic::getPinned).reversed()
                  .thenComparing(Topic::getName)
                */
        );




        return new PivotData(dateRange, sortedTopics, pivotMap, topicEntryCount, scheduledDays, nextScheduleDays, attachmentCounts, topicTagLists);
    }







    /**
     * dateMillisYmd (13 haneli epoch -> sadece gün) => LocalDate
     * (Uygulama mantığınıza göre timezone vs. ayarlamanız gerekebilir)
     */
    private LocalDate convertMillisToLocalDate(Long dateMillis) {
        if (dateMillis == null) return null;
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz

        return Instant.ofEpochMilli(dateMillis)
                .atZone(zoneId)
                .toLocalDate();
    }


    /**
     *
     * @param session
     * @param model
     * @param reportType
     * @param topicId bu parametre eger yeni bir topic olusturulduysa onu filterDto ya eklemek icin
     *                sadece. Boylece pivot tabloda yeni eklenen topic aninda gorunebiliyor.
     * @return
     */
    @GetMapping("/return")
    public String returnToFilterForm(HttpSession session,
                                     Model model,
                                     @RequestParam(value = "reportType", required = false, defaultValue = "pivot") String reportType,
                                     @RequestParam(value = "topicId", required = false) Long topicId) {
        FilterDto filterDto = (FilterDto) session.getAttribute("currentFilterDto");
        if (filterDto == null) {
            // FilterDto yoksa mecburen sıfırdan sayfa açabilir veya entries'e gidebilirsiniz.
            return "redirect:/entries";
        } else {
            if(topicId != null) {
                List<Long> topicIds = filterDto.getTopicIds();
                topicIds.add(topicId);
                filterDto.setTopicIds(topicIds);
            }

        }

        // Tekrar filtre sonuçlarını oluşturup sayfaya bas
        List<Entry> filteredEntries = filterService.filterEntries(filterDto);
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());
        if(reportType.equals("normal")) {
            model.addAttribute("entries", filteredEntries);  // Normal tablo
        } else if(reportType.equals("pivot")){
            // 3) Pivot Data hazırla
            // seçili tüm topicId’leri DB’den entity olarak yükleyelim
            List<Topic> selectedTopics = topicService.findAllById(filterDto.getTopicIds());

            // PivotData’yı oluştururken selectedTopics’u da geçiyoruz
            PivotData pivotData = buildPivotData(filteredEntries, dateRange, selectedTopics,
                    filterDto.getEntriesThreshold());
            model.addAttribute("pivotData", pivotData);      // Pivot tablo
        }
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Bugünün tarihini modele ekleyelim
        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        LocalDate today = LocalDate.now(zoneId);       // Şu anki tarih ve saat dilimini kullan
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());

        LocalDate startOfWeek = filterService.getStartOfWeek(today, startDay);
        model.addAttribute("startOfWeek", startOfWeek);

        model.addAttribute("today", today);

        model.addAttribute("filterDto", filterDto);
        model.addAttribute("allTopics", topicService.findAll());


        // Tekrar form gösterirseniz, seçili kategori vs. kaybolmasın
        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

        model.addAttribute("allCategories", allCategories);

        model.addAttribute("topicsForSelectedCategory",
                topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));

        model.addAttribute("zoneId", zoneId);

        // we need this to get the "archived" value
        Category selectedCategory = categoryService.findById(filterDto.getCategoryId()).get();
        model.addAttribute("selectedCategory", selectedCategory);

        return "view-tracker/filter-form";
    }



    /**
     * ortak filtre uygulama logic’i
     * Please look at the previousCategory and nextCategory methods first. This method is part of them.
     * If the user clicks on to ◀️cat or cat▶️ form buttons from pivot table tracker page,
     * previousCategory, nextCategory and this method is responsible.
     * @param filterDto
     * @param model
     * @param session
     * @param reportType
     * @return
     */
    private String applyCategoryShiftingFilter(FilterDto filterDto,
                                               Model model,
                                               HttpSession session,
                                               String reportType) {

        // start. We need to get topic ID's and set to filterDto. Because this method is for category shift.
        List<Topic> topicsOfTheCategory = topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId());
        List<Long> topicIds = new ArrayList<>();
        for(Topic topic : topicsOfTheCategory) {
            topicIds.add(topic.getId());
        }
        filterDto.setTopicIds(topicIds);
        // 1) session’a kaydet
        session.setAttribute("currentFilterDto", filterDto);
        // end.



        // 2) filteredEntries
        List<Entry> filtered = filterService.filterEntries(filterDto);

        // 3) dateRange
        List<LocalDate> dateRange = filterService.buildDateRangeList(filterDto.getStartDate(), filterDto.getEndDate());

        // 4) model’e pivot ya da normal tablo
        if ("normal".equals(reportType)) {
            model.addAttribute("entries", filtered);
        } else {

            PivotData pivot = buildPivotData(filtered, dateRange, topicsOfTheCategory,
                    filterDto.getEntriesThreshold());
            model.addAttribute("pivotData", pivot);
        }

        // 5) ortak model attrs
        model.addAttribute("dateFormat", dateDisplay.pattern() + " EEE");
        model.addAttribute("dateFormatTitle", dateDisplay.pattern() + " EEEE");
        // Özellikten gelen değeri DayOfWeek'e dönüştür
        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        LocalDate today = LocalDate.now(timeZoneProvider.getZoneId());
        LocalDate startOfWeek = filterService.getStartOfWeek(today, startDay);
        model.addAttribute("startOfWeek", startOfWeek);

        model.addAttribute("today", today);
        model.addAttribute("filterDto", filterDto);

        List<Category> allCategories = categoryService.findAllByArchivedIsFalseNameAsc();

        model.addAttribute("allCategories", allCategories);

        model.addAttribute("topicsForSelectedCategory",
                topicService.findByCategoryIdOrderByPinnedDescNameAsc(filterDto.getCategoryId()));
        // … gerekirse allTopics vs.

        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz

        model.addAttribute("zoneId", zoneId);


        // we need this to get the "archived" value
        Category selectedCategory = categoryService.findById(filterDto.getCategoryId()).get();
        model.addAttribute("selectedCategory", selectedCategory);

        return "redirect:/entry-filter/return"; // To prevent document expired error https://en.wikipedia.org/wiki/Post/Redirect/Get
        // return "view-tracker/filter-form"; // gives Document Expired error Bu sorunun standart cozumu PRG (Post-Redirect-Get) desenidir.
    }

    /**
     * Shifts categoryID to previous one. If the beginning has come, it starts from the end.
     * @param filterDto
     * @param model
     * @param session
     * @param reportType
     * @return
     */
    @PostMapping("/previousCategory")
    public String previousCategory(@ModelAttribute("filterDto") FilterDto filterDto,
                                   Model model,
                                   HttpSession session,
                                   @RequestParam(value = "reportType", defaultValue = "pivot") String reportType) {

        List<Category> cats = categoryService.findAllByArchivedIsFalseOrderByCategoryGroup_PriorityDescNameAsc();

        int size = cats.size();

        // mevcut indexi bul
        Long current = filterDto.getCategoryId();
        int idx = IntStream.range(0, size)
                .filter(i -> cats.get(i).getId().equals(current))
                .findFirst()
                .orElse(-1);

        // yeni index: eğer null ya da ilkse sona git, değilse idx-1
        int newIdx = (idx <= 0) ? size - 1 : idx - 1;
        filterDto.setCategoryId(cats.get(newIdx).getId());

        CategoryGroup categoryGroup = cats.get(newIdx).getCategoryGroup();
        filterDto.setCategoryGroupId(categoryGroup.getId());

        return applyCategoryShiftingFilter(filterDto, model, session, reportType);
    }

    /**
     * Shifts categoryID to next one. If the end is reached, it starts from the beginning.
     * @param filterDto
     * @param model
     * @param session
     * @param reportType
     * @return
     */
    @PostMapping("/nextCategory")
    public String nextCategory(@ModelAttribute("filterDto") FilterDto filterDto,
                               Model model,
                               HttpSession session,
                               @RequestParam(value = "reportType", defaultValue = "pivot") String reportType) {

        List<Category> cats = categoryService.findAllByArchivedIsFalseOrderByCategoryGroup_PriorityDescNameAsc();

        int size = cats.size();

        Long current = filterDto.getCategoryId();
        int idx = IntStream.range(0, size)
                .filter(i -> cats.get(i).getId().equals(current))
                .findFirst()
                .orElse(-1);

        // yeni index: eğer null ya da son ise başa git, değilse idx+1
        int newIdx = (idx < 0 || idx == size - 1) ? 0 : idx + 1;
        filterDto.setCategoryId(cats.get(newIdx).getId());

        CategoryGroup categoryGroup = cats.get(newIdx).getCategoryGroup();
        filterDto.setCategoryGroupId(categoryGroup.getId());

        return applyCategoryShiftingFilter(filterDto, model, session, reportType);
    }
}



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
package com.turkerozturk.dtt.controller.web;

import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;


import com.turkerozturk.dtt.component.MarkdownService;
import com.turkerozturk.dtt.dto.notefieldstructures.NoteFieldStructure;
import com.turkerozturk.dtt.dto.notefieldstructures.ParserFactory;
import com.turkerozturk.dtt.dto.statistics.OverallStatisticsDTO;
import com.turkerozturk.dtt.dto.statistics.StreaksDTO;
import com.turkerozturk.dtt.dto.statistics.SuccessStatisticsDTO;
import com.turkerozturk.dtt.dto.statistics.WeeklyViewDTO;
import com.turkerozturk.dtt.entity.*;
import com.turkerozturk.dtt.helper.OccurrenceParser;
import com.turkerozturk.dtt.helper.SuccessAnalyzer;
import com.turkerozturk.dtt.repository.CategoryGroupRepository;
import com.turkerozturk.dtt.service.CategoryService;
import com.turkerozturk.dtt.service.CategoryProfileService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.annotation.Transactional;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.dto.Streak;
import com.turkerozturk.dtt.dto.TopicDto;
import com.turkerozturk.dtt.dto.TopicEntrySummaryDTO;
import com.turkerozturk.dtt.helper.DateUtils;
import com.turkerozturk.dtt.repository.CategoryRepository;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.EntryService;
import com.turkerozturk.dtt.service.EntryBrowseSearch;
import org.springframework.web.util.UriComponentsBuilder;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import com.turkerozturk.dtt.service.EntryEventService;
import com.turkerozturk.dtt.service.EntryContexts;
import com.turkerozturk.dtt.followup.EntryFollowups;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.FilterService;
import com.turkerozturk.dtt.service.TopicService;

import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;


@Controller
@RequestMapping("/entries")
public class EntryController {


    private final AppTimeZoneProvider timeZoneProvider;
    private final EntryRepository entryRepository;

    private final FilterService filterService;

    private final EntryService entryService;

    private final TopicService topicService;

    private final CategoryRepository categoryRepository;
    private final CategoryGroupRepository categoryGroupRepository;

    private final CategoryService categoryService;
    private final CategoryProfileService profileService;


    private final MarkdownService markdownService;
    private final EntryEventService entryEvents;
    private final EntryContexts contexts;
    private final EntryFollowups followups;
    private final EntryTimeMove timeMove;
    private final AttachmentStorage attachments;
    private final EntryBrowseSearch browseSearch;

    @Value("${week.start.day:MONDAY}")
    private String startDayOfWeek;


    public EntryController(AppTimeZoneProvider timeZoneProvider, EntryRepository entryRepository, FilterService entryService, EntryService entryService1, TopicService topicService, CategoryRepository categoryRepository, CategoryGroupRepository categoryGroupRepository, CategoryService categoryService, MarkdownService markdownService,
                           CategoryProfileService profileService, EntryEventService entryEvents, EntryFollowups followups, EntryTimeMove timeMove, AttachmentStorage attachments, EntryBrowseSearch browseSearch,
                           EntryContexts contexts) {
        this.contexts = contexts;
        this.timeZoneProvider = timeZoneProvider;
        this.entryRepository = entryRepository;
        this.filterService = entryService;
        this.entryService = entryService1;
        this.topicService = topicService;
        this.categoryRepository = categoryRepository;
        this.categoryGroupRepository = categoryGroupRepository;
        this.categoryService = categoryService;
        this.profileService = profileService;
        this.markdownService = markdownService;
        this.entryEvents = entryEvents;
        this.followups = followups;
        this.timeMove = timeMove;
        this.attachments = attachments;
        this.browseSearch = browseSearch;
    }

    @GetMapping
    public String listEntries(
            @RequestParam(required = false) Long topicId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageNumber,
            @RequestParam(defaultValue = "100") int size,
            @ModelAttribute("searchCriteria") EntryBrowseSearch.Criteria criteria,
            Model model) {

        criteria.validate();
        Topic topic = topicId == null ? null : topicService.getTopicById(topicId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        size = Math.max(1, Math.min(200, size));
        var activeProfile = profileService.getActiveProfile().orElse(null);
        Long profileId = activeProfile == null ? null : activeProfile.getId();
        model.addAttribute("topicId", topicId);
        var blogUrl = UriComponentsBuilder.fromPath("/entry-results/page")
                .queryParamIfPresent("topicId", Optional.ofNullable(topicId));
        model.addAttribute("blogPath", criteria.appendTo(blogUrl).build(true).toUriString());
        if (activeProfile != null) {
            model.addAttribute("activeCategoryProfileName", activeProfile.getName());
            if (topic != null && activeProfile.getCategories().stream()
                    .noneMatch(category -> category.getId().equals(topic.getCategory().getId()))) {
                model.addAttribute("topicOutsideProfile", true);
                model.addAttribute("entriesPage", Page.empty(PageRequest.of(0, size)));
                return "entries/entry-list";
            }
        }

        if (pageNumber != null) {
            page = Math.max(1, pageNumber) - 1;
        } else if (page == null && !criteria.active()) {
            ZoneId zone = timeZoneProvider.getZoneId();
            long tomorrow = LocalDate.now(zone).plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            long futureEntries = profileId != null
                    ? entryRepository.countProfileEntries(topicId, profileId, tomorrow)
                    : topicId == null ? entryRepository.countEntriesWithDateGreaterThanEqual(tomorrow)
                    : entryRepository.countEntriesWithDateGreaterThanEqualAndTopicId(tomorrow, topicId);
            page = (int) Math.min(Integer.MAX_VALUE, futureEntries / size);
        }

        page = page == null ? 0 : Math.max(0, page);
        Page<Entry> entriesPage;
        if (criteria.active()) {
            entriesPage = browseSearch.search(new EntryBrowseSearch.Scope(topicId, null, null, profileId, List.of()),
                    criteria, PageRequest.of(page, size));
        } else {
            int largestQueryablePage = Integer.MAX_VALUE / size;
            if (page > largestQueryablePage) {
                long entryCount = profileId != null ? entryRepository.countProfileEntries(topicId, profileId, null)
                        : topicId == null ? entryRepository.count() : entryRepository.countByTopicId(topicId);
                page = (int) Math.min(largestQueryablePage, Math.max(0, (entryCount - 1) / size));
            }
            entriesPage = loadEntriesPage(topicId, profileId, PageRequest.of(page, size));
            int lastPage = Math.max(0, entriesPage.getTotalPages() - 1);
            if (entriesPage.getNumber() > lastPage) {
                entriesPage = loadEntriesPage(topicId, profileId, PageRequest.of(lastPage, size));
            }
        }
        int current = entriesPage.getNumber();
        model.addAttribute("entryResultsPath", criteria.listPath(topicId, current, size));
        model.addAttribute("entryPreviousPath", entriesPage.hasPrevious() ? criteria.listPath(topicId, current - 1, size) : null);
        model.addAttribute("entryNextPath", entriesPage.hasNext() ? criteria.listPath(topicId, current + 1, size) : null);
        model.addAttribute("entriesPage", entriesPage);
        model.addAttribute("relatedEntryIds", entryEvents.withRelatedEntries(entriesPage.getContent().stream()
                .map(Entry::getId).toList()));
        model.addAttribute("topic", topic);
        if (topic != null) {
            model.addAttribute("topicDescriptionAsHtml", convertUrlsToLinksSafe(topic.getDescription()));
        }
        return "entries/entry-list";
    }

    private Page<Entry> loadEntriesPage(Long topicId, Long profileId, Pageable pageable) {
        if (profileId != null) {
            return entryRepository.findProfileEntries(topicId, profileId, pageable);
        }
        return topicId == null
                ? entryRepository.findAllByOrderByDateMillisYmdDescIdDesc(pageable)
                : entryRepository.findByTopicIdOrderByDateMillisYmdDescIdDesc(topicId, pageable);
    }

    public LocalDate getEndOfWeek(LocalDate date, DayOfWeek startDayOfWeek) {
        int startOrdinal = startDayOfWeek.getValue();
        int endOrdinal = (startOrdinal + 6) % 7;
        DayOfWeek endDayOfWeek = DayOfWeek.of(endOrdinal == 0 ? 7 : endOrdinal);
        return date.with(TemporalAdjusters.nextOrSame(endDayOfWeek));
    }

    @GetMapping("weekly-calendar")
    public String listEntriesWeekView(
            HttpServletRequest request,
            @RequestParam(name = "topicId", required = false) Long topicId,
            @RequestParam(required = false) String startDateString,
            @RequestParam(required = false) String endDateString,
            @RequestParam(required = false, defaultValue = "false") boolean fragment, // aymi html dosyasini hem htmx ile hem de dogrudan cagirdigimizda ayirdedici olmasi icin.
            @RequestParam(defaultValue = "0") int period,
            @RequestParam(defaultValue = "false") boolean tableOnly,
            Model model) {

        Topic topic = topicId == null ? null : topicService.getByIdOrNull(topicId);
        if (topic == null) {
            if (tableOnly) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            return "entries/entry-list-weekly-calendar-empty";
        }

        int totalDays = 364;
        model.addAttribute("totalDays", totalDays);

        // bunu chartlar icin yaptim. Ileride sablonlari mobil ve masaustu icin duzenleyince gerek kalmayabilir.
        String userAgent = request.getHeader("User-Agent");
        boolean isMobile = userAgent != null && userAgent.toLowerCase().matches(".*(mobile|android|iphone|ipad).*");
        model.addAttribute("isMobile", isMobile);


        ZoneId zoneId = timeZoneProvider.getZoneId();
        DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd");

        LocalDate today = LocalDate.now(zoneId);
        model.addAttribute("today", today);


        LocalDate endDate = (endDateString != null && !endDateString.isBlank())
                ? LocalDate.parse(endDateString, formatter)
                : today; // Since no end date is specified, it is determined as today's date.
        model.addAttribute("finishDate", endDate);


        LocalDate startDate = (startDateString != null && !startDateString.isBlank())
                ? LocalDate.parse(startDateString, formatter)
                : endDate.minusDays(totalDays); // Since the start date is not specified, it is determined by
                                                // subtracting a fixed number of days from the end date.
        model.addAttribute("beginDate", startDate);


        long periodDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        LocalDate earliestDate = LocalDate.of(1, 1, 1);
        if (periodDays <= 0 || period < 0 || startDate.isBefore(earliestDate) || endDate.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        long offset = periodDays * period;
        long availableDays = ChronoUnit.DAYS.between(earliestDate, startDate);
        if (offset > availableDays) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        LocalDate calendarStart = startDate.minusDays(offset);
        LocalDate calendarEnd = endDate.minusDays(offset);
        long startDateMillis = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli();
        long endDateMillis = endDate.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<Entry> calendarEntries = entryService.findByTopicIdAndDateInterval(topicId,
                calendarStart.atStartOfDay(zoneId).toInstant().toEpochMilli(),
                calendarEnd.atStartOfDay(zoneId).toInstant().toEpochMilli());

        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());
        populateWeeklyCalendarTable(model, calendarEntries, calendarStart, calendarEnd, startDay, zoneId);
        model.addAttribute("topic", topic);
        model.addAttribute("period", period);
        model.addAttribute("hasOlderCalendarPeriod", offset + periodDays <= availableDays);
        model.addAttribute("weeklyCalendarEmbedded", fragment);
        if (tableOnly) {
            return "entries/entry-list-weekly-calendar :: calendarTable";
        }

        // Statistics and charts continue to use the page's original date range.
        List<Entry> entries = period == 0 ? calendarEntries
                : entryService.findByTopicIdAndDateInterval(topicId, startDateMillis, endDateMillis);
        model.addAttribute("hasWeeklyEntries", !entries.isEmpty());
        String view = fragment ? "entries/entry-list-weekly-calendar :: content" : "entries/entry-list-weekly-calendar";
        if (entries.isEmpty()) {
            return view;
        }
        for (Entry entry : entries) {
            if (entry.getStatus() == 1) {
                model.addAttribute("oldestDoneDate", Instant.ofEpochMilli(entry.getDateMillisYmd()).atZone(zoneId).toLocalDate());
                break;
            }
        }
        model.addAttribute("todayDateDayName", today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
        LocalDate startDateAlignedToWeek = filterService.getStartOfWeek(startDate, startDay);
        Map<LocalDate, Entry> entryMap = weeklyCalendarEntriesByDate(entries, zoneId);

        String descriptionHtml = markdownService.render(topic.getDescription());
        topic.setDescriptionAsHtml(descriptionHtml);

        Long topicBaseDateMillis = null;
        LocalDate topicBaseDate = null;
        //LocalDate topicEndDateAlignedToWeek = null;
        //LocalDate topicBaseDateAlignedToWeek = null;
        if (topic.getBaseDateMillisYmd() != null) { // TODO ve basedate arrayde yoksa, cok eskiyse veya todayden veya enddatedan yeniyse olmayacak sekilde kural koy.
            topicBaseDateMillis = topic.getBaseDateMillisYmd();
            topicBaseDate = topic.getBaseDate();
            //topicBaseDateAlignedToWeek = filterService.getStartOfWeek(topic.getBaseDate(), startDay);
        } else {
            topicBaseDateMillis = startDateMillis;
            topicBaseDate = startDate;
            //topicBaseDateAlignedToWeek = startDateAlignedToWeek;
        }

        Long topicEndDateMillis = null;
        LocalDate topicEndDate = null;
        if (topic.getEndDateMillisYmd() != null) { // TODO ve enddate arrayde yoksa, cok eskiyse veya basedateten eskiyse veya bugunden yeniyse olmayacak sekilde kural koy.
            topicEndDateMillis = topic.getEndDateMillisYmd();
            topicEndDate = topic.getEndDate();
            //topicEndDateAlignedToWeek = getEndOfWeek(topic.getEndDate(), startDay);
        } else {
            topicEndDateMillis = endDateMillis;
            topicEndDate = endDate;
            //topicEndDateAlignedToWeek = endDateAlignedToWeek;
        }

        // ONEMLI: varsa topicdeki base ve enddate tarih araligina gore daha kisitli veri getirir.
        // Yani 365 gunluk entries in alt kumesi veya aynisi olabilir.
        List<Entry> manualEntries = entryService.findByTopicIdAndDateInterval(topicId, topicBaseDateMillis, topicEndDateMillis);

        // Kisitli tarih araligindaki Entry'leri tarihiyle eşle
        Map<LocalDate, Entry> manualEntryMap = weeklyCalendarEntriesByDate(manualEntries, zoneId);
        List<LocalDate> manualDateRange = filterService.buildDateRangeList(topicBaseDate, topicEndDate);
        WeeklyViewDTO manualWeeklyViewDTO = calculateCalendarRows(manualEntryMap, manualDateRange, topicBaseDate, topicEndDate, zoneId);
        List<Map<LocalDate, Entry>> manualWeeklyMaps = manualWeeklyViewDTO.getWeeklyMaps();

        // basla bu kisim entry.note lerin topic.dataClassName'da yazan sinif adina gore parse edilmesi

        // The critical difference is that isBlank() returns true for whitespace characters, like some escape sequences.
        // On the other hand, isEmpty() only returns true when the String doesn’t contain any character.
        if(topic.getDataClassName() != null && !topic.getDataClassName().isBlank()) {
            NoteFieldStructure customParserClass = ParserFactory.create(topic.getDataClassName());


            customParserClass.setCustomDaysCounter(manualDateRange.size()); //turkerozturkk
            customParserClass.parseRawData(manualEntries);

            model.addAttribute("parserReport", customParserClass.getReport());
            model.addAttribute("parsedDataAsJSON", customParserClass.getParsedDataAsJSON());

            //System.out.println(parser.getParsedDataAsJSON());
        }

        // bitti bu kisim entry.note lerin topic.dataClassName'da yazan sinif adina gore parse edilmesi


        // basla bu kisim patternSuccessRate ile ilgili

        OccurrenceParser occurrenceParser = new OccurrenceParser();

        occurrenceParser.parse(topic.getIntervalRule());
        //System.out.println(topic.getIntervalRule());

        //successStatisticsDTO.setIntervalLength(occurrenceParser.getPartitionLength());

        SuccessStatisticsDTO successStatisticsDTO = calculateSuccessStatistics( topic,
                entryMap,
                entries,
                endDate,
                startDateAlignedToWeek,
                occurrenceParser);
        model.addAttribute("patternSuccessRate", successStatisticsDTO.getPatternSuccessRate());
        model.addAttribute("patternSuccessText", successStatisticsDTO.getPatternSuccessText());
        model.addAttribute("patternFillText", successStatisticsDTO.getPatternFillText());
        model.addAttribute("patternDebugResult", successStatisticsDTO.getDebugResult());



        // basla istatistik

        List<Integer> status0 = new ArrayList<>();
        List<Integer> status1 = new ArrayList<>();
        List<Integer> status2 = new ArrayList<>();
        int totalStatus0 = 0, totalStatus1 = 0, totalStatus2 = 0;

        for (Map<LocalDate, Entry> map : manualWeeklyMaps) {
            int count0 = 0;
            int count1 = 0;
            int count2 = 0;

            for (Entry entry : map.values()) {
                if (entry != null) {
                    switch (entry.getStatus()) {
                        case 0:
                            count0++;
                            totalStatus0++;
                            break;
                        case 1:
                            count1++;
                            totalStatus1++;
                            break;
                        case 2:
                            count2++;
                            totalStatus2++;
                            break;
                    }
                }
            }

            status0.add(count0);
            status1.add(count1);
            status2.add(count2);
        }

        List<DayOfWeek> dayOfWeeks = manualWeeklyViewDTO.getDayOfWeeks();
        List<String> dayNamesShort = new ArrayList<>();
        List<String> dayNamesLong = new ArrayList<>();

        for (int z = 0; z < status1.size(); z++) {
            dayNamesShort.add(dayOfWeeks.get(z).getDisplayName(TextStyle.SHORT, Locale.ENGLISH));
            dayNamesLong.add(dayOfWeeks.get(z).getDisplayName(TextStyle.FULL, Locale.ENGLISH));

        }
        model.addAttribute("dayNamesShort", dayNamesShort);
        model.addAttribute("dayNamesLong", dayNamesLong);

        /*
        for (int z = 0; z < status1.size(); z++) {
            System.out.println(status1.get(z) + " " + dayNamesShort.get(z));
        }
        */

        model.addAttribute("status0", status0);
        model.addAttribute("status1", status1);
        model.addAttribute("status2", status2);
        model.addAttribute("totalStatus0", totalStatus0);
        model.addAttribute("totalStatus1", totalStatus1);
        model.addAttribute("totalStatus2", totalStatus2);


        // bitti istatistik


        // BASLA - istatistik - streak



        List<Integer> matchResults = successStatisticsDTO.getMatchResult();
        int intervalLength = successStatisticsDTO.getIntervalLength();

        // TODO dateRange ve totalDays artık manualEntries ve manual EntryMap dikkate alınarak hesaplamali asagida:
        Long firstDoneEntryDateMillisYmd1 = entries.stream()
                .filter(e -> e.getStatus() == 1)
                .map(Entry::getDateMillisYmd)
                .min(Long::compareTo)
                .orElse(null);
        // firstDoneEntryDateMillisYmd1 null olabiliyor, eger status 0(gri) veya 2(kirmizi) entry varsa fakat 1(yesil)
        // entry yoksa hata vermemesi icin asagidaki kodlari blok icine aliyoruz. Boylece weekly calendar sayfasi
        // hatasiz gorunuyor, icindeki istatistik sablonlari gorunuyor ama veri olmadan ve hatasiz bos gorunuyor.
        if(firstDoneEntryDateMillisYmd1 != null) {
            LocalDate firstDoneEntryDate1 = Instant
                    .ofEpochMilli(firstDoneEntryDateMillisYmd1)
                    .atZone(AppTimeZoneProvider.getZone())
                    .toLocalDate();

            if (topic.getBaseDateMillisYmd() == null) {
                topicBaseDate = firstDoneEntryDate1;
            }


            StreaksDTO streaksDTO = calculateStreaks(topicBaseDate, matchResults, intervalLength, zoneId);
            //StreaksDTO streaksDTO = calculateStreaks ( manualEntryMap,  manualDateRange, manualEntryMap.size());
            model.addAttribute("newestStreak", streaksDTO.getNewestStreak());
            model.addAttribute("uniqueTopStreaks", streaksDTO.getUniqueTopStreaks());
            model.addAttribute("streakCounters", streaksDTO.getStreakCounters());
            model.addAttribute("streakTotalDays", manualDateRange.size());
            model.addAttribute("allStreaks", streaksDTO.getAllStreaks());


            // BITTI - istatistik - streak


            // BASLA simdi de baska istatistikler olusturmaya çalışalım.

            OverallStatisticsDTO overallStatisticsDTO = calculateOverallStatistics(entries, topic, zoneId);

            model.addAttribute("daysSinceFirstDoneEntry", overallStatisticsDTO.getDaysSinceFirstDoneEntry());
            model.addAttribute("daysSinceFirstDoneEntryToPrediction", overallStatisticsDTO.getDaysSinceFirstDoneEntryToPrediction());
            model.addAttribute("numberOfDaysToBeConsidered", overallStatisticsDTO.getNumberOfDaysToBeConsidered());
            model.addAttribute("doneDayCount", overallStatisticsDTO.getDoneDayCount());
            model.addAttribute("emptyDayCount", overallStatisticsDTO.getEmptyDayCount());
            model.addAttribute("averageDoneInterval", overallStatisticsDTO.getAverageDoneInterval());
            model.addAttribute("successRate", overallStatisticsDTO.getSuccessRate());
            model.addAttribute("realAverage", overallStatisticsDTO.getRealAverage());
            model.addAttribute("realSuccessRate", overallStatisticsDTO.getRealSuccessRate());


            model.addAttribute("intervals", overallStatisticsDTO.getIntervals());
            model.addAttribute("mean", overallStatisticsDTO.getMean());
            model.addAttribute("std", overallStatisticsDTO.getStd());
            model.addAttribute("successRate2", overallStatisticsDTO.getSuccessRate2());
            model.addAttribute("trendSlope", overallStatisticsDTO.getTrendSlope());
            model.addAttribute("trendStatus", overallStatisticsDTO.getTrendStatus());

        }
        // BITTI simdi de baska istatistikler olusturmaya çalışalım.


        model.addAttribute("zoneId", zoneId);

        return view;
    }

    private void populateWeeklyCalendarTable(Model model, List<Entry> entries, LocalDate start, LocalDate end,
                                             DayOfWeek startDay, ZoneId zoneId) {
        List<LocalDate> dates = filterService.buildDateRangeList(
                filterService.getStartOfWeek(start, startDay), getEndOfWeek(end, startDay));
        WeeklyViewDTO grid = calculateCalendarRows(weeklyCalendarEntriesByDate(entries, zoneId), dates, start, end, zoneId);
        List<String> dayNames = new ArrayList<>();
        for (int i = 0; i < 7; i++) {
            dayNames.add(startDay.plus(i).getDisplayName(TextStyle.FULL, Locale.ENGLISH));
        }
        List<Integer> weekNumbers = new ArrayList<>();
        for (int i = grid.getTop1ColumnDates().size(); i > 0; i--) {
            weekNumbers.add(i);
        }
        model.addAttribute("calendarStart", start);
        model.addAttribute("calendarEnd", end);
        model.addAttribute("calendarHasEntries", !entries.isEmpty());
        model.addAttribute("dayNames", dayNames);
        model.addAttribute("startDateDayName", start.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
        model.addAttribute("calendarEndDayName", end.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH));
        model.addAttribute("weekNumbers", weekNumbers);
        model.addAttribute("top1ColumnDates", grid.getTop1ColumnDates());
        model.addAttribute("top2ColumnDates", grid.getTop2ColumnDates());
        model.addAttribute("top3ColumnDates", grid.getTop3ColumnDates());
        model.addAttribute("bottom1ColumnDates", grid.getBottom1ColumnDates());
        model.addAttribute("bottom2ColumnDates", grid.getBottom2ColumnDates());
        model.addAttribute("bottom3ColumnDates", grid.getBottom3ColumnDates());
        model.addAttribute("weeklyMaps", grid.getWeeklyMaps());
    }

    private Map<LocalDate, Entry> weeklyCalendarEntriesByDate(List<Entry> entries, ZoneId zoneId) {
        return entries.stream().collect(Collectors.toMap(
                entry -> Instant.ofEpochMilli(entry.getDateMillisYmd()).atZone(zoneId).toLocalDate(),
                Function.identity(), (first, second) -> first));
    }




    private OverallStatisticsDTO calculateOverallStatistics(List<Entry> entries, Topic topic, ZoneId zoneId) {

        OverallStatisticsDTO overallStatisticsDTO = new OverallStatisticsDTO();

        Long firstDoneEntryDateMillisYmd = entries.stream()
                .filter(e -> e.getStatus() == 1)
                .map(Entry::getDateMillisYmd)
                .min(Long::compareTo)
                .orElse(null);

        if(firstDoneEntryDateMillisYmd != null) {
            LocalDate firstDoneEntryDate = Instant
                    .ofEpochMilli(firstDoneEntryDateMillisYmd)
                    .atZone(AppTimeZoneProvider.getZone())
                    .toLocalDate();

            long daysSinceFirstDoneEntry = ChronoUnit.DAYS.between(firstDoneEntryDate, LocalDate.now());
            //model.addAttribute("daysSinceFirstDoneEntry", daysSinceFirstDoneEntry);
            overallStatisticsDTO.setDaysSinceFirstDoneEntry(daysSinceFirstDoneEntry);

            long numberOfDaysToBeConsidered = daysSinceFirstDoneEntry; // bizim icin bu sayac onemli, tahmin hesaplamalarinda.
            if(topic.getPredictionDate() != null) {
                long daysSinceFirstDoneEntryToPrediction = ChronoUnit.DAYS.between(firstDoneEntryDate, topic.getPredictionDate());
                //model.addAttribute("daysSinceFirstDoneEntryToPrediction", daysSinceFirstDoneEntryToPrediction);
                overallStatisticsDTO.setDaysSinceFirstDoneEntryToPrediction(daysSinceFirstDoneEntryToPrediction);
                // ust limit olarak bugunun veya gelecekteki predictionun tarihini aliyoruz, gecmiz predictionu almiyoruz cunku artik bugun gelmis.
                numberOfDaysToBeConsidered = Math.max(daysSinceFirstDoneEntry, daysSinceFirstDoneEntryToPrediction);

            }
            //model.addAttribute("numberOfDaysToBeConsidered", numberOfDaysToBeConsidered);
            overallStatisticsDTO.setNumberOfDaysToBeConsidered(numberOfDaysToBeConsidered);

            Set<Long> filledDates = entries.stream()
                    .filter(e -> e.getStatus() == 1)
                    .map(Entry::getDateMillisYmd)
                    .collect(Collectors.toSet());

            // long totalDays = ChronoUnit.DAYS.between(firstEntryDate, LocalDate.now()) + 1;
            long doneDayCount = filledDates.size();
            long emptyDayCount = daysSinceFirstDoneEntry - doneDayCount;
            //model.addAttribute("doneDayCount", doneDayCount);
            overallStatisticsDTO.setDoneDayCount(doneDayCount);
            //model.addAttribute("emptyDayCount", emptyDayCount);
            overallStatisticsDTO.setEmptyDayCount(emptyDayCount);

            double averageDoneInterval = (double) numberOfDaysToBeConsidered / doneDayCount;
            //model.addAttribute("averageDoneInterval", averageDoneInterval);
            overallStatisticsDTO.setAverageDoneInterval(averageDoneInterval);



            if(topic.getSomeTimeLater() != null && topic.getSomeTimeLater() > 0) {
                double successRate = (topic.getSomeTimeLater() / averageDoneInterval) * 100;
                //model.addAttribute("successRate", successRate);
                overallStatisticsDTO.setSuccessRate(successRate);
            }


            //  DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMdd");


            List<LocalDate> filledDatesSorted = entries.stream()
                    .filter(e -> e.getStatus() == 1)
                    .map(e -> Instant.ofEpochMilli(e.getDateMillisYmd())
                            .atZone(zoneId)
                            .toLocalDate())
                    .sorted()
                    .collect(Collectors.toList());

            List<Long> intervals = new ArrayList<>();
            for (int k = 1; k < filledDatesSorted.size(); k++) {
                long diff = ChronoUnit.DAYS.between(filledDatesSorted.get(k - 1), filledDatesSorted.get(k));
                intervals.add(diff);
            }

            StringBuilder sb = new StringBuilder();
            for (Long l : intervals) {
                sb.append(l + ", ");
            }
            //System.out.println(sb.toString() + "\n\n");

            double realAverage = intervals.stream()
                    .mapToLong(Long::longValue)
                    .average()
                    .orElse(0);


            //model.addAttribute("realAverage", realAverage);
            overallStatisticsDTO.setRealAverage(realAverage);

            if(topic.getSomeTimeLater() != null && topic.getSomeTimeLater() > 0) {
                double realSuccessRate = (topic.getSomeTimeLater() / realAverage) * 100;
                //model.addAttribute("realSuccessRate", realSuccessRate);
                overallStatisticsDTO.setRealSuccessRate(realSuccessRate);
            }



            // basla -------------------------------------

            //     double target = topic.getSomeTimeLater();

            // Ortalama
            double mean = intervals.stream()
                    .mapToDouble(Long::doubleValue)
                    .average()
                    .orElse(0.0);

            // Standart sapma
            double std = Math.sqrt(intervals.stream()
                    .mapToDouble(iiii -> Math.pow(iiii - mean, 2))
                    .average()
                    .orElse(0.0));

            // Başarı oranı: 4 <= i <= 6
            long successCount = intervals.stream()
                    .filter(jjjj -> jjjj >= 4 && jjjj <= 6)
                    .count();
            double successRate2 = (double) successCount / intervals.size() * 100;

            // Trend eğimi (basit doğrusal regresyon)
            int n = intervals.size();
            double sumX = 0, sumY = 0, sumXY = 0, sumX2 = 0;

            for (int inte = 0; inte < n; inte++) {
                double x = inte;
                double y = intervals.get(inte);
                sumX += x;
                sumY += y;
                sumXY += x * y;
                sumX2 += x * x;
            }

            double trendSlope = (n * sumXY - sumX * sumY) / (n * sumX2 - sumX * sumX);
            String trendStatus = (trendSlope < -0.1) ? "OLUMLU"
                    : (trendSlope > 0.1) ? "OLUMSUZ"
                    : "DURAĞAN";

            // Thymeleaf'e aktar
            //model.addAttribute("intervals", intervals);
            //model.addAttribute("mean", mean);
            //model.addAttribute("std", std);
            //model.addAttribute("successRate2", successRate2);
            //model.addAttribute("trendSlope", trendSlope);
            //model.addAttribute("trendStatus", trendStatus);
            overallStatisticsDTO.setIntervals(intervals);
            overallStatisticsDTO.setMean(mean);
            overallStatisticsDTO.setStd(std);
            overallStatisticsDTO.setSuccessRate2(successRate2);
            overallStatisticsDTO.setTrendSlope(trendSlope);
            overallStatisticsDTO.setTrendStatus(trendStatus);
            // bitti --------------------------------------------






        }

        return overallStatisticsDTO;

    }

    //        int totalDays = (int) ChronoUnit.DAYS.between(baseDate, endDate) + 1;
//        System.out.println("intervalStarts.size(): " + intervalStarts.size());

    // intervallere gore hesap yapabilen yeni streak metodu
    private StreaksDTO calculateStreaks(LocalDate baseDate, List<Integer> intervalResults, int intervalLength, ZoneId zoneId) {
        StreaksDTO streaksDTO = new StreaksDTO();
        List<Streak> streaks = new ArrayList<>();

        // 1️⃣ Interval tarihlerini üret
        List<LocalDate> intervalStarts = new ArrayList<>();
        LocalDate current = baseDate;
        for (int i = 0; i < intervalResults.size(); i++) {
            intervalStarts.add(current);
            //System.out.println(i + ": " + current);

            current = current.plusDays(intervalLength);
        }

        int debugCounter = 1;
        int streakLength;
        List<String> debugList = new ArrayList<>();
        // 2️⃣ Ardışık 1'lerden streak listesi oluştur
        int streakStartIdx = -1;
        for (int i = 0; i < intervalResults.size(); i++) {
            if (intervalResults.get(i) == 1) {
                if (streakStartIdx == -1) {
                    streakStartIdx = i; // streak başlangıcı
                }
            } else {
                if (streakStartIdx != -1) {
                    // streak bitti
                    //basla BLOK
                    LocalDate streakStartDate = intervalStarts.get(streakStartIdx);
                    LocalDate streakEndDate = intervalStarts.get(i - 1).plusDays(intervalLength - 1);
                    streakLength = (int) ( ChronoUnit.DAYS.between(streakStartDate, streakEndDate) + 1 ) / intervalLength;

                    Streak streak = new Streak(streakStartDate,
                            streakEndDate,
                            intervalLength);
                    streaks.add(streak);
                    debugList.add(debugCounter + ". " + streakStartDate + " streakLength: " + streakLength + " " + streakEndDate + " intervalLength: " + intervalLength);
                    debugCounter++;
                    // bitti BLOK
                    streakStartIdx = -1;
                }
            }
        }

        // Listenin sonunda streak bitmemişse (yani sonu 1 ile bitiyorsa) ekle
        if (streakStartIdx != -1) {
            LocalDate streakStartDate = intervalStarts.get(streakStartIdx);
            LocalDate streakEndDate = intervalStarts.get(intervalResults.size() - 1).plusDays(intervalLength - 1);
            streakLength = (int) (ChronoUnit.DAYS.between(streakStartDate, streakEndDate) + 1) / intervalLength;

            Streak streak = new Streak(streakStartDate,
                    streakEndDate,
                    intervalLength);
            streaks.add(streak);
            debugList.add(debugCounter + ". " + streakStartDate + " streakLength: " + streakLength + " " + streakEndDate + " intervalLength: " + intervalLength);
        }


        //System.out.println("streaks.size(): " + streaks.size());
        /*
        for(String s: debugList) {
            System.out.println(s);
        }
        */
       // System.out.println("streaks2.size(): " + streaks.size());

        if (streaks.isEmpty()) {
            streaksDTO.setNewestStreak(null);
            streaksDTO.setUniqueTopStreaks(Collections.emptyList());
            streaksDTO.setStreakCounters(Collections.emptyList());
            return streaksDTO;
        }

        // 3️⃣ newestStreak: bitiş tarihi en yeni olan
        Streak newestStreak = streaks.stream()
                .max(Comparator.comparing(Streak::getEndDate))
                .orElse(null);
       // System.out.println("\n\n -----------------------------");
       // System.out.println(newestStreak.getIntervalCount());
       // System.out.println(newestStreak.getStartDate());
       // System.out.println(newestStreak.getEndDate());
        streaksDTO.setNewestStreak(newestStreak);

        // 4️⃣ uniqueTopStreaks ve streakCounters
        // önce uzunluk -> tüm streakler map'i
        Map<Integer, List<Streak>> groupedByLength = streaks.stream()
                .collect(Collectors.groupingBy(Streak::getStreakLength));

        // her uzunluktan en yeni olanı seç
        List<Streak> uniqueTopStreaks = groupedByLength.values().stream()
                .map(list -> list.stream()
                        .max(Comparator.comparing(Streak::getEndDate))
                        .orElse(null))
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        // sıralama: newest streak en başta, sonra tarihe göre
        uniqueTopStreaks.sort(Comparator.comparing(Streak::getEndDate).reversed());

        // counter listesi (paralel sıra)
        List<Integer> streakCounters = uniqueTopStreaks.stream()
                .map(s -> groupedByLength.get(s.getStreakLength()).size())
                .collect(Collectors.toList());

        streaksDTO.setUniqueTopStreaks(uniqueTopStreaks);
        streaksDTO.setStreakCounters(streakCounters);

        StringBuilder sb = new StringBuilder();
        for(int i = 0; i < streakCounters.size(); i++) {
            sb.append(streakCounters.get(i));
            sb.append("\t");
            sb.append(uniqueTopStreaks.get(i).getStreakLength());
            sb.append("\n");
        }
       // System.out.println(sb);

        return streaksDTO;
    }





        // ardisik gunleri hesaplayan eski streak hesabi metodu.
    /*
        private StreaksDTO calculateStreaks (Map<LocalDate, Entry> entryMap, List<LocalDate> dateRange, int totalDays) {

        StreaksDTO streaksDTO = new StreaksDTO();

        List<Streak> streaks = new ArrayList<>();
        Streak currentStreak = null;
        for (LocalDate date : dateRange) {
            Entry entry = entryMap.get(date);

            if (entry != null && entry.getStatus() == 1) {
                // Geçerli ve status=1 entry varsa streak başlat ya da devam et
                if (currentStreak == null) {
                    currentStreak = new Streak(date, date, totalDays);
                } else {
                    currentStreak = new Streak(currentStreak.getStartDate(), date, totalDays);
                }
            } else {
                // Entry yok ya da status != 1 → streak biter
                if (currentStreak != null) {
                    streaks.add(currentStreak);
                    currentStreak = null;
                }
                // ❌ break yok, döngü devam eder
            }
        }
        // Loop sonunda aktif bir streak kaldıysa ekle
        if (currentStreak != null) {
            streaks.add(currentStreak);
        }

        // statistic: only last streak
        if(!streaks.isEmpty()) {
            Streak newestStreak = streaks.get(streaks.size()-1);
            streaksDTO.setNewestStreak(newestStreak);
        }

        // select top 10 streaks
        List<Streak> topStreaks = streaks.stream()
                .sorted(Comparator.comparingLong(Streak::getIntervalCount).reversed()
                )
                //.limit(10)
                .collect(Collectors.toList());

        Collections.reverse(topStreaks); // en büyük en üstte görünür
        topStreaks.sort(Comparator.comparing(Streak::getStartDate).reversed());

        Map<Integer, Streak> uniqueByDayCount = new LinkedHashMap<>();

        for (Streak streak : topStreaks) {
            if (!uniqueByDayCount.containsKey(streak.getIntervalCount())) {
                uniqueByDayCount.put(streak.getIntervalCount(), streak); // ilk karşılaşılan (yani en güncel) eklenecek
            }
        }

        List<Streak> uniqueTopStreaks = new ArrayList<>(uniqueByDayCount.values());


        // for(Streak streak : streaks) {
        //  System.out.println(streak.getDayCount() + ": " + streak.getStartDate() + " --- " + streak.getEndDate());
        // }

        streaksDTO.setUniqueTopStreaks(uniqueTopStreaks);


        return streaksDTO;
    }

*/

    private WeeklyViewDTO calculateCalendarRows(Map<LocalDate, Entry> entryMap, List<LocalDate> dateRange,
                                                LocalDate startDate, LocalDate endDate, ZoneId zoneId) {

        WeeklyViewDTO weeklyViewDTO = new WeeklyViewDTO();

        DateTimeFormatter formatter1 = DateTimeFormatter.ofPattern("yy");
        DateTimeFormatter formatter2 = DateTimeFormatter.ofPattern("MM");
        DateTimeFormatter formatter3 = DateTimeFormatter.ofPattern("dd");
        DateTimeFormatter formatter4 = DateTimeFormatter.ofPattern("dd");
        DateTimeFormatter formatter5 = DateTimeFormatter.ofPattern("MM");
        DateTimeFormatter formatter6 = DateTimeFormatter.ofPattern("yy");


        List<DayOfWeek> dayOfWeeks = new ArrayList<>();
        // 7 adet gün Map'i oluştur
        List<Map<LocalDate, Entry>> weeklyMaps = new ArrayList<>();
        DayOfWeek dow = startDate.getDayOfWeek();//DayOfWeek.valueOf(startDayOfWeek);
        int startOrdinal = dow.getValue();

        for (int i = 0; i < 7; i++) {
            weeklyMaps.add(new LinkedHashMap<>());


            int ordinal = (startOrdinal + i) % 7;
            DayOfWeek dowww = DayOfWeek.of(ordinal == 0 ? 7 : ordinal);
            dayOfWeeks.add(dowww);


        }

        List<String> top1ColumnDates = new LinkedList<>();
        List<String> top2ColumnDates = new LinkedList<>();
        List<String> top3ColumnDates = new LinkedList<>();
        List<String> bottom1ColumnDates = new LinkedList<>();
        List<String> bottom2ColumnDates = new LinkedList<>();
        List<String> bottom3ColumnDates = new LinkedList<>();


        // bitti bu kisim patternSuccessRate ile ilgili

        int i = 0;
        for(LocalDate d : dateRange) {

            if(i == 0) {
                top1ColumnDates.add(d.format(formatter1));
            }
            if(i == 0) {
                top2ColumnDates.add(d.format(formatter2));
            }
            if(i == 0) {
                top3ColumnDates.add(d.format(formatter3));
            }

            if(entryMap.containsKey(d)) {
                weeklyMaps.get(i).put(d, entryMap.get(d));
            } else {

                if (d.isBefore(startDate) || d.isAfter(endDate)) {
                    // d, startDate'ten küçük VEYA endDate'ten büyükse burası çalışır
                    //System.out.println("Dahil değil: " + d);

                    //  sahte Entry ekle
                    int npcEntryStatusCode = -1;
                    Entry fakeEntry = new Entry();
                    fakeEntry.setStatus(npcEntryStatusCode);
                    long epochMilli = d
                            .atStartOfDay(zoneId) // Günün başlangıç zamanı ile ZonedDateTime oluştur
                            .toInstant()
                            .toEpochMilli();
                    fakeEntry.setDateMillisYmd(epochMilli);
                    weeklyMaps.get(i).put(d, fakeEntry);

                } else {
                    weeklyMaps.get(i).put(d, null);
                }


            }

            if(i == 6) {
                bottom1ColumnDates.add(d.format(formatter4));
            }
            if(i == 6) {
                bottom2ColumnDates.add(d.format(formatter5));
            }
            if(i == 6) {
                bottom3ColumnDates.add(d.format(formatter6));
            }

            i = (i + 1) % 7;
        }

        weeklyViewDTO.setBottom1ColumnDates(bottom1ColumnDates);
        weeklyViewDTO.setBottom2ColumnDates(bottom2ColumnDates);
        weeklyViewDTO.setBottom3ColumnDates(bottom3ColumnDates);
        weeklyViewDTO.setTop1ColumnDates(top1ColumnDates);
        weeklyViewDTO.setTop2ColumnDates(top2ColumnDates);
        weeklyViewDTO.setTop3ColumnDates(top3ColumnDates);
        weeklyViewDTO.setWeeklyMaps(weeklyMaps);
        weeklyViewDTO.setDayOfWeeks(dayOfWeeks);

        return weeklyViewDTO;

    }




    private SuccessStatisticsDTO calculateSuccessStatistics(Topic topic,
                                                           Map<LocalDate, Entry> entryMap,
                                                           List<Entry> entries,
                                                           LocalDate today,
                                                           LocalDate startDateAlignedToWeek,
                                                            OccurrenceParser occurrenceParser) {

        SuccessStatisticsDTO successStatisticsDTO = new SuccessStatisticsDTO();

        // basla bu kisim patternSuccessRate ile ilgili


        List<LocalDate> dateRangeBetweenAlignedStartDateAndToday =
                filterService.buildDateRangeList(startDateAlignedToWeek, today);
        List<String> rawArray = new ArrayList<>(); // tarih araligi boyunca 1 ve 0 lardan olusan doluluk bosluk dizisi.

        for(LocalDate d : dateRangeBetweenAlignedStartDateAndToday) {
            if(entryMap.containsKey(d)) {
                rawArray.add(entryMap.get(d).getStatus() == 1 ? "1" : "0"); // entry.status 1 olanlar dolu yani 1, digerleri 0 yani bos.
            } else {
                rawArray.add("0"); // entry zaten yok ve bos yani 0.
            }
        }

        Integer offsetA = null; // bu offseti belirleyen iki kural var, ya baseDate'in offseti(hicbir entry olmasa da olur), veya ilk done entry nin offseti.
        if (topic.getBaseDateMillisYmd() != null) { // TODO ve basedate arrayde yoksa, cok eskiyse veya todayden veya enddatedan yeniyse olmayacak sekilde kural koy.
            if(dateRangeBetweenAlignedStartDateAndToday.contains(topic.getBaseDate())){
                offsetA = dateRangeBetweenAlignedStartDateAndToday.indexOf(topic.getBaseDate());
                //System.out.println("offsetA: " + offsetA);
            }
        } else {
            offsetA = SuccessAnalyzer.findFirstDoneOffsetOfArray(rawArray); // sifirlari gecerek dizinin ilk 1 olan elemaninin indeksini bulur.
        }

        Integer offsetB = null; // bu offseti belirleyen
        if (topic.getEndDateMillisYmd() != null) { // TODO ve enddate arrayde yoksa, cok eskiyse veya basedateten eskiyse veya bugunden yeniyse olmayacak sekilde kural koy.
            if(dateRangeBetweenAlignedStartDateAndToday.contains(topic.getEndDate())){
                offsetB = dateRangeBetweenAlignedStartDateAndToday.indexOf(topic.getEndDate());
                //System.out.println("offsetB: " + offsetB);
            }
        }

        //System.out.println("offset: " + offset);
        //int divider = topic.getSomeTimeLater() == null || topic.getSomeTimeLater() <= 0 ? 1 : topic.getSomeTimeLater().intValue(); // prediction degeri olmayan topiclerde gunde 1 olarak varsaymis olur.
        //System.out.println("divider: " + divider);



        //
        if(offsetA != null) {
            SuccessAnalyzer successAnalyzer = new SuccessAnalyzer();
            List<Integer> reducedArray = successAnalyzer.getSuccessArrayNew(
                    rawArray,
                    offsetA,
                    offsetB,
                    occurrenceParser);
            /*.getPartitionLength(),

                    occurrenceParser.getRandomOccuranceCount(),
                    occurrenceParser.getOccurancesListInOrder());
                    */
            //System.out.println("reduced size: " + reducedArray.size());
            successStatisticsDTO.setDebugResult(successAnalyzer.getDebugResult());

            //System.out.println("reduced: " + reducedArray);
            double patternSuccessRate = SuccessAnalyzer.getSuccessRate(reducedArray);
            successStatisticsDTO.setPatternSuccessRate(patternSuccessRate);


            Long firstDoneEntryDateMillisYmd1 = entries.stream()
                    .filter(e -> e.getStatus() == 1)
                    .map(Entry::getDateMillisYmd)
                    .min(Long::compareTo)
                    .orElse(null);
            // yukarida offset null degilse dedigimiz icin bu da null olmaz, o yuzden kontrol eklemedik.
            LocalDate firstDoneEntryDate1 = Instant
                    .ofEpochMilli(firstDoneEntryDateMillisYmd1)
                    .atZone(AppTimeZoneProvider.getZone())
                    .toLocalDate();

            long daysSinceFirstDoneEntryPlusToday = ChronoUnit.DAYS.between(firstDoneEntryDate1, today) + 1;



            long patternSuccessCount = SuccessAnalyzer.getSuccessCount(reducedArray);
            StringBuilder patternSuccessText = new StringBuilder();
            patternSuccessText.append("(" + patternSuccessCount + " / " + reducedArray.size() + " intervals)");
            /*
            patternSuccessText.append("<br/>");
            patternSuccessText.append("<br/>");
            patternSuccessText.append(firstDoneEntryDate1 + " to " + today);
            patternSuccessText.append("<br/>");
            patternSuccessText.append("within " + daysSinceFirstDoneEntryPlusToday + " days");
            patternSuccessText.append("<br/>");
            patternSuccessText.append("(from first 'done' day to today)");
            */
            successStatisticsDTO.setPatternSuccessText(patternSuccessText.toString());


            // bu iki degisken onemli cunku geri dondukten sonra baska hesaplamalarda da kullanilacak.
            successStatisticsDTO.setMatchResult(reducedArray);  // streak gibi hesaplar icin gerekli.
            successStatisticsDTO.setIntervalLength(occurrenceParser.getPartitionLength()); // streak gibi hesaplar icin gerekli.


            // bu kisim prediction yoksa yani divider 1 den kucukse yani topic.someTimeLater 0 veya null ise doluluk orani gostermek icin.
            // divideri 1 kabul ediyoruz o zaman doluluk orani veriyor. // TODO sonradan burasini kaldirip kafa karisikligi ve hsap hatasina mahal vermeyecek bicimde guncelle.
            /*
            List<Integer> notReducedArray = SuccessAnalyzer.getSuccessArray(rawArray, offsetA, offsetB,1, 1, null);

            long patternFillCount = SuccessAnalyzer.getSuccessCount(notReducedArray);
            StringBuilder patternFillText = new StringBuilder();
            patternFillText.append("(" + patternFillCount + " / " + notReducedArray.size() + " days are filled with 'done')");
            patternFillText.append("<br/>");
            patternFillText.append("<br/>");
            patternFillText.append(firstDoneEntryDate1 + " to " + today);
            patternFillText.append("<br/>");
            patternFillText.append("within " + daysSinceFirstDoneEntryPlusToday + " days");
            patternFillText.append("<br/>");
            patternFillText.append("(from first 'done' day to today)");
            successStatisticsDTO.setPatternFillText(patternFillText.toString());
            */

        }
        // bitti bu kisim patternSuccessRate ile ilgili


        return successStatisticsDTO;
    }

    @GetMapping("weekly-calendar-old")
    public String listEntriesWeekView(
            @RequestParam(name = "topicId", required = false) Long topicId,
            @RequestParam(name = "page",    defaultValue = "0")  int page,
            @RequestParam(name = "size",    defaultValue = "20") int size,
            Model model) {

        // sayfa isteğini oluşturuyoruz (tarih alanına göre azalan)
        Pageable pageable = PageRequest.of(page, size, Sort.by(Sort.Direction.DESC, "dateMillisYmd"));
        Page<Entry> entriesPage;

        if (topicId != null) {
            entriesPage = entryRepository.findByTopicId(topicId, pageable);
            model.addAttribute("topic", topicService.getById(topicId));
        } else {
            entriesPage = entryRepository.findAll(pageable);
        }

        model.addAttribute("entriesPage", entriesPage);
        model.addAttribute("topicId",     topicId);

        int current = entriesPage.getNumber();
        int total   = entriesPage.getTotalPages();
        int start   = Math.max(0, current - 5);
        int end     = Math.min(total - 1, current + 5);

        model.addAttribute("startPage", start);
        model.addAttribute("endPage",   end);

        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz

        model.addAttribute("zoneId", zoneId);









        DayOfWeek startDay = DayOfWeek.valueOf(startDayOfWeek.toUpperCase());

        model.addAttribute("startDayOfWeek", startDay); // Enum, örn: MONDAY




        // start *****



// 1. Entry listesini tarihsel olarak sırala
        List<Entry> entries = new ArrayList<>(entriesPage.getContent());
        entries.sort(Comparator.comparingLong(Entry::getDateMillisYmd));

// 2. En erken ve en geç tarihleri al
        LocalDate firstEntryDate = Instant.ofEpochMilli(entries.get(0).getDateMillisYmd())
                .atZone(zoneId)
                .toLocalDate();
        LocalDate lastEntryDate = Instant.ofEpochMilli(entries.get(entries.size() - 1).getDateMillisYmd())
                .atZone(zoneId)
                .toLocalDate();

// 3. Başlangıç tarihini haftanın başlangıcına çek
        int diffToStartOfWeek = (7 + firstEntryDate.getDayOfWeek().getValue() - startDay.getValue()) % 7;
        LocalDate mapStartDate = firstEntryDate.minusDays(diffToStartOfWeek);

// 4. Bitiş tarihini haftanın sonuna çek
        int diffToEndOfWeek = (7 - ((lastEntryDate.getDayOfWeek().getValue() - startDay.getValue() + 7) % 7) - 1);
        LocalDate mapEndDate = lastEntryDate.plusDays(diffToEndOfWeek);

// 5. Entry'leri hızlı erişim için Map'e koy
        Map<Long, Entry> dateToEntryMap = entries.stream()
                .collect(Collectors.toMap(
                        Entry::getDateMillisYmd,
                        e -> e,
                        (e1, e2) -> e1)); // aynı tarihe denk gelirse ilkini al

// 6. entriesMap oluştur
        Map<Long, Entry> entriesMap = new LinkedHashMap<>();
        LocalDate currentDate = mapStartDate;

        while (!currentDate.isAfter(mapEndDate)) {
            long millisYmd = currentDate.atStartOfDay(zoneId).toInstant().toEpochMilli();
            entriesMap.put(millisYmd, dateToEntryMap.getOrDefault(millisYmd, null));
            currentDate = currentDate.plusDays(1);
        }

        // end  *****

    // Thymeleaf’in 2D tablo olusturabilmesi icin entriesMap'i haftalik liste listesine cevirelim:
        // *********** start
        List<List<Entry>> weeklyRows = new ArrayList<>();

        List<Entry> currentWeek = new ArrayList<>();
        int dayCounter = 0;

        for (Map.Entry<Long, Entry> mapEntry : entriesMap.entrySet()) {
            currentWeek.add(mapEntry.getValue());
            dayCounter++;

            if (dayCounter == 7) {
                weeklyRows.add(new ArrayList<>(currentWeek));
                currentWeek.clear();
                dayCounter = 0;
            }
        }

        model.addAttribute("weeklyRows", weeklyRows);
        // *********** end



        return "entries/entry-list-weekly-calendar-old";
    }

    @GetMapping("/new")
    public String showCreateForm(
            @RequestParam(name="topicId", required=false) Long topicId,
            @RequestParam(name="dateYmd", required=false) String dateString,
            @RequestParam(name="returnPage", required=false) String returnPage,
            @RequestParam(name="categoryId", required=false) Long categoryId,
            @RequestParam(name="categoryGroupId", required=false) Long categoryGroupId,
            @RequestParam(required = false) Long listCategoryId,
            @RequestParam(required = false) String listReturn,
            @ModelAttribute("historyFilter") TopicHistoryFilter historyFilter,
            @RequestParam(required = false) String browseReturn,
            @ModelAttribute("entryListLocation") EntryListLocation entryListLocation,
            Model model) {

        // System.out.println("dateYmd: " + dateString );
        Entry entry = new Entry();
        entry.setNote(new Note());
        entry.setStatus(0); // default olarak "not marked".

        // Topic set
        if (topicId != null) {
            Topic topic = topicService.getByIdOrNull(topicId);

            entry.setTopic(topic);

            if (topic != null && categoryId == null) {
                categoryId = topic.getCategory().getId();
            }
        }
        ZoneId zone = timeZoneProvider.getZoneId(); // olusturdugumuz component. application.properties'den zone ceker.

        if (dateString != null) {
            // "2025-03-27" gibi bir tarih formatını LocalDate'e parse edip epoch milise çeviriyoruz
            LocalDate localDate = LocalDate.parse(dateString, DateTimeFormatter.ofPattern("yyyy-MM-dd"));

            long epochMillis = localDate.atStartOfDay(zone).toInstant().toEpochMilli();
            // System.out.println(dateString + " " + localDate + " " + epochMillis);
            entry.setDateMillisYmd(epochMillis);
        } else {
            // Aksi halde bugünün tarih milisini varsayılan yap
            DateUtils dateUtils = new DateUtils();
            dateUtils.setZoneId(zone);
            entry.setDateMillisYmd(dateUtils.getEpochMillisToday());
        }

        if (returnsToTopic(returnPage)) {
            if (entry.getTopic() == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
            }
            return showTopicEntryForm(entry, returnPage, listCategoryId, historyFilter, PageReturnPath.topicList(listReturn), model);
        }

        // to make topic selection easier from gui, we are sending categories to selection box:
        List<Category> categories = categoryService.getAllCategories();
        model.addAttribute("categories", categories);
// categoryId doluysa sadece o kategoriye ait topicleri çekelim:
        List<Topic> topics = (categoryId != null)
                ? topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId)
                : topicService.getAllTopics();
        model.addAttribute("entry", entry);
        model.addAttribute("topics", topics);
        //System.out.println("return page: " + returnPage);
        model.addAttribute("returnPage", returnPage);
        model.addAttribute("categoryId", categoryId);

        if(categoryId != null) {
            categoryGroupId = categoryRepository.findById(categoryId).get().getCategoryGroup().getId();
            model.addAttribute("categoryGroupId", categoryGroupId);
        } else if(categoryGroupId != null) {
            model.addAttribute("categoryGroupId", categoryGroupId);
        }

        addEntryReturn(model, returnPage, entryListLocation, browseReturn, entry);
        return "entries/entry-form";
    }

    @GetMapping("/api/topicsByCategory")
    @ResponseBody
    public List<TopicDto> getTopicsByCategory(@RequestParam("categoryId") Long categoryId) {
        // İstediğiniz sorguya göre Topics döndürün
        // Örneğin: List<Topic> list = topicRepository.findByCategoryId(categoryId);
        // Veya custom sorgu...
        if (categoryId == null) {
            return List.of();
        }
        List<Topic> topics = topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId);



        // Entity -> DTO dönüştürme
        return topics.stream()
                .map(t -> new TopicDto(t.getId(), t.getName()))
                .toList();
    }


    @GetMapping("/context-topics")
    @ResponseBody
    public List<EntryContexts.Link> contextTopics() {
        return contexts.choices();
    }

    @GetMapping("/link-candidates")
    @ResponseBody
    public EntryEventService.CandidatePage linkCandidates(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date,
            @RequestParam(defaultValue = "") String q,
            @RequestParam(required = false) Long entryId,
            @RequestParam(defaultValue = "0") int page) {
        if (date.getYear() < 1 || date.getYear() > 9999 || q.length() > 512 || page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        return entryEvents.candidates(date, q, entryId, page);
    }

    @PostMapping("/save")
    @Transactional
    public String saveEntry(@ModelAttribute("entry") Entry formEntry,
                            @RequestParam(required = false) Long listCategoryId,
                            @RequestParam(required = false) String listReturn,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                            LocalDate topicEntryDate,
                            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                            LocalDate legacyEntryDate,
                            @RequestParam(required = false) Long durationOriginal,
                            @RequestParam(required = false) Long durationCountOriginal,
                            @RequestParam(required = false) EntryTimeMove.Policy moveTimePolicy,
                            @RequestParam(required = false) List<Long> linkEntryIds,
                            @RequestParam(required = false) List<Long> unlinkEventIds,
                            @RequestParam(required = false) List<Long> addPlaces,
                            @RequestParam(required = false) List<Long> addContacts,
                            @RequestParam(required = false) List<Long> removeContext,
                            @ModelAttribute("historyFilter") TopicHistoryFilter historyFilter,
                            @RequestParam(required = false) String browseReturn,
                            @ModelAttribute("entryListLocation") EntryListLocation entryListLocation,
                            Model model,
                            HttpServletRequest request) {

        var contextChanges = new EntryContexts.Changes(addPlaces, addContacts, removeContext);
        if (formEntry.getDurationCount() < 0 || formEntry.getDurationSeconds() != null && formEntry.getDurationSeconds() < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Duration cannot be negative");
        }
        String returnPage = request.getParameter("returnPage");
        boolean fromTree = "topicTree".equals(returnPage) && formEntry.getId() == null;
        boolean inlineTree = fromTree && "true".equals(request.getHeader("X-Topic-Tree"));
        boolean fromTopic = (fromTree || returnsToTopic(returnPage)) && formEntry.getId() == null;
        boolean hasReturnLocation = "entryList".equals(returnPage) || "entryBrowse".equals(returnPage)
                || "trackerTopics".equals(returnPage);
        String topicListPath = fromTopic ? PageReturnPath.topicList(listReturn) : null;
        if (fromTopic || hasReturnLocation) {
            Long topicId = formEntry.getTopic() == null ? null : formEntry.getTopic().getId();
            Topic topic = topicId == null ? null : topicService.getByIdOrNull(topicId);
            if (topic == null || topicEntryDate == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
            formEntry.setTopic(topic);
            formEntry.setDateMillisYmd(topicEntryDate.atStartOfDay(timeZoneProvider.getZoneId()).toInstant().toEpochMilli());
        }
        if (!fromTopic && !hasReturnLocation && legacyEntryDate != null) {
            formEntry.setDateMillisYmd(legacyEntryDate.atStartOfDay(timeZoneProvider.getZoneId()).toInstant().toEpochMilli());
        }
        addEntryReturn(model, returnPage, entryListLocation, browseReturn, formEntry);
        // start **** category id nin elde edilmesi (ugly code)
        // 1) Burada önce formdan gelen categoryId değerini alıyoruz:
        String paramCategoryId = request.getParameter("categoryId");
        Long categoryIdFromForm = null;
        if (paramCategoryId != null && !paramCategoryId.isEmpty()) {
            categoryIdFromForm = Long.valueOf(paramCategoryId);
        }
        // 2) Elinizde hem "topic üzerinden gelen" hem de "formdan gizli input ile gelen"
        // categoryId bilgisi var. Hangisini kullanmak istediğinize karar verin:
        Long categoryId = formEntry.getTopic() != null && formEntry.getTopic().getCategory() != null
                ? formEntry.getTopic().getCategory().getId()
                : null;
        // Eğer "topic.category" null ise, en azından formdan gelen categoryId'yi kullanın
        if (categoryId == null && categoryIdFromForm != null) {
            categoryId = categoryIdFromForm;
        }
        // end   **** category id nin elde edilmesi (ugly code)
        Long categoryGroupId = fromTopic ? null : categoryRepository.findById(categoryId).get().getCategoryGroup().getId();


        // 1) Duplicate kayıt kontrolü için gerekli bilgileri alıyoruz
        Long topicId = formEntry.getTopic() != null ? formEntry.getTopic().getId() : null;
        Long dateMillisYmd = formEntry.getDateMillisYmd();

        // (Opsiyonel) Null topic veya date durumuna karşı da tedbir alabilirsiniz.
        if (topicId == null || dateMillisYmd == null) {
            // İsterseniz hata veya uyarı verebilirsiniz.
        }

        // 2) Yeni kayıt mı yoksa güncelleme mi kontrol et
        if (formEntry.getId() == null) {
            // *** YENİ KAYIT SENARYOSU ***

            // a) Aynı topic+date'li kayıt var mı?
            Optional<Entry> existing = entryRepository.findByTopicIdAndDateMillisYmd(topicId, dateMillisYmd);
            if (existing.isPresent()) {
                if (inlineTree) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "An entry already exists for this date");
                }
                addEntryLinkDraft(model, formEntry, linkEntryIds, unlinkEventIds, contextChanges);
                // Kayıt varsa formu tekrar göster ve hata mesajı ver
                if (fromTopic) {
                    model.addAttribute("errorMessage", "An entry already exists for this date. Choose a different date.");
                    return showTopicEntryForm(formEntry, returnPage, listCategoryId, historyFilter, topicListPath, model);
                }
                model.addAttribute("errorMessage", "There is already an entry for this topic on this date! Select a different topic or date or edit the existing entry.");
                model.addAttribute("entry", formEntry);
                model.addAttribute("topics", topicService.getAllTopics());
                model.addAttribute("categories", categoryService.getAllCategories());
                model.addAttribute("returnPage", returnPage);
                model.addAttribute("categoryId", categoryId);
                model.addAttribute("categoryGroupId", categoryGroupId);

                return "entries/entry-form";
            }

            // b) Not'u da two-way ilişkiyle bağla
            if (formEntry.getNote() != null) {
                formEntry.getNote().setEntry(formEntry);
            }

            // c) Artık güvenle kaydedebiliriz
            if (formEntry.getDurationCount() == 0 && formEntry.getDurationSeconds() != null && formEntry.getDurationSeconds() > 0) {
                formEntry.setDurationCount(1);
            }
            entryRepository.save(formEntry);

            topicService.updateTopicStatus(topicId);

        } else {
            // *** GÜNCELLEME SENARYOSU ***

            Entry dbEntry = entryRepository.findById(formEntry.getId())
                    .orElseThrow(() -> new RuntimeException("Entry bulunamadı: " + formEntry.getId()));

            LocalDate requestedDate = hasReturnLocation ? topicEntryDate : legacyEntryDate;
            if (requestedDate != null && requestedDate.equals(dbEntry.getDate())) {
                dateMillisYmd = dbEntry.getDateMillisYmd();
                formEntry.setDateMillisYmd(dateMillisYmd);
            }

            LocalDate destinationDate = dateMillisYmd == null ? null
                    : Instant.ofEpochMilli(dateMillisYmd).atZone(timeZoneProvider.getZoneId()).toLocalDate();
            String moveProblem = Objects.equals(dbEntry.getDate(), destinationDate) ? null
                    : followups.moveProblem(dbEntry.getId(), destinationDate, unlinkEventIds);
            boolean moving = !Objects.equals(dbEntry.getTopic().getId(), topicId)
                    || !Objects.equals(dbEntry.getDate(), destinationDate);
            var policy = moving ? timeMove.policy() : EntryTimeMove.Policy.KEEP;
            if (moving && timeMove.active(dbEntry.getId())) moveProblem = "Stop the entry’s timer before moving it.";
            if (policy == EntryTimeMove.Policy.ASK && timeMove.hasTime(dbEntry)) {
                if (moveTimePolicy == null || moveTimePolicy == EntryTimeMove.Policy.ASK) {
                    model.addAttribute("moveTimeRequired", true);
                    if (moveProblem == null) moveProblem = "Choose how to move the recorded time and save again.";
                } else policy = moveTimePolicy;
            }
            Optional<Entry> existing = entryRepository.findByTopicIdAndDateMillisYmd(topicId, dateMillisYmd);
            if (moveProblem != null || (existing.isPresent() && !existing.get().getId().equals(formEntry.getId()))) {
                model.addAttribute("timeDraft", true);
                model.addAttribute("savedDurationOriginal", durationOriginal);
                model.addAttribute("savedDurationCountOriginal", durationCountOriginal);
                addEntryLinkDraft(model, formEntry, linkEntryIds, unlinkEventIds, contextChanges);
                model.addAttribute("errorMessage", moveProblem != null ? moveProblem
                        : "There is already an entry for this topic on this date! Select a different topic or date or edit the existing entry.");
                model.addAttribute("entry", formEntry);
                model.addAttribute("topics", topicService.getAllTopics());
                model.addAttribute("categories", categoryService.getAllCategories());
                model.addAttribute("returnPage", returnPage);
                model.addAttribute("categoryId", categoryId);
                model.addAttribute("categoryGroupId", categoryGroupId);
                return "entries/entry-form";
            }

            Long oldTopicId = dbEntry.getTopic().getId(); // this is required. We will use this after entry save.
            boolean topicHasChanged = !Objects.equals(oldTopicId, formEntry.getTopic().getId());

            // b) Güncellenecek alanları setle
            dbEntry.setTopic(formEntry.getTopic());
            dbEntry.setDateMillisYmd(formEntry.getDateMillisYmd());
            dbEntry.setStatus(formEntry.getStatus());
            if (policy == EntryTimeMove.Policy.CLEAR) {
                timeMove.clearTime(dbEntry);
            } else {
                boolean manualCount = request.getParameter("durationCount") != null
                        && !Objects.equals(durationCountOriginal, formEntry.getDurationCount());
                if (request.getParameter("durationSeconds") != null && (request.getParameter("durationOriginal") == null
                        || !Objects.equals(durationOriginal, formEntry.getDurationSeconds()))) {
                    if (!manualCount && Objects.requireNonNullElse(formEntry.getDurationSeconds(), 0L)
                            > Objects.requireNonNullElse(dbEntry.getDurationSeconds(), 0L)
                            && dbEntry.getDurationCount() < Long.MAX_VALUE) {
                        dbEntry.setDurationCount(dbEntry.getDurationCount() + 1);
                    }
                    dbEntry.setDurationSeconds(formEntry.getDurationSeconds());
                }
                if (manualCount) dbEntry.setDurationCount(formEntry.getDurationCount());
            }

            // c) Note güncelle
            if (dbEntry.getNote() == null) {
                Note newNote = new Note();
                newNote.setEntry(dbEntry);
                dbEntry.setNote(newNote);
            }
            dbEntry.getNote().setContent(
                    formEntry.getNote() != null ? formEntry.getNote().getContent() : ""
            );

            // d) DB'ye güncellenmiş halini kaydet
            entryRepository.save(dbEntry);

            // we need to update both of the topic statuses(for old and new topic) after saving the entry.
            if(topicHasChanged) {
                topicService.updateTopicStatus(oldTopicId);
            }
            topicService.updateTopicStatus(topicId);
        }





        if (!contextChanges.empty() || linkEntryIds != null || unlinkEventIds != null) entryRepository.flush();
        if (!contextChanges.empty()) contexts.apply(formEntry.getId(), contextChanges);
        if (linkEntryIds != null || unlinkEventIds != null) {
            LocalDate savedDate = Instant.ofEpochMilli(dateMillisYmd).atZone(timeZoneProvider.getZoneId()).toLocalDate();
            entryEvents.applyManualLinks(formEntry.getId(), savedDate,
                    linkEntryIds == null ? List.of() : linkEntryIds,
                    unlinkEventIds == null ? List.of() : unlinkEventIds);
        }

        // A successful CSRF check alone does not mean the entry was saved.
        // Acknowledge only this submission, after SQLite has committed the entry and links.
        String draftToken = request.getParameter("entryDraftToken");
        if (draftToken != null && draftToken.matches("[0-9a-f]{32}")) {
            var session = request.getSession();
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() {
                    session.setAttribute("savedEntryDraft", draftToken);
                }
            });
        }
        if ("true".equals(request.getParameter("attachAfterSave"))) {
            var next = UriComponentsBuilder.fromPath("/entries/edit/" + formEntry.getId())
                    .queryParam("topicId", topicId);
            // Keep the original list or tracker return context without accepting an arbitrary redirect URL.
            for (String field : List.of("returnPage", "listTopicId", "listPage", "listSize", "browseReturn")) {
                if (request.getParameter(field) != null) next.queryParam(field, request.getParameter(field));
            }
            return "redirect:" + next.fragment("entry-attachments").build().encode().toUriString();
        }
        if (hasReturnLocation) {
            return "redirect:" + entryReturnPath(returnPage, entryListLocation, browseReturn, formEntry.getId());
        }

        if (fromTree) {
            return inlineTree ? "redirect:/topic-tree/topic/" + topicId + "?saved=true"
                    : "redirect:/topic-tree?topicId=" + topicId + "&saved=true";
        }
        if (fromTopic) {
            long listCategory = listCategoryId != null ? listCategoryId : categoryId;
            if ("topicDetail".equals(returnPage)) {
                return "redirect:" + historyFilter.returnPath(topicId, listCategory, topicListPath);
            }
            String path = topicListPath != null ? topicListPath : "/topics?categoryId=" + listCategory;
            return "redirect:" + PageReturnPath.topicAnchor(path, topicId);
        }

        return "redirect:/entries/redirect"
                + "?returnPage=" + returnPage
                + (dateMillisYmd != null ? "&dateMillisYmd=" + dateMillisYmd : "")
                + (categoryId != null ? "&categoryId=" + categoryId : "")
                + (topicId != null ? "&topicId=" + topicId : "")
                + (categoryGroupId != null ? "&categoryGroupId=" + categoryGroupId : "");




    }


    private void addEntryLinkDraft(Model model, Entry entry, List<Long> linkEntryIds, List<Long> unlinkEventIds,
                                   EntryContexts.Changes changes) {
        model.addAttribute("contextLinks", contexts.forEntry(entry.getId()));
        model.addAttribute("contextPending", contexts.additions(changes));
        model.addAttribute("contextRemoved", changes.removeContext());
        if (linkEntryIds != null) model.addAttribute("pendingEntryLinks", entryEvents.choices(linkEntryIds));
        if (unlinkEventIds != null) model.addAttribute("pendingUnlinks", unlinkEventIds);
        if (entry.getId() != null) model.addAttribute("relatedEvents", entryEvents.relatedToEntry(entry.getId()));
    }

    private static boolean returnsToTopic(String returnPage) {
        return "topicDetail".equals(returnPage) || "topicList".equals(returnPage);
    }

    private String showTopicEntryForm(Entry entry, String returnPage, Long listCategoryId,
                                      TopicHistoryFilter historyFilter, String topicListPath, Model model) {
        model.addAttribute("entry", entry);
        model.addAttribute("returnPage", returnPage);
        model.addAttribute("topicEntryForm", true);
        long listCategory = listCategoryId != null ? listCategoryId : entry.getTopic().getCategory().getId();
        model.addAttribute("listCategoryId", listCategory);
        model.addAttribute("listReturn", topicListPath);
        if ("topicTree".equals(returnPage)) {
            model.addAttribute("topicReturnPath", "/topic-tree?topicId=" + entry.getTopic().getId());
        } else if ("topicDetail".equals(returnPage)) {
            model.addAttribute("topicReturnPath", historyFilter.returnPath(entry.getTopic().getId(), listCategory, topicListPath));
        } else {
            String path = topicListPath != null ? topicListPath : "/topics?categoryId=" + listCategory;
            model.addAttribute("topicListPath", PageReturnPath.topicAnchor(path, entry.getTopic().getId()));
        }
        model.addAttribute("topicEntryDate", Instant.ofEpochMilli(entry.getDateMillisYmd())
                .atZone(timeZoneProvider.getZoneId()).toLocalDate());
        return "entries/entry-form";
    }

    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable(name="id") Long entryId,
                               @RequestParam(name="topicId", required=false) Long topicId,
                               @RequestParam(name="returnPage", required=false) String returnPage,
                               @RequestParam(name="categoryId", required=false) Long categoryId,
                               @RequestParam(required = false) String browseReturn,
                              @ModelAttribute("entryListLocation") EntryListLocation entryListLocation,
                               Model model) {
        Entry entry = entryRepository.findById(entryId)
                .orElseThrow(() -> new RuntimeException("Entry bulunamadı: " + entryId));

        // Not nesnesi null ise formda null dönmemesi için burda oluşturabilirsiniz.
        if (entry.getNote() == null) {
            Note note = new Note();
            note.setEntry(entry);
            entry.setNote(note);
        }

        // to make topic selection easier from gui, we are sending categories to selection box:
        List<Category> categories = categoryService.getAllCategories();
        model.addAttribute("categories", categories);
        List<Topic> topics = (categoryId != null)
                ? topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId)
                : topicService.getAllTopics();
        model.addAttribute("entry", entry);
        model.addAttribute("relatedEvents", entryEvents.relatedToEntry(entry.getId()));
        model.addAttribute("contextLinks", contexts.forEntry(entry.getId()));
        model.addAttribute("topics", topics);
        model.addAttribute("returnPage", returnPage);

        //Long topicId = entry.getTopic().getId();
        categoryId = entry.getTopic().getCategory().getId();
        model.addAttribute("categoryId", categoryId);
        model.addAttribute("topicId", topicId);

        addEntryReturn(model, returnPage, entryListLocation, browseReturn, entry);
        return "entries/entry-form";
    }

    private void addEntryReturn(Model model, String returnPage, EntryListLocation location, String browseReturn, Entry entry) {
        String path = entryReturnPath(returnPage, location, browseReturn, entry.getId());
        if (path != null) {
            model.addAttribute("entryReturnPath", path);
            model.addAttribute("browseReturn", browseReturn);
            model.addAttribute("topicEntryDate", entry.getDate());
        }
    }

    private String entryReturnPath(String returnPage, EntryListLocation location, String browseReturn, Long entryId) {
        if ("entryList".equals(returnPage)) {
            return location.path(entryId);
        }
        if ("trackerTopics".equals(returnPage)) {
            return PageReturnPath.trackerTopics(browseReturn);
        }
        return "entryBrowse".equals(returnPage) ? PageReturnPath.entryBrowse(browseReturn, entryId) : null;
    }

    @GetMapping("/editByDate")
    public String showEditFormByDate(@RequestParam(name="ymd", required=true) String ymd,
                               @RequestParam(name="returnPage", required=true) String returnPage,
                               @RequestParam(name="topicId", required=true) Long topicId,
                               Model model) {

        ZoneId zoneId = AppTimeZoneProvider.getZone();
        LocalDate localDate = LocalDate.parse(ymd);
        ZonedDateTime zdt = localDate.atStartOfDay(zoneId);
        long dateMillisYmd = zdt.toInstant().toEpochMilli();

        Entry entry = entryRepository.findByTopicIdAndDateMillisYmd(topicId, dateMillisYmd)
                .orElseThrow(() -> new RuntimeException("Entry bulunamadı: topicId=" + topicId + ", date=" + ymd));


        // Not nesnesi null ise formda null dönmemesi için burda oluşturabilirsiniz.
        if (entry.getNote() == null) {
            Note note = new Note();
            note.setEntry(entry);
            entry.setNote(note);
        }

        Long categoryId = entry.getTopic().getCategory().getId();
        Long categoryGroupId = entry.getTopic().getCategory().getCategoryGroup().getId();

        // to make topic selection easier from gui, we are sending categories to selection box:
        List<Category> categories = categoryService.getAllCategories();
        model.addAttribute("categories", categories);
        List<Topic> topics = (categoryId != null)
                ? topicService.findByCategoryIdOrderByPinnedDescNameAsc(categoryId)
                : topicService.getAllTopics();
        model.addAttribute("entry", entry);
        model.addAttribute("relatedEvents", entryEvents.relatedToEntry(entry.getId()));
        model.addAttribute("contextLinks", contexts.forEntry(entry.getId()));
        model.addAttribute("topics", topics);
        model.addAttribute("returnPage", returnPage);
        model.addAttribute("categoryId", categoryId);
        model.addAttribute("topicId", topicId);
        model.addAttribute("categoryGroupId", categoryGroupId);

        return "entries/entry-form";
    }


    @Transactional
    @RequestMapping(value = "/delete/{id}", method = {RequestMethod.GET, RequestMethod.POST})
    public String deleteEntry(@PathVariable Long id,
                              @RequestParam(name="returnPage", required=true) String returnPage,
                              @RequestParam(required = false) String browseReturn,
                              @ModelAttribute("entryListLocation") EntryListLocation entryListLocation,
                              @RequestParam(defaultValue = "false") boolean confirmFollowups, Model model,
                              HttpServletRequest request) {

        String redirectPath = entryReturnPath(returnPage, entryListLocation, browseReturn, null);

        Entry entry = entryRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Entry bulunamadı: " + id));
        if (followups.hasLinks(id) && (!confirmFollowups || !"POST".equals(request.getMethod()))) {
            model.addAttribute("entry", entry);
            model.addAttribute("returnPage", returnPage);
            model.addAttribute("browseReturn", browseReturn);
            return "entries/delete-follow-up-confirmation";
        }
        Long topicId = entry.getTopic().getId();
        Long categoryId = entry.getTopic().getCategory().getId();
        Long categoryGroupId = entry.getTopic().getCategory().getCategoryGroup().getId();
        Long dateMillisYmd = entry.getDateMillisYmd();
        //System.out.println("cg: " + categoryGroupId + ",c: " + categoryId + ",t: " + topicId + ",e :" + id + ", note: " );

        entryService.deleteEntryById(id);

      //  entryRepository.deleteById(id);
        //entryRepository.flush(); // delete hemen DB'ye gönderilir

        // predictionDate'i tekrar hesapla ve kaydet
        topicService.updateTopicStatus(topicId);

        if (redirectPath != null) {
            return "redirect:" + redirectPath;
        }

        return "redirect:/entries/redirect"
                + "?returnPage=" + returnPage
                + (dateMillisYmd != null ? "&dateMillisYmd=" + dateMillisYmd : "")
                + (categoryId != null ? "&categoryId=" + categoryId : "")
                + (topicId != null ? "&topicId=" + topicId : "")
                + (categoryGroupId != null ? "&categoryGroupId=" + categoryGroupId : "");

    }

    // EntriesController veya uygun controller
    @GetMapping("/{id}/note-full")
    @ResponseBody
    public String getFullNote(@PathVariable Long id) {
        return entryRepository.findById(id)
                .map(e -> e.getNote() != null ? convertToMarkdownHtml(e.getNote().getContent()) : "")
                .orElse("");
    }

    @GetMapping(value = "/{id}/note-full", params = "details=true")
    public String entryNoteDetails(@PathVariable long id, Model model) {
        Entry entry = entryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("noteHtml", entry.getNote() == null ? "" : markdownService.renderNote(entry.getNote().getContent()));
        model.addAttribute("relatedEvents", entryEvents.relatedToEntry(id));
        model.addAttribute("detailEntry", entry);
        model.addAttribute("contextLinks", contexts.forEntry(id));
        model.addAttribute("entryAttachments", attachments.links(AttachmentOwner.ENTRY, id, Long.MAX_VALUE));
        model.addAttribute("entryTopicId", entry.getTopic().getId());
        return "entries/entry-related :: noteDetails";
    }

    public String convertToMarkdownHtml(String text) {
        String converted = markdownService.renderNote(text);
        return converted;
    }

    public String convertUrlsToLinksSafe(String text) {

        if (text == null) return "";

        // 1. HTML karakterlerini escape et (örneğin: <, >, &, ")
        String escaped = text
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;");

        // 2. Kaçmış metin içindeki URL'leri <a> etiketi ile sarmala
        String urlRegex = "(https?://\\S+)";
        return escaped.replaceAll(urlRegex,
                "<a href=\"$1\" target=\"_blank\" rel=\"noopener noreferrer\">$1</a>");
    }

    /**
     * entry form sayfasinda new veya update veya delete entry veya cancel islemleri sonrasinda
     * nereden gelindiyse oraya donmesi
     * icin genel bir yonlendirme metodu.
     * @param returnPage
     * @param categoryId
     * @param topicId
     * @return
     */
    @RequestMapping(value = "/redirect", method = {RequestMethod.GET, RequestMethod.POST})
    public String redirect(@RequestParam(required = false) String returnPage,
                           @RequestParam(required = false) Long categoryId,
                           @RequestParam(required = false) Long topicId,
                           @RequestParam(required = false) Long categoryGroupId,
                           @RequestParam(required = false) Long dateMillisYmd) {

        if (returnPage != null) {
            switch (returnPage) {
                case "home":
                    return "redirect:/";
                case "topics":
                    return "redirect:/topics?categoryId=" + categoryId;
                case "pivottable":
                    return "redirect:/entry-filter/return?categoryId=" + categoryId;
                case "dayTracker":
                    if (dateMillisYmd == null) return "redirect:/day-tracker";
                    LocalDate day = Instant.ofEpochMilli(dateMillisYmd).atZone(timeZoneProvider.getZoneId()).toLocalDate();
                    return "redirect:/day-tracker?date=" + day;
                case "entries":
                    if(topicId != null) {
                        return "redirect:/entries?topicId=" + topicId;
                    } else {
                        // on entries page, there is an add new entry button, beacuse at that state there is no topicId,
                        // if you press cancel button on new entry form page, we are redirecting to entries page without
                        // topic id parameter. This is fix for the mentioned error.
                        return "redirect:/entries";
                    }
                case "reporttable":
                    return "redirect:/reports/all";
                case "cg":
                    return "redirect:/reports/cg?categoryGroupId=" + categoryGroupId;
                case "categories":
                    return "redirect:/categories";
                case "categorygroups":
                    return "redirect:/category-groups";
                case "calorietracker":
                    return "redirect:/food?dateMillisYmd=" + dateMillisYmd;
                case "dayviewtracker":
                    return "redirect:/dayview?dateMillisYmd=" + dateMillisYmd;

                // Eğer ileride farklı sayfalardan gelme ihtimali varsa
                default:
                    return "redirect:/";
            }
        }

        return "redirect:/";
    }


    @RequestMapping(value={"/entry-summary-report"},
            method={RequestMethod.GET,RequestMethod.POST})
    public String showFilteredEntries(
            @RequestParam(required = false) Integer status,
            @RequestParam(required = false) Integer weight,
            @RequestParam(required = false) String startDate,
            @RequestParam(required = false) String endDate,
            Model model
    ) {
        if (status == null) status = 1;
        if (weight == null) weight = 0;

        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);
        LocalDate defaultStart = today.minusDays(30);
        LocalDate defaultEnd = today;

        LocalDate startLocalDate = (startDate != null && !startDate.isEmpty()) ? LocalDate.parse(startDate) : defaultStart;
        LocalDate endLocalDate = (endDate != null && !endDate.isEmpty()) ? LocalDate.parse(endDate) : defaultEnd;

        long startingDate = startLocalDate.atStartOfDay(zoneId).toInstant().toEpochMilli();
        long endingDate = endLocalDate.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<TopicEntrySummaryDTO> summaries = filterService.getFilteredEntries(status, weight, startingDate, endingDate);
        model.addAttribute("entries", summaries);
        model.addAttribute("selectedStatus", status);
        model.addAttribute("selectedWeight", weight);
        model.addAttribute("selectedStartDate", startLocalDate.toString());
        model.addAttribute("selectedEndDate", endLocalDate.toString());
        model.addAttribute("zoneId", zoneId);

        return "view-entry-summary/entry-summary";
    }

    @GetMapping("/warnings/category-group/{id}")
    public String getTotalWarningsByCategoryGroup(@PathVariable("id") Long categoryGroupId, Model model) {

        CategoryGroup categoryGroup = categoryGroupRepository.findById(categoryGroupId).get();
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);
        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<Entry> warningEntriesTotal = new ArrayList<>();
        for(Category cat : categoryGroup.getCategories()) {

            List<Entry> warningEntries = entryService.findWarningsByCategory(cat.getId());
            warningEntriesTotal.addAll(warningEntries);
        }
        model.addAttribute("warningEntries", warningEntriesTotal);
        todo:  return "fragments/fragwarningentries :: fragwarningentries";
    }

    @GetMapping("/warnings/category/{id}")
    public String getWarningEntriesByCategory(@PathVariable("id") Long categoryId, Model model) {
        List<Entry> warningEntries = entryService.findWarningsByCategory(categoryId);
        model.addAttribute("warningEntries", warningEntries);
      todo:  return "fragments/fragwarningentries :: fragwarningentries";
    }

    @GetMapping("/neutrals/category-group/{id}")
    public String getNeutralEntriesByCategoryGroup(@PathVariable("id") Long categoryGroupId, Model model) {

        CategoryGroup categoryGroup = categoryGroupRepository.findById(categoryGroupId).get();
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);
        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<Entry> neutralEntriesTotal = new ArrayList<>();
        for(Category cat : categoryGroup.getCategories()) {
            List<Entry> neutralEntries = entryService.findNeutralsByCategory(cat.getId(), dateMillisYmd);
            neutralEntriesTotal.addAll(neutralEntries);

        }
        model.addAttribute("neutralEntries", neutralEntriesTotal);
        todo:  return "fragments/fragneutralentries :: fragneutralentries";
    }


    @GetMapping("/neutrals/category/{id}")
    public String getNeutralEntriesByCategory(@PathVariable("id") Long categoryId, Model model) {
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);

        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();
        List<Entry> neutralEntries = entryService.findNeutralsByCategory(categoryId, dateMillisYmd);
        model.addAttribute("neutralEntries", neutralEntries);
        todo:  return "fragments/fragneutralentries :: fragneutralentries";
    }

    @GetMapping("/dones/category-group/{id}")
    public String getTotalDoneEntriesByCategoryGroup(@PathVariable("id") Long categoryGroupId, Model model) {

        CategoryGroup categoryGroup = categoryGroupRepository.findById(categoryGroupId).get();
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);
        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<Entry> doneEntriesTotal = new ArrayList<>();
        for(Category cat : categoryGroup.getCategories()) {
            List<Entry> doneEntries = entryService.findDonesByCategory(cat.getId(), dateMillisYmd);
            doneEntriesTotal.addAll(doneEntries);

        }
        model.addAttribute("doneEntries", doneEntriesTotal);
        todo:  return "fragments/fragdoneentries :: fragdoneentries";
    }

    @GetMapping("/dones/category/{id}")
    public String getDoneEntriesByCategory(@PathVariable("id") Long categoryId, Model model) {
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);

        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();
        List<Entry> doneEntries = entryService.findDonesByCategory(categoryId, dateMillisYmd);
        model.addAttribute("doneEntries", doneEntries);
        todo:  return "fragments/fragdoneentries :: fragdoneentries";
    }

    @GetMapping("/predictions/category-group/{id}")
    public String getTotalPredictionsByCategoryGroup(@PathVariable("id") Long categoryGroupId, Model model) {

        CategoryGroup categoryGroup = categoryGroupRepository.findById(categoryGroupId).get();
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);
        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();

        List<Topic> predictionTopicsTotal = new ArrayList<>();
        for(Category cat : categoryGroup.getCategories()) {
            List<Topic> predictionTopics = topicService.getTopicsWithPredictionDateBeforeOrEqualToday(cat.getId(), dateMillisYmd);

            predictionTopicsTotal.addAll(predictionTopics);

        }
        model.addAttribute("predictionTopics", predictionTopicsTotal);
        todo:  return "fragments/fragpredictiontopics :: fragpredictiontopics";
    }

    @GetMapping("/predictions/category/{id}")
    public String getPredictionsByCategory(@PathVariable("id") Long categoryId, Model model) {
        ZoneId zoneId = timeZoneProvider.getZoneId();

        LocalDate today = LocalDate.now(zoneId);

        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();
        List<Topic> predictionTopics = topicService.getTopicsWithPredictionDateBeforeOrEqualToday(categoryId, dateMillisYmd);


        model.addAttribute("predictionTopics", predictionTopics);
        todo:  return "fragments/fragpredictiontopics :: fragpredictiontopics";
    }


    /* these methods below are working, but we did it in SQLite query.

    public static long convertToMillis(String dateStr, ZoneId zoneId) {
        LocalDate localDate = LocalDate.parse(dateStr); // "2025-06-30"
        ZonedDateTime zonedDateTime = localDate.atStartOfDay(zoneId); // 2025-06-30T00:00 at zone
        return zonedDateTime.toInstant().toEpochMilli(); // milisaniye cinsinden
    }

    private Double calculateSuccessPercentage(Integer dayInterval, Integer doneCount, Integer someTimeLater) {
        if (dayInterval == null || doneCount == null || someTimeLater == null) return null;
        if (dayInterval <= 0 || doneCount < 0 || someTimeLater <= 0) return null;

        double expectedCount = (double) dayInterval / someTimeLater;
        if (expectedCount == 0) return null;

        double actualCount = doneCount;
        double successRate = actualCount / expectedCount;
        return successRate * 100;
    }
    */

}

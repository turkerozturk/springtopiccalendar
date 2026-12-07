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
package com.turkerozturk.dtt.service;



import com.turkerozturk.dtt.dto.TopicDto;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.data.domain.PageRequest;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.text.Collator;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
// 1) Controller sınıfınıza ekleyin:



@Service
public class TopicService {
    @Autowired
    private TopicRepository topicRepository;

    @Autowired
    private EntryRepository entryRepository;

    @Value("${app.locale:en}")
    private String appLocale;

    public List<Topic> getAllTopics() {


        // Veritabanından tümünü çekiyoruz.
        List<Topic> topics = topicRepository.findAll();

        // Mevcut locale'i session'dan alıyoruz.
        Locale currentLocale = LocaleContextHolder.getLocale();

        // Locale'e uygun bir Collator örneği oluşturuyoruz.
        Collator collator = Collator.getInstance(currentLocale);

        // Category.getName() metodu ile kategori adını alarak sıralama yapıyoruz.
        topics.sort((c1, c2) -> collator.compare(c1.getName(), c2.getName()));

        return topics;

    }

    public List<Topic> findAllById(List<Long> topicIds) {


        // Veritabanından tümünü çekiyoruz.
        List<Topic> topics = topicRepository.findAllById(topicIds);

        // Mevcut locale'i session'dan alıyoruz.
        Locale currentLocale = LocaleContextHolder.getLocale();

        // Locale'e uygun bir Collator örneği oluşturuyoruz.
        Collator collator = Collator.getInstance(currentLocale);

        // Category.getName() metodu ile kategori adını alarak sıralama yapıyoruz.
        topics.sort((c1, c2) -> collator.compare(c1.getName(), c2.getName()));


        return topics;

    }

    public List<Topic> getTopicsByCategoryId(Long categoryId) {
        return topicRepository.findByCategoryIdOrderByPinnedDescNameAsc(categoryId);
    }


    public Optional<Topic> getTopicById(Long id) {
        return topicRepository.findById(id);
    }

    @Transactional
    public boolean updateWeight(long topicId, int weight) {
        return topicRepository.updateWeight(topicId, weight) != 0;
    }

    public Topic saveTopic(Topic topic) {
        return topicRepository.save(topic);
    }


    @Value("${can.delete.topic.with.its.entries:false}")
    private boolean canDeleteTopicWithItsEntries;

    public void deleteTopic(Long id) {
        Optional<Topic> optionalTopic = topicRepository.findById(id);
        if (optionalTopic.isPresent()) {
            Topic topic = optionalTopic.get();
            if (topic.getActivities() != null && !topic.getActivities().isEmpty()) {
                if(!canDeleteTopicWithItsEntries) {
                    throw new IllegalStateException("Cannot delete topic with associated entries.");
                }
            }
            topicRepository.delete(topic);
        }
    }




// ...

    /*
      We need to run this on each topic or entry related event.
      Also run this for both old and new topic, if we move an existing entry to another topic.
     */
    @Transactional
    public void updateTopicStatus(Long topicId) {
        Topic topic = getTopicById(topicId).orElseThrow();
        ZoneId zone = AppTimeZoneProvider.getZone();
        LocalDate today = LocalDate.now(zone);
        var dates = entryRepository.findMarkerDates(topicId, today.atStartOfDay(zone).toInstant().toEpochMilli(),
                today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli());

        Long days = topic.getSomeTimeLater();
        Long prediction = days == null || days == 0 || dates.getLastDone() == null ? null
                : Instant.ofEpochMilli(dates.getLastDone()).atZone(zone).toLocalDate().plusDays(days)
                        .atStartOfDay(zone).toInstant().toEpochMilli();
        topic.setPredictionDateMillisYmd(prediction);
        topic.setLastPastEntryDateMillisYmd(dates.getLastPastDone());
        topic.setFirstWarningEntryDateMillisYmd(atLocalMidnight(dates.getFirstWarning(), zone));
        topic.setFirstNeutralEntryDateMillisYmd(atLocalMidnight(dates.getFirstNeutral(), zone));
        topic.setFirsFutureNeutralEntryDateMillisYmd(atLocalMidnight(dates.getFirstFutureNeutral(), zone));
        saveTopic(topic);
    }

    private static Long atLocalMidnight(Long millis, ZoneId zone) {
        return millis == null ? null : Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
                .atStartOfDay(zone).toInstant().toEpochMilli();
    }

// TODO asagidaki metodlari ornegin bir topic raporlama servisine tasi

    public List<Topic> getNextNeutralTopics(int limit) {
        return getNextNeutralTopics(limit, null);
    }

    public List<Topic> getNextNeutralTopics(int limit, Long profileId) {
        ZoneId zoneId = AppTimeZoneProvider.getZone(); // ZoneId dynamic
        LocalDate today = LocalDate.now(zoneId);

        // Saat 00:00 epoch millis
        long todayEpochMillis = today
                .atStartOfDay(zoneId)
                .toInstant()
                .toEpochMilli();

        List<Topic> result = topicRepository.findTop10FutureNeutralTopicsFromToday(todayEpochMillis, profileId);

        // elle LIMIT 10 uygula (ekstra güvenlik için)
        return result.stream().limit(limit).toList();
    }

    // Yeni metod: prediction_date_millis_ymd <= bugünün millis değeri olanlar
    public List<Topic> getTopicsWithPredictionDateBeforeOrEqualToday() {
        return getTopicsWithPredictionDateBeforeOrEqualToday(null);
    }

    public List<Topic> getTopicsWithPredictionDateBeforeOrEqualToday(Long profileId) {
        ZoneId zoneId = AppTimeZoneProvider.getZone();
        LocalDate today = LocalDate.now(zoneId);
        long todayEpochMillis = today.atStartOfDay(zoneId).toInstant().toEpochMilli();

        return topicRepository.findTopicsWithPredictionDateBeforeOrEqualToday(todayEpochMillis, profileId);
    }

    public List<Topic> getAllUrgentTopicsSortedByMostRecentWarning() {
        return getAllUrgentTopicsSortedByMostRecentWarning(null);
    }

    public List<Topic> getAllUrgentTopicsSortedByMostRecentWarning(Long profileId) {
        return topicRepository.findAllByWarningDateNotNullOrderByWarningDateDesc(profileId);
    }

    public List<Topic> getLastActivitiesLimitedToN(int limit) {
        List<Topic> result = topicRepository.findAllByLastPastEntryDateNotNullOrderByDesc();
        return result.stream().limit(limit).toList();
    }

    public List<Topic> getLastActivitiesLimitedToTodayAndThenToN(int limit) {
        return getLastActivitiesLimitedToTodayAndThenToN(limit, null);
    }

    public List<Topic> getLastActivitiesLimitedToTodayAndThenToN(int limit, Long profileId) {
        ZoneId zoneId = AppTimeZoneProvider.getZone();
        LocalDate today = LocalDate.now(zoneId);
        long todayEpochMillis = today.atStartOfDay(zoneId).toInstant().toEpochMilli();
        List<Topic> combined = new ArrayList<>();

        List<Topic> todayList = topicRepository.findAllByLastPastEntryDateIsToday(todayEpochMillis, profileId);
        combined.addAll(todayList);

        if(limit > 0) {
            List<Topic> previousList = topicRepository.findTopNByLastPastEntryDateBeforeToday(todayEpochMillis, profileId, PageRequest.of(0, limit));
            combined.addAll(previousList);
        }

        return combined;
    }

    public List<Topic> getLastPastEntryDateIsToday() {
        ZoneId zoneId = AppTimeZoneProvider.getZone();
        LocalDate today = LocalDate.now(zoneId);
        long dateMillisYmd = today.atStartOfDay(zoneId).toInstant().toEpochMilli();
        List<Topic> todayList = topicRepository.findAllByLastPastEntryDateIsToday(dateMillisYmd, null);
        return todayList;
    }

    public List<Topic> getTopicsWithPredictionDateBeforeOrEqualToday(Long categoryId, Long dateMillisYmd) {
       return topicRepository.findByCategoryIdAndDateOfPredictionsWithDateInterval(categoryId, dateMillisYmd);
    }


    public List<Topic> findAll() {
        return topicRepository.findAll();
    }

    public Optional<Topic> findById(Long id) {

        return topicRepository.findById(id);
    }

    public List<TopicDto> searchFoodTopics(String q) {

        List<Topic> topics = topicRepository.findFoodTopicsRaw();

        Locale locale = Locale.forLanguageTag(appLocale);
        // 2) Collator: case-insensitive ve aksansız karşılaştırma
        Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.PRIMARY);

        return topics.stream()
                .filter(t -> t.getName().toLowerCase(locale).contains(q.toLowerCase(locale)))
                .sorted(Comparator.comparing(Topic::getName,
                        collator))
                .map(t -> new TopicDto(t.getId(), t.getName()))
                .toList();
    }

    public List<TopicDto> searchActivityTopics(String q) {

        List<Topic> topics = topicRepository.findActivityTopicsRaw();

        Locale locale = Locale.forLanguageTag(appLocale);
        // 2) Collator: case-insensitive ve aksansız karşılaştırma
        Collator collator = Collator.getInstance(locale);
        collator.setStrength(Collator.PRIMARY);

        return topics.stream()
                .filter(t -> t.getName().toLowerCase(locale).contains(q.toLowerCase(locale)))
                .sorted(Comparator.comparing(Topic::getName,
                        collator))
                .map(t -> new TopicDto(t.getId(), t.getName()))
                .toList();
    }

    public List<Topic> getActivityTopics() {
        List<Topic> topics = topicRepository.findActivityTopicsRaw();
        return topics;
    }


    public List<Topic> findByCategoryIdOrderByPinnedDescNameAsc(Long categoryId) {

        // Veritabanından tümünü çekiyoruz.
        List<Topic> topics = topicRepository.findByCategoryIdOrderByPinnedDescNameAsc(categoryId);

        // Mevcut locale'i session'dan alıyoruz.
        Locale currentLocale = LocaleContextHolder.getLocale();

        // Locale'e uygun bir Collator örneği oluşturuyoruz.
        Collator collator = Collator.getInstance(currentLocale);

        // Category.getName() metodu ile kategori adını alarak sıralama yapıyoruz.
        topics.sort((c1, c2) -> collator.compare(c1.getName(), c2.getName()));

        return topics;

    }


    public Topic getById(Long topicId) {
        return topicRepository.findById(topicId)
                .orElseThrow(() -> new RuntimeException("Topic not found: " + topicId));
    }

    public Topic getByIdOrNull(Long topicId) {
        return topicRepository.findById(topicId)
                .orElse(null);
    }




}

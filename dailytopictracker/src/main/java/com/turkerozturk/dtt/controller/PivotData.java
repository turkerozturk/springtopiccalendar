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

import com.turkerozturk.dtt.dto.EntryDto;
import lombok.AllArgsConstructor;
import lombok.Data;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Topic;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Pivot veri taşıyıcı:
 *  - dateRange: Filtre tarih aralığındaki günler (LocalDate listesi)
 *  - topicList: Filtre sonucunda gerçekten kullanılan Topic listesi (veya tüm Topic listesi)
 *  - pivotMap:  (topicId, localDate) -> List<Entry>
 *  - topicEntryCount: (topicId) -> o topic’in toplam entry sayısı
 */
@Data
@AllArgsConstructor
public class PivotData {
    private Map<Long, Long> topicAttachmentCounts;
    private Map<Long, List<String>> topicTags;
    private List<LocalDate> dateRange;
    private List<Topic> topicList;  // İsim değişikliği
    // private Map<Long, Map<LocalDate, List<Entry>>> pivotMap;
    private Map<Long, Map<LocalDate, List<EntryDto>>> pivotMapDto;
    private Map<Long, Integer> topicEntryCount;
    private Map<Long, Map<LocalDate, String>> scheduledDays;
    private Map<Long, LocalDate> nextScheduleDays;
    private Map<Long, Integer> status1Counts;  // Her topic için toplam status=1 sayısı

    public PivotData(List<LocalDate> dateRange,
                     List<Topic> topicList,
                     Map<Long, Map<LocalDate, List<Entry>>> pivotMap,
                     Map<Long, Integer> topicEntryCount,
                     Map<Long, Map<LocalDate, String>> scheduledDays, Map<Long, LocalDate> nextScheduleDays,
                     Map<Long, Long> topicAttachmentCounts, Map<Long, List<String>> topicTags) {
        this.topicTags = topicTags;
        this.topicAttachmentCounts = topicAttachmentCounts;
        this.dateRange = dateRange;
        this.topicList = topicList;
        //this.pivotMap = pivotMap;
        this.pivotMapDto = getPivotMapDto(pivotMap);
        this.topicEntryCount = topicEntryCount;
        this.scheduledDays = scheduledDays;
        this.nextScheduleDays = nextScheduleDays;
        this.status1Counts = calculateStatus1Counts(pivotMap);
    }

    private Map<Long, Integer> calculateStatus1Counts(
            Map<Long, Map<LocalDate, List<Entry>>> pivotMap) {

        Map<Long, Integer> counts = new HashMap<>();

        pivotMap.forEach((topicId, dateMap) -> {
            int total = dateMap.values().stream()
                    .flatMap(List::stream)
                    .filter(e -> e.getStatus() == 1)
                    .mapToInt(e -> 1)
                    .sum();
            counts.put(topicId, total);
        });

        return counts;
    }

    private Map<Long, Map<LocalDate, List<EntryDto>>> getPivotMapDto(Map<Long, Map<LocalDate, List<Entry>>> pivotMap) {
        Map<Long, Map<LocalDate, List<EntryDto>>> pivotMapDto =
                pivotMap.entrySet().stream()
                        .collect(Collectors.toMap(
                                Map.Entry::getKey,
                                outerEntry -> outerEntry.getValue().entrySet().stream()
                                        .collect(Collectors.toMap(
                                                Map.Entry::getKey,
                                                innerEntry -> innerEntry.getValue().stream()
                                                        .map(entry -> new EntryDto(
                                                                entry.getId(),
                                                                entry.getStatus(),
                                                                entry.getNote() != null
                                                                        && entry.getNote().getContent() != null
                                                                        && !entry.getNote().getContent().isBlank()
                                                        ))
                                                        .collect(Collectors.toList())
                                        ))
                        ));
        return pivotMapDto;
    }

    // Getter'lar
    public List<Topic> getTopicList() { return topicList; }
    public Map<Long, Integer> getStatus1Counts() { return status1Counts; }
    // Diğer getter'lar...
}
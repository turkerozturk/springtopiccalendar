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
package com.turkerozturk.dtt.dto;

import java.math.BigInteger;
import com.turkerozturk.dtt.helper.DurationDisplay;
import lombok.Data;

// Basit DTO view
@Data
public class TopicEntryView {
    private Long topicId;
    private String topicName;
    private Long entryId;
    private Integer entryStatus;
    private Long durationSeconds;
    private String noteContent; // null veya boş ise not yok
    public String getDurationLabel() {
        return durationSeconds == null ? "—" : DurationDisplay.formatTotal(BigInteger.valueOf(durationSeconds));
    }
}

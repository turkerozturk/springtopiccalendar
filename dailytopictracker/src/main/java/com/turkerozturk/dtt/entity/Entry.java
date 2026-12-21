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
package com.turkerozturk.dtt.entity;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import jakarta.persistence.*;
import lombok.Data;
import org.hibernate.annotations.DynamicUpdate;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

@Data
@Entity
@DynamicUpdate
@Table(
        name = "entries",
        uniqueConstraints = {
                @UniqueConstraint(name = "UniqueTopicAndDate", columnNames = { "topic_id", "date_millis_ymd" })
        }
)
public class Entry {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(optional = false, fetch = FetchType.LAZY)
    @JoinColumn(name = "topic_id", nullable = true)
    private Topic topic;

    // 13 haneli epoch time (sadece tarih, saat bilgileri 0)
    @Column(name = "date_millis_ymd")
    private Long dateMillisYmd;

    // status (0=not marked, 1=done, 2=warning)
    private Integer status;

    // SQLite captures this once for every write path, including Quick Commands and direct SQL.
    @Column(name = "weight_snapshot", insertable = false, updatable = false)
    @lombok.Setter(lombok.AccessLevel.NONE)
    private Integer weightSnapshot;

    @Transient
    public int getEffectiveWeight() {
        return weightSnapshot != null ? weightSnapshot : topic.getWeight();
    }

    @Column(name = "duration_seconds")
    private Long durationSeconds;

    @Column(name = "duration_count", nullable = false)
    private long durationCount;

    @OneToOne(mappedBy = "entry", cascade = CascadeType.ALL, orphanRemoval = true)
    @PrimaryKeyJoinColumn
    private Note note;

    public Entry() {
    }

    /** Veritabanında kaydı yok, sadece hesaplamak için */
    @Transient
    private LocalDate date;




    /**
     * ZoneId’yi AppTimeZoneProvider’dan alıp
     * sadece tarih (LocalDate) kısmını hesaplayan getter
     */
    public LocalDate getDate() {
        if (date == null && dateMillisYmd != null) {
            date = Instant
                    .ofEpochMilli(dateMillisYmd)
                    .atZone(AppTimeZoneProvider.getZone())
                    .toLocalDate();
        }
        return date;
    }


    public void setDateMillisYmd(Long dateMillisYmd) {
        this.dateMillisYmd = dateMillisYmd;
        this.date = null;
    }

    @Transient
    private String dateFormatted;

    public String getDateFormatted() {

        return getDate().format(DateTimeFormatter.ISO_DATE);
    }

}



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


import com.turkerozturk.dtt.component.MarkdownService;
import com.turkerozturk.dtt.dto.NoteSearchResultDTO;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.helper.HtmlHighlighter;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Slice;
import org.springframework.data.domain.SliceImpl;
import java.util.List;


/**
 * hibernate search kullanir
 */
@Service
@RequiredArgsConstructor
public class NoteSearchService {


    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    private MarkdownService markdownService;

    public Slice<NoteSearchResultDTO> search(String term, boolean exactMatch, Pageable page) {
        var searchSession = org.hibernate.search.mapper.orm.Search.session(entityManager);

        var query  = searchSession.search(Note.class);

        var result = query .where(f -> {
                    if (exactMatch) {
                        // 🔒 Tam eşleşme modu (örnek: sadece "elma")
                        return f.match()
                                .fields("content")
                                .matching(term);
                               // .fuzzy(1);
                    } else {
                        // 🌐 Kapsayıcı / "partial" arama
                        // wildcard sorgusu, kelimenin geçtiği tüm biçimleri bulur
                        String pattern = "*" + term.toLowerCase() + "*";
                        return f.wildcard()
                                .fields("content")
                                .matching(pattern);
                    }
                })
                        .sort(f -> f.field("idSort").desc()) // burada "idSort" kullan
                        .fetchHits(Math.toIntExact(page.getOffset()), page.getPageSize() + 1);


        List<NoteSearchResultDTO> hits = result.stream().limit(page.getPageSize()).map(note -> {
            var entry = note.getEntry();
            var topic = entry != null ? entry.getTopic() : null;
            var category = topic != null ? topic.getCategory() : null;

            String html = markdownService.renderNote(note.getContent());
            String highlighted = HtmlHighlighter.highlight(html, term);

            return new NoteSearchResultDTO(
                    note.getId(),
                    highlighted,
                    entry != null ? entry.getDate() != null ? entry.getDate().toString() : "" : "",
                    entry != null ? entry.getId() : null,
                    entry != null ? entry.getStatus() : null,
                    topic != null ? topic.getId() : null,
                    topic != null ? topic.getName() : "",
                    category != null ? category.getId() : null,
                    category != null ? category.getName() : ""
            );
        }).toList();
        return new SliceImpl<>(hits, page, result.size() > page.getPageSize());
    }


}


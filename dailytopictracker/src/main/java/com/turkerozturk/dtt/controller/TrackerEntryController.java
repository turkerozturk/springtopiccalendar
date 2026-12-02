package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.dto.TrackerRowStats;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.EntryService;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.Objects;

@RestController
@RequestMapping("/entry-filter/cell")
@RequiredArgsConstructor
public class TrackerEntryController {

    private final EntryRepository entryRepository;
    private final EntryService entryService;
    private final TopicService topicService;
    private final AppTimeZoneProvider timeZoneProvider;

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public CellEntry read(@PathVariable Long id) {
        return CellEntry.from(findEntry(id), null);
    }

    @PostMapping
    @Transactional
    public CellEntry save(@RequestBody CellUpdate request) {
        Integer status = request.status();
        if (request.topicId() == null || request.localDate() == null
                || (request.content() == null && status == null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Topic, date and a change are required");
        }
        if (status != null && (status < 0 || status > 2)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status");
        }

        boolean creating = request.entryId() == null;
        Entry entry;
        if (creating) {
            if (status == null && request.content().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A new entry needs a status or note");
            }
            Topic topic = topicService.getTopicById(request.topicId())
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found"));
            var zone = timeZoneProvider.getZoneId();
            long dayStart = request.localDate().atStartOfDay(zone).toInstant().toEpochMilli();
            long dayEnd = request.localDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
            if (entryRepository.existsByTopicIdAndDateMillisYmdBetween(topic.getId(), dayStart, dayEnd - 1)) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "An entry already exists for this date");
            }
            entry = new Entry();
            entry.setTopic(topic);
            entry.setDateMillisYmd(dayStart);
            entry.setStatus(0);
        } else {
            entry = findCellEntry(request.entryId(), request.topicId(), request.localDate());
        }

        if (status != null) entry.setStatus(status);
        if (creating || request.content() != null) {
            if (entry.getNote() == null) {
                Note note = new Note();
                note.setEntry(entry);
                entry.setNote(note);
            }
            entry.getNote().setContent(Objects.toString(request.content(), ""));
        }
        Entry saved = entryRepository.saveAndFlush(entry);
        topicService.updateTopicStatus(request.topicId());
        return CellEntry.from(saved, stats(saved.getTopic(), request.rangeStart(), request.rangeEnd()));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public DeletedCellEntry delete(@PathVariable Long id, @RequestParam Long topicId,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate localDate,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate rangeStart,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate rangeEnd,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate upcomingFrom) {
        Topic topic = findCellEntry(id, topicId, localDate).getTopic();
        entryService.deleteEntryById(id);
        topicService.updateTopicStatus(topic.getId());
        var rowStats = stats(topic, rangeStart, rangeEnd);
        Boolean stillUpcoming = upcomingFrom == null ? null : entryRepository.existsByTopicIdAndDateMillisYmdGreaterThanEqual(
                topicId, upcomingFrom.atStartOfDay(timeZoneProvider.getZoneId()).toInstant().toEpochMilli());
        return new DeletedCellEntry(topic.getPredictionDate(), rowStats, stillUpcoming);
    }

    private TrackerRowStats stats(Topic topic, LocalDate start, LocalDate end) {
        return start == null || end == null ? null
                : TrackerRowStats.from(topic, LocalDate.now(timeZoneProvider.getZoneId()), start, end);
    }

    private Entry findCellEntry(Long id, Long topicId, LocalDate localDate) {
        Entry entry = findEntry(id);
        if (!Objects.equals(entry.getTopic().getId(), topicId) || !Objects.equals(entry.getDate(), localDate)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The entry has moved to another cell");
        }
        return entry;
    }

    private Entry findEntry(Long id) {
        return entryRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Entry not found"));
    }

    public record CellUpdate(Long entryId, Long topicId, LocalDate localDate, String content, Integer status,
                             LocalDate rangeStart, LocalDate rangeEnd) {
    }

    public record CellEntry(Long id, Integer status, String content, boolean hasNote, LocalDate predictionDate,
                            TrackerRowStats stats) {
        private static CellEntry from(Entry entry, TrackerRowStats stats) {
            String content = entry.getNote() == null ? null : entry.getNote().getContent();
            return new CellEntry(entry.getId(), entry.getStatus(), content == null ? "" : content,
                    content != null && !content.isBlank(), entry.getTopic().getPredictionDate(), stats);
        }
    }

    public record DeletedCellEntry(LocalDate predictionDate, TrackerRowStats stats, Boolean stillUpcoming) {
    }
}

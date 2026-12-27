package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.service.EntryTimeCredits;
import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.followup.EntryFollowups;
import com.turkerozturk.dtt.dto.TrackerRowStats;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.CountdownSettings;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.service.EntryService;
import com.turkerozturk.dtt.service.EntryEventService;
import com.turkerozturk.dtt.service.EntryContexts;
import com.turkerozturk.dtt.service.TopicService;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/entry-filter/cell")
@RequiredArgsConstructor
public class TrackerEntryController {

    private final EntryRepository entryRepository;
    private final EntryFollowups followups;
    private final EntryEventService entryEvents;
    private final EntryContexts contexts;
    private final EntryTimeCredits timeCredits;
    private final IdleClock idleClock;
    private final AttachmentStorage attachments;
    private final EntryTimeMove timeMove;
    private final EntryService entryService;
    private final TopicService topicService;
    private final AppTimeZoneProvider timeZoneProvider;

    @GetMapping("/{id}")
    @Transactional(readOnly = true)
    public CellEntry read(@PathVariable Long id) {
        return readCell(findEntry(id));
    }

    @GetMapping("/marker")
    @Transactional(readOnly = true)
    public CellEntry marker(@RequestParam Long topicId,
                            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate localDate,
                            @RequestParam String metric) {
        int status = switch (metric) {
            case "lastDone" -> 1;
            case "firstWarn" -> 2;
            case "neutral" -> 0;
            default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown tracker marker");
        };
        if (localDate.getYear() < 1 || localDate.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid tracker date");
        }
        var zone = timeZoneProvider.getZoneId();
        long start = localDate.atStartOfDay(zone).toInstant().toEpochMilli();
        long end = localDate.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        var order = status == 1 ? Sort.Direction.DESC : Sort.Direction.ASC;
        var page = PageRequest.of(0, 1, Sort.by(order, "dateMillisYmd", "id"));
        return entryRepository.findByTopicIdAndStatusAndDateMillisYmdBetween(topicId, status, start, end - 1, page)
                .stream().findFirst().map(this::readCell)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "This tracker entry has changed"));
    }

    private CellEntry readCell(Entry entry) {
        return CellEntry.from(entry, null, null, attachments.count(AttachmentOwner.ENTRY, entry.getId()),
                entryEvents.relatedToEntry(entry.getId()), contexts.forEntry(entry.getId()));
    }

    @PostMapping
    @Transactional
    public CellEntry save(@RequestBody CellUpdate request) {
        Integer status = request.status();
        boolean withContext = request.context() != null && !request.context().empty();
        if (request.topicId() == null || request.localDate() == null
                || (request.content() == null && status == null && !withContext)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Topic, date and a change are required");
        }
        if (status != null && (status < 0 || status > 2)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid status");
        }

        boolean creating = request.entryId() == null;
        Entry entry;
        if (creating) {
            if (withContext && !request.context().removeContext().isEmpty()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A new entry has no saved context to remove");
            }
            if (status == null && !withContext && request.content().isBlank()) {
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
        contexts.apply(saved.getId(), request.context());
        topicService.updateTopicStatus(request.topicId());
        return CellEntry.from(saved, stats(saved.getTopic(), request.rangeStart(), request.rangeEnd()),
                hasUpcomingEntry(saved.getTopic(), request.upcomingFrom()), 0, List.of(), contexts.forEntry(saved.getId()));
    }

    @PostMapping("/{id}/idle")
    @Transactional
    public EntryTimeCredits.Totals addIdle(@PathVariable Long id, @RequestBody IdleSave request) {
        if (request.idle() == null || request.topicId() == null || request.localDate() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Entry, date and idle interval are required");
        }
        // Claim and credit in one transaction. A stale cell or failed credit releases the claim.
        long seconds = idleClock.claim(request.idle());
        findCellEntry(id, request.topicId(), request.localDate());
        timeCredits.creditIdle(id, request.topicId(), request.idle(), seconds);
        idleClock.remember(request.topicId());
        return timeCredits.totals(id);
    }

    public record IdleSave(Long topicId, LocalDate localDate, IdleClock.Claim idle) {}

    @PostMapping("/{id}/countdown")
    @Transactional
    public CountdownResult saveCountdown(@PathVariable Long id, @RequestBody CountdownSave request) {
        if (request.runId() == null || request.topicId() == null || request.localDate() == null
                || request.seconds() < 1 || request.seconds() > CountdownSettings.MAX_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid countdown result");
        }
        // Claim the run and increment in one transaction. A retried request must not add time twice.
        boolean newSave = entryRepository.claimCountdownSave(request.runId().toString(), id) != 0;
        Entry entry = findCellEntry(id, request.topicId(), request.localDate());
        if (newSave) {
            var intervals = request.intervals() == null ? java.util.List.<EntryTimeCredits.Interval>of() : request.intervals();
            validateIntervals(intervals, request.seconds());
            long started = intervals.isEmpty() ? 0 : intervals.get(0).start();
            timeCredits.credit(entry.getId(), started, intervals, request.seconds(), null);
        }
        var totals = timeCredits.totals(entry.getId());
        return new CountdownResult(entry.getId(), totals.durationSeconds(), totals.durationCount());
    }

    private static void validateIntervals(java.util.List<EntryTimeCredits.Interval> intervals, int seconds) {
        if (intervals.isEmpty()) return; // Pending countdowns from earlier versions are attached to the original entry.
        long latest = System.currentTimeMillis() + 5_000;
        long previousEnd = 0;
        long milliseconds = 0;
        for (var segment : intervals) {
            if (segment == null || segment.parallel() || segment.start() < previousEnd || segment.end() <= segment.start() || segment.end() > latest
                    || segment.end() - segment.start() >= (seconds + 1L) * 1000) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid countdown interval");
            }
            milliseconds += segment.end() - segment.start();
            if (milliseconds >= (seconds + 1L) * 1000) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid countdown total");
            }
            previousEnd = segment.end();
        }
        if (milliseconds / 1000 != seconds) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid countdown total");
    }

    public record CountdownResult(Long entryId, Long durationSeconds, long durationCount) {}
    public record CountdownSave(UUID runId, Long topicId, LocalDate localDate, int seconds,
                                java.util.List<EntryTimeCredits.Interval> intervals) {}

    @PostMapping("/move")
    @Transactional
    public MovedCellEntry move(@RequestBody CellMove request) {
        if (request.entryId() == null || request.sourceTopicId() == null || request.targetTopicId() == null
                || !insideRange(request.sourceDate(), request.rangeStart(), request.rangeEnd())
                || !insideRange(request.targetDate(), request.rangeStart(), request.rangeEnd())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose two cells in the visible date range");
        }
        boolean sameTopic = request.sourceTopicId().equals(request.targetTopicId());
        if (sameTopic && request.sourceDate().equals(request.targetDate())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a different cell");
        }
        Entry entry = findCellEntry(request.entryId(), request.sourceTopicId(), request.sourceDate());
        if (entry.getStatus() == null || entry.getStatus() < 0 || entry.getStatus() > 2) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This entry cannot be moved");
        }
        Topic source = entry.getTopic();
        Topic target = sameTopic ? source : topicService.getTopicById(request.targetTopicId())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Target topic not found"));
        var zone = timeZoneProvider.getZoneId();
        long start = request.targetDate().atStartOfDay(zone).toInstant().toEpochMilli();
        long end = request.targetDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        if (entryRepository.existsByTopicIdAndDateMillisYmdBetween(target.getId(), start, end - 1)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The target cell already contains an entry");
        }

        String problem = followups.moveProblem(entry.getId(), request.targetDate(), null);
        if (problem != null) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY, problem);
        if (timeMove.active(entry.getId())) {
            throw new ResponseStatusException(HttpStatus.LOCKED, "Stop the entry’s timer before moving it.");
        }
        var policy = timeMove.policy();
        if (policy == EntryTimeMove.Policy.ASK && timeMove.hasTime(entry)) {
            if (request.timePolicy() == null || request.timePolicy() == EntryTimeMove.Policy.ASK) {
                throw new ResponseStatusException(HttpStatus.PRECONDITION_REQUIRED, "Choose how to move the recorded time.");
            }
            policy = request.timePolicy();
        }
        if (policy == EntryTimeMove.Policy.CLEAR) {
            timeMove.clearTime(entry);
        }
        entry.setTopic(target);
        entry.setDateMillisYmd(start);
        try {
            entryRepository.saveAndFlush(entry);
        } catch (DataIntegrityViolationException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The target cell is no longer empty", conflict);
        }
        topicService.updateTopicStatus(source.getId());
        if (!sameTopic) topicService.updateTopicStatus(target.getId());

        return new MovedCellEntry(rowAfterRemoval(source, request.rangeStart(), request.rangeEnd(), request.upcomingFrom()),
                CellEntry.from(entry, stats(target, request.rangeStart(), request.rangeEnd())), followups.hasLinks(entry.getId()));
    }

    private static boolean insideRange(LocalDate date, LocalDate start, LocalDate end) {
        return date != null && start != null && end != null && date.getYear() >= 1 && date.getYear() <= 9999
                && !date.isBefore(start) && !date.isAfter(end);
    }

    @DeleteMapping("/{id}")
    @Transactional
    public DeletedCellEntry delete(@PathVariable Long id, @RequestParam Long topicId,
                                   @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate localDate,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate rangeStart,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate rangeEnd,
                                   @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate upcomingFrom,
                                   @RequestParam(defaultValue = "false") boolean confirmFollowups) {
        Topic topic = findCellEntry(id, topicId, localDate).getTopic();
        if (!confirmFollowups && followups.hasLinks(id)) {
            throw new ResponseStatusException(HttpStatus.PRECONDITION_FAILED, "This entry has follow-up links.");
        }
        entryService.deleteEntryById(id);
        topicService.updateTopicStatus(topic.getId());
        return rowAfterRemoval(topic, rangeStart, rangeEnd, upcomingFrom);
    }

    private DeletedCellEntry rowAfterRemoval(Topic topic, LocalDate start, LocalDate end, LocalDate upcomingFrom) {
        return new DeletedCellEntry(topic.getPredictionDate(), stats(topic, start, end), hasUpcomingEntry(topic, upcomingFrom));
    }

    private Boolean hasUpcomingEntry(Topic topic, LocalDate upcomingFrom) {
        return upcomingFrom == null ? null : entryRepository.existsByTopicIdAndDateMillisYmdGreaterThanEqual(
                topic.getId(), upcomingFrom.atStartOfDay(timeZoneProvider.getZoneId()).toInstant().toEpochMilli());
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

    public record CellMove(Long entryId, Long sourceTopicId, LocalDate sourceDate, Long targetTopicId,
                           LocalDate targetDate, LocalDate rangeStart, LocalDate rangeEnd, LocalDate upcomingFrom, EntryTimeMove.Policy timePolicy) {}

    public record MovedCellEntry(DeletedCellEntry source, CellEntry target, boolean hasFollowups) {}

    public record CellUpdate(Long entryId, Long topicId, LocalDate localDate, String content, Integer status,
                             LocalDate rangeStart, LocalDate rangeEnd, LocalDate upcomingFrom,
                             EntryContexts.Changes context) {
    }

    public record CellEntry(Long id, Integer status, String content, boolean hasNote, LocalDate predictionDate,
                            TrackerRowStats stats, Integer countdownSeconds, String countdownAlarmSound, Boolean stillUpcoming, Long durationSeconds, long durationCount, long attachmentCount,
                            List<EntryEventService.Event> relations, List<EntryContexts.Link> contextLinks) {
        private static CellEntry from(Entry entry, TrackerRowStats stats) {
            return from(entry, stats, null, 0, List.of(), List.of());
        }

        private static CellEntry from(Entry entry, TrackerRowStats stats, Boolean stillUpcoming, long attachmentCount,
                                      List<EntryEventService.Event> relations, List<EntryContexts.Link> contextLinks) {
            String content = entry.getNote() == null ? null : entry.getNote().getContent();
            return new CellEntry(entry.getId(), entry.getStatus(), content == null ? "" : content,
                    content != null && !content.isBlank(), entry.getTopic().getPredictionDate(),
                    stats, entry.getTopic().getCountdownSeconds(), entry.getTopic().getCountdownAlarmSound(), stillUpcoming, entry.getDurationSeconds(), entry.getDurationCount(), attachmentCount, relations, contextLinks);
        }
    }

    public record DeletedCellEntry(LocalDate predictionDate, TrackerRowStats stats, Boolean stillUpcoming) {
    }
}

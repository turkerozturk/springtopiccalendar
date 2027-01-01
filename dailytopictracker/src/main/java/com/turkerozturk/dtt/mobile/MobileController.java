package com.turkerozturk.dtt.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.attachments.AttachmentSettings;
import com.turkerozturk.dtt.bridge.TopicCatalogController;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.service.SharedStopwatches;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.service.FoodService;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.goals.DailyGoal;
import com.turkerozturk.dtt.goals.DailyGoals;
import com.turkerozturk.dtt.mobile.MobileSync.Change;
import com.turkerozturk.dtt.mobile.MobileSync.Reply;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/mobile/v1")
@RequiredArgsConstructor
public class MobileController {
    private final MobileSync sync;
    private final MobileTopics topics;
    private final IdleClock idle;
    private final SharedStopwatches timers;

    @GetMapping("/timers")
    public SharedStopwatches.State running(@RequestHeader("X-DTT-Database") String database) {
        return timers.list(database);
    }

    @PostMapping("/timers")
    public SharedStopwatches.State change(@RequestHeader("X-DTT-Database") String database,
                                         @RequestBody SharedStopwatches.Command command) {
        return timers.change(database, command);
    }

    @PostMapping("/topic")
    public MobileTopics.Result create(@RequestHeader("X-DTT-Database") String database,
                                      @RequestBody MobileTopics.Draft draft) {
        return topics.resolve(database, draft);
    }

    private final TopicCatalogController catalog;
    private final TopicTagService tags;
    private final DailyGoals goals;
    private final AttachmentSettings attachments;
    private final AppTimeZoneProvider zone;
    private final ObjectMapper json;
    private final SettingHelper settings;

    public record Info(int version, String database, String zone, LocalDate today, int maxFileMiB, IdleClock.Snapshot idle, boolean foodCatalog, boolean topicEmoji, boolean sharedIdle, boolean stopwatches, boolean placeCatalog, int transferMaxMiB) {}

    // Spring's normal /error dispatch is behind the browser login page.
    @ExceptionHandler(ResponseStatusException.class)
    public ResponseEntity<Void> apiError(ResponseStatusException failure) {
        return ResponseEntity.status(failure.getStatusCode()).build();
    }

    @GetMapping("/info")
    public Info info() {
        return new Info(1, sync.identity(), zone.getZoneId().getId(), LocalDate.now(zone.getZoneId()), limit(), idle.snapshot(), true, true, true, true, true, attachments.transferMiB());
    }

    public record Reports(Map<Long,List<String>> tags, List<DailyGoal> goals) {}

    public record Catalog(List<TopicCatalogController.Group> groups, List<TopicCatalogController.Category> categories,
                          List<TopicCatalogController.Topic> topics, Map<String, MobileFood> foods,
                          Map<Character, String> mealLabels, Map<String, String> emoji,
                          Map<String, com.turkerozturk.dtt.helper.ContextTopic.Place> places, Reports reports) {}

    @GetMapping("/catalog")
    @Transactional(readOnly = true)
    public Catalog catalog(@RequestHeader("X-DTT-Database") String database,
                           @RequestParam(defaultValue = "false") boolean reports) {
        sync.checkIdentity(database);
        var all = catalog.catalog();
        var viewer = reports ? new Reports(tags.tagsForTopics(all.topics().stream()
                .map(t -> Long.valueOf(t.id())).toList()), goals.definitions()) : null;
        return new Catalog(all.groups(), all.categories(), all.topics(), sync.foods(),
                FoodService.parseMealLabels(settings.get("customMealLabels", "")), sync.topicEmoji(), sync.places(), viewer);
    }

    @GetMapping("/day")
    public List<MobileSync.Item> day(@RequestHeader("X-DTT-Database") String database, @RequestParam LocalDate date) {
        sync.checkIdentity(database);
        return sync.day(date);
    }

    @PostMapping("/food/move")
    public MobileSync.Item moveFood(@RequestHeader("X-DTT-Database") String database,
                                    @RequestBody MobileSync.FoodMove move) {
        return sync.moveFood(database, move);
    }

    @PostMapping(value = "/apply", consumes = MediaType.APPLICATION_JSON_VALUE)
    public Reply apply(@RequestHeader("X-DTT-Database") String database,
                       @RequestHeader(value = "X-DTT-Check-Overlap", required = false) Boolean checkOverlap,
                       @RequestHeader(value = "X-DTT-Shared-Idle", defaultValue = "false") boolean sharedIdle,
                       @RequestHeader(value = "X-DTT-Interval-End", required = false) Long end,
                       @RequestHeader(value = "X-DTT-Device-Created-At", required = false) Long createdAt,
                       @RequestBody Change change) throws IOException {
        return sync.apply(database, change, null, checkOverlap != null ? checkOverlap : sharedIdle, end, sharedIdle, createdAt);
    }

    private int limit() { return Math.min(8, attachments.limitMiB()); }

    @PostMapping(value = "/file", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    public Reply upload(@RequestHeader("X-DTT-Database") String database, @RequestHeader("X-DTT-Change") String metadata,
                        HttpServletRequest request) throws IOException {
        sync.checkIdentity(database);
        Change change;
        try {
            change = json.readValue(Base64.getDecoder().decode(metadata), Change.class);
        } catch (IllegalArgumentException | IOException invalid) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        int max = limit() * 1024 * 1024;
        if (request.getContentLengthLong() > max) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        byte[] data = request.getInputStream().readNBytes(max + 1);
        if (data.length > max) throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE);
        return sync.apply(database, change, data);
    }
}

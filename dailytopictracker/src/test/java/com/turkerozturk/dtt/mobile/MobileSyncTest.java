package com.turkerozturk.dtt.mobile;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.turkerozturk.dtt.attachments.AttachmentSettings;
import com.turkerozturk.dtt.attachments.AttachmentStorage;
import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.mobile.MobileSync.Change;
import com.turkerozturk.dtt.mobile.MobileSync.Kind;
import com.turkerozturk.dtt.mobile.MobileSync.Reply;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.service.TopicService;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.sqlite.SQLiteDataSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class MobileSyncTest {
    private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
    private static final LocalDate DAY = LocalDate.of(2022, 1, 2);
    private static final long START = DAY.atStartOfDay(ZONE).toInstant().toEpochMilli();

    @TempDir Path dir;
    private JdbcTemplate db;
    private TransactionTemplate tx;
    private MobileSync service;
    private IdleClock clock;
    private String id;
    private final java.util.List<Long> updatedTopics = new java.util.ArrayList<>();

    @BeforeEach void setup() {
        var source = new SQLiteDataSource();
        source.setUrl("jdbc:sqlite:" + dir.resolve("sync.db"));
        Flyway.configure().dataSource(source).load().migrate();
        db = new JdbcTemplate(source);
        var manager = new DataSourceTransactionManager(source);
        tx = new TransactionTemplate(manager);
        var storage = new AttachmentStorage(db, new AttachmentSettings(null, null) {
            @Override public String directory() { return dir.resolve("attachments").toString(); }
            @Override public int limitMiB() { return 1; }
        }, manager);
        clock = new IdleClock(db, new TimerDaySettings(null, null, null) {
            @Override public DayBoundary current() { return new DayBoundary(ZONE, java.time.LocalTime.MIDNIGHT); }
        });
        service = new MobileSync(db, new AppTimeZoneProvider() {
            @Override public ZoneId getZoneId() { return ZONE; }
        }, new TopicService() {
            @Override public void updateTopicStatus(Long topic) { updatedTopics.add(topic); }
        }, null, null, storage, new ObjectMapper().findAndRegisterModules(), clock);
        db.update("INSERT INTO category_groups(id,name,priority,background_color) VALUES(1,'Group',0,'#ffffff')");
        db.update("INSERT INTO categories(id,name,category_group_number) VALUES(1,'Home',1)");
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES (1,'Walk',1,3)");
        id = service.identity();
    }

    @Test void appendIsIdempotentAndPreservesTheExistingEntry() {
        var first = submit(new Change(UUID.randomUUID().toString(), 1, DAY, "new", Kind.SET,
                2, "a20\n", 120L, null, null), null);
        var append = new Change(UUID.randomUUID().toString(),1,DAY,first.revision(),Kind.APPEND,
                null,"2026-12-29 19:35:00\nmemo",null,null,null);
        assertTrue(submit(append,null).applied());
        var result = submit(append,null).current();
        assertEquals(2,result.status());
        assertEquals(120,result.seconds());
        assertEquals("a20\n2026-12-29 19:35:00\nmemo",result.note());
        assertFalse(submit(new Change(UUID.randomUUID().toString(),1,DAY,"new",Kind.APPEND,
                null,"more",null,null,null),null).applied());
    }

    @Test void mobileTopicWritesAreDisabledByDefaultAndBoundToDatabase() {
        var disabled = new com.turkerozturk.dtt.helper.SettingHelper(null, null) {
            @Override public Boolean getBoolean(String key, Boolean fallback) { return fallback; }
        };
        var editor = new MobileTopicEditor(db, disabled, null, null, null, null, null, null, service, null);
        var edit = new MobileTopicEditor.Edit(1, "old", null);
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> editor.details(id, 1)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> editor.edit(id, edit)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> editor.delete(id, edit)).getStatusCode());
        assertEquals(HttpStatus.FORBIDDEN, assertThrows(ResponseStatusException.class,
                () -> editor.upload(id, "", null)).getStatusCode());
        assertEquals(HttpStatus.PRECONDITION_FAILED, assertThrows(ResponseStatusException.class,
                () -> editor.delete("wrong", edit)).getStatusCode());
    }

    @Test void transferLimitOnlyAffectsNewWritesAndFailuresLeaveNoPartialItems() throws Exception {
        var settings = new AttachmentSettings(null,null) {
            int mib = 2;
            @Override public String directory() { return dir.resolve("store").toString(); }
            @Override public int transferMiB() { return mib; }
        };
        var store = new TransferStore(service,settings);
        byte[] data = new byte[1048577];
        new java.util.Random(42).nextBytes(data);
        var item = store.save(id,"\u200eİş (1) + Çay.txt",-1,new java.io.ByteArrayInputStream(data));
        assertEquals("İş (1) + Çay.txt",item.name());
        settings.mib = 1;
        try (var open = store.open(id,item.id(),false)) {
            assertArrayEquals(data,open.data().readAllBytes());
        }
        for (int declared : new int[]{-1,data.length}) {
            var failure = assertThrows(ResponseStatusException.class,() ->
                    store.save(id,"binary",declared,new java.io.ByteArrayInputStream(data)));
            assertEquals(HttpStatus.PAYLOAD_TOO_LARGE,failure.getStatusCode());
        }
        assertEquals("length",assertThrows(ResponseStatusException.class,() ->
                store.save(id,"a.txt",3,new java.io.ByteArrayInputStream(new byte[2]))).getReason());
        assertEquals("empty",assertThrows(ResponseStatusException.class,() ->
                store.save(id,"a.zip",0,new java.io.ByteArrayInputStream(new byte[0]))).getReason());
        assertEquals(java.util.List.of(item),store.list(id));
    }

    @Test void independentTransfersRemainPrivateToOneDatabase() throws Exception {
        var store = new TransferStore(service, new AttachmentSettings(null, null) {
            @Override public String directory() { return dir.resolve("store").toString(); }
            @Override public int transferMiB() { return 100; }
        });
        byte[] note = " Şeker & <script>\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var first = store.save(id, null, -1, new java.io.ByteArrayInputStream(note));
        byte[] bytes = new byte[131077];
        new java.util.Random(123).nextBytes(bytes);
        var second = store.save(id, "İş 2.apk", bytes.length, new java.io.ByteArrayInputStream(bytes));
        assertEquals(2, store.list(id).size());
        assertArrayEquals(note, store.text(id, first.id()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try (var opened = store.open(id, second.id(), false)) {
            assertEquals(second, opened.item());
            assertArrayEquals(bytes, opened.data().readAllBytes());
        }
        assertThrows(ResponseStatusException.class, () -> store.text(id, second.id()));
        assertThrows(ResponseStatusException.class, () -> store.delete("other", first.id()));
        assertThrows(ResponseStatusException.class, () -> store.save(id, "../a", -1, new java.io.ByteArrayInputStream(note)));
        assertThrows(ResponseStatusException.class, () -> store.save(id, "a", 1000, new java.io.ByteArrayInputStream(note)));
        assertThrows(ResponseStatusException.class, () -> store.save(id, null, -1, new java.io.ByteArrayInputStream(bytes)));
        store.delete(id, first.id());
        assertEquals(java.util.List.of(second), store.list(id));
    }

    @Test void twoPhonesCanRetryANameWithoutCreatingTwoTopics() {
        var commands = new com.turkerozturk.dtt.commands.CommandCaptureService(null, null, null, db, null,
                null, null, null, null, null, null, null) {
            @Override public long createUncategorizedTopic(String name) {
                db.update("INSERT INTO topics(id,name,category_id,weight) VALUES (2,?,1,3)", name);
                return 2L;
            }
        };
        var resolver = new MobileTopics(db, commands);
        var draft = new MobileTopics.Draft(UUID.randomUUID(), " Mutfak ");
        assertThrows(ResponseStatusException.class, () -> resolver.resolve("wrong", draft));
        assertEquals(2, tx.execute(status -> resolver.resolve(id, draft)).id());
        assertEquals(2, resolver.resolve(id, draft).id());
        assertEquals(2, resolver.resolve(id, new MobileTopics.Draft(UUID.randomUUID(), "mutfak")).id());
        assertThrows(ResponseStatusException.class, () -> resolver.resolve(id, new MobileTopics.Draft(draft.operation(), "X")));
        assertEquals(1, db.queryForObject("SELECT count(*) FROM topics WHERE name='Mutfak'", Integer.class));
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES (3,'mutfak',1,3)");
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () ->
                resolver.resolve(id, new MobileTopics.Draft(UUID.randomUUID(), "Mutfak"))).getStatusCode());
        assertEquals(2, resolver.resolve(id, draft).id());
    }

    private Reply submit(Change c, byte[] file) {
        return tx.execute(status -> {
            try { return service.apply(id, c, file); }
            catch (IOException e) { throw new UncheckedIOException(e); }
        });
    }

    @Test void reportDataTravelsWithoutChangingTheEntryRevision() throws Exception {
        var result = submit(add("new", START+4000),null);
        var mapper = new ObjectMapper().findAndRegisterModules();
        var item = mapper.readTree(mapper.writeValueAsString(service.day(DAY))).get(0);
        assertEquals(result.revision(),item.path("revision").asText());
        assertEquals(START+4000,item.path("intervals").get(0).get(0).asLong());
        assertEquals(START+94000,item.path("intervals").get(0).get(1).asLong());
        var tags = new com.turkerozturk.dtt.service.TopicTagService(
                new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db),"en");
        var goals = new com.turkerozturk.dtt.goals.DailyGoals(db,null,mapper);
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES(1,'walk')");
        db.update("UPDATE topics SET description='private' WHERE id=1");
        goals.save(new com.turkerozturk.dtt.goals.DailyGoal(null,"Daily walk",
                com.turkerozturk.dtt.goals.DailyGoal.Scope.TAGS,null,java.util.List.of("walk"),
                com.turkerozturk.dtt.goals.DailyGoal.Rule.ANY,1,30,null,3,"",DAY,null));
        var settings = new com.turkerozturk.dtt.helper.SettingHelper(null,null) {
            @Override public String get(String key,String fallback) { return fallback; }
        };
        var controller = new MobileController(service,null,clock,null,
                new com.turkerozturk.dtt.bridge.TopicCatalogController(db),tags,goals,null,null,mapper,settings);
        assertNull(controller.catalog(id,false).reports());
        var catalog = controller.catalog(id,true);
        assertEquals(java.util.Set.of("Home","walk"),java.util.Set.copyOf(catalog.reports().tags().get(1L)));
        assertEquals(30,catalog.reports().goals().get(0).minutes());
        assertEquals(DAY.toString(),mapper.readTree(mapper.writeValueAsString(catalog))
                .at("/reports/goals/0/starts").asText());
        assertFalse(mapper.writeValueAsString(catalog).contains("private"));
        assertThrows(ResponseStatusException.class, () -> controller.catalog("wrong",true));
    }

    @Test void tagTrendsCarryOddSecondsAcrossDatesWithoutChangingPieShares() {
        var jdbc = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db);
        var stats = new com.turkerozturk.dtt.service.EntryTimeStatistics(jdbc,
                new AppTimeZoneProvider() { @Override public ZoneId getZoneId() { return ZONE; } },
                new com.turkerozturk.dtt.service.TopicTagService(jdbc,"en"));
        db.update("INSERT INTO topic_tags(topic_id,tag) VALUES(1,'a'),(1,'b'),(1,'c')");
        for(int offset : new int[]{0,2})
            db.update("INSERT INTO entries(topic_id,date_millis_ymd,status,duration_seconds) VALUES(1,?,1,5)",
                    DAY.plusDays(offset).atStartOfDay(ZONE).toInstant().toEpochMilli());
        var report = stats.byTag(DAY,DAY.plusDays(2),java.util.List.of("a","b"),true);
        assertEquals(10,report.seconds().intValueExact());
        for (var row : report.rows()) {
            assertEquals(5,row.seconds().intValueExact());
            assertEquals(row.seconds(),row.daily().values().stream().reduce(java.math.BigInteger.ZERO,java.math.BigInteger::add));
        }
        assertEquals("2022-01-02:3,2022-01-04:2", report.rows().get(0).series());
        assertEquals("2022-01-02:2,2022-01-04:3", report.rows().get(1).series());
        assertEquals(4, stats.byTag(DAY,DAY,java.util.List.of(),false).rows().size());
        assertTrue(stats.byTag(DAY,DAY,java.util.List.of(),true).rows().isEmpty());
    }

    private Change add(String revision, long start) {
        return new Change(UUID.randomUUID().toString(), 1, DAY, revision, Kind.ADD, null, null, 90L, start, null);
    }

    @Test void preservesOriginalDateAndDoesNotRepeatAPreviouslyCommittedCredit() {
        var c = add("new", START + 4000);
        var result = submit(c, null);
        assertEquals(result, submit(c, null));
        assertTrue(service.day(DAY.plusDays(2)).isEmpty());
        assertEquals(90, service.day(DAY).get(0).seconds());
        assertEquals(1, service.day(DAY).get(0).count());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM entry_time_intervals", Integer.class));
        db.update("UPDATE entries SET status=1");
        var replay = submit(c, null);
        assertTrue(replay.applied());
        assertEquals(result.revision(), replay.revision());
        assertNotEquals(result.revision(), replay.current().revision());
        var stale = submit(add(result.revision(), START), null);
        assertFalse(stale.applied());
        assertEquals(90, stale.current().seconds());
        assertEquals(1, stale.current().status());
    }

    @Test void databaseMismatchBadDateAndReusedIdCannotWrite() {
        assertEquals(HttpStatus.PRECONDITION_FAILED,
                assertThrows(ResponseStatusException.class, () -> service.apply("another", add("new", START), null)).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> submit(add("new", START - 1), null));
        assertTrue(service.day(DAY).isEmpty());
        var c = add("new", START);
        submit(c, null);
        var changed = new Change(c.operation(), 1, DAY, "new", Kind.SET, 1, "overwrite", null, null, null);
        assertEquals(HttpStatus.CONFLICT,
                assertThrows(ResponseStatusException.class, () -> submit(changed, null)).getStatusCode());
        assertEquals(1, db.queryForObject("SELECT count(*) FROM mobile_receipts", Integer.class));
    }

    @Test void filesShareTheReceiptTransactionAndChangeTheDeletionRevision() throws IOException {
        var create = new Change(UUID.randomUUID().toString(), 1, DAY, "new", Kind.SET, 1, "Yürüyüş", null, null, null);
        var saved = submit(create, null);
        assertEquals(3, db.queryForObject("SELECT weight_snapshot FROM entries", Integer.class));
        var file = new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.FILE,
                null, null, null, null, "not.txt");
        byte[] bytes = {65, 66, 67};
        tx.executeWithoutResult(status -> { submit(file, bytes); status.setRollbackOnly(); });
        try (var children = Files.list(dir.resolve("attachments"))) { assertEquals(0, children.count()); }
        var receipt = submit(file, bytes);
        assertEquals(receipt, submit(file, bytes));
        assertEquals(1, receipt.current().attachments());
        var staleDelete = new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.DELETE,
                null, null, null, null, null);
        assertFalse(submit(staleDelete, null).applied());
        assertEquals("Yürüyüş", service.day(DAY).get(0).note());
    }

    @Test void twoPhonesCanAddAdjacentTimeButNeedConfirmationForOverlap() throws Exception {
        var original = add("new", START);
        var created = service.apply(id, original, null, true);
        assertEquals(created, service.apply(id, original, null, true));
        var other = add("new", START + 60_000);
        var conflict = service.apply(id, other, null, true);
        assertFalse(conflict.applied());
        assertTrue(conflict.overlap());
        var current = add(conflict.revision(), START + 60_000);
        assertTrue(service.apply(id, current, null, true).overlap());
        var adjacent = service.apply(id, add(conflict.revision(), START + 90_000), null, true);
        assertTrue(adjacent.applied());
        assertEquals(180, adjacent.current().seconds());
        assertTrue(service.apply(id, current, null, false).overlap());
        assertTrue(service.apply(id, add(adjacent.revision(), START + 60_000), null, false).applied());
    }

    private IdleHandoff handoff(long start) {
        db.update("UPDATE idle_clock SET idle_since=?", start);
        return new IdleHandoff(service, clock);
    }

    private IdleHandoff.Contact phone(UUID device, long since, UUID receipt) {
        return new IdleHandoff.Contact(device, since, System.currentTimeMillis(), ZONE.getId(), receipt, receipt != null, false);
    }

    @Test void phoneCanReplaceHoursWithEightMinutesFortyWithoutWritingAnyTime() {
        long now = System.currentTimeMillis(), web = now - 7200000, mobile = now - 520000;
        var h = handoff(web);
        var request = new IdleHandoff.Publish(mobile, now, ZONE.getId(), web);
        assertThrows(ResponseStatusException.class, () -> h.publish("other", request));
        assertThrows(ResponseStatusException.class, () ->
                h.publish(id, new IdleHandoff.Publish(mobile, now + 60000, ZONE.getId(), web)));
        assertThrows(ResponseStatusException.class, () ->
                h.publish(id, new IdleHandoff.Publish(mobile, now, "UTC", web)));
        var adopted = tx.execute(status -> h.publish(id, request));
        assertEquals(mobile, adopted.since());
        assertEquals(mobile, h.directory().clock().since());
        assertEquals(HttpStatus.CONFLICT, assertThrows(ResponseStatusException.class, () -> h.publish(id, request)).getStatusCode());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entries", Integer.class));
        assertEquals(0, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
    }

    @Test void webWaitsForCommitFromTheSelectedPhoneAndRejectsStaleClocks() {
        long now = System.currentTimeMillis(), web = now - 520000, mobile = now - 7200000;
        UUID one = UUID.randomUUID(), two = UUID.randomUUID();
        var h = handoff(web);
        assertNull(h.contact(id, phone(one, mobile, null)).offer());
        h.contact(id, phone(two, mobile, null));
        assertEquals(2, h.directory().phones().size());
        var send = new IdleHandoff.Send(id, one, mobile, web);
        var ticket = h.send(send).ticket();
        assertEquals(ticket, h.send(send).ticket());
        assertNull(h.contact(id, phone(two, web, ticket)).offer());
        var message = h.contact(id, phone(one, mobile, null));
        assertEquals(ticket, message.offer().ticket());
        assertEquals(mobile, message.offer().expected());
        assertEquals(web, message.clock().since());
        assertEquals(IdleHandoff.Outcome.WAITING, h.status(ticket).outcome());
        assertNull(h.contact(id, phone(one, web, ticket)).offer());
        assertEquals(IdleHandoff.Outcome.SAVED, h.status(ticket).outcome());
        assertThrows(ResponseStatusException.class, () -> h.send(send));

        h.contact(id, phone(one, mobile, null));
        var next = h.send(send).ticket();
        assertNull(h.contact(id, phone(one, mobile + 1000, null)).offer());
        assertEquals(IdleHandoff.Outcome.DECLINED, h.status(next).outcome());
        h.contact(id, phone(one, mobile, null));
        var last = h.send(send).ticket();
        db.update("UPDATE idle_clock SET idle_since=?", web + 3000);
        assertNull(h.contact(id, phone(one, mobile, null)).offer());
        assertEquals(IdleHandoff.Outcome.DECLINED, h.status(last).outcome());
        assertEquals(IdleHandoff.Outcome.EXPIRED, h.status(UUID.randomUUID()).outcome());
    }

    @Test void neitherDirectionCanOfferAnAlreadyRecordedInterval() {
        var h = handoff(START - 1000);
        submit(add("new", START), null);
        var device = UUID.randomUUID();
        var web = h.contact(id, phone(device, START + 100000, null)).clock();
        assertFalse(web.available());
        assertEquals(START + 90000, web.recordedUntil());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                () -> h.send(new IdleHandoff.Send(id, device, START + 100000, web.since()))).getStatusCode());
        assertEquals(HttpStatus.UNPROCESSABLE_ENTITY, assertThrows(ResponseStatusException.class,
                () -> h.publish(id, new IdleHandoff.Publish(START, web.now(), web.zone(), web.since()))).getStatusCode());
        assertEquals(web.since(), h.directory().clock().since());
        assertTrue(h.publish(id, new IdleHandoff.Publish(START + 90000, web.now(), web.zone(), web.since())).available());
    }

    @Test void splitMidnightPreservesExactBoundsAndOldRetrySemantics() throws IOException {
        var first = new Change(UUID.randomUUID().toString(), 1, DAY.minusDays(1), "new",
                Kind.ADD, null, null, 1L, START - 1750, null);
        var second = new Change(UUID.randomUUID().toString(), 1, DAY, "new",
                Kind.ADD, null, null, 3L, START, null);
        var reply = service.apply(id, first, null, true, START);
        assertEquals(reply, service.apply(id, first, null, true, START));
        assertThrows(ResponseStatusException.class, () -> service.apply(id, first, null, true, START - 1));
        assertThrows(ResponseStatusException.class, () -> service.apply(id, second, null, true, START + 2000));
        assertTrue(service.apply(id, second, null, true, START + 2250).applied());
        assertEquals(java.util.List.of(START, START + 2250),
                db.queryForList("SELECT ended_at FROM entry_time_intervals ORDER BY started_at", Long.class));
        assertEquals(4, db.queryForObject("SELECT sum(duration_seconds) FROM entries", Integer.class));
    }

    private Change portion(String revision, String expression) {
        return new Change(UUID.randomUUID().toString(), 1, DAY, revision, Kind.FOOD,
                null, expression, null, null, null);
    }

    @Test void placeVisitPrependsOnceWithoutActivityCredit() {
        var previous = submit(new Change(UUID.randomUUID().toString(), 1, DAY, "new", Kind.SET,
                0, "old", 60L, null, null), null);
        var visit = new Change(UUID.randomUUID().toString(), 1, DAY, previous.revision(), Kind.VISIT,
                null, "went Taksim", null, null, null);
        assertTrue(service.places().isEmpty());
        assertThrows(ResponseStatusException.class, () -> submit(visit, null));
        db.update("UPDATE topics SET description=? WHERE id=1", "#place\nlatitude=41,02\nlongitude: 29\nradius 50\n\nprivate");
        var p = service.places().get("1");
        assertEquals(50, p.radius());
        assertEquals("41.02", p.latitude());
        assertEquals("29", p.longitude());
        var saved = submit(visit, null);
        assertEquals(saved, submit(visit, null));
        assertEquals("went Taksim\nold", saved.current().note());
        assertEquals(1, saved.current().status());
        assertEquals(60, saved.current().seconds());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entry_time_intervals", Integer.class));
    }

    @Test void offlineTilesReceiveUnicodeOnlyForSupportedTopicIcons() {
        assertTrue(service.topicEmoji().isEmpty());
        db.update("UPDATE topics SET icon_key='twemoji:1f34e' WHERE id=1");
        db.update("INSERT INTO topics(id,name,category_id,weight,icon_key) VALUES(2,'Tea',1,1,'twemoji:2615'),"
                + "(3,'Trip',1,1,'custom:trip.svg'),(4,'Other',1,1,'twemoji:110000')");
        assertEquals(java.util.Map.of("1", "🍎", "2", "☕"), service.topicEmoji());
    }

    @Test void mobileFoodCatalogUsesBothWebFormatsAndOnlyTheFirstLineMarker() {
        db.update("UPDATE topics SET description=? WHERE id=1", "#food\r\nkcal 450\r\nfat=2,5\r\nprotein: 15\r\ndefault 40,5\r\n\r\nprivate note");
        db.update("INSERT INTO topics(id,name,category_id,weight,description) VALUES(2,'B',1,1,?)",
                "#food\n125\n5\n10\n8\n1,5\n0.4\n2\n3");
        db.update("INSERT INTO topics(id,name,category_id,weight,description) VALUES(3,'C',1,1,?)", "#foodie\n92");
        db.update("INSERT INTO topics(id,name,category_id,weight,description) VALUES(4,'D',1,1,?)", "other\n#food\n30");
        var foods = service.foods();
        assertEquals(2, foods.size());
        assertEquals(40.5, foods.get("1").defaultGrams());
        assertEquals(450, foods.get("1").kcal());
        assertEquals(2.5, foods.get("1").fat());
        assertEquals(15, foods.get("1").protein());
        assertEquals(new MobileFood(125, 5, 10, 8, 1.5, .4, 2, 3, 0), foods.get("2"));
        assertFalse(foods.toString().contains("private"));
    }

    @Test void movingFoodKeepsTheEntryAndNeverOverwritesAnotherDayItem() {
        db.update("UPDATE topics SET description='#food' WHERE id=1");
        db.update("INSERT INTO topics(id,name,category_id,weight,description) VALUES(2,'Milk',1,1,'#food')");
        db.update("INSERT INTO topics(id,name,category_id,weight) VALUES(3,'Home',1,1)");
        var saved = submit(portion("new", "a40+b20x2"), null).current();
        var source = submit(new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.SET,
                2, "a40+b20x2\r\nmy note", 180L, null, null), null).current();
        var command = new MobileSync.FoodMove(DAY, 1, 2, source.revision());
        assertEquals(HttpStatus.PRECONDITION_FAILED, assertThrows(ResponseStatusException.class,
                () -> service.moveFood("other", command)).getStatusCode());
        assertThrows(ResponseStatusException.class, () -> service.moveFood(id,
                new MobileSync.FoodMove(DAY, 1, 2, saved.revision())));
        assertThrows(ResponseStatusException.class, () -> service.moveFood(id,
                new MobileSync.FoodMove(DAY, 1, 3, source.revision())));
        db.update("INSERT INTO entries(topic_id,date_millis_ymd,status) VALUES (2,?,1)", START);
        assertThrows(ResponseStatusException.class, () -> service.moveFood(id, command));
        assertEquals(2, service.day(DAY).size());
        db.update("DELETE FROM entries WHERE topic_id=2");
        updatedTopics.clear();
        var moved = tx.execute(status -> service.moveFood(id, command));
        assertNotNull(moved);
        assertEquals(java.util.List.of(1L, 2L), updatedTopics);
        assertEquals(2, moved.topicId());
        assertEquals(source.id(), moved.id());
        assertEquals(source.note(), moved.note());
        assertEquals(source.seconds(), moved.seconds());
        assertEquals(source.status(), moved.status());
        assertNotEquals(source.revision(), moved.revision());
        assertThrows(ResponseStatusException.class, () -> service.moveFood(id, command));
        assertEquals(java.util.List.of(moved), service.day(DAY));
    }

    @Test void sameFoodCanBeAddedFromTwoDevicesAndRetriedWithoutLosingTheNote() {
        db.update("UPDATE topics SET description='#food' WHERE id=1");
        var first = portion("new", "a40");
        var saved = submit(first, null);
        assertEquals(1, saved.current().status());
        var annotated = submit(new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.SET,
                2, "a40\r\nnot + 123", 180L, null, null), null);
        var next = portion(saved.revision(), "b50");
        assertFalse(submit(next, null).applied());
        var retry = new Change(next.operation(), 1, DAY, annotated.revision(), Kind.FOOD, null, "b50", null, null, null);
        var second = submit(retry, null);
        assertEquals(second, submit(retry, null));
        var item = second.current();
        assertEquals("a40+b50\r\nnot + 123", item.note());
        assertEquals(180, item.seconds());
        assertEquals(2, item.status());
        assertEquals(90.0, com.turkerozturk.dtt.helper.FoodParser.extractMealGrams(item.note())
                .values().stream().mapToDouble(Double::doubleValue).sum());
        assertTrue(submit(first, null).applied());
        assertEquals(item, service.day(DAY).get(0));
        var third = submit(portion(item.revision(), "a2x12,5+5"), null);
        assertEquals("a40+b50+a2x12,5+5\r\nnot + 123", third.current().note());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM entry_time_intervals", Integer.class));
    }

    @Test void rejectInvalidServingsAndRemovedFoodMarkersWithoutCreatingAnEntry() {
        assertThrows(ResponseStatusException.class, () -> submit(portion("new", "80"), null));
        db.update("UPDATE topics SET description='#food' WHERE id=1");
        for (String bad : new String[]{"", "0", "a10+", "a-40", "x", "b5\ntext", "a2x0", "NaN"})
            assertThrows(ResponseStatusException.class, () -> submit(portion("new", bad), null));
        assertTrue(service.day(DAY).isEmpty());
        assertEquals("a20\nold note", MobileFood.append("old note", "a20"));
        assertThrows(ResponseStatusException.class, () -> MobileFood.append("a20+?", "b50"));
    }

    @Test void resumeFromLastRecordedEndRequiresAnUnchangedClockAndInterval() {
        var h = handoff(START - 1000);
        submit(add("new", START), null);
        var request = new IdleHandoff.Resume(id, START - 1000, START + 90000);
        assertThrows(ResponseStatusException.class, () -> h.resume(new IdleHandoff.Resume(id, START - 1000, START + 100)));
        var result = tx.execute(s -> h.resume(request));
        assertEquals(START + 90000, result.since());
        assertThrows(ResponseStatusException.class, () -> h.resume(request));
        assertThrows(ResponseStatusException.class, () -> h.resume(new IdleHandoff.Resume("wrong", START - 1000, START + 90000)));
        assertEquals(90L, service.day(DAY).get(0).seconds());
    }

    private Reply shared(Change change, boolean checkOverlap, Long end) {
        return tx.execute(status -> {
            try { return service.apply(id, change, null, checkOverlap, end, true); }
            catch (IOException failure) { throw new UncheckedIOException(failure); }
        });
    }

    @Test void aPhoneCreditMovesTheClockForOtherPhonesAndRejectsAnOldBrowserClaim() {
        var exchange = handoff(START);
        var previous = new IdleClock.Claim(START, START + 120_000);
        var edit = add("new", START);
        var result = shared(edit, true, null);
        var contact = exchange.contact(id, new IdleHandoff.Contact(UUID.randomUUID(), START, System.currentTimeMillis(),
                ZONE.getId(), null, null, true));
        assertTrue(contact.sharedIdle());
        assertTrue(exchange.directory().phones().get(0).shared());
        assertEquals(START + 90_000, contact.clock().since());
        assertTrue(contact.clock().available());
        assertEquals(START + 90_000, exchange.directory().clock().since());
        assertThrows(ResponseStatusException.class, () -> clock.claim(previous));
        assertEquals(30, clock.claim(new IdleClock.Claim(START + 90_000, START + 120_000)));
        assertEquals(result, shared(edit, true, null));
        assertEquals(START + 120_000, clock.state().since());
        assertEquals(90, service.day(DAY).get(0).seconds());
    }

    @Test void sharedCreditsAreAtomicAndOutOfOrderPartsRetireOnlyTheirOwnHistory() {
        handoff(START);
        var second = add("new", START + 90_000);
        tx.executeWithoutResult(s -> { shared(second, true, null); s.setRollbackOnly(); });
        assertEquals(START, clock.state().since());
        assertTrue(service.day(DAY).isEmpty());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM mobile_receipts", Integer.class));
        var result = shared(second, true, null);
        assertEquals(START + 180_000, clock.state().since());
        assertEquals(START + 90_000, db.queryForObject("SELECT ended_at FROM idle_time_history", Long.class));
        assertTrue(shared(add(result.revision(), START), true, null).applied());
        assertEquals(START + 180_000, clock.state().since());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM idle_time_history", Integer.class));
        assertEquals(180, service.day(DAY).get(0).seconds());
    }

    @Test void sharedModeCatchesOverlapsOnADifferentTopicAndAllowsExplicitConfirmation() {
        handoff(START);
        db.update("INSERT INTO topics(id,name,category_id) VALUES (2,'Laundry',1)");
        db.update("INSERT INTO entries(id,topic_id,date_millis_ymd,status) VALUES (9,2,?,1)", START);
        db.update("INSERT INTO entry_time_intervals(entry_id,started_at,ended_at) VALUES(9,?,?)", START, START + 10_000);
        db.update("UPDATE idle_clock SET idle_since=?", START + 10_000);
        var late = add("new", START);
        var conflict = shared(late, true, null);
        assertTrue(conflict.overlap());
        assertFalse(conflict.applied());
        assertEquals(START + 10_000, clock.state().since());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM mobile_receipts", Integer.class));
        assertTrue(shared(late, false, null).applied());
        assertEquals(START + 90_000, clock.state().since());
    }

    @Test void offlineDaysNeverRewindAResetAndRunningCountdownIsNotReplaced() {
        handoff(START + 86_400_000);
        assertTrue(shared(add("new", START), true, null).applied());
        assertEquals(START + 86_400_000, clock.state().since());
        long deadline = System.currentTimeMillis() + 120_000;
        db.update("INSERT INTO countdown_reservation(id,run_id,expires_at) VALUES (1,?,?)",
                UUID.randomUUID().toString(), deadline);
        var request = add(service.day(DAY).get(0).revision(), START + 90_000);
        assertEquals(HttpStatus.LOCKED, assertThrows(ResponseStatusException.class,
                () -> shared(request, true, null)).getStatusCode());
        assertEquals(deadline, db.queryForObject("SELECT idle_since FROM idle_clock", Long.class));
        assertEquals(90, service.day(DAY).get(0).seconds());
    }

    @Test void sharedClockPreservesFractionalMidnightAndDoesNotMoveForStatusOrNotes() {
        handoff(START - 1750);
        var first = new Change(UUID.randomUUID().toString(), 1, DAY.minusDays(1), "new",
                Kind.ADD, null, null, 1L, START - 1750, null);
        var second = new Change(UUID.randomUUID().toString(), 1, DAY, "new",
                Kind.ADD, null, null, 3L, START, null);
        assertTrue(shared(first, true, START).applied());
        var saved = shared(second, true, START + 2250);
        assertEquals(START + 2250, clock.state().since());
        assertTrue(shared(new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.SET,
                1, "Note", 20L, null, null), true, null).applied());
        assertEquals(START + 2250, clock.state().since());
    }

    @Test void offlineCreationTimeIsKeptSeparatelyFromTheAuditAndCannotBeReplaced() throws IOException {
        var request = new Change(UUID.randomUUID().toString(), 1, DAY, "new", Kind.SET,
                1, "Lunch", null, null, null);
        var saved = service.apply(id, request, null, false, null, false, START + 1234);
        assertTrue(saved.applied());
        assertTrue(service.apply(id, request, null, false, null, false, START + 5678).applied());
        var edit = new Change(UUID.randomUUID().toString(), 1, DAY, saved.revision(), Kind.SET,
                2, "Edited", null, null, null);
        assertTrue(service.apply(id, edit, null, false, null, false, START + 6789).applied());
        assertEquals(START + 1234, db.queryForObject("SELECT device_created_at_ms FROM entries",Long.class));
        assertTrue(db.queryForObject("SELECT occurred_at_ms FROM entries_audit WHERE operation='INSERT' AND subject='ENTRY'",
                Long.class) > START + 86400000);
    }
}

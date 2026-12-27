package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

public class PhoneClockTest {
    private static final String ZONE = "Europe/Istanbul";
    private static final LocalDate DAY = LocalDate.of(2026, 12, 21);
    private static final long MIDNIGHT = DAY.atStartOfDay(ZoneId.of(ZONE)).toInstant().toEpochMilli();
    private final Vault vault = new JournalTest.Memory();
    private final Journal journal = new Journal(vault, "home");
    private final PhoneClock phone;

    public PhoneClockTest() {
        vault.put("server/home", obj("zone", ZONE, "database", "test"));
        vault.put("active", obj("profile", "home"));
        vault.put("clock/home", obj("since", MIDNIGHT, "muted", true, "lastAlarm", MIDNIGHT));
        phone = new PhoneClock(journal);
    }

    private static JSONObject web(long start) {
        return obj("zone", ZONE, "since", start, "now", MIDNIGHT + 100000, "recordedUntil", 0);
    }

    private void credit(long start, long seconds) {
        var shares = new LinkedHashMap<String, Long>();
        shares.put("1", seconds);
        journal.credit(start, start + seconds * 1000, shares);
    }

    @Test public void cachedStartSurvivesRestartAndAcceptingItDoesNotEditEntries() {
        assertFalse(phone.enabled);
        phone.enable(true);
        PhoneClock.cache(journal, web(MIDNIGHT - 420000));
        PhoneClock.cache(journal, obj("since", 1, "now", MIDNIGHT, "zone", ZONE, "recordedUntil", 0));
        PhoneClock.cache(journal, obj("since", 2, "now", MIDNIGHT + 200000, "zone", "UTC", "recordedUntil", 0));
        assertEquals(MIDNIGHT, phone.start(MIDNIGHT + 100000));
        var again = new PhoneClock(new Journal(vault, "home"));
        assertTrue(again.enabled);
        assertEquals(phone.device, again.device);
        assertEquals(8, phone.code().length());
        assertFalse(new PhoneClock(new Journal(vault, "work")).cached().has("since"));
        again.adopt(again.cached(), MIDNIGHT, MIDNIGHT + 100000);
        assertTrue(journal.pending().isEmpty());
        assertTrue(journal.clock().optBoolean("muted"));
        assertFalse(journal.clock().has("lastAlarm"));
        long later = MIDNIGHT + 160000;
        var ack = phone.contact(later, "ticket", true);
        assertEquals("ticket", ack.optString("receipt"));
        assertTrue(ack.optBoolean("saved"));
        assertEquals(580000, later - ack.optLong("since"));
        assertThrows(IllegalStateException.class, () -> credit(MIDNIGHT, 30));
    }

    @Test public void staleDeviceWrongProfileAndOverlapsCannotReplaceThePhoneClock() {
        long now = MIDNIGHT + 100000;
        var valid = web(now - 10000);
        assertThrows(IllegalStateException.class, () -> phone.adopt(valid, MIDNIGHT - 1, now));
        assertThrows(IllegalStateException.class, () -> phone.adopt(web(now + 1), MIDNIGHT, now));
        assertThrows(IllegalStateException.class, () -> phone.adopt(
                obj("since", MIDNIGHT, "now", now, "zone", ZONE, "recordedUntil", now), MIDNIGHT, now));
        vault.put("active", obj("profile", "work"));
        assertThrows(IllegalStateException.class, () -> phone.adopt(valid, MIDNIGHT, now));
        vault.put("active", obj("profile", "home"));
        credit(MIDNIGHT, 60);
        long expected = MIDNIGHT + 60000;
        assertThrows(IllegalStateException.class, () -> phone.adopt(web(MIDNIGHT), expected, now));
        vault.put("clock/home", obj("since", expected)); // pending from an older release
        assertThrows(IllegalStateException.class, () -> phone.adopt(web(MIDNIGHT), expected, now));
        assertEquals(expected, phone.start(now));
        phone.adopt(valid, expected, now);
        assertEquals(1, journal.pending().size());
    }

    @Test public void offlineManualStartUsesServerDateAndRejectsFutureOrInvalidTimes() {
        long now = MIDNIGHT + 600000;
        assertEquals(MIDNIGHT - 300000, phone.manualStart("23:55", true, now));
        assertEquals(MIDNIGHT + 90000, phone.manualStart("00:01:30", false, now));
        assertThrows(IllegalArgumentException.class, () -> phone.manualStart("00:11", false, now));
        assertThrows(IllegalArgumentException.class, () -> phone.manualStart("24:00", true, now));
        assertThrows(IllegalArgumentException.class, () -> phone.manualStart("01:75", false, now));
    }

    @Test public void webStartBeforeMidnightCreditsTheCorrectCalendarDays() {
        long start = MIDNIGHT - 300000, now = MIDNIGHT + 600000;
        phone.adopt(web(start), MIDNIGHT, now);
        credit(start, 900);
        assertEquals(300, journal.prepare(DAY.minusDays(1).toString(), "1").optLong("seconds"));
        assertEquals(600, journal.prepare(DAY.toString(), "1").optLong("seconds"));
        assertEquals(now, phone.start(now));
        assertFalse(journal.clock().optBoolean("transferred"));
        assertEquals(MIDNIGHT + 86400000, phone.start(now + 86400000));
    }

    @Test public void fractionalMidnightDoesNotCreateARoundingGapOrRepeatASecond() {
        long start = MIDNIGHT - 1750;
        phone.adopt(web(start), MIDNIGHT, MIDNIGHT + 100000);
        credit(start, 4);
        var yesterday = journal.prepare(DAY.minusDays(1).toString(), "1");
        var today = journal.prepare(DAY.toString(), "1");
        assertEquals(start, yesterday.optLong("start"));
        assertEquals(MIDNIGHT, yesterday.optLong("intervalEnd"));
        assertEquals(MIDNIGHT, today.optLong("start"));
        assertEquals(MIDNIGHT + 2250, today.optLong("intervalEnd"));
        assertEquals(4, yesterday.optLong("seconds") + today.optLong("seconds"));
    }

    @Test public void sharingIsOptInAndPreservesTheExactStartAndAlarmSettings() {
        long now = MIDNIGHT + 100000, remote = MIDNIGHT - 20000;
        assertFalse(phone.contact(now, null, false).optBoolean("shared"));
        assertEquals(PhoneClock.Follow.STALE, phone.follow(web(remote), MIDNIGHT, now));
        phone.share(true);
        phone.enable(false);
        var again = new PhoneClock(journal);
        assertTrue(again.contact(now, null, false).optBoolean("shared"));
        assertFalse(PhoneClock.sharing(new Journal(vault, "other")));
        assertEquals(PhoneClock.Follow.UPDATED, again.follow(web(remote), MIDNIGHT, now));
        assertTrue(journal.clock().optBoolean("muted"));
        assertEquals(PhoneClock.Follow.SAME, again.follow(web(remote), remote, now));
        assertEquals(remote, again.start(now));
        assertThrows(IllegalStateException.class, () -> credit(MIDNIGHT, 5));
        assertFalse(journal.pendingTime());
        credit(remote, 30);
        assertEquals(MIDNIGHT + 10000, again.start(now + 86400000));
        again.share(false);
        assertEquals(PhoneClock.Follow.STALE, phone.follow(web(now), MIDNIGHT + 10000, now));
    }

    @Test public void staleContactAndOfflineTimeAreNeverRewound() {
        phone.share(true);
        long now = MIDNIGHT + 100000;
        assertEquals(PhoneClock.Follow.PAUSED, phone.follow(web(0), MIDNIGHT, now));
        assertEquals(PhoneClock.Follow.SKEW, phone.follow(web(MIDNIGHT), MIDNIGHT, now + 10001));
        var covered = web(MIDNIGHT);
        Json.set(covered, "recordedUntil", now);
        assertEquals(PhoneClock.Follow.OVERLAP, phone.follow(covered, MIDNIGHT, now));
        credit(MIDNIGHT, 60);
        long local = MIDNIGHT + 60000;
        assertTrue(journal.pendingTime());
        assertEquals(PhoneClock.Follow.STALE, phone.follow(web(now), MIDNIGHT, now));
        assertEquals(PhoneClock.Follow.LOCAL, phone.follow(web(MIDNIGHT), local, now));
        var recent = web(now);
        Json.set(recent, "now", now + 1);
        PhoneClock.cache(journal, recent);
        assertEquals(PhoneClock.Follow.STALE, phone.follow(web(now), local, now));
        vault.put("active", obj("profile", "other"));
        assertEquals(PhoneClock.Follow.STALE, phone.follow(recent, local, now));
        assertEquals(local, phone.start(now));
        assertEquals(60, journal.prepare(DAY.toString(), "1", true).optLong("seconds"));
    }

    @Test public void idleOnlyUploadNeverSendsOrSkipsAPrivateEdit() {
        String date = DAY.toString();
        journal.edit(date, "1", "new", obj("kind", "SET", "note", "private"));
        journal.attach(date, "1", "memo.txt", new byte[]{1});
        assertFalse(journal.pendingTime());
        credit(MIDNIGHT, 60);
        assertTrue(journal.pendingTime());
        assertEquals(0, journal.prepare(date, "1", true).length());
        assertFalse(journal.day(date).optJSONObject("1").optBoolean("sent"));
        assertEquals("private", journal.prepare(date, "1").optString("note"));
        assertEquals(3, Journal.count(journal.day(date).optJSONObject("1")));
    }

    @Test public void takingServerAfterOverlappingOfflineCreditReleasesOnlyDiscardedTime() {
        phone.share(true);
        credit(MIDNIGHT, 50);
        long now = MIDNIGHT + 100000;
        var more = new LinkedHashMap<String, Long>();
        more.put("2", 40L);
        journal.credit(MIDNIGHT + 50000, now, more);
        long expected = MIDNIGHT + 90000;
        var remote = web(MIDNIGHT + 60000);
        assertEquals(PhoneClock.Follow.LOCAL, phone.follow(remote, expected, now));
        var req = journal.prepare(DAY.toString(), "2", true);
        journal.acknowledge(req, obj("applied", false, "overlap", true, "revision", "new",
                "current", obj("topicId", 2, "revision", "new", "id", 0)));
        journal.resolve(journal.pending().stream().filter(i -> i.topic.equals("2")).findFirst().get(), false);
        assertEquals(expected, phone.start(now));
        assertEquals(PhoneClock.Follow.LOCAL, phone.follow(web(MIDNIGHT), expected, now));
        assertEquals(PhoneClock.Follow.UPDATED, phone.follow(remote, expected, now));
        assertEquals(MIDNIGHT + 60000, phone.start(now));
        assertTrue(journal.pendingTime());
        assertEquals("1", journal.pending().get(0).topic);
    }
}

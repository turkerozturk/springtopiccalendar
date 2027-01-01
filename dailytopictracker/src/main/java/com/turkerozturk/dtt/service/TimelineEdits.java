package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.helper.EntryTimeMove;
import com.turkerozturk.dtt.helper.TimerDaySettings;
import com.turkerozturk.dtt.service.EntryTimeCredits.Interval;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TimelineEdits {
    private final JdbcTemplate db;
    private final TimerDaySettings days;
    private final EntryTimeMove timers;
    private final EntryTimeCredits credits;
    private final IdleClock idle;
    private final TopicService topics;

    public enum Action { SHIFT, SWAP, RESET, REMOVE, FILL, SPLIT }
    public record Basis(long topicId, long seconds, long count, List<List<Long>> intervals) {}
    public record Part(Long id, long start, long end, Basis basis) {
        boolean gap() { return id == null; }
        long length() { return end - start; }
    }
    // SHIFT is signed. Positive seconds move the shared boundary to the right.
    public record Change(LocalDate date, Action action, Part left, Part right, long seconds, Long topicId,
                         boolean tail, Long targetEntryId) {
        public Change(LocalDate date, Action action, Part left, Part right, long seconds, Long topicId, boolean tail) {
            this(date, action, left, right, seconds, topicId, tail, null);
        }
    }
    private record Run(long key, long start, long end, boolean parallel) {}
    private record Window(Part part, List<Run> runs) {
        boolean parallel() { return !runs.isEmpty() && runs.get(0).parallel(); }
    }

    /** Include even runs outside the viewport so a stale reset cannot erase unseen work. */
    public Map<Long,Basis> snapshots(long start, long end) {
        Map<Long,Basis> result = new HashMap<>();
        db.query("""
                SELECT e.id,e.topic_id,e.duration_seconds,e.duration_count,i.started_at,i.ended_at
                FROM entries e JOIN entry_time_intervals i ON i.entry_id=e.id
                WHERE e.id IN (SELECT entry_id FROM entry_time_intervals WHERE started_at<? AND ended_at>?)
                ORDER BY i.started_at,i.ended_at
                """, (RowCallbackHandler) rs -> {
            long id = rs.getLong(1);
            if (!result.containsKey(id))
                result.put(id,new Basis(rs.getLong(2),rs.getLong(3),rs.getLong(4),new ArrayList<>()));
            result.get(id).intervals().add(List.of(rs.getLong(5),rs.getLong(6)));
        },end,start);
        return result;
    }

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT,"The timeline changed. Refresh before editing.");
    }
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Check the day, adjacent intervals and amount.");
    }

    private void stopped(long id) {
        if (timers.active(id)) throw new ResponseStatusException(HttpStatus.LOCKED,"Stop the timer or countdown first.");
    }

    private Window check(Part p, long start, long end, boolean reset) {
        if (p == null || p.start()<start || p.end()>end || p.end()<=p.start()) throw invalid();
        if (p.gap()) {
            if (p.basis()!=null || reset) throw invalid();
            return new Window(p,List.of());
        }
        stopped(p.id());
        Basis b = p.basis();
        if (b==null || b.intervals()==null || b.seconds()<0) throw invalid();
        var actual = db.query("""
                SELECT topic_id,coalesce(duration_seconds,0),duration_count FROM entries WHERE id=?
                """, (r,i)->new Basis(r.getLong(1),r.getLong(2),r.getLong(3),b.intervals()),p.id());
        if (actual.isEmpty() || !actual.get(0).equals(b)) throw stale();
        var runs = db.query("""
                SELECT id,started_at,ended_at,parallel FROM entry_time_intervals
                WHERE entry_id=? ORDER BY started_at,ended_at,id
                """,(r,i)->new Run(r.getLong(1),r.getLong(2),r.getLong(3),r.getBoolean(4)),p.id());
        var expected = new ArrayList<>(b.intervals());
        for (var pair : expected) if (pair==null || pair.size()!=2 || pair.get(0)==null || pair.get(1)==null) throw invalid();
        expected.sort(Comparator.<List<Long>>comparingLong(pair->pair.get(0)).thenComparingLong(pair->pair.get(1)));
        if (!runs.stream().map(r->List.of(r.start(),r.end())).toList().equals(expected)) throw stale();
        var selected = runs.stream().filter(r->r.start()<p.end() && r.end()>p.start()).toList();
        if (selected.isEmpty()) throw stale();
        if (!reset) {
            long cursor = p.start();
            for (var run : selected) {
                if (run.start()!=cursor || run.parallel()!=selected.get(0).parallel()) throw stale();
                cursor = run.end();
            }
            if (cursor!=p.end()) throw stale();
        }
        return new Window(p,selected);
    }

    @Transactional
    public void apply(Change change) {
        if (change==null || change.action()==null || change.date()==null ||
                change.date().getYear()<1 || change.date().getYear()>9999) throw invalid();
        // Serialize validation and both sides of the change with other SQLite writers.
        db.update("UPDATE idle_clock SET idle_since=idle_since WHERE id=1");
        var period = days.current();
        long start = period.start(change.date());
        long end = Math.min(System.currentTimeMillis(),period.start(change.date().plusDays(1)));
        Part a=change.left(), b=change.right();
        Action action=change.action();
        boolean pair=action==Action.SHIFT || action==Action.SWAP;
        if (pair != (b!=null)) throw invalid();
        var left=check(a,start,end,action==Action.RESET);
        if (action==Action.RESET) {
            db.update("DELETE FROM entry_time_intervals WHERE entry_id=?",a.id());
            db.update("UPDATE entries SET duration_seconds=NULL,duration_count=0 WHERE id=?",a.id());
            return;
        }
        if (action==Action.REMOVE) {
            // A clipped day, duplicate span or a range spanning multiple additions must never erase extra time.
            if (a.gap() || left.runs().size()!=1) throw invalid();
            long debit=a.length()/1000;
            if (debit>a.basis().seconds()) throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "The saved total is shorter than this interval. Check the entry time first.");
            long remaining=a.basis().seconds()-debit;
            db.update("DELETE FROM entry_time_intervals WHERE id=?",left.runs().get(0).key());
            // A split can leave several fragments of one addition. Keep its last count while time remains.
            long count=a.basis().count();
            if (count>=a.basis().intervals().size() && (count>1 || remaining==0)) count--;
            db.update("UPDATE entries SET duration_seconds=?,duration_count=? WHERE id=?",remaining,count,a.id());
            return;
        }
        var right=pair ? check(b,start,end,false) : null;
        if (pair && (a.end()!=b.start() || Objects.equals(a.id(),b.id()))) throw invalid();
        long through=pair ? b.end() : a.end();
        int rows=db.queryForObject("SELECT count(*) FROM entry_time_intervals WHERE started_at<? AND ended_at>?",
                Integer.class,through,a.start());
        if (rows!=left.runs().size()+(pair ? right.runs().size() : 0))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"This range overlaps another activity. Refresh or edit the entries separately.");
        if (pair && !a.gap() && !b.gap() && left.parallel()!=right.parallel())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Parallel and regular timer intervals cannot trade places.");
        if (action==Action.SWAP) {
            long middle=a.start()+b.length();
            if (a.gap()) claim(change.date(),a.start(),Math.min(middle,a.end()),right.parallel());
            if (b.gap()) claim(change.date(),Math.max(middle,b.start()),b.end(),left.parallel());
            replace(left,middle,b.end(),0);
            replace(right,a.start(),middle,0);
        } else if (action==Action.SHIFT) {
            long seconds=change.seconds();
            if (seconds==0 || seconds> b.length()/1000 || seconds < -(a.length()/1000)) throw invalid();
            long middle=a.end()+seconds*1000;
            // Move the last fraction with the last whole second, leaving no millisecond sliver.
            if (seconds>0 && b.end()-middle<1000) middle=b.end();
            if (seconds<0 && middle-a.start()<1000) middle=a.start();
            if (seconds>0 && b.gap()) claim(change.date(),b.start(),middle,left.parallel());
            if (seconds<0 && a.gap()) claim(change.date(),middle,a.end(),right.parallel());
            replace(left,a.start(),middle,seconds);
            replace(right,middle,b.end(),-seconds);
        } else {
            if ((action==Action.FILL)!=a.gap() || change.seconds()<=0 || change.seconds()>a.length()/1000
                    || change.topicId()==null || change.topicId()<=0) throw invalid();
            // The web point picker names a specific existing entry, even if a topic has
            // duplicate entries on this date. Never silently create a replacement after a move.
            Long targetId=change.targetEntryId();
            if (targetId!=null) {
                long midnight=change.date().atStartOfDay(period.zone()).toInstant().toEpochMilli();
                long tomorrow=change.date().plusDays(1).atStartOfDay(period.zone()).toInstant().toEpochMilli();
                if (db.queryForObject("""
                        SELECT count(*) FROM entries e WHERE e.id=? AND e.topic_id=?
                        AND e.date_millis_ymd>=? AND e.date_millis_ymd<?
                        AND coalesce(e.duration_seconds,0)=0
                        AND NOT EXISTS (SELECT 1 FROM entry_time_intervals i WHERE i.entry_id=e.id)
                        """,Integer.class,targetId,change.topicId(),midnight,tomorrow)!=1) throw stale();
                stopped(targetId);
            }
            long amount=change.seconds();
            long length=amount==a.length()/1000 ? a.length() : amount*1000;
            long from=change.tail() ? a.end()-length : a.start();
            long to=from+length;
            if (a.gap()) claim(change.date(),from,to,false);
            else {
                if (a.basis().topicId()==change.topicId()) throw invalid();
                replace(left,change.tail()?a.start():to,change.tail()?from:a.end(),-amount);
            }
            if (db.queryForObject("SELECT count(*) FROM topics WHERE id=?",Integer.class,change.topicId())!=1) throw stale();
            var target=targetId==null ? credits.dayEntry(change.topicId(),change.date(),period.zone(),false)
                    : new EntryTimeCredits.DayEntry(targetId,false);
            if (targetId==null) stopped(target.id());
            credits.creditShare(target.id(),amount,List.of(new Interval(from,to,left.parallel())));
            if (target.created()) topics.updateTopicStatus(change.topicId());
        }
    }

    private void claim(LocalDate date,long from,long to,boolean parallel) {
        if (parallel) return;
        if (Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM countdown_reservation WHERE keep_idle=0 AND expires_at>?)
                """,Boolean.class,System.currentTimeMillis())))
            throw new ResponseStatusException(HttpStatus.LOCKED,"Finish the countdown first.");
        idle.claimGap(date,from,to);
    }

    private void replace(Window window,long from,long to,long delta) {
        Part part=window.part();
        if (part.gap()) return;
        long old=part.basis().seconds();
        if (old < -delta || delta>0 && old>Long.MAX_VALUE-delta) throw invalid();
        // Insert before deleting, so an equal-length swap also changes the mobile revision (max ID).
        if (to>from) credits.storeIntervals(part.id(),List.of(new Interval(from,to,window.parallel())));
        for (var run : window.runs()) db.update("DELETE FROM entry_time_intervals WHERE id=?",run.key());
        if (delta!=0) db.update("UPDATE entries SET duration_seconds=? WHERE id=?",old+delta,part.id());
    }
}

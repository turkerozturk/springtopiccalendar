package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.service.EntryTimeCredits.Interval;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/** Partition the source's recorded milliseconds in order, without filling breaks between runs. */
record EntrySplitPlan(long moved, List<Interval> retained, List<List<Interval>> shares) {
    static final int ALL = -1;
    static final int UNPLACED = -2;

    static EntrySplitPlan create(long saved, List<Interval> runs, int window, long skip, List<Long> amounts) {
        if (window < UNPLACED || window >= runs.size() || skip < 0 || saved < 0) throw invalid();
        long recorded = 0;
        for (Interval run : runs) {
            long length = run.end() - run.start();
            if (length <= 0 || recorded > Long.MAX_VALUE - length) throw invalid();
            recorded += length;
        }
        long available = saved;
        if (window == UNPLACED) available = Math.max(0, saved - recorded / 1000);
        if (window >= 0) {
            var run = runs.get(window);
            available = Math.min(saved, (run.end() - run.start()) / 1000);
        }
        if (skip > available || skip > (window == UNPLACED ? 0 : recorded / 1000)) throw invalid();
        long left = available - skip;
        for (Long amount : amounts) {
            if (amount == null || amount < 0 || amount > left) throw invalid();
            left -= amount;
        }

        var retained = new ArrayList<Interval>();
        var shares = new ArrayList<List<Interval>>();
        for (int i = 0; i < amounts.size(); i++) shares.add(new ArrayList<>());
        // Each cut starts where the previous one stopped. A part may own several disjoint spans.
        long offset = skip * 1000;
        int part = 0;
        long needed = 0;
        long remainingMs = window < 0 ? recorded : runs.get(window).end() - runs.get(window).start();
        for (int i = 0; i < runs.size(); i++) {
            Interval run = runs.get(i);
            if (window != ALL && window != i) {
                retained.add(run);
                continue;
            }
            long from = run.start();
            if (offset > 0) {
                long keep = Math.min(offset, run.end() - from);
                retained.add(new Interval(from, from + keep, run.parallel()));
                from += keep;
                offset -= keep;
                remainingMs -= keep;
            }
            while (from < run.end()) {
                while (needed == 0 && part < amounts.size()) {
                    long seconds = amounts.get(part++);
                    if (seconds == 0) continue;
                    // Saved seconds may include manual additions, and checkpoints retain subsecond precision.
                    // Give the final fraction to the last whole second, never invent a wall-clock interval.
                    needed = seconds >= remainingMs / 1000 ? remainingMs : seconds * 1000;
                }
                if (needed == 0) {
                    retained.add(new Interval(from, run.end(), run.parallel()));
                    break;
                }
                long move = Math.min(needed, run.end() - from);
                shares.get(part - 1).add(new Interval(from, from + move, run.parallel()));
                remainingMs -= move;
                needed -= move;
                from += move;
            }
        }
        return new EntrySplitPlan(available - skip - left, retained, shares);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Keep the split within the saved time and selected interval.");
    }
}

package com.turkerozturk.dtt.goals;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.turkerozturk.dtt.helper.DurationDisplay;

import java.math.BigInteger;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

public record DailyGoal(Long id, String name, Scope scope, Long target, List<String> tags, Rule rule,
                        Integer done, Integer minutes, Integer additions, int points, String badge,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate starts,
                        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate ends) {
    public enum Scope { TOPIC, TAGS, CATEGORY, GROUP }
    public enum Rule { ANY, ALL, LIMIT }
    public enum State {
        OPEN("In progress"), MET("Reached"), WITHIN("Within limits"), AT_LIMIT("At limit"),
        OVER("Over limit"), KEPT("Limit kept"), MISSED("Not reached"), EMPTY("No records"),
        MISSING("No matching topics"), FUTURE("Upcoming");

        private final String label;
        State(String label) { this.label = label; }
        public String label() { return label; }
    }

    public boolean applies(LocalDate day) {
        return (starts == null || !day.isBefore(starts)) && (ends == null || !day.isAfter(ends));
    }

    public boolean limited() { return rule == Rule.LIMIT; }

    public record Entry(long id, String topic, boolean done, long seconds, long additions) {
        public String duration() { return DurationDisplay.formatTotal(BigInteger.valueOf(seconds)); }
    }

    public record Measure(String label, BigInteger actual, BigInteger target, boolean duration) {
        public String formatted() { return display(actual); }
        public String key() { return duration ? "time" : label.equals("Done") ? "done" : "additions"; }
        private int comparison() { return actual.compareTo(target); }
        public int percent() {
            if (target.signum() == 0) return actual.signum() == 0 ? 0 : 100;
            return actual.multiply(BigInteger.valueOf(100)).divide(target).min(BigInteger.valueOf(100)).intValue();
        }
        String display(BigInteger value) {
            return duration ? DurationDisplay.formatTotal(value) : value.toString();
        }
        public String ratio() { return display(actual) + " / " + display(target); }
        public String hint(boolean limit) {
            if (comparison() < 0) return display(target.subtract(actual)) + (limit ? " available" : " to go");
            if (!limit) return "Reached";
            return comparison() == 0 ? "At limit" : display(actual.subtract(target)) + " over";
        }
    }

    public record Progress(DailyGoal goal, String scopeName, List<Long> topicIds, List<Entry> entries,
                           List<Measure> measures, State state) {
        public boolean earned() { return state == State.MET || state == State.KEPT; }
        public String joiner() { return goal.rule == Rule.ANY ? "OR" : "AND"; }
    }

    static final class Totals {
        private BigInteger checked = BigInteger.ZERO, seconds = BigInteger.ZERO, additions = BigInteger.ZERO;

        void add(boolean done, long time, long count) {
            if (done) checked = checked.add(BigInteger.ONE);
            seconds = seconds.add(BigInteger.valueOf(time));
            additions = additions.add(BigInteger.valueOf(count));
        }
    }

    List<Measure> measures(Totals totals, long repetitions) {
        var measures = new ArrayList<Measure>();
        var factor = BigInteger.valueOf(repetitions);
        if (done != null) measures.add(new Measure("Done", totals.checked,
                BigInteger.valueOf(done).multiply(factor), false));
        if (minutes != null) measures.add(new Measure("Saved time", totals.seconds,
                BigInteger.valueOf(minutes * 60L).multiply(factor), true));
        if (additions != null) measures.add(new Measure("Time additions", totals.additions,
                BigInteger.valueOf(additions).multiply(factor), false));
        return measures;
    }

    Progress evaluate(LocalDate day, LocalDate today, boolean logged, String scopeName,
                      List<Long> members, List<Entry> entries) {
        var totals = new Totals();
        entries.forEach(e -> totals.add(e.done, e.seconds, e.additions));
        var measures = measures(totals, 1);
        State state = members.isEmpty() ? State.MISSING : day.isAfter(today) ? State.FUTURE
                : result(measures, day.isBefore(today), logged);
        return new Progress(this, scopeName, members, entries, measures, state);
    }

    State result(List<Measure> measures, boolean past, boolean logged) {
        if (limited()) {
            if (measures.stream().anyMatch(m -> m.comparison() > 0)) return State.OVER;
            // An empty day says nothing about adherence. An open day can still exceed the cap.
            if (past) return logged ? State.KEPT : State.EMPTY;
            return measures.stream().anyMatch(m -> m.comparison() == 0) ? State.AT_LIMIT : State.WITHIN;
        }
        boolean met = rule == Rule.ANY ? measures.stream().anyMatch(m -> m.comparison() >= 0)
                : measures.stream().allMatch(m -> m.comparison() >= 0);
        return met ? State.MET : past ? (logged ? State.MISSED : State.EMPTY) : State.OPEN;
    }
}

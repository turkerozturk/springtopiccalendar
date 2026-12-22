package com.turkerozturk.dtt.game;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.Objects;

/** One optional set of hints per topic, independent of daily notes. */
public record MovePlan(Purpose purpose, Integer minMinutes, Integer usualMinutes, Energy energy, Place place,
                       String availableFrom, String availableUntil, String nextStep, Long moveRevision) {
    public enum Purpose {
        GENERAL("General"), CHECK("Quick check"), HABIT("Habit"), PROJECT("Project"), MAINTENANCE("Maintenance"),
        EVENT("Event"), MEASUREMENT("Measurement"), WAITING("Waiting for a result"), AVOID("Behaviour to avoid");

        private final String label;
        Purpose(String label) { this.label = label; }
        public String label() { return label; }

        public boolean logOnly() { return this == EVENT || this == AVOID; }
        public boolean scheduledOnly() { return this == MEASUREMENT || this == WAITING || this == MAINTENANCE; }
    }

    public enum Energy { ANY, LOW, NORMAL, HIGH }
    public enum Place { ANY, HOME, OUTSIDE, DESK, PHONE }

    public static MovePlan empty() {
        return new MovePlan(Purpose.GENERAL, null, null, Energy.ANY, Place.ANY, "", "", "", 0L);
    }

    public MovePlan {
        availableFrom = Objects.toString(availableFrom, "").strip();
        availableUntil = Objects.toString(availableUntil, "").strip();
        nextStep = Objects.toString(nextStep, "").strip();
    }

    public void validate() {
        if (purpose == null || energy == null || place == null || moveRevision == null || moveRevision < 0
                || invalidMinutes(minMinutes) || invalidMinutes(usualMinutes)
                || minMinutes != null && usualMinutes != null && minMinutes > usualMinutes) {
            throw invalid("Choose a purpose, energy and place. Minimum minutes cannot exceed usual minutes.");
        }
        if (!validTime(availableFrom) || !validTime(availableUntil)
                || !availableFrom.isEmpty() && availableFrom.equals(availableUntil)) {
            throw invalid("Use different start and end times or leave them blank.");
        }
        checkedStep(nextStep);
    }

    static String checkedStep(String step) {
        String text = Objects.toString(step, "").strip();
        if (text.length() > 500 || text.indexOf(0) >= 0) throw invalid("Keep the next step within 500 characters.");
        return text;
    }

    private static boolean invalidMinutes(Integer n) { return n != null && (n < 1 || n > 1440); }
    private static boolean validTime(String value) {
        if (value.isEmpty()) return true;
        try { return value.length() == 5 && LocalTime.parse(value).toString().equals(value); }
        catch (DateTimeParseException e) { return false; }
    }
    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    public boolean availableAt(LocalTime time) {
        if (time == null) return true; // Browsing a different calendar day.
        boolean after = availableFrom.isEmpty() || !time.isBefore(LocalTime.parse(availableFrom));
        boolean before = availableUntil.isEmpty() || time.isBefore(LocalTime.parse(availableUntil));
        boolean overnight = !availableUntil.isEmpty() && availableFrom.compareTo(availableUntil) > 0;
        return overnight ? after || before : after && before;
    }

    public int minimum() {
        if (minMinutes != null) return minMinutes;
        if (usualMinutes != null) return usualMinutes;
        return purpose == Purpose.CHECK ? 1 : 0;
    }

    public String summary() {
        StringBuilder s = new StringBuilder(purpose.label());
        if (minMinutes != null) s.append(" / min ").append(minMinutes).append("m");
        if (usualMinutes != null) s.append(" / usually ").append(usualMinutes).append("m");
        if (energy != Energy.ANY) s.append(" / ").append(energy).append(" energy");
        if (place != Place.ANY) s.append(" / ").append(place);
        if (!availableFrom.isEmpty() || !availableUntil.isEmpty()) {
            s.append(" / ").append(availableFrom.isEmpty() ? "00:00" : availableFrom)
                    .append(" - ").append(availableUntil.isEmpty() ? "24:00" : availableUntil);
        }
        return s.toString();
    }

    static MovePlan read(ResultSet r) throws SQLException {
        return new MovePlan(Purpose.valueOf(r.getString("move_purpose")), minutes(r, "move_minimum"),
                minutes(r, "move_usual"), Energy.valueOf(r.getString("move_energy")), Place.valueOf(r.getString("move_place")),
                r.getString("move_from"), r.getString("move_until"), r.getString("next_step"), r.getLong("move_revision"));
    }

    private static Integer minutes(ResultSet r, String name) throws SQLException {
        int n = r.getInt(name);
        return r.wasNull() ? null : n;
    }
}

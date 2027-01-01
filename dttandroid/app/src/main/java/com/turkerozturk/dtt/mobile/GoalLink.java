package com.turkerozturk.dtt.mobile;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** Allow only built-in goal pages. The web login redirects to the configured home page. */
final class GoalLink {
    final String path;
    private boolean waiting, finished;

    GoalLink(String day, boolean periods) {
        String destination = "/";
        if (day != null) {
            try {
                LocalDate date = LocalDate.parse(day);
                if (date.getYear() > 0 && date.getYear() <= 9999)
                    destination = (periods ? "/goals/periods" : "/goals/summary") + "?date=" + date;
            } catch (DateTimeParseException ignored) { /* Use the normal home page. */ }
        }
        path = destination;
    }

    boolean resumeAfterLogin(String current) {
        if (finished || path.equals("/") || current == null) return false;
        if (current.equals("/login")) {
            waiting = true;
            return false;
        }
        finished = true;
        return waiting && !path.startsWith(current + "?");
    }
}

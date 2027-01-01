package com.turkerozturk.dtt.mobile;

import org.junit.Test;
import static org.junit.Assert.*;

public class GoalLinkTest {
    @Test public void restoresReportExactlyOnceAfterLogin() {
        var link = new GoalLink("2027-01-02", true);
        assertEquals("/goals/periods?date=2027-01-02", link.path);
        assertFalse(link.resumeAfterLogin("/login"));
        assertFalse(link.resumeAfterLogin("/login"));
        assertTrue(link.resumeAfterLogin("/entry-filter/upcoming"));
        assertFalse(link.resumeAfterLogin("/goals/periods"));
        assertFalse(link.resumeAfterLogin("/login"));
        assertFalse(link.resumeAfterLogin("/"));
    }

    @Test public void normalLaunchAndAlreadySignedInSessionsAreUnchanged() {
        assertEquals("/", new GoalLink(null, true).path);
        assertEquals("/", new GoalLink("https://example.org", false).path);
        assertEquals("/", new GoalLink("2027-02-29", false).path);
        var link = new GoalLink("2027-01-02", false);
        assertEquals("/goals/summary?date=2027-01-02", link.path);
        assertFalse(link.resumeAfterLogin("/goals/summary"));
        assertFalse(link.resumeAfterLogin("/login"));
        assertFalse(link.resumeAfterLogin("/"));
    }
}

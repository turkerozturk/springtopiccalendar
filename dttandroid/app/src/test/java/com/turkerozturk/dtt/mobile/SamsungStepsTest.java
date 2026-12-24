package com.turkerozturk.dtt.mobile;

import android.health.connect.TimeInstantRangeFilter;
import android.health.connect.datatypes.StepsRecord;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.time.Instant;
import java.util.Collections;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public class SamsungStepsTest {
    @Test public void onlyRequestsSamsungStepsInTheChosenInterval() {
        Instant start = Instant.parse("2026-12-22T21:00:00Z");
        Instant end = Instant.parse("2026-12-23T09:00:00Z");
        var request = SamsungSteps.Api34.request(start, end);
        assertEquals(1, request.getDataOriginsFilters().size());
        assertEquals("com.sec.android.app.shealth", request.getDataOriginsFilters().iterator().next().getPackageName());
        assertEquals(Collections.singleton(StepsRecord.STEPS_COUNT_TOTAL), request.getAggregationTypes());
        TimeInstantRangeFilter range = (TimeInstantRangeFilter) request.getTimeRangeFilter();
        assertEquals(start, range.getStartTime());
        assertEquals(end, range.getEndTime());
    }
}

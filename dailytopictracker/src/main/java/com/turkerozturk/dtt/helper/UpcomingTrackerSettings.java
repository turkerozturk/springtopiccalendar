package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class UpcomingTrackerSettings {
    public static final int MAX_DAYS = 3_652_058;
    private static final String ENABLED = "tracker.upcoming.includePredictions";
    private static final String DAYS = "tracker.upcoming.predictionDays";
    private static final int DEFAULT_DAYS = 30;

    private final SettingHelper settings;
    private final SettingService writer;

    public boolean enabled() {
        return settings.getBoolean(ENABLED, false);
    }

    public int days() {
        int value = settings.getInt(DAYS, DEFAULT_DAYS);
        return value >= 0 && value <= MAX_DAYS ? value : DEFAULT_DAYS;
    }

    public boolean schedulesEnabled() {
        return settings.getBoolean("tracker.upcoming.includeSchedules", true);
    }

    public int scheduleDays() {
        int value = settings.getInt("tracker.upcoming.scheduleDays", DEFAULT_DAYS);
        return value >= 0 && value <= MAX_DAYS ? value : DEFAULT_DAYS;
    }

    public int pageSize() {
        return Math.max(1, Math.min(100, settings.getInt("tracker.upcoming.pageSize", 100)));
    }

    @Transactional
    public void save(boolean enabled, int days, boolean schedules, int scheduleDays, int size) {
        if (pageSize() != size) writer.setValue("tracker.upcoming.pageSize", Integer.toString(size));
        if (enabled() != enabled) writer.setValue(ENABLED, Boolean.toString(enabled));
        if (days() != days) writer.setValue(DAYS, Integer.toString(days));
        if (schedulesEnabled() != schedules) writer.setValue("tracker.upcoming.includeSchedules", Boolean.toString(schedules));
        if (scheduleDays() != scheduleDays) writer.setValue("tracker.upcoming.scheduleDays", Integer.toString(scheduleDays));

    }
}

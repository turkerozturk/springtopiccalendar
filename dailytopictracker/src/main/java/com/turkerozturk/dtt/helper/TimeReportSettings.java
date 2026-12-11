package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
public class TimeReportSettings {
    private static final String CHART_LIMIT = "ui.timeReport.chartTopicLimit";
    private static final int DEFAULT_LIMIT = 12;
    private final SettingHelper settings;
    private final SettingService writer;

    public int chartTopicLimit() {
        int value = settings.getInt(CHART_LIMIT, DEFAULT_LIMIT);
        return value >= 0 ? value : DEFAULT_LIMIT;
    }

    public void saveChartTopicLimit(int limit) {
        if (limit < 0) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose zero or a positive topic limit");
        writer.setValue(CHART_LIMIT, Integer.toString(limit));
    }
}

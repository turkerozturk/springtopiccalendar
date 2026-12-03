package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
@RequiredArgsConstructor
public class TrackerAppearance {
    private static final String PAST_SHADE = "ui.tracker.pastShadePercent";
    private static final int DEFAULT_SHADE = 6;
    public static final int MAX_SHADE = 30;

    private final SettingHelper settings;
    private final SettingService settingService;

    public int pastShade() {
        return Math.max(0, Math.min(MAX_SHADE, settings.getInt(PAST_SHADE, DEFAULT_SHADE)));
    }

    public void savePastShade(int value) {
        if (value < 0 || value > MAX_SHADE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a shading percentage from 0 to " + MAX_SHADE);
        }
        settingService.setValue(PAST_SHADE, Integer.toString(value));
    }
}

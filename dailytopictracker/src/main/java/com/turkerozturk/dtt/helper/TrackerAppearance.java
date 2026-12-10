package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Component
@RequiredArgsConstructor
public class TrackerAppearance {
    private static final String FORM_SURFACE = "ui.tracker.formSurface";
    private static final String DEFAULT_FORM_SURFACE = "#f3f8ff";
    private static final String PAST_SHADE = "ui.tracker.pastShadePercent";
    private static final String PAST_COLOR = "ui.tracker.pastShadeColor";
    private static final String SCHEDULE_THICKNESS = "ui.tracker.scheduleBorderPx";
    private static final int DEFAULT_SCHEDULE_THICKNESS = 3;
    public static final int MAX_SCHEDULE_THICKNESS = 6;
    private static final int DEFAULT_SHADE = 6;
    public static final int MAX_SHADE = 100;
    private static final Pattern HEX_COLOR = Pattern.compile("#[0-9a-fA-F]{6}");
    private static final List<StatusColor> COLORS = List.of(
            new StatusColor("neutral", "Not marked", "#595cd5"),
            new StatusColor("done", "Done", "#98fb98"),
            new StatusColor("warning", "Warning", "#ff6347"),
            new StatusColor("prediction", "Prediction", "#add8e6"),
            new StatusColor("schedule", "Crontab schedule", "#f7c8e7"));

    private final SettingHelper settings;
    private final SettingService settingService;

    public String formSurface() {
        return readColor(FORM_SURFACE, DEFAULT_FORM_SURFACE);
    }

    public void saveFormSurface(String color, boolean defaults) {
        settingService.setValue(FORM_SURFACE, defaults ? DEFAULT_FORM_SURFACE : checkedColor(color));
    }

    public int pastShade() {
        return Math.max(0, Math.min(MAX_SHADE, settings.getInt(PAST_SHADE, DEFAULT_SHADE)));
    }

    public String pastColor() {
        return readColor(PAST_COLOR, "#000000");
    }

    public int scheduleThickness() {
        int value = settings.getInt(SCHEDULE_THICKNESS, DEFAULT_SCHEDULE_THICKNESS);
        return value >= 1 && value <= MAX_SCHEDULE_THICKNESS ? value : DEFAULT_SCHEDULE_THICKNESS;
    }

    public List<StatusColor> statusColors() {
        return COLORS.stream()
                .map(color -> new StatusColor(color.id(), color.label(), readColor(color.key(), color.value())))
                .toList();
    }

    public String css() {
        StringBuilder css = new StringBuilder(":root {");
        var colors = statusColors();
        for (int index = 0; index < colors.size(); index++) {
            var color = colors.get(index);
            // Leave existing view-specific shades in place when this role uses its default.
            if (index != 0 && color.value().equals(COLORS.get(index).value())) continue;

            css.append(" --dtt-").append(color.id()).append(": ").append(color.value()).append(';')
                    .append(" --dtt-").append(color.id()).append("-ink: ").append(contrastInk(color.value())).append(';')
                    .append(" --dtt-").append(color.id()).append("-tint: color-mix(in srgb, ")
                    .append(color.value()).append(" 50%, white);");
        }
        String surface = formSurface();
        css.append(" --dtt-tracker-surface: ").append(surface.equals(DEFAULT_FORM_SURFACE)
                ? "color-mix(in srgb, #fff 95%, #0d6efd)" : surface).append(';')
                .append(" --dtt-tracker-surface-ink: ").append(contrastInk(surface)).append(';');
        return css.append(" --dtt-schedule-border: ").append(scheduleThickness()).append("px; }").toString();
    }

    @Transactional
    public void savePastShade(int value, String color) {
        if (value < 0 || value > MAX_SHADE) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a shading percentage from 0 to " + MAX_SHADE);
        }
        String normalized = checkedColor(color);
        settingService.setValue(PAST_SHADE, Integer.toString(value));
        settingService.setValue(PAST_COLOR, normalized);
    }

    @Transactional
    public void saveStatusColors(String neutral, String done, String warning, String prediction, String schedule,
                                 Integer thickness, boolean defaults) {
        if (defaults) thickness = DEFAULT_SCHEDULE_THICKNESS;
        if (thickness != null && (thickness < 1 || thickness > MAX_SCHEDULE_THICKNESS)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Choose a schedule border thickness from 1 to " + MAX_SCHEDULE_THICKNESS + " px");
        }
        var values = defaults ? COLORS.stream().map(StatusColor::value).toList()
                : List.of(neutral, done, warning, prediction, schedule).stream().map(TrackerAppearance::checkedColor).toList();
        for (int index = 0; index < COLORS.size(); index++) {
            settingService.setValue(COLORS.get(index).key(), values.get(index));
        }
        if (thickness != null) settingService.setValue(SCHEDULE_THICKNESS, Integer.toString(thickness));
    }

    private String readColor(String key, String fallback) {
        String value = settings.get(key, fallback);
        return HEX_COLOR.matcher(value).matches() ? value.toLowerCase(Locale.ROOT) : fallback;
    }

    private static String checkedColor(String value) {
        if (!HEX_COLOR.matcher(value).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a color in #rrggbb format");
        }
        return value.toLowerCase(Locale.ROOT);
    }

    private static String contrastInk(String hex) {
        double luminance = 0.2126 * linearChannel(hex, 1) + 0.7152 * linearChannel(hex, 3)
                + 0.0722 * linearChannel(hex, 5);
        return luminance >= 0.179 ? "#000000" : "#ffffff";
    }

    private static double linearChannel(String hex, int index) {
        double channel = Integer.parseInt(hex, index, index + 2, 16) / 255.0;
        return channel <= 0.04045 ? channel / 12.92 : Math.pow((channel + 0.055) / 1.055, 2.4);
    }

    public record StatusColor(String id, String label, String value) {
        private String key() {
            return "ui.entryColor." + id;
        }
    }
}

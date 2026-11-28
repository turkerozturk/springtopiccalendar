package com.turkerozturk.dtt.commands;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

@Component
public class CommandParser {
    public static final int MAX_CHARS = 32768;
    private static final Pattern TOKEN = Pattern.compile(
            "\"([^\"]*)\"|'([^']*)'|\\*\\{([^}]*)}|\\*?\\p{L}[\\p{L}\\p{M}\\p{Nd}_]*(?:['’][\\p{L}\\p{M}\\p{Nd}_]+)*|\\S");
    private static final Pattern CAMEL_BOUNDARY = Pattern.compile(
            "(?<=[\\p{Ll}\\p{Nd}])(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})");
    private static final Pattern MEASUREMENT = Pattern.compile("([+-]?[0-9]+(?:[.,][0-9]+)?)\\h+([^\\s]+)");
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    public Batch parse(String raw, LocalDate today) {
        if (raw == null || raw.isBlank()) return new Batch(List.of(), List.of());
        if (raw.length() > MAX_CHARS) return new Batch(List.of(), List.of(new Problem(0, "Commands are too long.")));
        var lines = new ArrayList<Line>();
        var problems = new ArrayList<Problem>();
        String[] input = raw.split("\\R", -1);
        int mentions = 0;
        for (int i = 0; i < input.length; i++) {
            if (input[i].isBlank()) continue;
            try {
                Line line = parseLine(i + 1, input[i].strip(), today);
                mentions += line.topics().size();
                if (mentions > 400) {
                    problems.add(new Problem(0, "Use at most 400 topic mentions per batch."));
                    break;
                }
                lines.add(line);
            } catch (IllegalArgumentException e) {
                problems.add(new Problem(i + 1, e.getMessage()));
            }
        }
        return new Batch(lines, problems);
    }

    private Line parseLine(int number, String input, LocalDate today) {
        int status = input.endsWith("!") ? 2 : input.endsWith(".") ? 1 : 0;
        String body = status == 0 ? input : input.substring(0, input.length() - 1);
        var topics = new LinkedHashMap<String, List<String>>();
        var shared = new ArrayList<String>();
        LocalDate date = null;
        var tokens = TOKEN.matcher(body);
        while (tokens.find()) {
            if (tokens.group(1) != null) {
                parseQuote(tokens.group(1), topics, shared);
            } else if (tokens.group(2) != null) {
                if (date != null) throw invalid("Use one date per line.");
                date = parseDate(tokens.group(2), today);
            } else {
                String name = topicName(tokens.toMatchResult());
                if (name != null) topics.computeIfAbsent(name, key -> new ArrayList<>());
            }
        }
        if (topics.isEmpty()) throw invalid("No topic found. Start its name with a capital or mark it with *.");
        var mentions = new ArrayList<Mention>();
        topics.forEach((name, notes) -> {
            var content = new ArrayList<>(shared);
            content.addAll(notes);
            mentions.add(new Mention(name, String.join("\n", content)));
        });
        return new Line(number, date == null ? today : date, status, mentions);
    }

    private void parseQuote(String text, LinkedHashMap<String, List<String>> topics, List<String> shared) {
        var tokens = TOKEN.matcher(text);
        var mentioned = new ArrayList<String>();
        var content = new StringBuilder();
        int offset = 0;
        while (tokens.find()) {
            // Apostrophes inside notes remain literal.
            if (tokens.group(2) != null || tokens.group().equals("'")) continue;
            String name = topicName(tokens.toMatchResult());
            if (name == null) continue;
            content.append(text, offset, tokens.start());
            offset = tokens.end();
            if (!mentioned.contains(name)) mentioned.add(name);
        }
        String note = content.append(text.substring(offset)).toString().strip().replaceAll("\\h+", " ");
        if (mentioned.isEmpty()) {
            if (!note.isEmpty()) shared.add(note);
        } else {
            mentioned.forEach(name -> {
                var notes = topics.computeIfAbsent(name, key -> new ArrayList<>());
                if (!note.isEmpty()) notes.add(note);
            });
        }
    }

    private String topicName(MatchResult token) {
        String value = Normalizer.normalize(token.group(), Normalizer.Form.NFC);
        if (value.equals("\"") || value.equals("'")) throw invalid("Close the quoted text or date.");
        if (value.equals("*")) throw invalid("Put a topic name immediately after *.");
        boolean explicit = value.startsWith("*");
        if (!explicit && !Character.isUpperCase(value.codePointAt(0))) return null;
        String name = token.group(3) != null ? token.group(3).strip()
                : splitCamel(value.substring(explicit ? 1 : 0).split("['’]", 2)[0]);
        name = Normalizer.normalize(name.replaceAll("\\h+", " "), Normalizer.Form.NFC);
        if (name.isBlank() || name.length() > 255) throw invalid("A topic name must have 1 to 255 characters.");
        return name;
    }

    private LocalDate parseDate(String text, LocalDate today) {
        String value = text.strip().toLowerCase(Locale.ROOT);
        try {
            return switch (value) {
                case "today" -> today;
                case "yesterday" -> today.minusDays(1);
                case "tomorrow" -> today.plusDays(1);
                default -> {
                    if (!ISO_DATE.matcher(value).matches() || value.startsWith("0000")) {
                        throw invalid("Use today, yesterday, tomorrow or YYYY-MM-DD as the date.");
                    }
                    yield LocalDate.parse(value);
                }
            };
        } catch (DateTimeException e) {
            throw invalid("The date is not valid.");
        }
    }

    static String titleKey(String title) {
        String normalized = Normalizer.normalize(title.strip(), Normalizer.Form.NFC);
        return Normalizer.normalize(splitCamel(normalized).replaceAll("\\h+", " "), Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT).replace("i\u0307", "i").replace('ı', 'i');
    }

    static List<Measurement> measurements(String note) {
        var measurements = new ArrayList<Measurement>();
        note.lines().forEach(line -> {
            var match = MEASUREMENT.matcher(line);
            if (match.matches()) {
                measurements.add(new Measurement(new BigDecimal(match.group(1).replace(',', '.')), match.group(2)));
            }
        });
        return measurements;
    }

    public record Measurement(BigDecimal amount, String unit) {}

    private static String splitCamel(String title) {
        return CAMEL_BOUNDARY.matcher(title).replaceAll(" ");
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException(message);
    }

    public record Batch(List<Line> lines, List<Problem> problems) {}
    public record Line(int number, LocalDate date, int status, List<Mention> topics) {}
    public record Mention(String name, String note) {}
    public record Problem(int line, String message) {}
}

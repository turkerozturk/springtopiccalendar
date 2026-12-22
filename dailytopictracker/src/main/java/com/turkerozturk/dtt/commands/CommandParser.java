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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Component
public class CommandParser {
    public static final int MAX_CHARS = 32768;
    private static final String REFERENCE = "\\*\\{#[0-9]+\\|(?:\\\\[^\\r\\n]|[^\\\\}\\r\\n])*+}";
    private static final Pattern TOKEN = Pattern.compile(
            "\"(?<quote>(?:" + REFERENCE + "|[^\"*]++|\\*)*+)\"|'(?<date>[^']*)'"
                    + "|(?<reference>" + REFERENCE + ")|\\*\\{(?<literal>[^}]*)}"
                    + "|\\*?\\p{L}[\\p{L}\\p{M}\\p{Nd}_]*(?:['’][\\p{L}\\p{M}\\p{Nd}_]+)*|\\S");
    private static final Pattern CAMEL_BOUNDARY = Pattern.compile(
            "(?<=[\\p{Ll}\\p{Nd}])(?=\\p{Lu})|(?<=\\p{Lu})(?=\\p{Lu}\\p{Ll})");
    private static final Pattern MEASUREMENT = Pattern.compile("([+-]?[0-9]+(?:[.,][0-9]+)?)\\h+([^\\s]+)");
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");

    public Batch parse(String raw, LocalDate referenceDate) {
        return parse(raw, referenceDate, false);
    }

    public Batch parse(String raw, LocalDate referenceDate, boolean sentences) {
        if (raw == null || raw.isBlank()) return new Batch(List.of(), List.of());
        if (raw.length() > MAX_CHARS) return new Batch(List.of(), List.of(new Problem(0, "Commands are too long.")));
        var lines = new ArrayList<Line>();
        var problems = new ArrayList<Problem>();
        String[] input = raw.split("\\R", -1);
        int mentions = 0;
        for (int i = 0; i < input.length; i++) {
            if (input[i].isBlank()) continue;
            try {
                Line line = sentences ? TurkishCommands.line(i + 1, input[i].strip(), referenceDate)
                        : parseLine(i + 1, input[i].strip(), referenceDate);
                mentions += line.topics().size();
                if (sentences && mentions > 50) {
                    problems.add(new Problem(0, "Use at most 50 sentences at a time."));
                    break;
                }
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

    private Line parseLine(int number, String input, LocalDate referenceDate) {
        int status = input.endsWith("!") ? 2 : input.endsWith(".") ? 1 : 0;
        String body = status == 0 ? input : input.substring(0, input.length() - 1);
        var topics = new LinkedHashMap<TopicName, List<String>>();
        var shared = new ArrayList<String>();
        LocalDate date = null;
        var tokens = TOKEN.matcher(body);
        while (tokens.find()) {
            if (tokens.group("quote") != null) {
                parseQuote(tokens.group("quote"), topics, shared);
            } else if (tokens.group("date") != null) {
                if (date != null) throw invalid("Use one date per line.");
                date = parseDate(tokens.group("date"), referenceDate);
            } else {
                TopicName name = topicName(tokens);
                if (name != null) topics.computeIfAbsent(name, key -> new ArrayList<>());
            }
        }
        if (topics.isEmpty()) throw invalid("No topic found. Start its name with a capital or mark it with *.");
        var mentions = new ArrayList<Mention>();
        topics.forEach((name, notes) -> {
            var content = new ArrayList<>(shared);
            content.addAll(notes);
            mentions.add(new Mention(name.name(), String.join("\n", content), name.id()));
        });
        return new Line(number, date == null ? referenceDate : date, status, mentions);
    }

    private void parseQuote(String text, LinkedHashMap<TopicName, List<String>> topics, List<String> shared) {
        var tokens = TOKEN.matcher(text);
        var mentioned = new ArrayList<TopicName>();
        var content = new StringBuilder();
        int offset = 0;
        while (tokens.find()) {
            // Apostrophes inside notes remain literal.
            if (tokens.group("date") != null || tokens.group().equals("'")) continue;
            TopicName name = topicName(tokens);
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

    private static TopicName topicName(Matcher token) {
        if (token.group("reference") != null) {
            String reference = token.group();
            int separator = reference.indexOf('|');
            try {
                long id = Long.parseLong(reference.substring(3, separator));
                if (id <= 0) throw invalid("Invalid topic reference.");
                String label = reference.substring(separator + 1, reference.length() - 1);
                return new TopicName(id, label.replaceAll("\\\\(.)", "$1"));
            } catch (NumberFormatException e) {
                throw invalid("Invalid topic reference.");
            }
        }
        String value = Normalizer.normalize(token.group(), Normalizer.Form.NFC);
        if (value.equals("\"") || value.equals("'")) throw invalid("Close the quoted text or date.");
        if (value.equals("*")) throw invalid("Put a topic name immediately after *.");
        boolean explicit = value.startsWith("*");
        if (!explicit && !Character.isUpperCase(value.codePointAt(0))) return null;
        String name = token.group("literal") != null ? token.group("literal").strip()
                : splitCamel(value.substring(explicit ? 1 : 0).split("['’]", 2)[0]);
        name = Normalizer.normalize(name.replaceAll("\\h+", " "), Normalizer.Form.NFC);
        if (name.isBlank() || name.length() > 255) throw invalid("A topic name must have 1 to 255 characters.");
        return new TopicName(null, name);
    }

    private LocalDate parseDate(String text, LocalDate referenceDate) {
        String value = text.strip().toLowerCase(Locale.ROOT);
        try {
            LocalDate date = switch (value) {
                case "today" -> referenceDate;
                case "yesterday" -> referenceDate.minusDays(1);
                case "tomorrow" -> referenceDate.plusDays(1);
                default -> {
                    if (!ISO_DATE.matcher(value).matches() || value.startsWith("0000")) {
                        throw invalid("Use today, yesterday, tomorrow or YYYY-MM-DD as the date.");
                    }
                    yield LocalDate.parse(value);
                }
            };
            if (date.getYear() < 1 || date.getYear() > 9999) throw invalid("The date is not valid.");
            return date;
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
    public record Line(int number, LocalDate date, int status, List<Mention> topics, long seconds, String nextStep) {
        Line(int number, LocalDate date, int status, List<Mention> topics) {
            this(number, date, status, topics, 0, null);
        }
    }

    static Mention sentenceTopic(String name, String note) {
        if (name.startsWith("*{#")) {
            var token = TOKEN.matcher(name);
            if (!token.matches() || token.group("reference") == null) throw invalid("Check the selected topic.");
            var ref = topicName(token);
            return new Mention(ref.name(), note, ref.id());
        }
        if (name.isBlank() || name.length() > 255 || name.indexOf('*') >= 0 || name.indexOf('"') >= 0
                || name.codePoints().anyMatch(Character::isISOControl)) throw invalid("Use one topic per sentence.");
        return new Mention(name, note);
    }
    private record TopicName(Long id, String name) {}
    public record Mention(String name, String note, Long topicId) {
        public Mention(String name, String note) {
            this(name, note, null);
        }
    }
    public record Problem(int line, String message) {}
}

package com.turkerozturk.dtt.commands;

import java.text.Normalizer;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Deliberately narrow, opt-in sentence forms. Unknown text never falls back to the capital-letter parser. */
final class TurkishCommands {
    private static final Locale TR = Locale.forLanguageTag("tr");
    private static final List<String> ONES = List.of("bir", "iki", "\u00fc\u00e7", "d\u00f6rt", "be\u015f", "alt\u0131", "yedi", "sekiz", "dokuz");
    private static final List<String> TENS = List.of("on", "yirmi", "otuz", "k\u0131rk", "elli", "altm\u0131\u015f", "yetmi\u015f", "seksen", "doksan");
    private static final String ONE = "(?:" + String.join("|", ONES) + ")";
    private static final String NUMBER = "([0-9]{1,4}|(?:" + String.join("|", TENS) + ")(?: " + ONE + ")?|" + ONE + ")";
    private static final Pattern DAY = pattern("^(d\u00fcn|bug\u00fcn|yar\u0131n|" + NUMBER + " g\u00fcn (sonra|\u00f6nce)) ");
    private static final Pattern AT = pattern("^saat " + NUMBER + "(?:[:.]([0-9]{2}))?(?:['\u2019]?(?:te|ta|de|da))? ");
    private static final Pattern TIME = pattern("(?<!\\S)" + NUMBER + " *(saat|dakika|dk)(?= |$)");
    private static final Pattern READING = pattern("^(.+?) ([0-9]+\\.? sayfadan devam et)$");
    private static final Pattern NEXT = pattern("^(.+?) (?:i\u00e7in )?sonraki ad\u0131m *:? *(.+)$");
    private static final Pattern WORK = pattern(" (?:ile |i\u00e7in )?(?:u\u011fra\u015ft\u0131m|\u00e7al\u0131\u015ft\u0131m|yapt\u0131m)$");
    private static final Pattern NUMBER_TIME = pattern("(?:^| )\\d+(?:[.,:]\\d+)? *(?:saat|dk|dakika|sn|saniye|g\u00fcn)\\b");

    private TurkishCommands() {}

    private static Pattern pattern(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    // Vosk can return words instead of digits. Interpret only a captured number, never the free text.
    private static int number(String token) {
        if (Character.isDigit(token.charAt(0))) return Integer.parseInt(token);
        String[] words = token.toLowerCase(TR).split(" ");
        int result = 10 * (1 + TENS.indexOf(words[0])) + 1 + ONES.indexOf(words[words.length - 1]);
        if (result == 0) throw invalid();
        return result;
    }

    static CommandParser.Line line(int number, String raw, LocalDate reference) {
        if (raw.length() > 700) throw invalid();
        String text = Normalizer.normalize(raw, Normalizer.Form.NFC).replaceAll("\\h+", " ").replaceFirst("[.!]$", "").strip();
        var day = DAY.matcher(text);
        int offset = 0;
        boolean dated = day.find();
        if (dated) {
            offset = switch (day.group(1).toLowerCase(TR)) {
                case "d\u00fcn" -> -1;
                case "bug\u00fcn" -> 0;
                case "yar\u0131n" -> 1;
                default -> number(day.group(2)) * (day.group(3).equalsIgnoreCase("sonra") ? 1 : -1);
            };
            text = text.substring(day.end());
        }
        var date = reference.plusDays(offset);
        if (date.getYear() < 1 || date.getYear() > 9999 || DAY.matcher(text).find()) throw invalid();
        String note = "";
        var at = AT.matcher(text);
        if (at.find()) {
            int hour = number(at.group(1));
            int minute = at.group(2) == null ? 0 : Integer.parseInt(at.group(2));
            if (hour > 23 || minute > 59) throw invalid();
            note = String.format(Locale.ROOT, "%02d:%02d", hour, minute);
            text = text.substring(at.end());
        } else if (text.toLowerCase(TR).startsWith("saat ")) throw invalid();

        String step = null;
        long minutes = 0;
        var reading = READING.matcher(text);
        var next = NEXT.matcher(text);
        var time = TIME.matcher(text);
        if (reading.matches() || next.matches()) {
            boolean page = reading.matches();
            step = (page ? reading : next).group(2).strip();
            text = page ? reading.group(1).replaceFirst("(?iu)(ma|me)ya$", "$1") : next.group(1);
            if (offset != 0 || !note.isEmpty() || step.isEmpty() || step.length() > 500) throw invalid();
            note = step;
        } else if (time.find()) {
            if (!note.isEmpty() || offset > 0) throw invalid();
            minutes = number(time.group(1)) * ("saat".equalsIgnoreCase(time.group(2)) ? 60 : 1);
            if (minutes < 1 || minutes > 1440) throw invalid();
            text = (text.substring(0, time.start()) + text.substring(time.end())).strip().replaceAll(" +", " ");
            text = WORK.matcher(text).replaceFirst("").strip();
            text = switch (text.toLowerCase(TR)) {
                case "y\u00fcr\u00fcd\u00fcm" -> "Y\u00fcr\u00fcy\u00fc\u015f";
                case "ko\u015ftum" -> "Ko\u015fu";
                case "kitap okudum" -> "Kitap okuma";
                default -> text;
            };
        } else if (!dated && note.isEmpty()) throw invalid();

        if (text.isBlank() || NUMBER_TIME.matcher(text).find() || TIME.matcher(text).find() || DAY.matcher(text).find()
                || text.toLowerCase(TR).startsWith("saat ")) throw invalid();
        if (!text.startsWith("*{#")) text = text.substring(0, 1).toUpperCase(TR) + text.substring(1);
        return new CommandParser.Line(number, date, minutes > 0 ? 1 : 0,
                List.of(CommandParser.sentenceTopic(text, note)), minutes * 60, step);
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("Check the Turkish examples. Use one topic, one date and at most one duration.");
    }
}

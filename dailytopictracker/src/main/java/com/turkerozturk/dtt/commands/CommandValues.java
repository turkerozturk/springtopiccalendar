package com.turkerozturk.dtt.commands;

import com.turkerozturk.dtt.helper.FoodParser;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.regex.Pattern;

/** Opt-in first-line arithmetic. Trailing notes are never sent back as part of the calculation. */
public final class CommandValues {
    private CommandValues() {}

    private static final Pattern NUMBER = Pattern.compile("[+-]?(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)");
    private static final Pattern BREAK = Pattern.compile("\\R");

    public record Calculation(String before, String after, String grams, boolean prepend) {
        String update(String note) {
            if (note == null || note.isEmpty()) return after;
            if (prepend) return after + "\n" + note;
            return after + note.substring(first(note).length());
        }
    }

    static String first(String note) {
        if (note == null) return "";
        var end = BREAK.matcher(note);
        return end.find() ? note.substring(0, end.start()) : note;
    }

    static Calculation calculate(boolean food, String first, String input) {
        if (input.isBlank()) return null;
        String[] values = input.split("\\R");
        if (!food) {
            for (String value : values) if (!NUMBER.matcher(value.strip()).matches()) return null;
            String previous = first.strip();
            if (!previous.isEmpty() && !NUMBER.matcher(previous).matches()) return null;
            BigDecimal total = previous.isEmpty() ? BigDecimal.ZERO : decimal(previous);
            for (String value : values) total = total.add(decimal(value.strip()));
            return new Calculation(previous, format(total), null, false);
        }

        String previous = first.replaceAll("\\s+", "");
        boolean prepend = false;
        if (!previous.isEmpty() && !FoodParser.validPortion(previous, false)) {
            if (previous.chars().anyMatch(Character::isDigit))
                throw new IllegalArgumentException("Check the saved food entry's first line.");
            prepend = true;
            previous = "";
        }
        var terms = new ArrayList<String>();
        if (!previous.isEmpty()) terms.addAll(Arrays.asList(previous.split("\\+")));
        for (String value : values) {
            String portion = value.strip();
            if (portion.startsWith("-") && NUMBER.matcher(portion).matches()) {
                subtract(terms, decimal(portion).negate());
            } else {
                if (portion.startsWith("+")) portion = portion.substring(1);
                if (!FoodParser.validPortion(portion, true))
                    throw new IllegalArgumentException("Enter a portion such as 30 or a20+b50x2, or a correction such as -5.");
                terms.addAll(Arrays.asList(portion.split("\\+")));
            }
        }
        String expression = terms.isEmpty() ? "0" : String.join("+", terms);
        if (expression.length() > 65536) throw new IllegalArgumentException("Food expression is too long.");
        var total = terms.stream().map(CommandValues::grams).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (!Double.isFinite(total.doubleValue())) throw new IllegalArgumentException("Food total is too large.");
        return new Calculation(previous, expression, format(total), prepend);
    }

    // Correct the most recent portion first. Preserve earlier meal labels and multipliers.
    private static void subtract(ArrayList<String> terms, BigDecimal amount) {
        while (amount.signum() > 0) {
            if (terms.isEmpty()) throw new IllegalArgumentException("Cannot subtract more than the recorded grams.");
            String last = terms.remove(terms.size() - 1);
            amount = amount.subtract(grams(last));
            if (amount.signum() < 0) terms.add(label(last) + format(amount.negate()));
        }
    }

    private static String label(String term) {
        return Character.isLetter(term.charAt(0)) ? term.substring(0, 1) : "";
    }

    private static BigDecimal grams(String term) {
        String[] factors = term.substring(label(term).length()).split("x");
        var grams = decimal(factors[0]);
        return factors.length == 1 ? grams : grams.multiply(decimal(factors[1]));
    }

    private static BigDecimal decimal(String raw) {
        if (raw.length() > 128) throw new IllegalArgumentException("Number is too long.");
        return new BigDecimal(raw.replace(',', '.'));
    }

    private static String format(BigDecimal value) {
        return value.stripTrailingZeros().toPlainString();
    }
}

package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Amounts live on line one of an ordinary DTT note. The remainder is user text. */
final class Food {
    private static final String NUMBER = "(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)";
    private static final Pattern TERM = Pattern.compile("([a-z]?)(" + NUMBER + ")(?:x(" + NUMBER + "))?");
    private static final Pattern BREAK = Pattern.compile("\\r\\n|[\\n\\r\\u000B\\f\\u0085\\u2028\\u2029]");
    private static final Pattern SPACE = Pattern.compile("\\s+");
    private static final Pattern UNIT = Pattern.compile("(?<=\\d)\\s*(?:gr|g)$", Pattern.CASE_INSENSITIVE);

    static final String[] FIELDS = {"kcal", "fat", "carbohydrate", "protein", "fiber", "sodium", "fatSaturated", "sugar"};
    static final int ENERGY = 0, FAT = 1, CARB = 2, PROTEIN = 3;

    static String first(String note) { return BREAK.split(note, 2)[0]; }

    static final class Portion {
        final Map<String, Double> meals = new LinkedHashMap<>();
        final String expression;
        double grams;
        private Portion(String value) { expression = value; }
    }

    private static Portion parse(String input, boolean adding) {
        if (input.length() > 65536) return null;
        String value = SPACE.matcher(input).replaceAll("");
        Portion result = new Portion(value);
        for (String part : value.split("\\+", -1)) {
            var match = TERM.matcher(part);
            if (!match.matches()) return null;
            String meal = match.group(1).isEmpty() ? "z" : match.group(1);
            double grams = Double.parseDouble(match.group(2).replace(',', '.'));
            if (match.group(3) != null) grams *= Double.parseDouble(match.group(3).replace(',', '.'));
            result.grams += grams;
            if (!Double.isFinite(result.grams) || (adding && grams <= 0)) return null;
            result.meals.merge(meal, grams, Double::sum);
        }
        return result;
    }

    static Portion read(String note) { return parse(first(note), false); }

    static Portion input(String raw) {
        String value = UNIT.matcher(raw.trim()).replaceFirst("").toLowerCase(Locale.ROOT).replace('×','x');
        // "40 50" must not silently turn into "4050".
        if (value.matches("(?s).*\\d\\s+\\d.*") || BREAK.matcher(value).find()) return null;
        return parse(value, true);
    }

    static String append(String note, String expression) {
        String line = first(note);
        if (line.trim().isEmpty()) return expression + note;
        if (parse(line, false) == null) return expression + "\n" + note;
        return line + "+" + expression + note.substring(line.length());
    }

    static void check(String note, String expression) {
        if (parse(expression, true) == null) throw Issue.FOOD_AMOUNT.invalid();
        if (read(note) == null && first(note).chars().anyMatch(Character::isDigit)) throw Issue.FOOD_NOTE.invalid();
        if (append(note, expression).length() > 65536) throw Issue.FOOD_LENGTH.invalid();
    }

    static final class Totals {
        final double[] values = new double[FIELDS.length];
        final Map<String, Double> mealGrams = new TreeMap<>(), mealEnergy = new TreeMap<>();
        double grams;
        int missing;

        void add(JSONObject facts, Portion portion) {
            if (facts == null || portion == null) { missing++; return; }
            grams += portion.grams;
            for (int i = 0; i < FIELDS.length; i++) values[i] += portion.grams / 100 * facts.optDouble(FIELDS[i], 0);
            for (var meal : portion.meals.entrySet()) {
                mealGrams.merge(meal.getKey(), meal.getValue(), Double::sum);
                mealEnergy.merge(meal.getKey(), meal.getValue() / 100 * facts.optDouble("kcal", 0), Double::sum);
            }
        }

        double energy() { return values[ENERGY]; }

        // The web report uses the three macros as its denominator, not the label kcal.
        double percent(int nutrient) {
            double total = 9 * values[FAT] + 4 * (values[CARB] + values[PROTEIN]);
            return total > 0 ? 100 * values[nutrient] * (nutrient == FAT ? 9 : 4) / total : 0;
        }

        Totals plus(Totals other) {
            Totals sum = new Totals();
            for (Totals part : new Totals[]{this, other}) {
                sum.grams += part.grams;
                sum.missing += part.missing;
                for (int i = 0; i < FIELDS.length; i++) sum.values[i] += part.values[i];
                part.mealGrams.forEach((k, v) -> sum.mealGrams.merge(k, v, Double::sum));
                part.mealEnergy.forEach((k, v) -> sum.mealEnergy.merge(k, v, Double::sum));
            }
            return sum;
        }
    }
}

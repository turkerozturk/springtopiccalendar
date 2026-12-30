package com.turkerozturk.dtt.mobile;

import java.util.*;
import java.util.regex.Pattern;

/** A reviewed list may introduce new topics. The separate meal plan never does. */
final class QuickFood {
    private static final Pattern SUFFIX = Pattern.compile("^(.+)\\s+([a-zA-Z]?[+\\-0-9.,][^\\s]*(?:\\s+[gG][rR]?)?)$");
    private static final Pattern OPERATORS = Pattern.compile("(?<=\\d)\\s*([+xX×])\\s*(?=[a-zA-Z]?[0-9.,])");
    private static final Pattern ZERO = Pattern.compile("0+(?:[.,]0*)?(?:\\s*[gG][rR]?)?");

    static final class Line {
        final int number;
        final String name, amount, id;
        final List<String> choices;
        final Food.Portion portion;
        final int error;
        Line(int number, String text, FoodPlan.Index index, Map<String,String> others) {
            this.number = number;
            String title = text, value = "";
            // Match a full packaged product title before interpreting its final weight as a serving.
            if (text.length() <= 1024 && index.matches(text).isEmpty() && !others.containsKey(Catalog.fold(text))) {
                var suffix = SUFFIX.matcher(OPERATORS.matcher(text).replaceAll("$1"));
                if (suffix.matches()) {
                    title = suffix.group(1).trim();
                    value = suffix.group(2);
                }
            }
            name = title;
            amount = value;
            choices = index.matches(name);
            String other = others.get(Catalog.fold(name));
            id = choices.isEmpty() ? other : choices.size() == 1 ? choices.get(0) : null;
            portion = Food.input(value);
            if (choices.size() > 1) error = R.string.food_multiple;
            else if (choices.isEmpty() && other != null) error = R.string.qf_other;
            else if (choices.isEmpty() && (name.startsWith("#") || name.length() > 255 || name.isEmpty()
                    || name.chars().anyMatch(Character::isISOControl) || name.matches("[0-9.,+\\-]+")))
                error = R.string.invalid_topic;
            else if (choices.isEmpty() && !value.isEmpty() && name.matches(".*\\s[0-9.,]+"))
                error = R.string.food_amount_error;
            else if (portion == null && !value.isEmpty() && !ZERO.matcher(value).matches()) error = R.string.food_amount_error;
            else error = 0;
        }
    }

    final String raw;
    final List<Line> lines = new ArrayList<>();
    final Map<String,String> create = new LinkedHashMap<>(), portions = new LinkedHashMap<>();
    final List<String> resolved = new ArrayList<>();
    boolean valid;

    QuickFood(String raw, Catalog catalog) {
        this.raw = raw;
        var index = new FoodPlan.Index(catalog);
        var others = new HashMap<String,String>();
        for (var t : catalog.topics.values()) if (!catalog.foods.containsKey(t.id))
            others.putIfAbsent(t.titleKey.trim(), t.id);
        valid = catalog.foodCatalog && !catalog.unavailable;
        int number = 0;
        for (String row : raw.split("\\r?\\n", -1)) {
            ++number;
            if (row.trim().isEmpty()) continue;
            var line = new Line(number, row.trim(), index, others);
            lines.add(line);
            if (line.error != 0) { valid = false; continue; }
            String key = line.id;
            if (key == null) {
                key = "new/" + Catalog.fold(line.name);
                create.putIfAbsent(key, line.name);
            }
            resolved.add(key);
            if (line.portion != null)
                portions.merge(key, line.portion.expression, (left, right) -> left + "+" + right);
        }
        valid &= !create.isEmpty() || !portions.isEmpty();
    }

    String replace(Line line, String name, String amount) {
        String[] rows = raw.split("\\r?\\n", -1);
        rows[line.number - 1] = name + (amount.isEmpty() ? "" : " " + amount);
        return String.join("\n", rows);
    }
}

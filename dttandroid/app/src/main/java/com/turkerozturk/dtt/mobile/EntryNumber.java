package com.turkerozturk.dtt.mobile;

import java.math.BigDecimal;
import java.util.regex.Pattern;

/** Only an unambiguous decimal on line one is eligible for arithmetic. */
final class EntryNumber {
    enum Mode { SET, ADD, SUBTRACT }
    private static final Pattern DECIMAL = Pattern.compile("[+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)");

    static boolean numeric(String text) {
        return text.length() <= 128 && DECIMAL.matcher(text.trim()).matches();
    }

    private static BigDecimal parse(String text) {
        if (!numeric(text)) throw Issue.NUMBER.invalid();
        return new BigDecimal(text.trim().replace(',','.'));
    }

    static String apply(String note, String raw, Mode mode) {
        String first = Food.first(note);
        BigDecimal amount = parse(raw);
        if (mode != Mode.SET) {
            BigDecimal old = parse(first);
            if (amount.signum() < 0) throw Issue.NUMBER.invalid();
            amount = mode == Mode.ADD ? old.add(amount) : old.subtract(amount);
        }
        String value = amount.toPlainString();
        if (!numeric(value)) throw Issue.NUMBER.invalid();
        if ((mode == Mode.SET ? raw : first).contains(",")) value = value.replace('.',',');
        String result = value + (numeric(first) || first.isEmpty() ? note.substring(first.length()) : "\n" + note);
        if (result.length() > 65536) throw Issue.FOOD_LENGTH.invalid();
        return result;
    }
}

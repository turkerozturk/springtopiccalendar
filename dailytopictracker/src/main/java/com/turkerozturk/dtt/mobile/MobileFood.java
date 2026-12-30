package com.turkerozturk.dtt.mobile;

import com.turkerozturk.dtt.helper.FoodParser;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Send the per-100 g values used by the web report, never the rest of a description. */
public record MobileFood(double kcal, double fat, double carbohydrate, double protein, double fiber,
                         double sodium, double fatSaturated, double sugar, double defaultGrams) {
    static boolean marked(String description) {
        return FoodParser.marked(description);
    }

    static MobileFood read(String text) {
        return new MobileFood(value(FoodParser.extractKcalPer100g(text)), value(FoodParser.extractFat(text)),
                value(FoodParser.extractCarbohydrate(text)), value(FoodParser.extractProtein(text)),
                value(FoodParser.extractFiber(text)), value(FoodParser.extractSodium(text)),
                value(FoodParser.extractFatSaturated(text)), value(FoodParser.extractSugar(text)),
                value(FoodParser.extractDefaultGrams(text)));
    }

    private static double value(double n) { return Double.isFinite(n) && n >= 0 ? n : 0; }

    // Called after matching the entry revision, inside the operation receipt transaction.
    static String append(String note, String portion) {
        if (portion == null || portion.length() > 65536 || !FoodParser.validPortion(portion, true))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        if (note == null || note.isEmpty()) return portion;
        String line = note.split("\\R", 2)[0];
        String first = line.replaceAll("\\s+", "");
        if (first.isEmpty()) return portion + note;
        if (!FoodParser.validPortion(first, false)) {
            // Do not silently hide a partially readable meal or replace arbitrary text.
            if (first.chars().anyMatch(Character::isDigit)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            return portion + "\n" + note;
        }
        return line + "+" + portion + note.substring(line.length());
    }
}

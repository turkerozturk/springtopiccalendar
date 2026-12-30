/*
 * This file is part of the DailyTopicTracker project.
 * Please refer to the project's README.md file for additional details.
 * https://github.com/turkerozturk/springtopiccalendar
 *
 * Copyright (c) 2025 Turker Ozturk
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.en.html>.
 */
package com.turkerozturk.dtt.helper;


import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.regex.Pattern;

public class FoodParser {

    public static boolean marked(String description) {
        return description != null && description.lines().findFirst().orElse("").stripTrailing().equalsIgnoreCase("#food");
    }

    // Validate each term separately. FoodParser's legacy malformed-term fallback is not a serving.
    private static final String NUMBER = "(?:[0-9]+(?:[.,][0-9]*)?|[.,][0-9]+)";
    private static final Pattern TERM = Pattern.compile("[a-z]?(" + NUMBER + ")(?:x(" + NUMBER + "))?");
    public static boolean validPortion(String expression, boolean positive) {
        for (String term : expression.split("\\+", -1)) {
            var m = TERM.matcher(term);
            if (!m.matches()) return false;
            double grams = Double.parseDouble(m.group(1).replace(',', '.'));
            if (m.group(2) != null) grams *= Double.parseDouble(m.group(2).replace(',', '.'));
            if (!Double.isFinite(grams) || (positive && grams <= 0)) return false;
        }
        return true;
    }

    private static final Map<String, Integer> LEGACY_INDEX_MAP = Map.of(
            "kcal", 1,
            "fat", 2,
            "carbohydrate", 3,
            "protein", 4,
            "fiber", 5,
            "sodium", 6,
            "fat_saturated", 7,
            "sugar", 8
    );

    public static Double extractKcalPer100g(String description) {
        return extractValue(description, "kcal");
    }

    public static Double extractFat(String description) {
        return extractValue(description, "fat");
    }

    public static Double extractCarbohydrate(String description) {
        return extractValue(description, "carbohydrate");
    }

    public static Double extractProtein(String description) {
        return extractValue(description, "protein");
    }

    public static Double extractFiber(String description) {
        return extractValue(description, "fiber");
    }

    public static Double extractSodium(String description) {
        return extractValue(description, "sodium");
    }

    public static Double extractFatSaturated(String description) {
        return extractValue(description, "fat_saturated");
    }

    public static double extractDefaultGrams(String description) {
        return extractValue(description, "default");
    }

    public static Double extractSugar(String description) {
        return extractValue(description, "sugar");
    }

    // =========================================================

    // --- ORTAK LOGIC ---

    private static Double extractLineValue(String description, int index) {
        if (description == null) return 0.0;

        String[] lines = description.split("\\R");

        if (lines.length <= index) return 0.0;

        return parseFlexibleDouble(lines[index], 0.0);
    }

    /**
     * Virgül ve nokta destekli parse:
     * "12.5" -> 12.5
     * "12,5" -> 12.5
     * "abc"  -> defaultValue
     */
    private static Double parseFlexibleDouble(String value, Double defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;

        try {
            String normalized = value.trim()
                    .replace(",", ".");

            return Double.parseDouble(normalized);

        } catch (Exception ignored) {}

        return defaultValue;
    }

    public static Double calculateKcal(Double gram, Double kcalPer100g) {
        if (gram == null || kcalPer100g == null) return null;
        return (gram / 100.0) * kcalPer100g;
    }

    public static Map<Character, Double> extractMealGrams(String noteContent) {
        Map<Character, Double> result = new HashMap<>();

        if (noteContent == null || noteContent.isBlank()) return result;

        // sadece ilk satır
        String firstLine = noteContent.split("\\R")[0];

        // boşlukları kaldır
        firstLine = firstLine.replaceAll("\\s+", "");

        // + ile parçala
        String[] parts = firstLine.split("\\+");

        for (String part : parts) {
            if (part == null || part.isBlank()) continue;

            try {
                char mealCode = 'z';
                String remaining = part;

                // mealCode kontrolü (ilk karakter a-z mi?)
                char firstChar = part.charAt(0);
                if (firstChar >= 'a' && firstChar <= 'z') {
                    mealCode = firstChar;
                    remaining = part.substring(1);
                }

                double gram = 0.0;

                if (remaining.contains("x")) {
                    String[] multParts = remaining.split("x");

                    if (multParts.length == 2) {
                        Double val1 = parseFlexibleDouble(multParts[0], null);
                        Double val2 = parseFlexibleDouble(multParts[1], null);

                        if (val1 != null && val2 != null) {
                            gram = val1 * val2;
                        } else {
                            throw new RuntimeException("Parse error");
                        }
                    } else {
                        throw new RuntimeException("Invalid x format");
                    }

                } else {
                    Double val = parseFlexibleDouble(remaining, null);
                    if (val != null) {
                        gram = val;
                    } else {
                        throw new RuntimeException("Parse error");
                    }
                }

                // map'e ekle
                result.merge(mealCode, gram, Double::sum);

            } catch (Exception e) {
                // hata varsa z'ye 0.1 ekle
                result.merge('z', 0.1, Double::sum);
            }
        }

        return result;
    }

    private static Double extractValue(String description, String key) {

        if (description == null) {
            return 0.0;
        }

        String[] lines = description.split("\\R");

        // Önce yeni etiketli formatı dene
        Map<String, String> labeledMap = extractLabeledValues(lines);

        if (labeledMap.containsKey(key)) {
            return parseFlexibleDouble(labeledMap.get(key), 0.0);
        }

        // Yoksa eski sisteme fallback
        Integer legacyIndex = LEGACY_INDEX_MAP.get(key);

        if (legacyIndex == null || lines.length <= legacyIndex) {
            return 0.0;
        }

        return parseFlexibleDouble(lines[legacyIndex], 0.0);
    }

    private static Map<String, String> extractLabeledValues(String[] lines) {

        Map<String, String> map = new HashMap<>();

        // 0. satır #food
        // İlk boş satıra kadar parse et

        for (int i = 1; i < lines.length; i++) {

            String line = lines[i].trim();

            // boş satır -> metadata bitti
            if (line.isBlank()) {
                break;
            }

            // örnek:
            // protein 15
            // fat: 3.5
            // sugar=20

            String[] parts = line.split("[:=\\s]+", 2);

            if (parts.length < 2) {
                continue;
            }

            String key = parts[0]
                    .trim()
                    .toLowerCase(Locale.ROOT);

            String value = parts[1]
                    .trim();

            map.put(key, value);
        }

        // The web label importer and the meal recipe button both emit a hyphen.
        if (map.containsKey("fat-saturated")) map.putIfAbsent("fat_saturated", map.get("fat-saturated"));
        return map;
    }

}
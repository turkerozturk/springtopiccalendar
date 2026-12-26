package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import static org.junit.Assert.*;
import static com.turkerozturk.dtt.mobile.Json.*;

public class FoodTest {
    private final Vault vault = new JournalTest.Memory();
    private final Journal j = new Journal(vault, "home");
    private final String date;
    private final Catalog catalog;

    static JSONObject menu() {
        JSONObject yogurt = obj("kcal", 120, "fat", 4, "protein", 8, "carbohydrate", 8, "sodium", .2);
        return obj("topics", new JSONArray().put(obj("id", 1, "name", "Yoğurt"))
                .put(obj("id", 2, "name", "Elma")).put(obj("id", 3, "name", "Elma"))
                .put(obj("id", 4, "name", "Yulaf ezmesi")).put(obj("id", 5, "name", "Walk")),
                "foods", obj("1", yogurt, "2", obj("kcal", 50), "3", obj("kcal", 60),
                        "4", obj("kcal", 300, "fiber", 5, "sugar", 2, "fatSaturated", 1)),
                "mealLabels", obj("a", "Morning"));
    }

    public FoodTest() {
        vault.put("server/home", obj("zone", "Europe/Istanbul"));
        vault.put("active", obj("profile", "home"));
        vault.put("catalog/home", menu());
        date = j.today();
        catalog = new Catalog(j.catalog());
    }

    private FoodPlan plan(String text) {
        j.savePlan(text);
        return new FoodPlan(text, new FoodPlan.Index(catalog));
    }

    @Test public void duplicateNamesRequireSelectionAndDraftIsSeparateFromTheQueue() {
        var plan = plan("yogurt a40 + b50\nelma 100\nyulaf ezmesi 2x30\nwalk 10");
        assertEquals(2, plan.invalid);
        assertTrue(plan.lines.get(1).ambiguous);
        assertFalse(plan.lines.get(3).valid());
        assertEquals(288, plan.totals.energy(), .001);
        assertEquals(150, plan.totals.grams, .001);
        assertEquals(plan.raw, new Journal(vault, "home").foodPlan());
        assertEquals("", new Journal(vault, "work").foodPlan());
        assertThrows(IllegalArgumentException.class, () -> j.recordFood(date, plan, 0));
        assertTrue(j.pending().isEmpty());
        assertEquals(0, j.day(date).length());
        assertEquals(plan.raw, j.foodPlan());
        j.recordFood(date, plan, 1);
        assertEquals(1, j.pending().size());
        assertEquals("elma 100\nyulaf ezmesi 2x30\nwalk 10", j.foodPlan());
        assertThrows(IllegalStateException.class, () -> j.recordFood(date, plan, 1));
        assertEquals(90, FoodPlan.recorded(catalog, j.day(date)).grams, .001);
    }

    @Test public void repeatsAreOneDeltaAndRetainMealsAndMultiLineNotes() {
        j.acceptDay(date, new JSONArray().put(obj("topicId", 1, "id", 7, "status", 2, "seconds", 95,
                "note", "a40\r\nKeep this\n2026", "revision", "one")));
        var p = plan("YOĞURT b50\nyogurt 2x12,5 g\n#3 Elma 100\nYULAF EZMESİ 20");
        assertEquals(0, p.invalid);
        assertEquals(3, p.portions(0).size());
        assertEquals(210, p.totals.energy(), .001);
        assertEquals(1, p.totals.values[4], .001);
        assertEquals(.2, p.totals.values[6], .001);
        assertEquals(.4, p.totals.values[7], .001);
        assertEquals(.15, p.totals.values[5], .001);
        assertEquals(258, FoodPlan.recorded(catalog, j.day(date)).plus(p.totals).energy(), .001);
        j.recordFood(date, p, 0);
        assertEquals("", j.foodPlan());
        assertEquals(3, j.pending().size());
        var slot = j.day(date).optJSONObject("1");
        assertEquals(1, Journal.count(slot));
        var view = Journal.view(slot);
        assertEquals(2, view.optInt("status"));
        assertEquals(95, view.optLong("seconds"));
        assertEquals("a40+b50+2x12,5\r\nKeep this\n2026", view.optString("note"));
        assertEquals("b50+2x12,5", j.prepare(date, "1").optString("note"));
        var total = FoodPlan.recorded(catalog, j.day(date));
        assertEquals(258, total.energy(), .001);
        assertEquals(40, total.mealGrams.get("a"), .001);
        assertEquals(50, total.mealGrams.get("b"), .001);
        assertEquals(100, total.percent(1) + total.percent(2) + total.percent(3), .001);
        assertEquals(36, total.percent(1), .001);
        assertFalse(j.clock().has("since"));
    }

    @Test public void staleFoodAppendRetriesOnNewerBaseWithoutOverwritingIt() {
        j.recordFood(date, plan("yoğurt b50"), 0);
        JSONObject sent = j.prepare(date, "1");
        assertEquals("FOOD", sent.optString("kind"));
        JSONObject server = obj("id", 1, "topicId", 1, "status", 1, "revision", "A", "note", "a40\ntext");
        j.acknowledge(sent, obj("applied", false, "revision", "A", "current", server));
        JSONObject retry = j.prepare(date, "1");
        assertEquals(sent.optString("operation"), retry.optString("operation"));
        assertEquals("A", retry.optString("revision"));
        assertEquals("b50", retry.optString("note"));
        assertEquals("a40+b50\ntext", Journal.view(j.day(date).optJSONObject("1")).optString("note"));
        set(server, "revision", "B");
        set(server, "note", "a40+b50\ntext");
        j.acknowledge(retry, obj("applied", true, "revision", "B", "current", server));
        assertTrue(j.pending().isEmpty());
        assertEquals(90, FoodPlan.recorded(catalog, j.day(date)).grams, .001);
    }

    @Test public void invalidAmountsCannotBeSilentlyCountedOrPartiallyCommitted() {
        for (String bad : new String[]{"", "0", "-12", "3x0", "3xx2", "a3+", "40 50", "1e9", "b5\n7", "3?4"})
            assertNull(bad, Food.input(bad));
        assertEquals(41, Food.input("B2×20,5 gr").grams, .001);
        assertEquals("40\nfree text", Food.append("free text", "40"));
        assertThrows(IllegalArgumentException.class, () -> Food.check("a40+?", "10"));
        j.acceptDay(date, new JSONArray().put(obj("id", 9, "topicId", 4, "revision", "X", "note", "a40+?")));
        var p = plan("yogurt 10\nyulaf ezmesi 40");
        assertThrows(IllegalArgumentException.class, () -> j.recordFood(date, p, 0));
        assertTrue(j.pending().isEmpty());
        assertEquals(p.raw, j.foodPlan());
        assertThrows(IllegalStateException.class, () -> j.recordFood("2022-01-01", p, 0));
        assertEquals(1, FoodPlan.recorded(catalog, j.day(date)).missing);
    }
}

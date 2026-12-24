package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import static com.turkerozturk.dtt.mobile.Json.*;

/** Use the web measurement format. Never treat a daily total as an idle interval. */
final class Measurements {
    private Measurements() {}

    static String decimal(double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }

    static JSONObject mappings(Journal journal) {
        return journal.vault.get("health/" + journal.profile);
    }

    static boolean map(Journal journal, String unit, String topic) {
        JSONObject data = mappings(journal);
        for (String other : Journal.keys(data)) {
            if (!other.equals(unit) && data.optString(other).equals(topic)) return false;
        }
        set(data, unit, topic);
        journal.vault.put("health/" + journal.profile, data);
        return true;
    }

    static int queue(Journal j, String date, Map<String, String> totals) {
        int[] skipped = {0};
        j.vault.atomic(() -> {
            JSONObject targets = mappings(j);
            JSONObject prior = j.vault.get("measurements/" + j.profile);
            JSONObject day = j.day(date);
            for (String unit : Journal.keys(targets)) {
                String id = targets.optString(unit);
                String number = totals.get(unit);
                if (number == null || id.isEmpty()) continue;
                String note = number + " " + unit;
                JSONObject slot = day.optJSONObject(id);
                JSONObject old = Journal.view(slot);
                if (old != null && note.equals(old.optString("note"))) continue;
                // Only update our own last acknowledged value, never a handwritten note,
                // a second phone's measurement or a pending edit.
                if (canReplacePending(slot, unit)) {
                    // Preserve any operation already sent. Its receipt may have been lost.
                    // A later snapshot can safely replace the last unsent measurement.
                    j.updateMeasurement(date, id, unit, note);
                    continue;
                }
                JSONObject marker = prior.optJSONObject(unit);
                if (Journal.count(slot) > 0 || old != null && (marker == null || !date.equals(marker.optString("date"))
                        || !id.equals(marker.optString("topic")) || old.optLong("id") != marker.optLong("id")
                        || !old.optString("note").equals(marker.optString("note")))) {
                    skipped[0]++;
                    continue;
                }
                JSONObject edit = obj("kind", "SET", "note", note, "measurement", unit);
                if (old == null) set(edit, "status", 1);
                j.edit(date, id, Journal.version(slot), edit);
            }
        });
        return skipped[0];
    }

    private static boolean canReplacePending(JSONObject slot, String unit) {
        if (Journal.count(slot) == 0 || slot.has("conflict") || slot.has("rejected")) return false;
        for (int i = 0; i < Journal.count(slot); i++) {
            if (!unit.equals(slot.optJSONArray("queue").optJSONObject(i).optString("measurement"))) return false;
        }
        return true;
    }

    static void acknowledged(Journal j, String date, String topic, JSONObject edit, JSONObject remote) {
        String unit = edit.optString("measurement");
        if (unit.isEmpty() || !edit.optString("note").equals(remote.optString("note"))) return;
        String key = "measurements/" + j.profile;
        JSONObject data = j.vault.get(key);
        set(data, unit, obj("date", date, "topic", topic, "id", remote.optLong("id"), "note", edit.optString("note")));
        j.vault.put(key, data);
    }
}

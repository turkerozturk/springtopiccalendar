package com.turkerozturk.dtt.mobile;

import android.widget.EditText;
import java.util.*;
import java.util.regex.Pattern;

final class TopicWizard {
    private static final String[] FOOD = {"kcal","fat","carbohydrate","protein","fiber","sodium","fat_saturated","sugar"};
    private static final String[] PLACE = {"latitude","longitude","radius"};
    private static final int[] NUTRIENTS = {R.string.food_energy,R.string.food_fat,R.string.food_carb,
            R.string.food_protein,R.string.food_fiber,R.string.food_sodium,R.string.food_saturated,R.string.food_sugar};
    private static final Pattern FIELD = Pattern.compile("^\\s*([\\w-]+)[:=\\s]+(.*?)\\s*$");

    private final List<String> lines;
    private final String newline;
    private final Map<String,Integer> positions = new HashMap<>();
    final Map<String,String> values = new LinkedHashMap<>();
    private int end = 1;
    private final boolean food;

    TopicWizard(String text, String kind) {
        newline = text.contains("\r\n") ? "\r\n" : "\n";
        lines = new ArrayList<>(Arrays.asList(text.split("\\r?\\n",-1)));
        String first = lines.get(0).trim().toLowerCase(Locale.ROOT);
        if (!first.equals(kind)) {
            if (Arrays.asList("#contact","#place","#food").contains(first)) throw new IllegalArgumentException();
            if (text.isEmpty()) lines.clear();
            else lines.add(0, "");
            lines.add(0, kind);
        }
        food = kind.equals("#food");
        for (String k : food ? FOOD : PLACE) values.put(k, "");
        if (food) {
            values.put("default", "");
            values.put("barcode", "");
        }
        while (end < lines.size() && !lines.get(end).trim().isEmpty()) {
            String line = lines.get(end);
            var match = FIELD.matcher(line);
            if (match.matches()) {
                String k = match.group(1).toLowerCase(Locale.ROOT).replace('-', '_');
                if (values.containsKey(k)) {
                    if (!food && positions.containsKey(k)) throw new IllegalArgumentException();
                    positions.put(k, end);
                    values.put(k, match.group(2));
                }
            } else if (food && end <= FOOD.length && line.trim().matches("[0-9.,]+") && !positions.containsKey(FOOD[end-1])) {
                positions.put(FOOD[end-1], end);
                values.put(FOOD[end-1], line.trim());
            }
            end++;
        }
    }

    static org.json.JSONObject facts(String text) {
        var result = Json.obj();
        var fields = new TopicWizard(text, "#food").values;
        for (int i = 0; i <= FOOD.length; i++) {
            String value = fields.get(i == FOOD.length ? "default" : FOOD[i]);
            try {
                double n = Double.parseDouble(value.replace(',', '.'));
                if (Double.isFinite(n) && n >= 0)
                    Json.set(result, i == FOOD.length ? "defaultGrams" : Food.FIELDS[i], n);
            } catch (NumberFormatException ignored) { /* Unset values count as zero. */ }
        }
        return result;
    }

    String apply(Map<String,String> input) {
        var output = new ArrayList<>(lines);
        int insert = end;
        if (!food && input.get("latitude").isEmpty() != input.get("longitude").isEmpty()) throw new IllegalArgumentException();
        for (String k : values.keySet()) {
            String v = input.getOrDefault(k, values.get(k));
            if (values.get(k).equals(v)) continue;
            if (k.equals("barcode")) {
                if (!v.matches("[A-Za-z0-9._+/-]{0,128}")) throw new IllegalArgumentException();
            } else if (food && v.isEmpty()) v = "0";
            else if (!v.isEmpty()) {
                if (!v.matches("[+-]?(?:[0-9]+(?:[.,][0-9]+)?|[.,][0-9]+)")) throw new IllegalArgumentException();
                double number = Double.parseDouble(v.replace(',','.'));
                if (!Double.isFinite(number) || food && number < 0 ||
                        k.equals("radius") && (!v.matches("[0-9]{1,5}") || number < 10 || number > 50000) ||
                        k.equals("latitude") && Math.abs(number) > 90 || k.equals("longitude") && Math.abs(number) > 180)
                    throw new IllegalArgumentException();
            }
            Integer pos = positions.get(k);
            String line = v.isEmpty() ? null : k + " " + v;
            if (pos == null) output.add(insert++, line);
            else output.set(pos, line);
        }
        output.removeAll(Collections.singleton(null));
        return String.join(newline, output);
    }

    static void show(MainActivity a, EditText text, String kind) {
        String raw = text.getText().toString();
        TopicWizard wizard;
        try { wizard = new TopicWizard(raw, kind); }
        catch (IllegalArgumentException e) { a.toast(a.getString(R.string.te_type)); return; }
        var panel = a.inset(16);
        if (kind.equals("#contact")) {
            EditText note = a.input(panel, a.getString(R.string.te_contact),
                    String.join(wizard.newline, wizard.lines.subList(1, wizard.lines.size())), true);
            a.dialog(kind, panel, a.getString(R.string.save), d -> {
                text.setText(kind + wizard.newline + note.getText());
                d.dismiss();
            });
            return;
        }
        int[] labels = wizard.food ? NUTRIENTS : new int[]{R.string.te_lat, R.string.te_lon, R.string.te_radius};
        if (wizard.food) a.info(panel, a.getString(R.string.te_food));
        Map<String,EditText> inputs = new LinkedHashMap<>();
        for (String k : wizard.values.keySet()) {
            String label = a.getString(k.equals("barcode") ? R.string.pic_barcode :
                    k.equals("default") ? R.string.qf_default : labels[inputs.size()]);
            EditText field = a.input(panel, label, wizard.values.get(k), false);
            inputs.put(k, field);
            if (wizard.food && !k.equals("barcode")) FoodSteps.compact(a, panel, field, label);
        }
        if (wizard.food) {
            panel.addView(a.soft(a.getString(R.string.scan_code), () -> a.topicFiles.scan(inputs.get("barcode"), true, false)));
        } else {
            EditText lat = inputs.get("latitude"), lon = inputs.get("longitude");
            a.gps.cancelOnDetach(lat);
            panel.addView(a.soft(a.getString(R.string.gps_add), () -> a.gps.capture(lat, fix -> {
                lat.setText(String.format(Locale.ROOT, "%.6f", fix.getLatitude()));
                lon.setText(String.format(Locale.ROOT, "%.6f", fix.getLongitude()));
            })));
        }
        a.dialog(kind, panel, a.getString(R.string.save), d -> {
            var data = new HashMap<String,String>();
            inputs.forEach((k,v) -> data.put(k,v.getText().toString().trim()));
            try { text.setText(wizard.apply(data)); d.dismiss(); }
            catch (IllegalArgumentException e) { a.toast(a.getString(R.string.tw_invalid)); }
        });
    }
}

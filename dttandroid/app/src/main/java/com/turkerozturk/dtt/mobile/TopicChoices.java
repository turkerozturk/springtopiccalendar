package com.turkerozturk.dtt.mobile;

import android.widget.Button;
import android.widget.LinearLayout;
import java.text.Collator;
import java.util.*;
import java.util.function.Consumer;

/** Searchable choices keyed by ID, including duplicate display names. */
final class TopicChoices {
    static Map<String,String> categories(Catalog catalog, Locale locale) {
        var keys = new ArrayList<>(catalog.categories.keySet());
        Collator order = Collator.getInstance(locale);
        keys.sort(Comparator.<String,String>comparing(
                id -> catalog.groups.getOrDefault(catalog.groupOf.get(id), "—"), order)
                .thenComparing(catalog.categories::get, order));
        var result = new LinkedHashMap<String,String>();
        for (String id : keys) result.put(id, catalog.categories.get(id));
        return result;
    }

    static java.util.function.Supplier<String> category(MainActivity a, LinearLayout panel, String current, boolean filter) {
        var options = new LinkedHashMap<String,String>();
        if (filter) options.put("", a.getString(R.string.category_all));
        if (!filter || a.catalog.topics.keySet().stream().anyMatch(id -> id.startsWith("-")))
            options.put("local", "Uncategorized");
        options.putAll(categories(a.catalog, a.getResources().getConfiguration().getLocales().get(0)));
        String key = filter ? "" : "local";
        if (filter) {
            for (var option : options.entrySet())
                if (option.getValue().equals(current)) key = option.getKey();
        } else if (!current.isEmpty()) {
            options.putIfAbsent(current, "#" + current);
            key = current;
        }
        Button button = a.soft(options.get(key), () -> {});
        button.setTag(key);
        button.setOnClickListener(v -> choose(a, a.getString(R.string.qf_category), options, choice -> {
            button.setTag(choice);
            button.setText(options.get(choice));
        }));
        panel.addView(button, -1, -2);
        return () -> {
            String id = (String) button.getTag();
            if (filter) return id.isEmpty() ? "" : options.get(id);
            return id.equals("local") ? "" : id;
        };
    }

    static Map<String,String> related(Catalog catalog, String source, String tag, boolean foods) {
        String key = Catalog.fold(tag.trim());
        var matches = new LinkedHashMap<String,String>();
        if (key.isEmpty() || !catalog.topics.containsKey(source)) return matches;
        boolean fromTag = !catalog.topics.get(source).titleKey.trim().equals(key);
        for (var topic : catalog.topics.values()) {
            if (topic.id.equals(source) || foods && !catalog.foods.containsKey(topic.id)) continue;
            boolean generic = fromTag && topic.titleKey.trim().equals(key);
            if (generic || catalog.tags.getOrDefault(topic.id, Collections.emptySet())
                    .stream().anyMatch(t -> Catalog.fold(t.trim()).equals(key)))
                matches.put(topic.id, topic.title + "\n" + topic.path + " · #" + topic.id);
        }
        return matches;
    }

    static void byTag(MainActivity a, String id, boolean foods, Consumer<String> pick) {
        var catalog = a.catalog;
        var tags = catalog.tags.getOrDefault(id, Collections.emptySet());
        var matches = related(catalog, id, a.editor.name(id), foods);
        if (matches.isEmpty() && tags.isEmpty()) { a.toast(a.getString(R.string.qf_no_tags)); return; }
        var panel = a.inset(16);
        var dialog = a.dialog(a.getString(R.string.qf_related), panel, null, null);
        dialog.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        for (String tag : tags) panel.addView(a.soft("# " + tag, () -> {
            var others = related(catalog, id, tag, foods);
            if (others.isEmpty()) { a.toast(a.getString(R.string.qf_no_tags)); return; }
            choose(a, tag, others, selected -> { dialog.dismiss(); pick.accept(selected); });
        }), -1, -2);
        if (!matches.isEmpty()) list(a, panel, a.editor.name(id), matches, selected -> {
            dialog.dismiss();
            pick.accept(selected);
        });
    }

    static void choose(MainActivity a, String title, Map<String,String> options, Consumer<String> pick) {
        var panel = a.inset(16);
        var dialog = a.dialog(title, panel, null, null);
        dialog.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        list(a, panel, title, options, selected -> { dialog.dismiss(); pick.accept(selected); });
    }

    private static void list(MainActivity a, LinearLayout panel, String hint,
                             Map<String,String> options, Consumer<String> pick) {
        var search = a.input(panel, hint, "", false);
        var rows = a.column();
        panel.addView(rows);
        class Results {
            final List<String> ids = new ArrayList<>();
            int shown;
            void refresh(String text) {
                rows.removeAllViews();
                ids.clear();
                String[] terms = Catalog.fold(text.trim()).split("\\s+");
                options.forEach((id, label) -> {
                    if (Catalog.matches(Catalog.fold(label), terms)) ids.add(id);
                });
                shown = 0;
                a.info(rows, a.getString(R.string.found, ids.size()));
                more();
            }
            void more() {
                int end = Math.min(ids.size(), shown + 30);
                while (shown < end) {
                    String id = ids.get(shown++);
                    rows.addView(a.soft(options.get(id), () -> pick.accept(id)), -1, -2);
                    a.gap(rows, 4);
                }
                if (shown < ids.size()) {
                    var button = a.soft(a.getString(R.string.more), () -> {});
                    button.setOnClickListener(v -> { rows.removeView(v); more(); });
                    rows.addView(button);
                }
            }
        }
        var results = new Results();
        a.watch(search, results::refresh);
        results.refresh("");
    }
}

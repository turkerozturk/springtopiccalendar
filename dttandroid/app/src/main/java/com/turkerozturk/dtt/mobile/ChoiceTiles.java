package com.turkerozturk.dtt.mobile;

import android.graphics.Typeface;
import android.view.View;
import android.widget.*;
import java.text.Collator;
import java.util.*;
import java.util.function.Consumer;

import static com.turkerozturk.dtt.mobile.Screen.*;

/** Read-only catalog navigation. Never edits a favorite board or stores a copy of the catalog. */
final class ChoiceTiles {
    private final MainActivity a;
    private final int columns, height, font;

    ChoiceTiles(MainActivity a) {
        this.a = a;
        var prefs = a.getSharedPreferences("display", 0);
        font = size(a);
        int width = a.getResources().getConfiguration().screenWidthDp;
        float scale = a.getResources().getConfiguration().fontScale;
        int fit = (int) ((width - 56) / Math.max(80f, font * scale * 4));
        columns = Math.max(1, Math.min(fit,prefs.getInt("tileColumns",2)));
        height = a.dp(prefs.getInt("tileHeight",88));
    }

    static int size(MainActivity a) {
        int selected = a.getSharedPreferences("display",0).getInt("tileFont",0);
        return selected == 0 ? Math.max(20,a.favoriteFont()) : selected;
    }

    static Button related(MainActivity a) {
        Button button = a.button(a.getString(R.string.qf_related),0xff51319d,PAPER,() -> {});
        button.setTextSize(size(a));
        button.setTypeface(Typeface.DEFAULT_BOLD);
        return button;
    }

    private static Spinner selector(MainActivity a, LinearLayout body, int label, int current, int[] values, String unit) {
        List<String> labels = new ArrayList<>();
        int position = 0;
        for (int n : values) {
            if (current == n) position = labels.size();
            labels.add(n == 0 ? a.getString(R.string.tiles_auto) : n + unit);
        }
        a.info(body,a.getString(label));
        Spinner spinner = new Spinner(a);
        spinner.setAdapter(new ArrayAdapter<>(a,android.R.layout.simple_spinner_dropdown_item,labels));
        spinner.setSelection(position);
        body.addView(spinner,-1,a.dp(56));
        return spinner;
    }

    static void settings(MainActivity a) {
        var prefs = a.getSharedPreferences("display",0);
        var body = a.inset(16);
        a.info(body,a.getString(R.string.tiles_hint));
        int[] fonts = {0,18,20,22,24,26,28,30,32};
        int[] heights = {64,76,88,104,120,144};
        var f = selector(a,body,R.string.fav_font,prefs.getInt("tileFont",0),fonts," sp");
        var c = selector(a,body,R.string.fav_columns,prefs.getInt("tileColumns",2),new int[]{1,2,3,4,5,6},"");
        var h = selector(a,body,R.string.tiles_height,prefs.getInt("tileHeight",88),heights," dp");
        a.dialog(a.getString(R.string.tiles_settings),body,a.getString(R.string.save),d -> {
            prefs.edit().putInt("tileFont",fonts[f.getSelectedItemPosition()])
                    .putInt("tileColumns",1+c.getSelectedItemPosition())
                    .putInt("tileHeight",heights[h.getSelectedItemPosition()]).apply();
            d.dismiss();
        });
    }

    // A row grows to the tallest wrapped name. Only duplicate titles need an ID.
    static Map<String,String> unique(Map<String,String> labels) {
        Map<String,Integer> counts = new HashMap<>();
        for (String name : labels.values()) counts.merge(Catalog.fold(name),1,Integer::sum);
        Map<String,String> result = new LinkedHashMap<>();
        labels.forEach((id,name) -> result.put(id, counts.get(Catalog.fold(name)) > 1 ? name + " · #" + id : name));
        return result;
    }

    // Measure wrapped text at the final column width before stretching shorter tiles.
    // MATCH_PARENT here would let a 6 dp spacer determine the entire row height.
    private static final class TileRow extends LinearLayout {
        TileRow(MainActivity a) {
            super(a);
            setBaselineAligned(false);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            super.onMeasure(widthSpec,heightSpec);
            int height = getMeasuredHeight();
            for (int i=0;i<getChildCount();i++) {
                View child = getChildAt(i);
                if (child instanceof Button && child.getMeasuredHeight() < height) {
                    child.measure(MeasureSpec.makeMeasureSpec(child.getMeasuredWidth(),MeasureSpec.EXACTLY),
                            MeasureSpec.makeMeasureSpec(height,MeasureSpec.EXACTLY));
                }
            }
        }
    }

    private final class Grid {
        final LinearLayout rows;
        final Map<String,String> labels;
        final List<String> keys, matches = new ArrayList<>();
        final Map<String,String> search = new HashMap<>();
        final Consumer<String> pick;
        final Map<String,String> initials = new HashMap<>();
        Button selected;
        int shown;

        Grid(LinearLayout parent, Map<String,String> options, Consumer<String> pick) {
            this.pick = pick;
            labels = unique(options);
            keys = new ArrayList<>(options.keySet());
            var order = Collator.getInstance(a.getResources().getConfiguration().getLocales().get(0));
            keys.sort(Comparator.comparing(labels::get,order));
            for (String id : keys) search.put(id,Catalog.fold(labels.get(id)));
            rows = a.column();
            parent.addView(rows,-1,-2);
        }

        // Long catalogs can be narrowed down without opening the software keyboard.
        void alphabet(TilePicker picker) {
            LinearLayout parent = picker.panel;
            EditText input = picker.search;
            if (keys.size() <= columns * 12) return;
            Locale locale = a.getResources().getConfiguration().getLocales().get(0);
            Set<String> letters = new LinkedHashSet<>();
            for (String key : keys) {
                String name = labels.get(key).trim();
                String first = name.isEmpty() || !Character.isLetter(name.codePointAt(0)) ? "#"
                        : name.substring(0,name.offsetByCodePoints(0,1)).toUpperCase(locale);
                letters.add(first);
                initials.put(key,first);
            }
            if (letters.size() < 2) return;
            var scroll = new HorizontalScrollView(a);
            var strip = a.row();
            scroll.addView(strip);
            var stripLayout = new LinearLayout.LayoutParams(-1,-2);
            stripLayout.bottomMargin = a.dp(6);
            parent.addView(scroll,parent.indexOfChild(rows),stripLayout);
            scroll.setVisibility(input.length() == 0 ? View.VISIBLE : View.GONE);
            a.watch(input,text -> scroll.setVisibility(text.isEmpty() ? View.VISIBLE : View.GONE));
            for (String letter : letters) {
                var key = a.soft(letter,() -> {});
                key.setTextSize(font);
                key.setMinWidth(a.dp(48));
                key.setOnClickListener(v -> {
                    picker.finishSearch();
                    boolean clear = selected == key;
                    if (input.length() > 0) input.setText("");
                    else resetLetter();
                    if (clear) filter("",null);
                    else {
                        selected = key;
                        key.setSelected(true);
                        key.setTextColor(PAPER);
                        key.setBackground(a.shape(DEEP,10));
                        filter("",letter);
                    }
                });
                strip.addView(key);
                a.gap(strip,4);
            }
        }

        void resetLetter() {
            if (selected != null) {
                selected.setSelected(false);
                selected.setTextColor(GREEN);
                selected.setBackground(a.shape(LIGHT,10));
                selected = null;
            }
        }

        void render(String text) {
            resetLetter();
            filter(text,null);
        }

        void filter(String text, String letter) {
            rows.removeAllViews();
            matches.clear();
            String[] terms = Catalog.fold(text.trim()).split("\\s+");
            for (String key : keys) {
                if (letter != null && !letter.equals(initials.get(key))) continue;
                if (Catalog.matches(search.get(key),terms)) matches.add(key);
            }
            shown = 0;
            if (matches.isEmpty()) a.info(rows,a.getString(R.string.found,0));
            more();
        }

        void more() {
            int end = Math.min(matches.size(),shown+columns*12);
            while (shown < end) {
                var row = new TileRow(a);
                rows.addView(row,-1,-2);
                for (int col=0;col<columns;col++) {
                    if (col>0) a.gap(row,6);
                    if (shown==end) { a.grow(row,new View(a)); continue; }
                    String id = matches.get(shown++);
                    int color = Favorites.COLORS[Math.floorMod(id.hashCode(),12)];
                    Button tile = a.button(labels.get(id),color,FavoriteGrid.ink(color),() -> pick.accept(id));
                    tile.setSingleLine(false);
                    tile.setEllipsize(null);
                    tile.setTypeface(Typeface.DEFAULT_BOLD);
                    tile.setTextSize(font);
                    tile.setMinHeight(height);
                    tile.setMinimumHeight(height);
                    a.grow(row,tile);
                }
                a.gap(rows,6);
            }
            if (shown < matches.size()) {
                var button = a.soft(a.getString(R.string.more)+" · "+(matches.size()-shown),() -> {});
                button.setTextSize(font);
                button.setOnClickListener(v -> { rows.removeView(v); more(); });
                rows.addView(button,-1,-2);
            }
        }
    }

    TilePicker show(String title, Map<String,String> options, String initial, Consumer<String> pick,
                    Consumer<String> create) {
        return show(title,options,initial,pick,create,false);
    }

    TilePicker show(String title, Map<String,String> options, String initial, Consumer<String> pick,
                    Consumer<String> create, boolean keepOpen) {
        var dialog = new TilePicker(a,font,title,initial,create);
        var grid = new Grid(dialog.panel,options,id -> {
            dialog.finishSearch();
            if (!keepOpen) dialog.dismiss();
            pick.accept(id);
        });
        grid.alphabet(dialog);
        a.watch(dialog.search,grid::render);
        grid.render(initial);
        a.showDialog(dialog);
        return dialog;
    }

    void related(String id, boolean foods, Consumer<String> pick) {
        var catalog = a.catalog;
        String name = a.editor.name(id);
        var direct = TopicChoices.related(catalog,id,name,foods);
        Map<String,String> tags = new LinkedHashMap<>();
        for (var tag : catalog.tags.getOrDefault(id,Collections.emptySet())) {
            if (Catalog.fold(tag.trim()).equals(Catalog.fold(name.trim()))) continue;
            tags.put(tag,"# "+tag);
        }
        if (tags.isEmpty()) {
            if (direct.isEmpty()) a.toast(a.getString(R.string.qf_no_tags));
            else show(name,direct,"",pick,null);
            return;
        }
        var dialog = new TilePicker(a,font,a.getString(R.string.qf_related),"",null);
        var panel = dialog.panel;
        var search = dialog.search;
        Consumer<String> finish = key -> { dialog.finishSearch(); dialog.dismiss(); pick.accept(key); };
        if (!direct.isEmpty()) {
            a.title(panel,name);
            var topics = new Grid(panel,direct,finish);
            a.watch(search,topics::render);
            topics.render("");
        }
        a.title(panel,a.getString(R.string.tiles_tags));
        var group = new Grid(panel,tags,tag -> {
            dialog.finishSearch();
            var matches = TopicChoices.related(catalog,id,tag,foods);
            if (matches.isEmpty()) a.toast(a.getString(R.string.qf_no_tags));
            else show(tag,matches,"",finish,null);
        });
        a.watch(search,group::render);
        group.render("");
        a.showDialog(dialog);
    }

    static Map<String,String> children(Catalog catalog, String group, String category) {
        Map<String,String> result = new LinkedHashMap<>();
        for (var t : catalog.topics.values()) {
            String c = catalog.categoryOf.get(t.id);
            if (!catalog.categories.containsKey(c)) c = "";
            String g = catalog.groupOf.get(c);
            if (!catalog.groups.containsKey(g)) g = "";
            if (group == null) result.put(g,catalog.groups.getOrDefault(g,"Uncategorized"));
            else if (group.equals(g)) {
                if (category == null) result.put(c,catalog.categoryNames.getOrDefault(c,"Uncategorized"));
                else if (category.equals(c)) result.put(t.id,t.title);
            }
        }
        return result;
    }

    void browse() {
        if (a.catalog.topics.isEmpty()) { a.toast(a.getString(R.string.get_topics)); return; }
        level(a.catalog,null,null,a.getString(R.string.groups));
    }

    private void level(Catalog catalog, String group, String category, String title) {
        var options = children(catalog,group,category);
        show(title,options,"",id -> {
            if (group == null) level(catalog,id,null,options.get(id));
            else if (category == null) level(catalog,group,id,options.get(id));
            else QuickEntry.open(a,id,null);
        },null,true);
    }
}

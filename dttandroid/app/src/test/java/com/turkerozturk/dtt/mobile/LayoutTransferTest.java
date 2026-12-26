package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class LayoutTransferTest {
    private final JournalTest.Memory memory = new JournalTest.Memory();
    private final Journal journal = new Journal(memory, "home");

    private Catalog catalog(Object... fields) {
        JSONArray topics = new JSONArray();
        for (int i = 0; i < fields.length; i += 3)
            topics.put(obj("id", fields[i], "name", fields[i+1], "categoryId", fields[i+2]));
        return new Catalog(obj("topics", topics, "categories", new JSONArray()
                .put(obj("id", 1, "name", "Ev")).put(obj("id", 2, "name", "Ofis"))));
    }

    private JSONObject backup() {
        setupBoard();
        return FavoriteBackup.export(Favorites.load(journal), catalog(1,"Su",1,2,"Kitap",2,3,"Coffee",2));
    }

    private void setupBoard() {
        memory.put("server/home", obj("token", "hidden-token"));
        journal.edit("2026-12-26","1","new",obj("kind","SET","note","private-note"));
        var f = Favorites.load(journal);
        f.columns = 5;
        f.font = 22;
        f.icons = false;
        f.add("1");
        f.add("2");
        f.add("3");
        var list = f.sorted(new Catalog(obj()), Locale.ENGLISH);
        list.get(0).label = "Kısa";
        list.get(0).width = 0;
        list.get(0).symbol = "💧";
        f.swap(list, list.get(0), list.get(1));
        f.save(journal);
    }

    @Test public void remapPreservesLayoutAndNeverReusesAnotherTopicsId() {
        String json = backup().toString();
        assertFalse(json.contains("hidden-token"));
        assertFalse(json.contains("private-note"));
        assertFalse(json.contains("\"id\""));
        var source = catalog(1, "Not Su", 1, 5, "Su", 1, 6, "Kitap", 1, 7, "Kitap", 2, 9, "Coffee", 1);
        var plan = new FavoriteBackup(parse(json), source);
        assertEquals(3, plan.count());
        assertEquals(1, plan.moved.size());
        var current = Favorites.load(new Journal(memory,"other"));
        current.add("1");
        var result = plan.restore(current,true);
        var tiles = result.sorted(source,Locale.ENGLISH);
        assertEquals(List.of("7","5","9","1"), tiles.stream().map(t -> t.id).toList());
        assertEquals(0, tiles.get(1).width);
        assertEquals("Kısa", tiles.get(1).label);
        assertEquals("💧", tiles.get(1).symbol);
        assertEquals(5,result.columns);
        assertEquals(22,result.font);
        assertFalse(result.icons);
        result.order = Favorites.ADDED;
        assertEquals("5",result.sorted(source,Locale.ENGLISH).get(0).id);
        assertFalse(plan.restore(current,false).contains("1"));
        assertEquals(1, journal.pending().size());
    }

    @Test public void missingAmbiguousAndInvalidLayoutsCannotEraseFavorites() {
        var data = backup();
        var plan = new FavoriteBackup(data, catalog(1,"Su",1,9,"Su",1,2,"Not Kitap",1));
        assertEquals(3,plan.skipped.size());
        assertThrows(IllegalArgumentException.class, () -> plan.restore(Favorites.load(journal),false));
        assertEquals(3,Favorites.load(journal).sorted(new Catalog(obj()),Locale.ENGLISH).size());
        set(data.optJSONObject("layout"),"columns", 0);
        assertThrows(IllegalArgumentException.class, () -> new FavoriteBackup(data, catalog()));
        assertThrows(IllegalArgumentException.class, () -> new FavoriteBackup(obj(),catalog()));
    }

    @Test public void readsVersionSixAndRollsBackOnBadReadAfterWrite() {
        var catalog = obj("topics",new JSONArray().put(obj("id", 1, "name", "ö".repeat(18000))));
        byte[] bytes = catalog.toString().getBytes(StandardCharsets.UTF_8);
        memory.put("catalog/home",obj("chunks",2,"version","old"));
        memory.write("catalog-parts/home/old/0", Arrays.copyOfRange(bytes,0,32768));
        memory.write("catalog-parts/home/old/1", Arrays.copyOfRange(bytes,32768,bytes.length));
        var cache = new CatalogCache(memory,"home");
        assertEquals(catalog.toString(),cache.read().toString());
        Vault badReader = new Vault() {
            public byte[] read(String key) { return key.startsWith("catalog-parts/") ? null : memory.read(key); }
            public void write(String key, byte[] b) { memory.write(key,b); }
            public List<String> keys(String key) { return memory.keys(key); }
            public void atomic(Runnable action) { memory.atomic(action); }
        };
        var failed = assertThrows(IllegalStateException.class, () -> new CatalogCache(badReader,"home").replace(catalog));
        assertEquals(Issue.CATALOG_STORAGE.name(),failed.getMessage());
        assertEquals(catalog.toString(),cache.read().toString());
        JSONArray topics = new JSONArray();
        Random rng = new Random(783);
        for (int i = 1; i <= 1800; i++) topics.put(obj("id",i,"name","Gün "+rng.nextLong()));
        cache.replace(obj("topics",topics));
        assertEquals(1800, new Catalog(cache.read()).topics.size());
        for (byte[] part : memory.rows.values()) assertTrue(part.length <= 3072);
    }

    @Test public void retriesSmallerEncryptedRecordsOnOldProviders() {
        Vault small = new Vault() {
            public byte[] read(String key) {
                byte[] b = memory.read(key);
                if (b != null && b.length > 1024) throw Issue.STORAGE_ACCESS.state();
                return b;
            }
            public void write(String key, byte[] b) { memory.write(key, b); }
            public List<String> keys(String key) { return memory.keys(key); }
            public void atomic(Runnable action) { memory.atomic(action); }
        };
        var cache = new CatalogCache(small, "home");
        JSONArray topics = new JSONArray();
        for (int i = 1; i <= 1800; i++) topics.put(obj("id", i, "name", "Gün " + i));
        cache.replace(obj("topics", topics));
        assertEquals(768, memory.get("catalog/home").optInt("partSize"));
        assertEquals(1800, new Catalog(cache.read()).topics.size());
        cache.replace(obj("topics", new JSONArray().put(obj("id", 1, "name", "Ö".repeat(850)))));
        assertEquals("Ö".repeat(850), new Catalog(cache.read()).topics.get("1").title);
    }
}

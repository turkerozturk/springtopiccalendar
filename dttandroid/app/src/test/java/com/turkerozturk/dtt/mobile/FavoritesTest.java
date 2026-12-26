package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;

import static com.turkerozturk.dtt.mobile.Json.obj;
import static org.junit.Assert.*;

public class FavoritesTest {
    private final JournalTest.Memory vault = new JournalTest.Memory();
    private final Journal home = new Journal(vault, "home");
    private final Catalog catalog = new Catalog(obj("topics", new JSONArray()
            .put(obj("id", 1, "name", "Çay")).put(obj("id", 2, "name", "Ceviz"))
            .put(obj("id", 3, "name", "Armut"))));

    private List<String> ids(Favorites board) {
        return board.sorted(catalog, Locale.forLanguageTag("tr")).stream().map(t -> t.id).toList();
    }

    @Test public void manualOrderDoesNotDestroyAdditionOrderAndTurkishSortingUsesTopicNames() {
        Favorites board = Favorites.load(home);
        assertEquals(18, board.font);
        assertEquals(3, board.columns);
        assertEquals(0xffffffff, board.background);
        assertTrue(board.icons);
        for (String id : List.of("1","2","1","3")) board.add(id);
        assertEquals(List.of("1","2","3"), ids(board));
        board.order = Favorites.ALPHABETICAL;
        var sorted = board.sorted(catalog, Locale.forLanguageTag("tr"));
        sorted.get(0).label = "Z";
        assertEquals(List.of("3","2","1"), ids(board));
        board.swap(sorted, sorted.get(0), sorted.get(1));
        board.save(home);
        board = Favorites.load(home);
        assertEquals(Favorites.MANUAL, board.order);
        assertEquals(List.of("2","3","1"), ids(board));
        board.order = Favorites.ADDED;
        assertEquals(List.of("1","2","3"), ids(board));
        board.order = Favorites.MANUAL;
        assertEquals(List.of("2","3","1"), ids(board));
        assertTrue(ids(Favorites.load(new Journal(vault, "work"))).isEmpty());
    }

    @Test public void offlineTopicKeepsItsTileAfterResolutionAndRemovalNeverDeletesAnEntry() {
        Favorites board = Favorites.load(home);
        String local = home.draft("Elma");
        home.edit("2026-12-26", local, "new", obj("kind", "SET", "note", "40"));
        board.add(local);
        var tile = board.sorted(catalog, Locale.ENGLISH).get(0);
        tile.color = 0xff135791;
        tile.width = 2;
        tile.height = 0;
        tile.symbol = "🍏";
        board.save(home);
        home.resolveDraft(local, 42);
        board = Favorites.load(home);
        assertTrue(board.contains("42"));
        assertFalse(board.contains(local));
        tile = board.sorted(catalog, Locale.ENGLISH).get(0);
        assertEquals(0xff135791, tile.color);
        assertEquals("🍏", tile.symbol);
        assertEquals(2, tile.width);
        assertEquals(0, tile.height);
        board.remove("42");
        board.save(home);
        assertTrue(ids(Favorites.load(home)).isEmpty());
        assertEquals("40", Journal.view(home.day("2026-12-26").optJSONObject("42")).optString("note"));
    }

    @Test public void largeBoardsAreChunkedAndNeverConfusedWithTheCatalogOrAnotherProfile() {
        Favorites board = Favorites.load(home);
        for (int i = 1; i <= 1500; i++) board.add(String.valueOf(i));
        board.save(home);
        board.save(new Journal(vault, "home2"));
        assertTrue(vault.keys("favorites-parts/home/").size() > 1);
        for (byte[] part : vault.rows.values()) assertTrue(part.length <= 32 * 1024);
        new CatalogCache(vault, "home").replace(obj("topics", new JSONArray()));
        assertEquals(1500, ids(Favorites.load(home)).size());
        vault.atomic(() -> Favorites.storage(vault, "home").clear());
        assertTrue(vault.keys("favorites-parts/home/").isEmpty());
        assertEquals(0, ids(Favorites.load(home)).size());
        assertEquals(1500, ids(Favorites.load(new Journal(vault, "home2"))).size());
    }

    private void cell(TileLayout.Cell c, int x, int y, int w, int h) {
        assertArrayEquals(new int[]{x,y,w,h}, new int[]{c.x,c.y,c.w,c.h});
    }

    @Test public void densePlacementFillsBothGapsBesideASquareAndReservesFullScreen() {
        var plan = new TileLayout(3, 5);
        cell(plan.place(2,2), 0,0,2,2);
        cell(plan.place(0,1), 0,2,3,1);
        cell(plan.place(1,1), 2,0,1,1);
        cell(plan.place(1,1), 2,1,1,1);
        cell(plan.place(0,0), 0,3,3,5);
        cell(plan.place(6,1), 0,8,3,1);
        assertEquals(9, plan.rows());
    }

    @Test public void mixedSpansNeverOverlapAndOneCellTilesAlwaysUseTheFirstHole() {
        var random = new Random(12);
        for (int columns = 1; columns <= Favorites.MAX_SPAN; columns++) {
            var plan = new TileLayout(columns, 4);
            var occupied = new HashSet<Integer>();
            int next = 0;
            for (int i = 0; i < 500; i++) {
                var cell = i % 3 == 0 ? plan.place(1,1) : plan.place(random.nextInt(9), random.nextInt(9));
                assertTrue(cell.x + cell.w <= columns);
                while (occupied.contains(next)) next++;
                if (i % 3 == 0) assertEquals(next, cell.y * columns + cell.x);
                for (int y = cell.y; y < cell.y + cell.h; y++)
                    for (int x = cell.x; x < cell.x + cell.w; x++) assertTrue(occupied.add(y * columns + x));
            }
        }
    }
}

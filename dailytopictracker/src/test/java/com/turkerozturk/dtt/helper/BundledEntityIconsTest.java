package com.turkerozturk.dtt.helper;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BundledEntityIconsTest {
    @TempDir
    Path directory;

    @Test
    void findsAndServesFoodAndHouseholdIconsFromTheBundledPacks() throws Exception {
        var catalog = new EntityIcons(directory.toString());
        assertEquals(743, count(catalog, "food-classic"));
        assertEquals(408, count(catalog, "fluent-flat"));

        var foodKey = "food-classic:ingredients-apple";
        var broomKey = "fluent-flat:1f9f9";
        assertTrue(catalog.search("food-classic", "elma ingredients", 0).items().stream()
                .anyMatch(icon -> icon.key().equals(foodKey)));
        assertTrue(catalog.search("fluent-flat", "supurge", 0).items().stream()
                .anyMatch(icon -> icon.key().equals(broomKey)));
        assertEquals("House", catalog.find("fluent-flat:1f3e0").label());

        for (String key : new String[] {foodKey, broomKey}) {
            assertEquals(key, catalog.selection(null, key));
            var image = catalog.image(key);
            assertNotNull(image);
            assertEquals("image/svg+xml", image.type().toString());
            assertTrue(image.resource().contentLength() > 0);
        }
    }

    private static int count(EntityIcons catalog, String set) {
        int count = 0;
        for (int page = 0; ; page++) {
            var result = catalog.search(set, "", page);
            count += result.items().size();
            if (!result.hasNext()) return count;
        }
    }
}

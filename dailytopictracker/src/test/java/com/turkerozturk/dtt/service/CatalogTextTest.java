package com.turkerozturk.dtt.service;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class CatalogTextTest {
    @Test void consecutiveSearchKeepsRankingAndLocaleFoldingButRejectsGaps() {
        assertEquals(3, CatalogText.rank("tomato garden", "tmg"));
        assertEquals(-1, CatalogText.rank("tomato garden", "tmg", true));
        assertEquals(0, CatalogText.rank("tmg", "tmg", true));
        assertEquals(1, CatalogText.rank("tmg garden", "tmg", true));
        assertEquals(2, CatalogText.rank("my tmg", "tmg", true));
        assertEquals(2, CatalogText.rank(CatalogText.fold("Bir ÇİÇEK", Locale.forLanguageTag("tr")), "cicek", true));
        assertEquals(0, CatalogText.rank("any", "", true));
    }

    @Test void paginationAndEditReturnsPreserveSearchMode() {
        var category = new CategoryListService.Filter("tmg", null, null, null, 0, true);
        var topic = new TopicListCriteria("tmg",null,0,null,null,null,null,null,null,null,null,null,null,null,null,true);
        assertTrue(category.path(1).contains("contiguous=true"));
        assertTrue(topic.path(2L,1).contains("contiguous=true"));
        assertFalse(TopicListCriteria.search("tmg",0).path(2L,1).contains("contiguous"));
    }
}

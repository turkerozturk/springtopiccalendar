package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.junit.Test;
import java.util.Map;

import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class ValueTilesTest {
    @Test public void financialChangesAreExactAndOnlyTouchAPlainFirstLine() {
        assertEquals("0,30\r\nreceipt", EntryNumber.apply("0,10\r\nreceipt","0.20",EntryNumber.Mode.ADD));
        assertEquals("-2.25\nx", EntryNumber.apply("3.25\nx","5,50",EntryNumber.Mode.SUBTRACT));
        assertEquals("15\n20 TRY\nnote", EntryNumber.apply("20 TRY\nnote","15",EntryNumber.Mode.SET));
        assertEquals("-7.50\nmemo", EntryNumber.apply("3,00\nmemo","-7.50",EntryNumber.Mode.SET));
        assertThrows(IllegalArgumentException.class,() -> EntryNumber.apply("1,100.99","5",EntryNumber.Mode.ADD));
        assertThrows(IllegalArgumentException.class,() -> EntryNumber.apply("3","-7",EntryNumber.Mode.SUBTRACT));
        assertThrows(IllegalArgumentException.class,() -> EntryNumber.apply("1","1e10",EntryNumber.Mode.SET));
        assertThrows(IllegalArgumentException.class,() -> EntryNumber.apply("a".repeat(65536),"2",EntryNumber.Mode.SET));
    }

    @Test public void hierarchyUsesIdsAndKeepsUnassignedTopicsAndDuplicateTitlesReachable() {
        var data = FoodTest.menu();
        set(data,"groups",new JSONArray().put(obj("id",1,"name","A")));
        set(data,"categories",new JSONArray().put(obj("id",2,"name","B / C","groupId",1)));
        set(data.optJSONArray("topics").optJSONObject(0),"categoryId",2);
        set(data,"drafts",obj("-3",obj("name","New")));
        var c = new Catalog(data);
        assertEquals(Map.of("1","A","","Uncategorized"),ChoiceTiles.children(c,null,null));
        assertEquals(Map.of("2","B / C"),ChoiceTiles.children(c,"1",null));
        assertEquals(Map.of("1","Yoğurt"),ChoiceTiles.children(c,"1","2"));
        var options = ChoiceTiles.unique(ChoiceTiles.children(c,"",""));
        assertEquals("New",options.get("-3"));
        assertEquals("Elma · #3",options.get("3"));
        assertEquals("Elma · #2",options.get("2"));
    }

    @Test public void createWithExplicitAmountPreservesPackagingNameBothDraftsAndIdleClock() {
        var vault = new JournalTest.Memory();
        var j = new Journal(vault,"home");
        vault.put("active",obj("profile","home"));
        vault.put("server/home",obj("zone","Europe/Istanbul"));
        vault.put("catalog/home",FoodTest.menu());
        vault.put("clock/home",obj("since",8123));
        j.savePlan("Yoğurt 70");
        j.saveQuick("Pasta 5");
        j.createFood(j.today(),"Bar 80 g","a20+b5x2");
        var topic = new FoodPlan.Index(new Catalog(j.catalog())).matches("Bar 80 g").get(0);
        var entry = Journal.view(j.day(j.today()).optJSONObject(topic));
        assertEquals("a20+b5x2",entry.optString("note"));
        assertEquals(0,entry.optInt("seconds"));
        assertEquals(1,entry.optInt("status"));
        assertEquals("Yoğurt 70",j.foodPlan());
        assertEquals("Pasta 5",j.quickList());
        assertEquals(8123,vault.get("clock/home").optLong("since"));
        assertThrows(IllegalArgumentException.class,() -> j.createFood(j.today(),"bar 80 G",""));
        assertThrows(IllegalArgumentException.class,() -> j.createFood(j.today(),"Walk","10"));
        assertThrows(IllegalArgumentException.class,() -> j.createFood(j.today(),"Bad","-2"));
        assertThrows(IllegalStateException.class,() -> j.createFood("2000-01-01","Past","20"));
        j.createFood(j.today(),"Tea","");
        assertEquals(2,j.drafts().length());
        assertEquals(1,j.pending().size());
    }
}

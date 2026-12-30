package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.junit.Test;

import java.util.*;
import static org.junit.Assert.*;
import static com.turkerozturk.dtt.mobile.Json.*;

public class QuickFoodTest {
    final Vault store = new JournalTest.Memory();
    final Journal j = new Journal(store, "home");
    final String day;

    public QuickFoodTest() {
        store.put("active", obj("profile","home"));
        store.put("server/home", obj("zone","Europe/Istanbul"));
        store.put("catalog/home", FoodTest.menu());
        day = j.today();
    }

    QuickFood review(String raw) {
        j.saveQuick(raw);
        return new QuickFood(raw, new Catalog(j.catalog()));
    }

    @Test public void newFoodsAndExistingFoodsUseOneJournalAndNoImplicitAmount() {
        j.savePlan("yoğurt 77");
        var list = review("çikolata 40\nÇİKOLATA a20+b5x2\ndomates\nekmek 0\nyoğurt 10,5 g");
        assertTrue(list.valid);
        assertEquals(3, list.create.size());
        j.recordQuick(day, list);
        var catalog = new Catalog(j.catalog());
        assertEquals(7, catalog.foods.size());
        assertEquals(3, j.drafts().length());
        assertEquals(2, j.day(day).length());
        assertEquals(80.5, FoodPlan.recorded(catalog,j.day(day)).grams,.001);
        var id = new FoodPlan.Index(catalog).matches("cikolata").get(0);
        assertEquals("40+a20+b5x2", Journal.view(j.day(day).optJSONObject(id)).optString("note"));
        assertEquals("", j.quickList());
        assertEquals("yoğurt 77", j.foodPlan());
        assertThrows(IllegalStateException.class, () -> j.recordQuick(day, list));
        j.recordQuick(day, review("çikolata 5"));
        assertEquals(3, j.drafts().length());
        assertEquals(85.5, FoodPlan.recorded(catalog,j.day(day)).grams,.001);
    }

    @Test public void unsafeBatchDoesNotLoseTextOrCreateUnwantedTopics() {
        for (String line : new String[]{"Walk 5", "elma 100", "yoğurt -8", "yoğurt 8..9", "yoğurt 40 50", "#19 10"}) {
            var list = review("Ekmek 25\n" + line);
            assertFalse(line, list.valid);
            assertThrows(IllegalStateException.class, () -> j.recordQuick(day, list));
            assertEquals(0, j.drafts().length());
        }
        assertTrue(review("#2 Elma 100").valid);
        assertEquals("a40+b2x30",review("yoğurt a40 + b2 x 30").portions.get("1"));
        j.edit(day, "1", "new", obj("kind","SET","note","kg? 10"));
        var request = review("yeni 40\nyoğurt 5");
        assertThrows(IllegalArgumentException.class, () -> j.recordQuick(day, request));
        assertEquals(request.raw, j.quickList());
        assertEquals(0, j.drafts().length());
        store.put("catalog/home",obj("topics",new JSONArray(),"foods",obj()));
        assertThrows(IllegalStateException.class, () -> j.recordQuick(day, request));
    }

    @Test public void decimalButtonsChangeOnlyTheSelectedFactorAndUseTheWebDefault() {
        assertEquals("a40,1+b5x2", FoodSteps.adjust("a40,2+b5x2", 2, "-0.1"));
        assertEquals("a40+b5x2.01", FoodSteps.adjust("a40+b5x2", 8, "0.01"));
        assertEquals("0", FoodSteps.adjust("1", 1, "-10"));
        assertEquals("10", FoodSteps.adjust("", 0, "+10"));
        var facts = TopicWizard.facts("#food\nkcal 75\ndefault: 12,5\nfat-saturated 2\n\nprotein 40");
        assertEquals("12.5", FoodSteps.serving(facts));
        assertEquals(2, facts.optInt("fatSaturated"));
        assertFalse(facts.has("protein"));
        var wizard = new TopicWizard("#food\ndefault 25\n\nnotes","#food");
        assertEquals("#food\ndefault 40,5\n\nnotes",wizard.apply(Map.of("default","40,5")));
    }

    @Test public void localFoodCanMoveUntilTheFirstSend() {
        j.recordQuick(day, review("yoğurt a40+b50"));
        String revision = Journal.version(j.day(day).optJSONObject("1"));
        assertTrue(j.moveFood(day, "1","2",revision,null));
        assertFalse(j.day(day).has("1"));
        assertEquals(90, FoodPlan.recorded(new Catalog(j.catalog()),j.day(day)).grams,0);
        var next = j.prepare(day,"2");
        assertEquals("a40+b50", next.optString("note"));
        assertThrows(IllegalStateException.class, () -> j.moveFood(day, "2","1",next.optString("operation"),null));
        assertTrue(j.day(day).has("2"));
    }

    @Test public void syncedMoveVerifiesRevisionAndIdentity() {
        j.acceptDay(day,new JSONArray().put(obj("id",15,"topicId",1,"revision","rev","note","20")));
        assertFalse(j.moveFood(day,"1","2","rev",null));
        assertThrows(IllegalStateException.class, () -> j.moveFood(day,"1","2","rev",obj("id",19,"topicId",2,"revision","r")));
        assertTrue(j.day(day).has("1"));
        j.moveFood(day,"1","2","rev",obj("id",15,"topicId",2,"revision","r","note","20"));
        assertFalse(j.day(day).has("1"));
        assertEquals("r", Journal.version(j.day(day).optJSONObject("2")));
    }

    @Test public void exactTagsWorkInBothDirectionsAndRespectFoodFilter() {
        var menu = FoodTest.menu();
        menu.optJSONArray("topics").put(obj("id",6,"name","Süzme Yoğurt 80 gr"));
        set(menu.optJSONObject("foods"),"6",obj());
        set(menu,"reports",obj("tags",obj("5",new JSONArray().put("yoğurt"),"6",new JSONArray().put("YOĞURT"),
                "2",new JSONArray().put("yoğurtlu"))));
        var catalog = new Catalog(menu);
        assertEquals(Set.of("6"),TopicChoices.related(catalog,"1","yoğurt",true).keySet());
        assertEquals(Set.of("1"),TopicChoices.related(catalog,"6","yogurt",true).keySet());
        assertEquals(Set.of("6","5"),TopicChoices.related(catalog,"1","yoğurt",false).keySet());
        var list = new QuickFood("Süzme Yoğurt 80 gr\nSüzme Yoğurt 80 gr 15",catalog);
        assertEquals(Map.of("6","15"),list.portions);
        assertTrue(list.create.isEmpty());
    }

    @Test public void zeroGramTopicPublishesWithoutPostingAnyEntry() throws Exception {
        var db = "abcdef0123456789abcdef0123456789";
        try (var server = new okhttp3.mockwebserver.MockWebServer()) {
            var info = obj("version",1,"database",db,"zone","Europe/Istanbul","foodCatalog",true);
            var catalog = obj("topics",new JSONArray().put(obj("id",86,"name","Tomato")),
                    "categories",new JSONArray(),"groups",new JSONArray(),"foods",obj("86",obj()));
            for (var response : List.of(info.toString(),"{\"id\":86}",catalog.toString(),"[]"))
                server.enqueue(new okhttp3.mockwebserver.MockResponse().setBody(response)
                        .setHeader("Content-Type","application/json"));
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            store.put("server/home",obj("url","http://127.0.0.1:"+server.getPort(),"http",true,
                    "zone","Europe/Istanbul","token",db,"database",db));
            String unrelated = j.draft("Other");
            j.recordQuick(day,review("Tomato"));
            assertEquals(1,j.pendingCount());
            assertTrue(j.pending().isEmpty());
            Sync.run(j,false,true,()->false);
            assertEquals(0,j.pendingCount());
            assertTrue(j.drafts().has(unrelated));
            assertEquals(4,server.getRequestCount());
            server.takeRequest();
            var create = server.takeRequest();
            assertEquals("/api/mobile/v1/topic/draft",create.getPath());
            assertEquals("#food",parse(create.getBody().readUtf8()).optJSONObject("fields").optString("description"));
            assertTrue(new Catalog(j.catalog()).foods.containsKey("86"));
        }
    }

    @Test public void categoriesSortGroupFirst() {
        var catalog = new Catalog(obj("groups",new JSONArray().put(obj("id",1,"name","Z")).put(obj("id",2,"name","A")),
                "categories",new JSONArray().put(obj("id",3,"groupId",1,"name","A"))
                .put(obj("id",4,"groupId",2,"name","Z")).put(obj("id",5,"groupId",2,"name","C"))));
        assertEquals(List.of("5","4","3"),new ArrayList<>(TopicChoices.categories(catalog,Locale.ENGLISH).keySet()));
    }
}

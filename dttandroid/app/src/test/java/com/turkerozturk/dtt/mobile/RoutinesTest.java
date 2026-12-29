package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.junit.Test;
import java.time.LocalDateTime;
import java.util.Set;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class RoutinesTest {
    private final Vault vault = new JournalTest.Memory();
    private final Journal home = new Journal(vault,"home");
    private final Routines pages = new Routines(home);
    private final LocalDateTime friday = LocalDateTime.parse("2027-01-01T22:00");
    private final Set<String> inside = Set.of("1");

    private Favorites board(String id) {
        Favorites f = Favorites.restored(obj());
        f.add(id);
        return f;
    }

    @Test public void defaultAndOtherBoardsKeepIndependentTilesAndResolveDraftAliases() {
        var original = board("1");
        original.font = 24;
        original.save(home);
        String local = home.draft("Bike");
        var copy = pages.load("");
        copy.font = 16;
        copy.add(local);
        String work = pages.add("Work",Routines.Rule.MANUAL,copy);
        home.resolveDraft(local,7);
        var reopened = new Routines(home);
        assertEquals(work,reopened.active(friday,null).id);
        assertEquals(16,reopened.load(work).font);
        assertTrue(reopened.load(work).contains("7"));
        assertEquals(24,Favorites.load(home).font);
        assertFalse(Favorites.load(home).contains("7"));
        assertEquals(1,new Routines(new Journal(vault,"home2")).pages().size());
        assertEquals("",reopened.neighbor(work,+1).id);
        assertEquals(work,reopened.neighbor("",-1).id);
        assertThrows(IllegalArgumentException.class,()->reopened.add("WORK",Routines.Rule.MANUAL,copy));
        assertThrows(IllegalStateException.class,()->reopened.remove(""));
        home.edit("2027-01-01","1","new",obj("kind","SET","note","same entry"));
        reopened.remove(work);
        assertEquals("",new Routines(home).active(friday,null).id);
        assertEquals(1,home.pending().size());
        assertTrue(vault.keys("routine-board/home/").isEmpty());
    }

    @Test public void automaticIsOptInAndAPinBeatsAllRulesAcrossRestart() {
        String day = pages.add("Weekday",new Routines.Rule(31,-1,-1,""),board("10"));
        String late = pages.add("Evening",new Routines.Rule(127,1320,1380,""),board("11"));
        String here = pages.add("Home",new Routines.Rule(127,-1,-1,"1"),board("12"));
        String outside = pages.add("Outside",new Routines.Rule(127,-1,-1,"*"),board("13"));
        String both = pages.add("Home evening",new Routines.Rule(31,1320,1380,"1"),board("14"));
        String purpose = pages.add("Office",Routines.Rule.MANUAL,board("15"));
        assertFalse(pages.enabled());
        pages.automatic(true);
        assertEquals(day,pages.active(friday.minusSeconds(1),null).id);
        assertEquals(late,pages.active(friday,null).id);
        assertEquals(outside,pages.active(friday,Set.of()).id);
        assertEquals(here,pages.active(friday.plusHours(1),inside).id);
        assertEquals(both,pages.active(friday,inside).id);
        assertEquals("",pages.active(friday.plusDays(1).plusHours(1),null).id);
        pages.select(purpose);
        assertEquals(purpose,new Routines(home).active(friday,inside).id);
        pages.select("");
        assertFalse(new Routines(home).following());
        assertEquals("",new Routines(home).active(friday,inside).id);
        pages.automatic(true);
        assertEquals(both,new Routines(home).active(friday,inside).id);
        pages.automatic(false);
        assertEquals("",pages.active(friday,inside).id);
    }

    @Test public void overnightStartsOnFridayAndTiesUseListOrder() {
        var night = new Routines.Rule(16,1320,120,"");
        String a = pages.add("Reading",night,board("1"));
        String b = pages.add("Film",night,board("2"));
        pages.automatic(true);
        assertEquals("",pages.active(friday.minusNanos(1),null).id);
        assertEquals(a,pages.active(friday,null).id);
        assertEquals(a,pages.active(friday.plusMinutes(239),null).id);
        assertEquals("",pages.active(friday.plusMinutes(240),null).id);
        assertEquals("",pages.active(friday.minusDays(1).plusHours(3),null).id);
        pages.edit(b,"Movie",night,true);
        assertEquals(b,new Routines(home).active(friday,null).id);
        assertThrows(IllegalArgumentException.class,()->new Routines.Rule(0,10,30,""));
        assertThrows(IllegalArgumentException.class,()->new Routines.Rule(1,30,30,""));
    }

    private Catalog catalog(int place, int topic) {
        return new Catalog(obj("topics",new JSONArray().put(obj("id",place,"name","Home"))
                .put(obj("id",topic,"name","Tea")), "places",obj(""+place,obj("latitude",40.019,"longitude",29.003))));
    }

    @Test public void fullBackupRemapsPlacesAndTilesAndDoesNotReplaceAnExistingBoard() {
        board("2").save(home);
        pages.add("Kitchen",new Routines.Rule(31,1200,1380,"1"),board("2"));
        pages.add("Out",new Routines.Rule(127,-1,-1,"*"),board("2"));
        String file = RoutineTransfer.export(pages,null,catalog(1,2)).toString();
        assertFalse(file.contains("latitude"));
        assertFalse(file.contains("40.019"));
        assertFalse(file.contains("\"id\""));
        var elsewhere = new Journal(vault,"elsewhere");
        board("999").save(elsewhere);
        var target = new Routines(elsewhere);
        target.add("Kitchen",Routines.Rule.MANUAL,board("888"));
        var transfer = new RoutineTransfer(parse(file),catalog(2,5));
        assertTrue(transfer.batch);
        assertEquals(3,transfer.count());
        transfer.append(elsewhere,"Imported",null);
        var after = new Routines(elsewhere);
        assertTrue(after.load("").contains("999"));
        assertEquals(5,after.pages().size());
        assertTrue(after.load(after.pages().get(1).id).contains("888"));
        assertEquals("Kitchen (2)",after.pages().get(3).name);
        assertEquals("2",after.pages().get(3).rule.place);
        assertTrue(after.load(after.pages().get(3).id).contains("5"));
        assertEquals("*",after.pages().get(4).rule.place);
        assertTrue(elsewhere.pending().isEmpty());
        assertFalse(transfer.sameTargets(new RoutineTransfer(parse(file),catalog(10,5))));
        Routines.clear(elsewhere);
        assertTrue(vault.keys("routine-board/elsewhere/").isEmpty());
        assertEquals(3,new Routines(home).pages().size());
    }

    @Test public void missingLocationDoesNotBroadenRuleAndLegacyFilesAreManual() {
        String id = pages.add("Breakfast",new Routines.Rule(31,1200,1380,"1"),board("2"));
        var file = RoutineTransfer.export(pages,id,catalog(1,2));
        var dest = new Catalog(obj("topics",new JSONArray().put(obj("id",9,"name","Tea"))));
        var imported = new RoutineTransfer(file,dest);
        assertTrue(imported.items.get(0).lost);
        assertEquals(0,imported.items.get(0).rule.score(friday,null));
        file.remove("routine");
        var legacy = new RoutineTransfer(file,dest);
        assertFalse(legacy.batch);
        legacy.append(home,"Imported","Tea break");
        assertEquals(0,new Routines(home).pages().get(2).rule.score(friday,inside));
        assertFalse(Favorites.load(home).contains("9"));
        assertTrue(new Routines(home).load(id).contains("2"));
    }
}

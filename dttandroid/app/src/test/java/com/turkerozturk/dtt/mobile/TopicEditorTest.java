package com.turkerozturk.dtt.mobile;

import org.junit.Test;
import java.time.LocalDateTime;
import java.util.HashMap;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class TopicEditorTest {
    @Test public void appendToNote() {
        var now = LocalDateTime.of(2026,12,28,15,45,0);
        String note = "gpscoordinates: 2026-28-12 15:45:00 41.030000 -0.100000";
        assertEquals(note, GpsNote.append("",now,41.03,-.1));
        assertEquals("a50\n"+note, GpsNote.append("a50\n",now,41.03,-.1));
    }

    @Test public void draftRetainsEntryAndFreezesBeforeNetwork() {
        var j = new Journal(new JournalTest.Memory(),"home");
        String id = j.draft("test");
        j.edit("2026-12-28",id,"new",obj("kind","SET","note","abc"));
        String version = j.drafts().optJSONObject(id).optString("operation");
        var fields = obj("name","Yoğurt","tags","one\ntwo","categoryId",3,"days",1,"description","#food\n125");
        j.changeDraft(id,version,fields,true);
        assertThrows(IllegalStateException.class, () -> j.changeDraft(id,version,fields,true));
        var sent = j.sending(id,true);
        assertEquals("Yoğurt",sent.optJSONObject("fields").optString("name"));
        assertThrows(IllegalStateException.class, () -> j.changeDraft(id,sent.optString("operation"),fields,true));
        assertEquals(sent.toString(),j.sending(id,true).toString());
        j.resolveDraft(id,123);
        assertEquals("abc",j.prepare("2026-12-28","123").optString("note"));
    }

    @Test public void foodAndPlacePreserveText() {
        TopicWizard food = new TopicWizard("#food\r\n125\r\nfat: 10\r\nother: data\r\n\r\n**note**","#food");
        var values = new HashMap<>(food.values);
        assertEquals("125",values.get("kcal"));
        values.put("fat","11,5");
        assertEquals("#food\r\n125\r\nfat 11,5\r\nother: data\r\n\r\n**note**",food.apply(values));
        TopicWizard place = new TopicWizard("**home**","#place");
        values = new HashMap<>(place.values);
        values.put("latitude","40");
        values.put("longitude","29");
        values.put("radius","50");
        assertEquals("#place\nlatitude 40\nlongitude 29\nradius 50\n\n**home**",place.apply(values));
        var invalid = new HashMap<>(values);
        invalid.put("latitude","92");
        assertThrows(IllegalArgumentException.class, () -> place.apply(invalid));
    }
}

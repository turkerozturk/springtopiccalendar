package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;
import java.time.LocalDate;
import java.time.ZoneOffset;
import static com.turkerozturk.dtt.mobile.Json.*;
import static org.junit.Assert.*;

public class TimelineEditTest {
    private final String day="2026-01-02";
    private final long t=LocalDate.parse(day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli();
    private JSONObject entry(int topic,int from,int to) {
        return obj("id",topic+20,"topicId",topic,"revision","base","seconds",to-from,"count",1,
                "intervals",new JSONArray().put(new JSONArray().put(t+1000L*from).put(t+1000L*to)));
    }
    private DayReport report(int brush) {
        var j=new Journal(new JournalTest.Memory(),"home");
        j.acceptDay(day,new JSONArray().put(entry(1,0,720)).put(entry(2,brush,brush+60)));
        return new DayReport(day,j.day(day),new Catalog(obj()),ZoneOffset.UTC,t+1000000);
    }
    @Test public void bathAndBrushProduceTheSameRequestFromEitherSide() {
        var report=report(720);
        var bath=new TimelineEdit(report,0);
        var brush=new TimelineEdit(report,1);
        assertEquals(1,bath.direction);
        assertEquals(-1,brush.direction);
        assertFalse(bath.allowed(61));
        bath.delta=-60;
        brush.delta=60;
        assertEquals(660,TimelineEdit.length(bath.preview(bath.selected)));
        assertEquals(120,TimelineEdit.length(brush.preview(brush.selected)));
        assertEquals(-60,bath.command(false).optLong("seconds"));
        assertEquals(bath.command(false).toString(),brush.command(false).toString());
        assertEquals(21,bath.command(false).optJSONObject("left").optInt("id"));
        assertEquals(22,bath.command(false).optJSONObject("right").optInt("id"));
        assertEquals("RESET",brush.command(true).optString("action"));
        bath.delta=0;
        bath.swap=true;
        assertEquals(t+60000,bath.preview(bath.selected).from);
        assertEquals(t,bath.preview(bath.other()).from);
        assertEquals(720,TimelineEdit.length(bath.preview(bath.selected)));
    }
    @Test public void splitAndFillCanUseTheEndOfTheInterval() {
        var r=report(750);
        var gap=new TimelineEdit(r,1);
        assertNull(gap.selected.id);
        gap.target="3";
        gap.tail=true;
        gap.delta=20;
        assertEquals("FILL",gap.command(false).optString("action"));
        assertEquals(t+730000,gap.allocation().from);
        var bath=new TimelineEdit(r,0);
        bath.target="3";
        bath.delta=120;
        bath.tail=true;
        assertEquals(t+600000,bath.allocation().from);
        assertEquals("SPLIT",bath.command(false).optString("action"));
        assertFalse(bath.allowed(721));
        assertFalse(new TimelineEdit(report(710),0).canPair(1));
    }
    @Test public void offlineTimestampUsesOptionalHeaderAndKeepsV1Body() throws Exception {
        String id="abcdef0123456789abcdef0123456789";
        try (var server=new okhttp3.mockwebserver.MockWebServer()) {
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            server.enqueue(new okhttp3.mockwebserver.MockResponse().setHeader("Content-Type","application/json").setBody("{}"));
            var api=new MobileApi(obj("url","http://127.0.0.1:"+server.getPort(),"http",true,"database",id,"token",id));
            api.apply(obj("kind","FOOD","note","a20","deviceCreatedAt",t),null,false);
            var request=server.takeRequest();
            assertEquals(Long.toString(t),request.getHeader("X-DTT-Device-Created-At"));
            var body=parse(request.getBody().readUtf8());
            assertFalse(body.has("deviceCreatedAt"));
            assertEquals("a20",body.optString("note"));
        }
    }

    @Test public void singleAuthenticatedPostHasNoAutomaticConflictRetry() throws Exception {
        String id="abcdef0123456789abcdef0123456789";
        try (var server=new okhttp3.mockwebserver.MockWebServer()) {
            server.start(java.net.InetAddress.getByName("127.0.0.1"),0);
            server.enqueue(new okhttp3.mockwebserver.MockResponse().setResponseCode(409));
            var api=new MobileApi(obj("url","http://127.0.0.1:"+server.getPort(),"http",true,"database",id,"token",id));
            var edit=new TimelineEdit(report(720),0);
            edit.delta=-60;
            assertEquals(409,assertThrows(MobileApi.Failure.class,()->api.adjust(edit.command(false))).status);
            var request=server.takeRequest();
            assertEquals("/api/mobile/v1/coverage",request.getPath());
            assertEquals("POST",request.getMethod());
            assertEquals("Bearer "+id,request.getHeader("Authorization"));
            assertEquals(id,request.getHeader("X-DTT-Database"));
            assertEquals(-60,parse(request.getBody().readUtf8()).optLong("seconds"));
            assertEquals(1,server.getRequestCount());
        }
    }
}

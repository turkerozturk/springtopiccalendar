package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;
import java.util.List;

import static com.turkerozturk.dtt.mobile.Json.obj;

/** Local preview. A single command carries the original bounds and all time fields. */
final class TimelineEdit {
    final DayReport report;
    final List<DayReport.Span> rows;
    final int index;
    final DayReport.Span selected;
    int direction;
    boolean swap, tail;
    String target;
    long delta;

    TimelineEdit(DayReport report,int index) {
        this.report=report;
        this.rows=report.timeline;
        this.index=index;
        selected=rows.get(index);
        int first=canPair(-1) ? -1 : 0;
        if (canPair(1) && (first==0 || rows.get(index-1).id==null)) first=1;
        direction=first;
    }

    boolean canPair(int dir) {
        int j=index+dir;
        if (j<0 || j>=rows.size()) return false;
        var a=rows.get(Math.min(j,index));
        var b=rows.get(Math.max(j,index));
        if (a.to!=b.from || length(a)==0 || length(b)==0 || java.util.Objects.equals(a.id,b.id)) return false;
        for (var row : rows) {
            if (row!=a && row!=b && row.from<b.to && row.to>a.from) return false;
        }
        return true;
    }

    static long length(DayReport.Span span) { return (span.to-span.from)/1000; }

    long capacity(DayReport.Span span) {
        return span.id==null ? length(span) : Math.min(length(span),report.entries.get(span.id).optLong("seconds"));
    }

    DayReport.Span other() { return rows.get(index+direction); }

    boolean allowed(long value) {
        if (swap) return false;
        if (target!=null) return value>=0 && value<=capacity(selected);
        return direction!=0 && value>=-capacity(selected) && value<=capacity(other());
    }

    DayReport.Span preview(DayReport.Span row) {
        if (target!=null || direction==0 || row!=selected && row!=other()) return row;
        var a=direction<0 ? other() : selected;
        var b=direction<0 ? selected : other();
        if (swap) {
            long cut=a.from+(b.to-b.from);
            return row==a ? new DayReport.Span(a.id,cut,b.to) : new DayReport.Span(b.id,a.from,cut);
        }
        long cut=a.to+direction*delta*1000;
        if (cut-a.from<1000) cut=a.from;
        if (b.to-cut<1000) cut=b.to;
        return row==a ? new DayReport.Span(a.id,a.from,cut) : new DayReport.Span(b.id,cut,b.to);
    }

    DayReport.Span allocation() {
        long size=delta==length(selected) ? selected.to-selected.from : delta*1000;
        long start=tail ? selected.to-size : selected.from;
        return new DayReport.Span(target,start,start+size);
    }

    private JSONObject part(DayReport.Span span) {
        if (span.id==null) return obj("start",span.from,"end",span.to);
        var value=report.entries.get(span.id);
        if (value.optLong("id")<=0 || value.optJSONArray("intervals")==null) throw Issue.INCOMPLETE.state();
        return obj("id",value.optLong("id"),"start",span.from,"end",span.to,
                "basis",obj("topicId",Long.parseLong(span.id),"seconds",value.optLong("seconds"),
                        "count",value.optLong("count"),"intervals",value.optJSONArray("intervals")));
    }

    JSONObject command(boolean reset) {
        if (reset) return obj("date",report.day,"action","RESET","left",part(selected));
        if (target!=null) return obj("date",report.day,"action",selected.id==null ? "FILL" : "SPLIT",
                "left",part(selected),"seconds",delta,"tail",tail,"topicId",Long.parseLong(target));
        return obj("date",report.day,"action",swap?"SWAP":"SHIFT","seconds",delta*direction,
                "left",part(direction<0?other():selected),"right",part(direction<0?selected:other()));
    }
}

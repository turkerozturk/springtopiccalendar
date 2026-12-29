package com.turkerozturk.dtt.mobile;

import org.json.JSONArray;
import org.json.JSONObject;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** A read-only projection of the same base + pending edits that Today displays. */
final class DayReport {
    final String day;
    final Catalog catalog;
    final Map<String,JSONObject> entries = new LinkedHashMap<>();
    final long start, end, until;
    final ZoneId zone;
    final List<Span> timeline = new ArrayList<>();
    final boolean past;
    int pending, conflicts, missingTimes, unclassified;
    long seconds, recordedMs;

    static final class Span {
        final String id; // null is a gap, not an untimed entry
        final long from, to;
        Span(String id,long from,long to) { this.id=id; this.from=from; this.to=to; }
    }

    DayReport(String date, JSONObject rows, Catalog catalog, ZoneId zone, long now) {
        this.day = date;
        this.catalog = catalog;
        this.zone = zone;
        LocalDate local = LocalDate.parse(date);
        start = local.atStartOfDay(zone).toInstant().toEpochMilli();
        end = local.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        past = end <= now;
        until = Math.max(start,Math.min(end,now));
        List<Span> all = new ArrayList<>();
        for (String id : Journal.keys(rows)) {
            JSONObject slot = rows.optJSONObject(id);
            pending += Journal.count(slot);
            if (slot.has("conflict") || slot.has("rejected") || slot.has("overlap")) conflicts++;
            JSONObject value = Journal.view(slot);
            if (value == null) continue;
            entries.put(id,value);
            if (!catalog.topics.containsKey(id)) unclassified++;
            seconds += value.optLong("seconds");
            spans(id,slot,value,all);
        }
        all.sort(Comparator.comparingLong(s -> s.from));
        long cursor = start;
        for (Span span : all) {
            if (cursor < span.from) timeline.add(new Span(null,cursor,span.from));
            recordedMs += Math.max(0,span.to - Math.max(cursor,span.from));
            cursor = Math.max(cursor,span.to);
            timeline.add(span);
        }
        if (cursor < until) timeline.add(new Span(null,cursor,until));
    }

    private void clip(List<Span> spans, String id, long from, long to) {
        from = Math.max(start,from);
        to = Math.min(until,to);
        if (to > from) spans.add(new Span(id,from,to));
    }

    private void spans(String id,JSONObject slot,JSONObject value,List<Span> all) {
        var raw = new ArrayList<Span>();
        JSONArray intervals = Journal.base(slot).optJSONArray("intervals");
        if (intervals != null) for (int i=0; i<intervals.length(); i++) {
            JSONArray pair = intervals.optJSONArray(i);
            if (pair != null && pair.length()==2) clip(raw,id,pair.optLong(0),pair.optLong(1));
        }
        JSONArray queue = slot.optJSONArray("queue");
        for (int i=0; i<queue.length(); i++) {
            var change = queue.optJSONObject(i);
            if ("DELETE".equals(change.optString("kind"))) raw.clear();
            if ("ADD".equals(change.optString("kind")) && change.has("start"))
                clip(raw,id,change.optLong("start"),Journal.endOf(change));
        }
        raw.sort(Comparator.comparingLong(s -> s.from));
        long known = 0;
        Span merged = null;
        for (Span s : raw) {
            if (merged != null && merged.to >= s.from) merged = new Span(id,merged.from,Math.max(merged.to,s.to));
            else {
                if (merged != null) all.add(merged);
                merged = s;
            }
            known += s.to-s.from;
        }
        if (merged != null) all.add(merged);
        // Midnight splits may credit a fractional second to either day.
        long difference = Math.abs(value.optLong("seconds") * 1000 - known);
        if (difference > 0 && difference >= 1000L * raw.size()) missingTimes++;
    }

    static final class Slice {
        final String name;
        long seconds;
        final Map<String,Long> topics = new LinkedHashMap<>();
        Slice(String name) { this.name=name; }
    }

    Set<String> options() {
        var options = new TreeSet<String>();
        for (String id : entries.keySet()) options.addAll(catalog.tags.getOrDefault(id,Collections.emptySet()));
        return options;
    }

    List<Slice> slices(Set<String> selected) {
        Map<String,Slice> groups = new HashMap<>();
        for (String id : entries.keySet()) {
            var matching = new TreeSet<>(catalog.tags.getOrDefault(id,Collections.emptySet()));
            matching.retainAll(selected);
            long duration = entries.get(id).optLong("seconds");
            int index = 0;
            for (String tag : matching) {
                var slice = groups.computeIfAbsent(tag,Slice::new);
                long part = duration / matching.size() + (index++ < duration % matching.size() ? 1 : 0);
                slice.seconds += part;
                slice.topics.put(id,part);
            }
        }
        var list = new ArrayList<>(groups.values());
        list.sort(Comparator.comparingLong((Slice s)->s.seconds).reversed().thenComparing(s->s.name));
        return list;
    }

    enum State { OPEN, MET, WITHIN, AT_LIMIT, OVER, PARTIAL, MISSING }

    static final class Goal {
        final JSONObject definition;
        final Map<String,Long> actual = new LinkedHashMap<>(), target = new LinkedHashMap<>();
        final List<String> logged = new ArrayList<>();
        final Set<String> tags = new LinkedHashSet<>();
        final State state;

        Goal(JSONObject rule, DayReport report) {
            definition = rule;
            String scope = rule.optString("scope"), key = rule.optString("target");
            JSONArray list = rule.optJSONArray("tags");
            if (list != null) for (int i=0; i<list.length(); i++) tags.add(list.optString(i));
            int members = 0;
            long done = 0, seconds = 0, count = 0;
            Catalog cat = report.catalog;
            for (String id : cat.topics.keySet()) {
                String category = cat.categoryOf.get(id);
                boolean match = switch (scope) {
                    case "TOPIC" -> id.equals(key);
                    case "CATEGORY" -> !key.isEmpty() && key.equals(category);
                    case "GROUP" -> key.equals(cat.groupOf.get(category));
                    case "TAGS" -> !Collections.disjoint(tags,cat.tags.getOrDefault(id,Collections.emptySet()));
                    default -> false;
                };
                if (!match) continue;
                members++;
                JSONObject v = report.entries.get(id);
                if (v == null) continue;
                logged.add(id);
                if (v.optInt("status")==1) done++;
                seconds += v.optLong("seconds");
                count += v.optLong("count");
            }
            measure("done",done,1);
            measure("minutes",seconds,60);
            measure("additions",count,1);
            int equal = 0, over = 0;
            for (String field : target.keySet()) {
                int comparison = Long.compare(actual.get(field),target.get(field));
                if (comparison==0) equal++;
                if (comparison>0) over++;
            }
            // Past snapshots can be pruned by Sync. Never award a limit or declare failure on partial data.
            if (members==0 || target.isEmpty()) state = State.MISSING;
            else if ("LIMIT".equals(rule.optString("rule"))) {
                if (over>0) state = State.OVER;
                else if (report.past) state = State.PARTIAL;
                else state = equal>0 ? State.AT_LIMIT : State.WITHIN;
            } else {
                boolean met = "ANY".equals(rule.optString("rule")) ? equal+over>0 : equal+over==target.size();
                state = met ? State.MET : report.past ? State.PARTIAL : State.OPEN;
            }
        }

        private void measure(String field,long value,long multiplier) {
            if (definition.isNull(field)) return;
            actual.put(field,value);
            target.put(field,definition.optLong(field)*multiplier);
        }
        boolean earned() { return state==State.MET; }
    }

    List<Goal> goals() {
        var result = new ArrayList<Goal>();
        if (catalog.goals != null) for (int i=0;i<catalog.goals.length();i++) {
            JSONObject g = catalog.goals.optJSONObject(i);
            if (g==null || (!g.isNull("starts") && day.compareTo(g.optString("starts"))<0)
                    || (!g.isNull("ends") && day.compareTo(g.optString("ends"))>0)) continue;
            result.add(new Goal(g,this));
        }
        return result;
    }
}

package com.turkerozturk.dtt.mobile;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.location.LocationManager;
import android.provider.CallLog.Calls;
import android.provider.Telephony.Sms;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.*;

/** User-initiated, single-day reads. SMS text is opt-in. No contacts query or background observer. */
final class PhoneEvents {
    private static final DateTimeFormatter GPS_TIME = DateTimeFormatter.ofPattern("uuuu-dd-MM HH:mm:ss",Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT);

    static final class Event {
        final long at;
        final String key, stamp, text, estimate;
        String gps = "";
        int sequence;
        boolean messageText;

        Event(long at, String key, String stamp, String text, String estimate) {
            this.at = at;
            this.key = key;
            this.stamp = stamp;
            this.text = text;
            this.estimate = estimate;
        }

        String note(boolean includeLocation) {
            return includeLocation && !gps.isEmpty() ? text + "\n" + estimate : text;
        }
    }

    static String[] columns(boolean sms, boolean includeText) {
        if (sms && includeText) return new String[]{Sms._ID, Sms.DATE, Sms.TYPE, Sms.ADDRESS, Sms.BODY};
        return sms ? new String[]{Sms._ID, Sms.DATE, Sms.TYPE, Sms.ADDRESS}
                : new String[]{Calls._ID, Calls.DATE, Calls.TYPE, Calls.NUMBER, Calls.CACHED_NAME, Calls.DURATION};
    }

    static List<Event> read(Context context, Journal j, LocalDate date, boolean sms, boolean gps, boolean includeText) {
        ZoneId zone = j.zone();
        long from = date.atStartOfDay(zone).toInstant().toEpochMilli();
        long until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        List<Event> rows;
        try (Cursor c = context.getContentResolver().query(sms ? Sms.CONTENT_URI : Calls.CONTENT_URI,
                columns(sms, includeText), "date >= ? AND date < ?", new String[]{Long.toString(from), Long.toString(until)},
                "date DESC")) {
            if (c == null) throw new IllegalStateException();
            rows = parse(context, c, zone, sms, from, until, includeText);
        }
        Captures drafts = new Captures(j);
        drafts.excludeImported(rows);
        if (gps && !rows.isEmpty()) {
            var fixes = locations(context, zone, drafts);
            for (Event e : rows) e.gps = nearest(fixes, e.at);
        }
        return rows;
    }

    static List<Event> parse(Context context, Cursor c, ZoneId zone, boolean sms, long from, long until, boolean includeText) {
        List<Event> rows = new ArrayList<>();
        while (c.moveToNext()) {
            long at = c.getLong(1);
            if (at < from || at >= until || c.isNull(0)) continue;
            int type = c.getInt(2);
            int label;
            if (sms) {
                if (type == Sms.MESSAGE_TYPE_INBOX) label = R.string.comm_received;
                else if (type == Sms.MESSAGE_TYPE_SENT) label = R.string.comm_sent;
                else continue;
            } else {
                switch (type) {
                    case Calls.INCOMING_TYPE: label = R.string.comm_in; break;
                    case Calls.OUTGOING_TYPE: label = R.string.comm_out; break;
                    case Calls.MISSED_TYPE: label = R.string.comm_missed; break;
                    case Calls.REJECTED_TYPE: label = R.string.comm_rejected; break;
                    default: continue;
                }
            }
            String number = clean(c.getString(3)), name = sms ? "" : clean(c.getString(4));
            if (number.isEmpty() || number.matches("-[123]")) number = context.getString(R.string.comm_unknown);
            String text = context.getString(label) + " · " + (name.isEmpty() ? number : name + " (" + number + ")");
            if (sms && includeText && !c.isNull(4)) text += quote(c.getString(4));
            if (!sms && !c.isNull(5) && c.getLong(5) > 0) {
                long sec = c.getLong(5);
                text += String.format(Locale.ROOT," · %02d:%02d:%02d",sec/3600,sec/60%60,sec%60);
            }
            Event event = new Event(at, (sms ? "s" : "c") + c.getLong(0) + ":" + at,
                    STAMP.format(Instant.ofEpochMilli(at).atZone(zone)), text, context.getString(R.string.comm_estimate));
            event.messageText = sms && includeText;
            rows.add(event);
        }
        return rows;
    }

    // Quoted message lines must not become trip headings or GPS coordinates.
    static String quote(String body) {
        if (body == null || body.isEmpty()) return "";
        return "\n│ " + body.replace("\u0000", "\ufffd").replaceAll("\\R", "\n│ ");
    }

    private static String clean(String value) {
        return value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+"," ").trim();
    }

    // Historical events are not located at the point of import. Only use timestamped
    // fixes already on this device, never the caller's shared location.
    private static NavigableMap<Long,String> locations(Context context, ZoneId zone, Captures drafts) {
        NavigableMap<Long,String> fixes = new TreeMap<>();
        for (var draft : drafts.list()) {
            if (draft.has("eventKey")) continue;
            String gps = draft.optString("gps");
            if (!gps.startsWith("gpscoordinates: ") || gps.length()<35) continue;
            try {
                LocalDateTime when = LocalDateTime.parse(gps.substring(16,35),GPS_TIME);
                if (zone.getRules().getValidOffsets(when).size()==1)
                    fixes.put(when.atZone(zone).toInstant().toEpochMilli(), gps);
            } catch (DateTimeException ignored) {}
        }
        if (context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED ||
                context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED) {
            LocationManager manager = context.getSystemService(LocationManager.class);
            if (manager != null) for (String id : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER}) {
                try {
                    var fix = manager.getLastKnownLocation(id);
                    if (fix != null && fix.getTime()>0 && !fix.isFromMockProvider()) {
                        var time = Instant.ofEpochMilli(fix.getTime()).atZone(zone).toLocalDateTime();
                        fixes.put(fix.getTime(), GpsNote.append("",time,fix.getLatitude(),fix.getLongitude()));
                    }
                } catch (RuntimeException unavailable) { /* Optional provider or revoked permission. */ }
            }
        }
        return fixes;
    }

    static String nearest(NavigableMap<Long,String> fixes, long at) {
        var left = fixes.floorEntry(at);
        var right = fixes.ceilingEntry(at);
        var best = left == null || (right != null && right.getKey()-at < at-left.getKey()) ? right : left;
        return best != null && Math.abs(best.getKey()-at)<=60000 ? best.getValue() : "";
    }
}

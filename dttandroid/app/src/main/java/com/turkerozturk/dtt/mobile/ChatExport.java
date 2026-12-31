package com.turkerozturk.dtt.mobile;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Text exports only. Never extract paths or interpret a message as a DTT command. */
final class ChatExport {
    static final int MAX = 8 * 1024 * 1024;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss",Locale.ROOT);
    // 31.12.2026 13:25 - Name: text   [12/31/26, 1:25:30 PM] Name: text
    private static final Pattern HEADER = Pattern.compile(
            "^[\\h\\u200e\\u200f]*\\[?(\\d{1,4})[./-](\\d{1,2})[./-](\\d{2,4}),?\\h+" +
            "(\\d{1,2}):(\\d{2})(?::(\\d{2}))?\\h{0,8}(AM|PM|ÖÖ|ÖS)?\\h{0,8}(?:\\]|-)\\h{0,8}",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    final byte[] bytes;
    private final String text;

    private ChatExport(byte[] data) throws IOException {
        bytes = data;
        text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString()
                .replace("\ufeff","").replace("\r\n","\n").replace('\r','\n');
        if (text.indexOf('\0')>=0 || text.trim().isEmpty()) throw new IOException();
    }

    static ChatExport read(InputStream in) throws IOException {
        if (in == null) throw new IOException();
        byte[] data = bounded(in,MAX);
        if (data.length<4 || data[0]!='P' || data[1]!='K') return new ChatExport(data);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(data))) {
            byte[] txt = null;
            int left = MAX, count = 0;
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (++count>64) throw new IOException();
                byte[] content = bounded(zip,left);
                left -= content.length;
                if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".txt")) {
                    if (txt != null) throw new IOException();
                    txt = content;
                }
            }
            if (txt == null) throw new IOException();
            return new ChatExport(txt);
        }
    }

    private static byte[] bounded(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf))!=-1) {
            if (n>limit-out.size()) throw new IOException();
            out.write(buf,0,n);
        }
        return out.toByteArray();
    }

    private static LocalDateTime date(Matcher m, boolean monthFirst) {
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2)), c = Integer.parseInt(m.group(3));
        boolean iso = m.group(1).length()==4;
        int year = iso ? a : m.group(3).length()==2 ? 2000+c : c;
        int month = iso || !monthFirst ? b : a;
        int day = iso ? c : monthFirst ? b : a;
        int hour = Integer.parseInt(m.group(4));
        if (m.group(7)!=null) {
            if (hour<1 || hour>12) throw new DateTimeException("hour");
            String period = m.group(7).toUpperCase(Locale.ROOT);
            hour = hour%12 + (period.equals("PM") || period.equals("ÖS") ? 12 : 0);
        }
        if (year<2009 || year>9999) throw new DateTimeException("year");
        return LocalDateTime.of(year,month,day,hour,Integer.parseInt(m.group(5)),
                m.group(6)==null ? 0 : Integer.parseInt(m.group(6)));
    }

    static final class Index {
        final NavigableMap<LocalDate,List<Message>> days = new TreeMap<>();
        int skipped, count;
    }

    // Only materialize message bodies for the selected day.
    final class Message {
        final LocalDateTime time;
        final int start, colon, end;
        Message(LocalDateTime time, int start, int colon, int end) {
            this.time=time;
            this.start=start;
            this.colon=colon;
            this.end=end;
        }
        String content() {
            int first = colon+1;
            if (first<end && text.charAt(first)==' ') first++;
            return text.substring(first,end);
        }
        String sender() { return text.substring(start,colon).trim(); }
    }

    Index index(boolean monthFirst) throws IOException {
        Index result = new Index();
        Matcher matcher = HEADER.matcher(text);
        boolean found = matcher.find();
        while (found) {
            int start = matcher.end();
            LocalDateTime time = null;
            try { time = date(matcher,monthFirst); }
            catch (DateTimeException badDate) { /* Preserve in the optional original file only. */ }
            found = matcher.find();
            int end = found ? matcher.start() : text.length();
            if (end>start && text.charAt(end-1)=='\n') end--;
            int colon = start;
            while (colon<end && colon-start<=200 && text.charAt(colon)!=':' && text.charAt(colon)!='\n') colon++;
            if (time==null || colon==start || colon>=end || text.charAt(colon)!=':' ||
                    end-start>50000 || (colon+1<end && !Character.isWhitespace(text.charAt(colon+1)))) {
                result.skipped++;
                continue;
            }
            if (++result.count>100000) throw new IOException();
            result.days.computeIfAbsent(time.toLocalDate(),k -> new ArrayList<>()).add(new Message(time,start,colon,end));
        }
        return result;
    }

    static String label(String value) {
        String s = value.replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]+"," ").trim();
        return s.substring(0,s.offsetByCodePoints(0,Math.min(100,s.codePointCount(0,s.length()))));
    }

    static List<PhoneEvents.Event> events(List<Message> messages, String chat, ZoneId zone) {
        List<PhoneEvents.Event> events = new ArrayList<>();
        Map<String,Integer> repeated = new HashMap<>();
        for (Message msg : messages) {
            String stamp = STAMP.format(msg.time);
            String sender = label(msg.sender()), body = msg.content();
            String key = fingerprint(chat+"\0"+stamp+"\0"+sender+"\0"+body);
            int ordinal = repeated.getOrDefault(key,0)+1;
            repeated.put(key,ordinal);
            String note = "WhatsApp · " + chat + " · " + sender + PhoneEvents.quote(body);
            var event = new PhoneEvents.Event(msg.time.atZone(zone).toInstant().toEpochMilli(),
                    "w"+key+":"+ordinal, stamp, note, "");
            event.sequence = msg.start;
            event.messageText = true;
            events.add(event);
        }
        return events;
    }

    private static String fingerprint(String input) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}

package com.turkerozturk.dtt.imports;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** One batch of text exports. ZIP paths are labels, never extracted to disk. */
public final class WhatsAppReader {
    public enum Order { DMY, MDY, YMD }
    public record Message(LocalDateTime at, String sender, String body) {
        String block(String chat) {
            return at.format(STAMP)+"\nWhatsApp · "+chat+" · "+sender+
                    (body.isEmpty() ? "" : "\n│ "+body.replace("\n","\n│ "));
        }
    }
    public record Chat(String file,String name,List<Message> messages,int skipped) {}
    public record Batch(List<Chat> chats,List<String> ignored) {}
    public static final class Invalid extends RuntimeException {
        public Invalid(String key) { super(key); }
    }

    static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT);
    // Android: 31.12.2026 18:00 - Ada: text   iOS: [12/31/26, 6:00:00 PM] Ada: text
    private static final Pattern HEADER = Pattern.compile(
            "^[\\h\\u200e\\u200f]*\\[?(\\d{1,4})[./-](\\d{1,2})[./-](\\d{1,4}),?\\h+" +
            "(\\d{1,2})[:.](\\d{2})(?:[:.](\\d{2}))?\\h{0,8}(AM|PM|ÖÖ|ÖS)?\\h{0,8}(?:\\]|[-–])\\h*",
            Pattern.MULTILINE | Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private final Order order;
    private final List<Chat> chats = new ArrayList<>();
    private final List<String> ignored = new ArrayList<>();
    private int remaining = 24*1024*1024, files, count;
    private long inputSize;

    public WhatsAppReader(Order order) { this.order = Objects.requireNonNull(order); }

    public void add(String filename, InputStream stream,long size) throws IOException {
        if (size<=0 || (inputSize+=size)>32*1024*1024L) throw new Invalid("limit");
        String name = leaf(filename);
        if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
            try (var zip = new ZipInputStream(new BufferedInputStream(stream))) {
                for (ZipEntry e; (e=zip.getNextEntry())!=null;) {
                    String path = e.getName().replace('\\','/');
                    String part = leaf(path);
                    boolean text = !e.isDirectory() && !path.startsWith("__MACOSX/") && !part.startsWith("._")
                            && part.toLowerCase(Locale.ROOT).endsWith(".txt");
                    byte[] data = read(zip,text);
                    if (!text) continue;
                    String label = part;
                    if (generic(part)) {
                        int slash = path.lastIndexOf('/');
                        label = slash<1 ? name : leaf(path.substring(0,slash));
                    }
                    parse(name+" / "+path, label, data);
                }
            } catch (IllegalArgumentException malformed) { throw new Invalid("format"); }
        } else if (name.toLowerCase(Locale.ROOT).endsWith(".txt")) {
            parse(name,name,read(stream,true));
        } else throw new Invalid("format");
    }

    private static String leaf(String name) {
        if (name==null) throw new Invalid("format");
        return name.substring(Math.max(name.lastIndexOf('/'),name.lastIndexOf('\\'))+1);
    }

    private static boolean generic(String s) { return s.matches("(?i)_?chat(?:\\.txt)?"); }

    private byte[] read(InputStream in,boolean text) throws IOException {
        if (++files>500) throw new Invalid("limit");
        var out = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384];
        for (int n; (n=in.read(buffer))!=-1;) {
            // Count all inflated bytes, even ignored media.
            if ((remaining-=n)<0) throw new Invalid("limit");
            if (text) out.write(buffer,0,n);
        }
        return out.toByteArray();
    }

    public Batch finish() {
        if (chats.isEmpty()) throw new Invalid("format");
        return new Batch(List.copyOf(chats),List.copyOf(ignored));
    }

    private LocalDateTime date(Matcher m) {
        int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2)), c = Integer.parseInt(m.group(3));
        boolean iso = m.group(1).length()==4 || order==Order.YMD;
        int year = iso?a:c;
        if (year<100) year+=2000;
        int month = iso || order==Order.DMY ? b : a;
        int day = iso ? c : order==Order.MDY ? b : a;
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

    private void parse(String file,String label,byte[] data) throws IOException {
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(data)).toString()
                .replace("\ufeff","").replaceAll("\\R","\n");
        if (text.indexOf('\0')>=0) throw new Invalid("format");
        Matcher matcher = HEADER.matcher(text);
        List<Message> messages = new ArrayList<>();
        boolean found = matcher.find();
        int skipped = found && !text.substring(0,matcher.start()).isBlank() ? 1 : 0;
        while (found) {
            int start = matcher.end();
            LocalDateTime at = null;
            try { at = date(matcher); }
            catch (DateTimeException badDate) { /* Count this header and skip its entire block. */ }
            found = matcher.find();
            int end = found ? matcher.start() : text.length();
            if (end>start && text.charAt(end-1)=='\n') end--;
            int colon = start;
            while (colon<end && colon-start<=200 && text.charAt(colon)!=':' && text.charAt(colon)!='\n') colon++;
            if (at==null || colon==start || colon>=end || text.charAt(colon)!=':' ||
                    (colon+1<end && !Character.isWhitespace(text.charAt(colon+1)))) {
                skipped++;
                continue;
            }
            if (++count>150000) throw new Invalid("limit");
            String sender = text.substring(start,colon).replaceAll("[\\p{Cc}\\p{Cf}]+"," ").strip();
            int first = colon+1;
            if (first<end && text.charAt(first)==' ') first++;
            messages.add(new Message(at,sender,text.substring(first,end)));
        }
        if (messages.isEmpty()) { ignored.add(file); return; }
        if (chats.size()>=50) throw new Invalid("limit");
        messages.sort(Comparator.comparing(Message::at));
        String name = label.replaceFirst("(?i)\\.(txt|zip)$","")
                .replaceFirst("(?iu)^WhatsApp (?:Chat with|Chat -|Sohbeti -)\\s*","")
                .replaceFirst("(?iu) (?:ile WhatsApp Sohbeti|WhatsApp Chat)$","")
                .replaceAll("[\\p{Cc}\\p{Cf}\\p{Zl}\\p{Zp}]"," ").strip();
        chats.add(new Chat(file,generic(name) || name.length()>255 ? "" : name,List.copyOf(messages),skipped));
    }
}

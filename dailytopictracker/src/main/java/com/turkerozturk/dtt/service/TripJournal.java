package com.turkerozturk.dtt.service;

import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.regex.Pattern;

/** Read-only projection of one entry. Keep unrecognized lines and unmatched files. */
public final class TripJournal {
    private TripJournal() {}
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss",Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter KEY = DateTimeFormatter.ofPattern("uuuuMMdd-HHmmss",Locale.ROOT);
    private static final Pattern GPS = Pattern.compile(
            "(?i)^gpscoordinates:\\h+(\\d{4}-\\d{2}-\\d{2} (?:[01]\\d|2[0-3]):[0-5]\\d:[0-5]\\d)\\h+" +
            "([+-]?\\d+(?:\\.\\d+)?)\\h+([+-]?\\d+(?:\\.\\d+)?)$");
    private static final Pattern LINK = Pattern.compile("^dtt-(\\d{8}-\\d{6})--(.+)$");
    private static final Pattern LEGACY = Pattern.compile("(?i)^(?:photo|edited|voice)-(\\d{13})\\.(?:jpg|m4a)$");

    public record Media(long id, String name, String mime, boolean estimated) {
        public boolean image() { return mime.startsWith("image/"); }
        public boolean audio() { return mime.startsWith("audio/"); }
    }
    public record Point(double lat, double lon, String time) {}
    public record Stop(String stamp, String text, Point point, List<Media> files) {}
    public record Page(List<Stop> stops, List<Media> other, int pointCount) {}

    private static final class Block {
        final LocalDateTime at;
        final List<Media> files = new ArrayList<>();
        final StringJoiner text = new StringJoiner("\n");
        Point point;
        Block(LocalDateTime at) { this.at = at; }
        Stop stop() {
            return new Stop(at == null ? "" : STAMP.format(at),text.toString().strip(),point,List.copyOf(files));
        }
    }

    private static LocalDateTime heading(String line) {
        if (line.length() != 19 || line.charAt(10) != ' ') return null;
        try { return LocalDateTime.parse(line,STAMP); }
        catch (DateTimeParseException invalid) { return null; }
    }

    private static Point point(String line) {
        var match = GPS.matcher(line);
        if (!match.matches()) return null;
        double lat = Double.parseDouble(match.group(2)), lon = Double.parseDouble(match.group(3));
        // The pre-existing GPS format uses year-day-month. Only display its clock.
        return Math.abs(lat)<=90 && Math.abs(lon)<=180 ? new Point(lat,lon,match.group(1).substring(11)) : null;
    }

    public static Page read(String note, List<Media> files, ZoneId zone) {
        List<Block> blocks = new ArrayList<>();
        Block current = new Block(null);
        for (String raw : Objects.requireNonNullElse(note,"").split("\\R",-1)) {
            String line = raw.strip();
            LocalDateTime at = heading(line);
            Point gps = point(line);
            if (at != null || (gps != null && current.point != null)) {
                if (current.at != null || current.point != null || !current.text.toString().isBlank()) blocks.add(current);
                current = new Block(at);
            }
            if (gps != null) current.point = gps;
            else if (at == null) current.text.add(raw);
        }
        if (current.at != null || current.point != null || !current.text.toString().isBlank()) blocks.add(current);

        // Older phones appended in selection order, often newest first. Keep manually
        // written sections in place and sort each consecutive group of captures.
        for (int i=0; i<blocks.size();) {
            if (blocks.get(i).at == null) { i++; continue; }
            int from = i++;
            while (i<blocks.size() && blocks.get(i).at != null) i++;
            blocks.subList(from,i).sort(Comparator.comparing(block -> block.at));
        }
        NavigableMap<String,List<Block>> byTime = new TreeMap<>();
        int points = 0;
        for (Block block : blocks) {
            if (block.point != null) points++;
            if (block.at != null) byTime.computeIfAbsent(KEY.format(block.at), k -> new ArrayList<>()).add(block);
        }
        List<Media> other = new ArrayList<>();
        for (Media media : files) {
            var linked = LINK.matcher(media.name());
            var old = LEGACY.matcher(media.name());
            if (linked.matches()) {
                var matches = byTime.get(linked.group(1));
                if (matches != null && matches.size()==1) {
                    matches.get(0).files.add(new Media(media.id(),linked.group(2),media.mime(),false));
                    continue;
                }
            } else if (old.matches()) {
                // Legacy names carry a device time, not necessarily the capture time.
                // Never guess across dates, ties, long gaps or from the upload time.
                LocalDateTime time = Instant.ofEpochMilli(Long.parseLong(old.group(1))).atZone(zone).toLocalDateTime();
                var previous = byTime.floorEntry(KEY.format(time));
                if (previous != null && previous.getValue().size()==1) {
                    Block candidate = previous.getValue().get(0);
                    if (candidate.at.toLocalDate().equals(time.toLocalDate()) && !time.isAfter(candidate.at.plusMinutes(30))) {
                        candidate.files.add(new Media(media.id(),media.name(),media.mime(),true));
                        continue;
                    }
                }
            }
            other.add(media);
        }
        return new Page(blocks.stream().map(Block::stop).toList(),List.copyOf(other),points);
    }
}

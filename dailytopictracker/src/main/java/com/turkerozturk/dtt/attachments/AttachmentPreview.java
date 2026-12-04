package com.turkerozturk.dtt.attachments;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.Locale;
import java.util.zip.ZipFile;

final class AttachmentPreview {
    private static final int TEXT_LIMIT = 64 * 1024;
    private static final int HEX_LIMIT = 4096;
    private static final int ZIP_LIMIT = 200;
    private static final HexFormat HEX = HexFormat.ofDelimiter(" ");

    private AttachmentPreview() {}

    static String mediaType(Path file, String filename) throws IOException {
        byte[] head = prefix(file, 16);
        if (matches(head, 0, "\u0089PNG\r\n\u001a\n")) return "image/png";
        if (matches(head, 0, "\u00ff\u00d8\u00ff")) return "image/jpeg";
        if (matches(head, 0, "GIF87a") || matches(head, 0, "GIF89a")) return "image/gif";
        if (matches(head, 0, "RIFF")) {
            if (matches(head, 8, "WEBP")) return "image/webp";
            if (matches(head, 8, "WAVE")) return "audio/wav";
        }
        String name = filename.toLowerCase(Locale.ROOT);
        if (name.endsWith(".mp3") && (matches(head, 0, "ID3")
                || (head.length >= 2 && head[0] == (byte) 0xff && (head[1] & 0xe0) == 0xe0))) return "audio/mpeg";
        if ((name.endsWith(".ogg") || name.endsWith(".opus") || name.endsWith(".oga"))
                && matches(head, 0, "OggS")) return "audio/ogg";
        if (matches(head, 0, "fLaC")) return "audio/flac";
        if (name.endsWith(".m4a") && matches(head, 4, "ftyp")) return "audio/mp4";
        if (name.matches(".*\\.(txt|md|log|csv|tsv|json|xml|yaml|yml|html|htm|css|js|sql|ini|properties)")) return "text/plain";
        if (name.endsWith(".zip")) return "application/zip";
        if (name.endsWith(".docx")) return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        if (name.endsWith(".xlsx")) return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        return "application/octet-stream";
    }

    static Text text(Path file) throws IOException {
        byte[] bytes = prefix(file, TEXT_LIMIT + 1);
        return new Text(new String(bytes, 0, Math.min(bytes.length, TEXT_LIMIT), StandardCharsets.UTF_8),
                bytes.length > TEXT_LIMIT);
    }

    static Text hex(Path file) throws IOException {
        byte[] bytes = prefix(file, HEX_LIMIT + 1);
        var result = new StringBuilder();
        int length = Math.min(bytes.length, HEX_LIMIT);
        for (int offset = 0; offset < length; offset += 16) {
            int end = Math.min(offset + 16, length);
            String data = HEX.formatHex(bytes, offset, end);
            result.append("%08x  %-47s  ".formatted(offset, data));
            for (int i = offset; i < end; i++) {
                int value = Byte.toUnsignedInt(bytes[i]);
                result.append(value >= 32 && value <= 126 ? (char) value : '.');
            }
            result.append('\n');
        }
        return new Text(result.toString(), bytes.length > HEX_LIMIT);
    }

    static Text zip(Path file) throws IOException {
        try (var archive = new ZipFile(file.toFile())) {
            var members = archive.entries();
            var result = new StringBuilder();
            for (int index = 0; index < ZIP_LIMIT && members.hasMoreElements(); index++) {
                var entry = members.nextElement();
                String name = entry.getName().replaceAll("\\p{Cntrl}", "�");
                result.append(entry.isDirectory() ? "DIR   " : "%d B   ".formatted(entry.getSize()))
                        .append(name, 0, Math.min(name.length(), 512)).append('\n');
            }
            return new Text(result.toString(), members.hasMoreElements());
        }
    }

    private static byte[] prefix(Path file, int count) throws IOException {
        try (var input = Files.newInputStream(file)) {
            return input.readNBytes(count);
        }
    }

    private static boolean matches(byte[] buffer, int offset, String signature) {
        if (offset + signature.length() > buffer.length) return false;
        for (int i = 0; i < signature.length(); i++) {
            if (Byte.toUnsignedInt(buffer[offset + i]) != signature.charAt(i)) return false;
        }
        return true;
    }

    record Text(String content, boolean clipped) {}
}

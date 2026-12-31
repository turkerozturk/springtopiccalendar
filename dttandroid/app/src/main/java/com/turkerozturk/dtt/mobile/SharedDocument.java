package com.turkerozturk.dtt.mobile;

import android.content.ContentResolver;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;
import static java.nio.file.StandardOpenOption.*;

/** File shares are opaque bytes, independent of scratch text and entry attachments. */
final class SharedDocument {
    final Uri uri;
    final String name;
    private final String text;

    SharedDocument(ContentResolver resolver, Uri uri, int number) {
        this.uri = uri;
        text = null;
        String display = "";
        // Providers may reorder or omit projected columns, or report a stale or null SIZE.
        try (var c = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            int i = c == null ? -1 : c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
            if (i >= 0 && c.moveToFirst() && !c.isNull(i)) display = c.getString(i);
        } catch (RuntimeException unavailable) { /* Reading the stream may still work. */ }
        String ext = null;
        if (display == null || display.trim().isEmpty()) {
            try { ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(resolver.getType(uri)); }
            catch (RuntimeException ignored) { /* Unknown MIME is allowed. */ }
        }
        name = filename(display, "DTT-" + number + (ext == null ? "" : "." + ext));
    }

    SharedDocument(String text) {
        uri = null;
        name = "DTT.txt";
        this.text = text;
    }

    static String filename(String raw, String fallback) {
        String value = raw == null ? "" : raw.replaceAll("\\p{Cf}", "")
                .replaceAll("[\\\\/\\p{Cc}\\p{Zl}\\p{Zp}]", "_").trim();
        if (value.isEmpty() || value.equals(".") || value.equals("..")) return fallback;
        if (value.length() <= 255) return value;
        int dot = value.lastIndexOf('.');
        String ext = dot >= value.length()-20 ? value.substring(dot) : "";
        int end = 255-ext.length();
        if (Character.isHighSurrogate(value.charAt(end-1))) end--;
        return value.substring(0,end)+ext;
    }

    String mime() {
        int dot = name.lastIndexOf('.');
        String type = dot < 0 ? null : MimeTypeMap.getSingleton()
                .getMimeTypeFromExtension(name.substring(dot+1).toLowerCase(Locale.ROOT));
        return type == null ? "application/octet-stream" : type;
    }

    private InputStream open(ContentResolver resolver) throws IOException {
        if (text != null) return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
        InputStream in = resolver.openInputStream(uri);
        if (in == null) throw new IOException();
        return in;
    }

    static long copy(InputStream in, OutputStream out, long limit, Issue tooLarge) throws IOException {
        byte[] buffer = new byte[65536];
        long size = 0;
        for (int n; (n = in.read(buffer)) != -1;) {
            if (n > limit-size) throw tooLarge.invalid();
            out.write(buffer,0,n);
            size += n;
        }
        if (size == 0) throw Issue.TRANSFER_EMPTY.invalid();
        return size;
    }

    void save(ContentResolver resolver, Uri destination, long limit) throws IOException {
        if (destination.equals(uri)) throw Issue.TRANSFER_SOURCE.invalid();
        try (InputStream in = open(resolver);
             OutputStream out = resolver.openOutputStream(destination, "wt")) {
            if (out == null) throw new IOException();
            copy(in,out,limit,Issue.TOO_LARGE);
        }
    }

    void upload(ContentResolver resolver, File cache, MobileApi api, int deviceMiB) throws IOException {
        int server = api.serverMiB();
        long limit = Math.min(deviceMiB,server) * 1048576L;
        // Measure once, including content pipes that cannot be reopened. Unlink the
        // private staging file on open and never submit a truncated request.
        var path = Files.createTempFile(cache.toPath(),"send-", ".tmp");
        try (var channel = Files.newByteChannel(path,READ,WRITE,DELETE_ON_CLOSE)) {
            long length;
            try (InputStream in = open(resolver)) {
                length = copy(in,Channels.newOutputStream(channel),limit,
                        server < deviceMiB ? Issue.SERVER_SIZE : Issue.TOO_LARGE);
            } catch (IOException | SecurityException ex) { throw Issue.TRANSFER_SOURCE.state(ex); }
            channel.position(0);
            api.send(name,Channels.newInputStream(channel),length);
        } finally {
            Files.deleteIfExists(path);
        }
    }
}

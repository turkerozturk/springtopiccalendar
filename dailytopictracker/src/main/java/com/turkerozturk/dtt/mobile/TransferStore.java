package com.turkerozturk.dtt.mobile;

import com.turkerozturk.dtt.attachments.AttachmentSettings;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

import static org.springframework.http.HttpStatus.*;

/** One immutable envelope per item. Never interpret the supplied filename as a path. */
@Service
@RequiredArgsConstructor
public class TransferStore {
    private final MobileSync sync;
    private final AttachmentSettings settings;
    static final int MAX_FILE = AttachmentSettings.MAX_TRANSFER_MIB * 1024 * 1024, MAX_TEXT = 64 * 1024;

    public record Item(UUID id, long created, String name, long size) {}
    public record OpenItem(Item item, InputStream data) implements AutoCloseable {
        @Override public void close() throws IOException { data.close(); }
    }

    private Path directory(String database) throws IOException {
        sync.checkIdentity(database);
        if (!database.matches("[0-9a-f]{32}")) throw new ResponseStatusException(PRECONDITION_FAILED);
        return Files.createDirectories(Path.of(settings.directory()).resolve("mobile-transfer").resolve(database));
    }

    public Item save(String database, String filename, long declared, InputStream input) throws IOException {
        var directory = directory(database);
        String name = filename == null ? "" : filename.replaceAll("\\p{Cf}", "").strip();
        if (filename != null && (name.isEmpty() || name.length() > 255 || name.equals(".") || name.equals("..")
                || name.matches("(?s).*[\\\\/\\p{Cc}\\p{Zl}\\p{Zp}].*")))
            throw new ResponseStatusException(BAD_REQUEST, "file-name");
        int limit = filename == null ? MAX_TEXT : settings.transferMiB() * 1024 * 1024;
        if (declared > limit) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        var id = UUID.randomUUID();
        long created = System.currentTimeMillis();
        Path tmp = Files.createTempFile(directory, ".sending-", ".tmp");
        try {
            int size = 0;
            try (var out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))) {
                out.writeLong(created);
                out.writeUTF(name);
                byte[] buffer = new byte[65536];
                for (int n; (n = input.read(buffer)) != -1;) {
                    if (n > limit - size) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
                    out.write(buffer, 0, n);
                    size += n;
                }
                if (size == 0) throw new ResponseStatusException(BAD_REQUEST, "empty");
                if (declared >= 0 && size != declared) throw new ResponseStatusException(BAD_REQUEST, "length");
            }
            Files.move(tmp, directory.resolve(id + ".dtt"), StandardCopyOption.ATOMIC_MOVE);
            return new Item(id, created, name, size);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private OpenItem read(Path directory, UUID id) throws IOException {
        var ch = FileChannel.open(directory.resolve(id + ".dtt"), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try {
            var in = new DataInputStream(Channels.newInputStream(ch));
            Item item = new Item(id, in.readLong(), in.readUTF(), ch.size() - ch.position());
            if (item.size() <= 0 || item.size() > (item.name().isEmpty() ? MAX_TEXT : MAX_FILE)) throw new IOException();
            return new OpenItem(item, in);
        } catch (IOException | RuntimeException failure) {
            ch.close();
            throw failure;
        }
    }

    public List<Item> list(String database) throws IOException {
        Path dir = directory(database);
        var items = new ArrayList<Item>();
        try (var stream = Files.newDirectoryStream(dir, "*.dtt")) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                if (!name.matches("[0-9a-f-]{36}\\.dtt")) continue;
                try (var open = read(dir, UUID.fromString(name.substring(0, 36)))) {
                    items.add(open.item());
                } catch (NoSuchFileException ignored) { /* Deleted during enumeration. */ }
            }
        }
        items.sort(Comparator.comparingLong(Item::created).reversed());
        return items;
    }

    public OpenItem open(String database, UUID id, boolean text) throws IOException {
        try {
            OpenItem open = read(directory(database), id);
            if (open.item().name().isEmpty() == text) return open;
            open.close();
        } catch (NoSuchFileException ignored) { /* Removed from a different device. */ }
        throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    public String text(String database, UUID id) throws IOException {
        try (var open = open(database, id, true)) {
            return new String(open.data().readNBytes(MAX_TEXT), StandardCharsets.UTF_8);
        }
    }

    public void delete(String database, UUID id) throws IOException {
        Files.deleteIfExists(directory(database).resolve(id + ".dtt"));
    }
}

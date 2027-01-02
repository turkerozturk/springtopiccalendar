package com.turkerozturk.dtt.attachments;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class AttachmentStorage {
    private static final Logger LOG = LoggerFactory.getLogger(AttachmentStorage.class);
    private static final Pattern KEY = Pattern.compile("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.bin");
    private static final int PAGE_SIZE = 40;

    private static final RowMapper<Attachment> ROW = (rs, index) -> {
        long modified = rs.getLong("file_modified_at_ms");
        Long modifiedAt = rs.wasNull() ? null : modified;
        return new Attachment(rs.getLong("id"), AttachmentOwner.parse(rs.getString("owner_kind")), rs.getLong("owner_id"),
                rs.getString("filename"), rs.getString("storage_directory"), rs.getString("storage_key"),
                rs.getLong("size_bytes"), rs.getString("mime_type"), rs.getString("sha256"),
                rs.getLong("uploaded_at_ms"), modifiedAt);
    };

    private final JdbcTemplate jdbc;
    private final AttachmentSettings settings;
    private final TransactionTemplate transaction;

    public AttachmentStorage(JdbcTemplate jdbc, AttachmentSettings settings,
                             PlatformTransactionManager manager) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.transaction = new TransactionTemplate(manager);
    }

    public String ownerTitle(AttachmentOwner owner, long ownerId) {
        String nameColumn = owner == AttachmentOwner.ENTRY ? "id" : "name";
        var titles = jdbc.query("SELECT " + nameColumn + " FROM " + owner.table() + " WHERE id = ?",
                (rs, row) -> rs.getString(1), ownerId);
        if (titles.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, owner.label() + " not found");
        return owner == AttachmentOwner.ENTRY || titles.get(0) == null
                ? owner.label() + " #" + ownerId : titles.get(0);
    }

    public record EntryOwner(long topic, String title, long day) {}

    public EntryOwner entryOwner(long id) {
        return jdbc.query("""
                SELECT e.topic_id,t.name,e.date_millis_ymd FROM entries e
                JOIN topics t ON t.id=e.topic_id WHERE e.id=?
                """, (rs,i) -> new EntryOwner(rs.getLong(1), rs.getString(2), rs.getLong(3)), id)
                .stream().findFirst().orElse(null);
    }

    public record ImageRow(long id, String kind, long owner, String title, String filename,
                           long size, String mime, long uploaded, Long day, Long modified, List<String> tags) {
        public String getOwnerPath() { return AttachmentOwner.parse(kind).page(owner); }
    }

    /** Index metadata only. The editor fetches image bytes through the normal media endpoint. */
    public List<ImageRow> images() {
        Map<Long, List<String>> tags = new HashMap<>();
        jdbc.query("""
                SELECT topic_id, tag FROM topic_tags WHERE topic_id IN (
                    SELECT CASE WHEN a.owner_kind='topic' THEN a.owner_id ELSE e.topic_id END
                    FROM attachments a LEFT JOIN entries e ON a.owner_kind='entry' AND a.owner_id=e.id
                    WHERE a.mime_type LIKE 'image/%'
                ) ORDER BY tag
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                tags.computeIfAbsent(rs.getLong(1), id -> new java.util.ArrayList<>()).add(rs.getString(2)));
        return jdbc.query("""
                SELECT a.id,a.owner_kind,a.owner_id,coalesce(t.name,c.name,g.name,'') AS title,
                       a.filename,a.size_bytes,a.mime_type,a.uploaded_at_ms,e.date_millis_ymd,a.file_modified_at_ms,t.id
                FROM attachments a
                LEFT JOIN entries e ON a.owner_kind='entry' AND a.owner_id=e.id
                LEFT JOIN topics t ON t.id=CASE WHEN a.owner_kind='topic' THEN a.owner_id ELSE e.topic_id END
                LEFT JOIN categories c ON a.owner_kind='category' AND c.id=a.owner_id
                LEFT JOIN category_groups g ON a.owner_kind='category-group' AND g.id=a.owner_id
                WHERE a.mime_type LIKE 'image/%'
                ORDER BY a.id DESC
                """, (rs,i) -> new ImageRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getString(4),
                rs.getString(5), rs.getLong(6), rs.getString(7), rs.getLong(8),
                rs.getObject(9) == null ? null : rs.getLong(9),
                rs.getObject(10) == null ? null : rs.getLong(10),
                rs.getObject(11) == null ? List.of() : tags.getOrDefault(rs.getLong(11), List.of())));
    }

    public List<Attachment> list(AttachmentOwner owner, long ownerId, long before) {
        return jdbc.query("""
                SELECT * FROM attachments WHERE owner_kind = ? AND owner_id = ? AND id < ?
                ORDER BY id DESC LIMIT ?
                """, ROW, owner.key(), ownerId, before, PAGE_SIZE + 1);
    }

    public Map<Long, Long> counts(AttachmentOwner owner, Collection<Long> ownerIds) {
        if (ownerIds.isEmpty()) return Map.of();
        return jdbc.query("""
                SELECT owner_id, COUNT(*) FROM attachments
                WHERE owner_kind = ? AND owner_id IN (SELECT value FROM json_each(?))
                GROUP BY owner_id
                """, rows -> {
            var counts = new HashMap<Long, Long>();
            while (rows.next()) counts.put(rows.getLong(1), rows.getLong(2));
            return counts;
        }, owner.key(), ownerIds.toString());
    }

    public long count(AttachmentOwner owner, long ownerId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM attachments WHERE owner_kind = ? AND owner_id = ?",
                Long.class, owner.key(), ownerId);
    }

    public LinkPage links(AttachmentOwner owner, long ownerId, long before) {
        var files = list(owner, ownerId, before);
        if (files.size() <= PAGE_SIZE) return new LinkPage(files, null);
        var visible = files.subList(0, PAGE_SIZE);
        return new LinkPage(visible, visible.get(visible.size() - 1).id());
    }

    public record LinkPage(List<Attachment> files, Long older) {}

    public int pageSize() { return PAGE_SIZE; }

    public Attachment find(long id) {
        return jdbc.query("SELECT * FROM attachments WHERE id = ?", ROW, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found"));
    }

    public Attachment upload(AttachmentOwner owner, long ownerId, String filename, Long modifiedAt,
                             long contentLength, InputStream body) throws IOException {
        ownerTitle(owner, ownerId);
        String name = safeFilename(filename);
        long limit = settings.limitMiB() * 1024L * 1024L;
        if (contentLength > limit) throw tooLarge();

        Path configured = Path.of(settings.directory()).normalize();
        Path directory = Files.createDirectories(configured.toAbsolutePath()).toRealPath();
        String storedDirectory = configured.isAbsolute() ? directory.toString() : configured.toString();
        Path temporary = Files.createTempFile(directory, ".upload-", ".tmp");
        Path destination = directory.resolve(UUID.randomUUID() + ".bin");
        boolean placed = false;
        boolean saved = false;
        try {
            var digest = sha256();
            long size = 0;
            try (var output = new DigestOutputStream(Files.newOutputStream(temporary), digest)) {
                byte[] buffer = new byte[16384];
                for (int count; (count = body.read(buffer)) != -1;) {
                    size += count;
                    if (size > limit) throw tooLarge();
                    output.write(buffer, 0, count);
                }
            }
            String mime = AttachmentPreview.mediaType(temporary, name);
            Files.move(temporary, destination);
            placed = true;
            long bytes = size;
            String hash = HexFormat.of().formatHex(digest.digest());
            var attachment = transaction.execute(status -> {
                // The insert starts the write atomically with the ownership check.
                int inserted = jdbc.update("""
                        INSERT INTO attachments(owner_kind, owner_id, filename, storage_directory, storage_key,
                            size_bytes, mime_type, sha256, uploaded_at_ms, file_modified_at_ms)
                        SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ? FROM %s WHERE id = ?
                        """.formatted(owner.table()), owner.key(), ownerId, name, storedDirectory,
                        destination.getFileName().toString(), bytes, mime, hash, System.currentTimeMillis(), modifiedAt, ownerId);
                if (inserted == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment owner no longer exists");
                return jdbc.queryForObject("SELECT * FROM attachments WHERE storage_key = ?", ROW,
                        destination.getFileName().toString());
            });
            // A mobile upload and its retry receipt share an outer transaction.
            if (TransactionSynchronizationManager.isSynchronizationActive()) {
                TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                    @Override public void afterCompletion(int status) {
                        if (status == STATUS_ROLLED_BACK) cleanTemporary(destination);
                    }
                });
            }
            saved = true;
            return attachment;
        } finally {
            cleanTemporary(temporary);
            if (placed && !saved) cleanTemporary(destination);
        }
    }

    public void remove(long id) {
        if (jdbc.update("DELETE FROM attachments WHERE id = ?", id) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment not found");
        }
    }

    @Scheduled(fixedDelay = 30000, initialDelay = 15000)
    public void cleanDeletedFiles() {
        long now = System.currentTimeMillis();
        var pending = jdbc.query("""
                SELECT id, storage_directory, storage_key FROM attachment_file_cleanup
                WHERE retry_after_ms <= ? ORDER BY id LIMIT 100
                """, (rs, row) -> new Removal(rs.getLong(1), rs.getString(2), rs.getString(3)), now);
        for (var item : pending) {
            try {
                Files.deleteIfExists(path(item.directory(), item.key()));
                jdbc.update("DELETE FROM attachment_file_cleanup WHERE id = ?", item.id());
            } catch (IOException | IllegalArgumentException failure) {
                jdbc.update("UPDATE attachment_file_cleanup SET retry_after_ms = ? WHERE id = ?", now + 300000, item.id());
                LOG.warn("Attachment file cleanup will retry for item {}", item.id(), failure);
            }
        }
    }

    private static void cleanTemporary(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException failure) {
            LOG.warn("Could not clean up staged attachment {}", path, failure);
        }
    }

    private static Path path(String directory, String key) {
        if (!KEY.matcher(key).matches()) throw new IllegalArgumentException("Invalid attachment storage key");
        return Path.of(directory).resolve(key);
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "This file is larger than the attachment limit");
    }

    private static String safeFilename(String name) {
        String normalized = name.replace('\\', '/');
        String filename = normalized.substring(normalized.lastIndexOf('/') + 1)
                .replaceAll("\\p{Cntrl}", "").strip();
        if (filename.isEmpty() || filename.equals(".") || filename.equals("..") || filename.length() > 255) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a file with a valid filename");
        }
        return filename;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private record Removal(long id, String directory, String key) {}

    public record Attachment(long id, AttachmentOwner owner, long ownerId, String filename, String directory,
                             String key, long size, String mime, String sha256, long uploadedAt, Long fileModifiedAt) {
        public boolean image() { return mime.startsWith("image/"); }
        public boolean audio() { return mime.startsWith("audio/"); }
        public Path file() {
            Path file = path(directory, key);
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Attachment file is missing");
            }
            return file;
        }
    }
}

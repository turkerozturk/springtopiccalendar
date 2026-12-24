package com.turkerozturk.dtt.mobile;

import com.turkerozturk.dtt.commands.CommandCaptureService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;
import static org.springframework.http.HttpStatus.*;

@Service
@RequiredArgsConstructor
public class MobileTopics {
    private final JdbcTemplate db;
    private final CommandCaptureService commands;

    public record Draft(UUID operation, String name) {}
    public record Result(long id) {}

    @Transactional
    public Result resolve(String database, Draft draft) {
        if (draft == null || draft.operation() == null || draft.name() == null || draft.name().isBlank()
                || draft.name().length() > 255 || draft.name().chars().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST);
        String name = draft.name().strip();
        if (db.update("UPDATE mobile_identity SET id=id WHERE database_id=?", database) != 1)
            throw new ResponseStatusException(PRECONDITION_FAILED);
        // Namespace the receipt separately from entry changes. A lost response must not create another topic.
        String key = "topic/" + draft.operation();
        String fingerprint = MobileSync.digest(name.getBytes(java.nio.charset.StandardCharsets.UTF_8), null);
        var prior = db.query("SELECT fingerprint,revision FROM mobile_receipts WHERE operation_id=?", (rs, i) -> {
            if (!fingerprint.equals(rs.getString(1))) throw new ResponseStatusException(CONFLICT);
            return new Result(rs.getLong(2));
        }, key);
        if (!prior.isEmpty()) return prior.get(0);
        var same = db.query("SELECT id,name FROM topics WHERE name IS NOT NULL", (rs, i) ->
                name.equalsIgnoreCase(rs.getString(2).strip()) ? new Result(rs.getLong(1)) : null)
                .stream().filter(java.util.Objects::nonNull).toList();
        if (same.size() > 1) throw new ResponseStatusException(CONFLICT);
        var result = same.isEmpty() ? new Result(commands.createUncategorizedTopic(name)) : same.get(0);
        db.update("INSERT INTO mobile_receipts(operation_id,fingerprint,revision) VALUES (?,?,?)",
                key, fingerprint, Long.toString(result.id()));
        return result;
    }
}

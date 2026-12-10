package com.turkerozturk.dtt.helper;

import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
public class EntryTimeMove {
    private static final String KEY = "tracker.moveEntryTime";
    public enum Policy { ASK, KEEP, CLEAR }

    private final SettingHelper settings;
    private final SettingService writer;
    private final JdbcTemplate db;

    public Policy policy() {
        try {
            return Policy.valueOf(settings.get(KEY, Policy.ASK.name()));
        } catch (IllegalArgumentException invalid) {
            return Policy.ASK;
        }
    }

    public void save(Policy policy) {
        writer.setValue(KEY, policy.name());
    }

    public boolean active(long entryId) {
        return Boolean.TRUE.equals(db.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM entry_stopwatches WHERE entry_id = ?)
                    OR EXISTS(SELECT 1 FROM countdown_reservation WHERE entry_id = ? AND expires_at > ?)
                """, Boolean.class, entryId, entryId, System.currentTimeMillis()));
    }

    public boolean hasTime(Entry entry) {
        return entry.getDurationCount() > 0 || entry.getDurationSeconds() != null && entry.getDurationSeconds() > 0;
    }
}

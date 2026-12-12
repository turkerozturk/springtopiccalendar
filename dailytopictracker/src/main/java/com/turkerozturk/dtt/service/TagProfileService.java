package com.turkerozturk.dtt.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

@Service
@RequiredArgsConstructor
public class TagProfileService {
    private final JdbcTemplate jdbc;

    public record Choice(long id, String name) {}
    public record Profile(long id, String name, List<String> tags) {}

    public List<Choice> choices() {
        return jdbc.query("SELECT id, name FROM tag_profiles ORDER BY name, id",
                (row, i) -> new Choice(row.getLong(1), row.getString(2)));
    }

    @Transactional(readOnly = true)
    public Optional<Profile> find(long id) {
        return jdbc.query("SELECT id, name FROM tag_profiles WHERE id = ?",
                (row, i) -> new Choice(row.getLong(1), row.getString(2)), id).stream().findFirst()
                .map(choice -> new Profile(choice.id(), choice.name(), jdbc.queryForList(
                        "SELECT tag FROM tag_profile_tags WHERE profile_id = ? ORDER BY tag", String.class, id)));
    }

    @Transactional
    public long save(Long id, String name, List<String> tags) {
        String title = name.strip();
        if (title.isEmpty() || title.length() > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a profile name of 1–100 characters.");
        }
        if (id == null) {
            id = jdbc.queryForList("""
                    INSERT INTO tag_profiles(name) VALUES (?) ON CONFLICT(name) DO NOTHING RETURNING id
                    """, Long.class, title).stream().findFirst()
                    .orElseThrow(TagProfileService::duplicateName);
        } else if (jdbc.update("UPDATE OR IGNORE tag_profiles SET name = ? WHERE id = ?", title, id) == 0) {
            if (jdbc.queryForObject("SELECT COUNT(*) FROM tag_profiles WHERE id = ?", Integer.class, id) == 0) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tag profile not found.");
            }
            throw duplicateName();
        }
        long profileId = id;
        jdbc.update("DELETE FROM tag_profile_tags WHERE profile_id = ?", profileId);
        jdbc.batchUpdate("INSERT INTO tag_profile_tags(profile_id, tag) VALUES (?, ?)",
                tags.stream().filter(tag -> !tag.isBlank()).distinct()
                        .map(tag -> new Object[]{profileId, tag}).toList());
        return profileId;
    }

    private static ResponseStatusException duplicateName() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This profile name is already in use.");
    }

    @Transactional
    public void delete(long id) {
        jdbc.update("DELETE FROM tag_profile_tags WHERE profile_id = ?", id);
        jdbc.update("DELETE FROM tag_profiles WHERE id = ?", id);
    }
}

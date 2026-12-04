package com.turkerozturk.dtt.attachments;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.Arrays;

public enum AttachmentOwner {
    ENTRY("entry", "Entry", "entries", "/entries/edit/"),
    TOPIC("topic", "Topic", "topics", "/topics/"),
    CATEGORY("category", "Category", "categories", "/categories/info/"),
    CATEGORY_GROUP("category-group", "Category group", "category_groups", "/category-groups/edit/");

    private final String key;
    private final String label;
    private final String table;
    private final String pagePrefix;

    AttachmentOwner(String key, String label, String table, String pagePrefix) {
        this.key = key;
        this.label = label;
        this.table = table;
        this.pagePrefix = pagePrefix;
    }

    public String key() { return key; }
    public String label() { return label; }
    String table() { return table; }
    public String page(long id) { return pagePrefix + id; }

    public static AttachmentOwner parse(String key) {
        return Arrays.stream(values()).filter(owner -> owner.key.equals(key)).findFirst()
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown attachment owner"));
    }
}

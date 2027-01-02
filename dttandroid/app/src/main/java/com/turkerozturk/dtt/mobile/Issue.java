package com.turkerozturk.dtt.mobile;

import android.content.Context;

/** Persist stable names, never a locale-specific sentence or a generated resource number. */
enum Issue {
    STORAGE_VERSION(R.string.storage_version),
    STORAGE_ACCESS(R.string.storage_access),
    BAD_JSON(R.string.bad_json),
    BAD_TIME(R.string.bad_time),
    FOOD_SYNC(R.string.qf_sync),
    FOOD_TAKEN(R.string.qf_taken),
    FOOD_NAME(R.string.invalid_topic),
    NUMBER(R.string.amount_invalid),
    DUPLICATE_NAME(R.string.tiles_duplicate),
    FOOD_AMOUNT(R.string.food_amount_error),
    FOOD_NOTE(R.string.food_note_error),
    FOOD_LENGTH(R.string.note_limit),
    FOOD_LINES(R.string.food_lines_error),
    FOOD_CHANGED(R.string.food_changed),
    EDIT_CHANGED(R.string.edit_changed),
    CREATE_FIRST(R.string.create_first),
    CLOCK_CHANGED(R.string.clock_changed),
    IDLE_OVERLAP(R.string.idle_overlap),
    IDLE_TIME(R.string.idle_time_invalid),
    OVER_TIME(R.string.over_time),
    AMBIGUOUS(R.string.ambiguous),
    INCOMPLETE(R.string.incomplete),
    ENTRY_CHANGED(R.string.entry_changed),
    RESTORE_ATTACHMENT(R.string.restore_attachment),
    INVALID_URL(R.string.invalid_url),
    BASE_URL(R.string.base_url),
    PRIVATE_IP(R.string.private_ip),
    HTTP_CONSENT(R.string.http_consent),
    SCHEME(R.string.scheme),
    KEY_FORMAT(R.string.key_format),
    TLS(R.string.tls),
    OFFLINE(R.string.offline),
    TOPIC_PERMISSION(R.string.te_denied),
    ACCESS_DENIED(R.string.access_denied),
    MISSING_TOPIC(R.string.missing_topic),
    MISSING_API(R.string.missing_api),
    CONFLICT(R.string.conflict),
    DATABASE_CHANGED(R.string.database_changed),
    SERVER_SIZE(R.string.server_size),
    TIMER_RUNNING(R.string.timer_running),
    SERVER_REFUSED(R.string.server_refused),
    UNEXPECTED_API(R.string.unexpected_api),
    TRANSFER_NAME(R.string.share_name_error),
    TRANSFER_EMPTY(R.string.share_empty),
    TRANSFER_LENGTH(R.string.share_incomplete),
    TRANSFER_SOURCE(R.string.share_read_error),
    TOO_LARGE(R.string.too_large),
    INCOMPATIBLE(R.string.incompatible),
    CATALOG_INCOMPLETE(R.string.catalog_incomplete),
    LAYOUT_INVALID(R.string.layout_invalid),
    CATALOG_STORAGE(R.string.catalog_storage),
    CATALOG_INVALID(R.string.catalog_invalid),
    DAY_INVALID(R.string.day_invalid),
    ZONE_CHANGED(R.string.zone_changed),
    FILE_MISSING(R.string.file_missing);

    final int label;
    Issue(int label) { this.label = label; }

    IllegalArgumentException invalid() { return new IllegalArgumentException(name()); }
    IllegalStateException state() { return new IllegalStateException(name()); }
    IllegalStateException state(Throwable cause) { return new IllegalStateException(name(), cause); }

    static Issue find(String key) {
        if (key != null) for (Issue issue : values()) if (issue.name().equals(key)) return issue;
        return null;
    }

    static String message(Context context, Exception error) {
        Issue issue = find(error.getMessage());
        return issue != null ? context.getString(issue.label) : error.getMessage();
    }
}

package com.turkerozturk.dtt.controller.web;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.net.URI;
import java.util.Arrays;

public final class PageReturnPath {
    private PageReturnPath() {}

    static String entryBrowse(String value, Long entryId) {
        String path = localPath(value, "/search", "/entry-results/page", "/entries");
        return entryId == null ? path : path + (path.equals("/entries") || path.startsWith("/entries?") ? "#entry-" : "#result-entry-") + entryId;
    }

    public static String trackerTopics(String value) {
        return localPath(value, "/entry-filter/upcoming", "/entry-filter/all-topics", "/entry-filter/list");
    }

    static String topicList(String value) {
        return value == null || value.isEmpty() ? null : localPath(value, "/topics");
    }

    static String topicEditLocation(String returnPage, String value, long topicId) {
        if ("trackerTopics".equals(returnPage)) return trackerTopics(value);
        if ("topicDetail".equals(returnPage)) return localPath(value, "/topics/" + topicId);
        String listPath = topicList(value);
        return listPath == null ? null : topicAnchor(listPath, topicId);
    }

    public static String topicEditBack(String value, long topicId) {
        return value == null || value.isBlank() ? null : localPath(value, "/topics/edit/" + topicId);
    }

    static String categoryList(String value) {
        return value == null || value.isEmpty() ? null : localPath(value, "/categories");
    }

    static String categoryAnchor(String path, long categoryId) {
        return path + "#category-" + categoryId;
    }

    static String topicAnchor(String path, long topicId) {
        return path + "#topic-" + topicId;
    }

    private static String localPath(String value, String... allowedPaths) {
        URI uri;
        try {
            uri = URI.create(value == null ? "" : value);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        String path = uri.getRawPath();
        if (uri.isAbsolute() || uri.getRawAuthority() != null || uri.getRawFragment() != null
                || !Arrays.asList(allowedPaths).contains(path)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        if (uri.getRawQuery() != null) {
            path += "?" + uri.getRawQuery();
        }
        return path;
    }
}

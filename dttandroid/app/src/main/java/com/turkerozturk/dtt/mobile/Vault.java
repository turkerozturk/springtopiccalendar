package com.turkerozturk.dtt.mobile;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.util.List;

interface Vault {
    byte[] read(String key);
    void write(String key, byte[] value);
    List<String> keys(String prefix);
    void atomic(Runnable changes);

    default JSONObject get(String key) {
        byte[] bytes = read(key);
        return bytes == null ? Json.obj() : Json.parse(new String(bytes, StandardCharsets.UTF_8));
    }

    default void put(String key, JSONObject value) {
        write(key, value == null ? null : value.toString().getBytes(StandardCharsets.UTF_8));
    }
}

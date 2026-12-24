package com.turkerozturk.dtt.mobile;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;
import android.widget.*;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.function.Consumer;

/** Manual transfers only. No scratch data or document URI enters the sync queue. */
final class Transfers {
    private static final int SEND = 62, SAVE = 63;
    private final MainActivity a;
    private String profile, item;
    private long size;
    private LinearLayout rows;
    private TextView status;
    private boolean busy;

    Transfers(MainActivity a, Bundle saved) {
        this.a = a;
        if (saved != null) {
            profile = saved.getString("transferProfile");
            item = saved.getString("transferItem");
            size = saved.getLong("transferSize");
        }
    }

    void saveState(Bundle out) {
        out.putString("transferProfile", profile);
        out.putString("transferItem", item);
        out.putLong("transferSize", size);
    }

    void render() {
        LinearLayout panel = a.card(a.content);
        a.title(panel, a.getString(R.string.transfer_title));
        a.info(panel, a.getString(R.string.transfer_hint, a.journal.config().optString("name")));
        if (a.journal.config().optBoolean("http")) a.info(panel, a.getString(R.string.transfer_http)).setTextColor(Screen.RED);
        a.pair(panel, a.primary(a.getString(R.string.send_text), this::sendText),
                a.soft(a.getString(R.string.send_file), this::choose));
        a.gap(panel, 5);
        panel.addView(a.soft(a.getString(R.string.inbox), this::refresh), -1, -2);
        status = a.info(panel, busy ? a.getString(R.string.transferring) : "");
        rows = a.column();
        panel.addView(rows);
    }

    private interface Work<T> { T execute(MobileApi api) throws Exception; }
    private <T> void run(Work<T> work, Consumer<T> done) {
        if (busy || !a.paired()) return;
        Journal journal = a.journal;
        busy = true;
        if (status != null) status.setText(R.string.transferring);
        Sync.worker.execute(() -> {
            try {
                MobileApi api = new MobileApi(journal.config());
                api.test();
                T result = work.execute(api);
                a.runOnUiThread(() -> {
                    busy = false;
                    if (a.isDestroyed() || a.isFinishing() || a.journal != journal) return;
                    if (status != null) status.setText("");
                    if (a.scratch != null) done.accept(result);
                    else a.toast(a.getString(R.string.transfer_done));
                });
            } catch (Exception error) {
                a.runOnUiThread(() -> {
                    busy = false;
                    if (a.isDestroyed() || a.journal != journal) return;
                    String message = a.getString(R.string.transfer_error) + " " +
                            SyncStatus.describe(a, SyncStatus.failure(error));
                    if (status != null) status.setText(message);
                    a.toast(message);
                });
            }
        });
    }

    private void sendText() {
        String text = a.scratch.getText().toString();
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        if (text.trim().isEmpty() || bytes.length > 65536) {
            a.toast(a.getString(R.string.transfer_text_size));
            return;
        }
        a.confirm(a.getString(R.string.send_confirm, a.journal.config().optString("name")), () ->
                run(api -> {
                    api.send(null, new ByteArrayInputStream(bytes), bytes.length);
                    return true;
                }, ok -> sent()));
    }

    private void sent() {
        a.toast(a.getString(R.string.transfer_done));
        refresh();
    }

    private void refresh() { run(MobileApi::transfers, this::display); }

    private void display(JSONArray list) {
        rows.removeAllViews();
        if (list.length() == 0) a.info(rows, a.getString(R.string.transfer_empty));
        for (int i = 0; i < list.length(); i++) {
            JSONObject row = list.optJSONObject(i);
            if (row == null) continue;
            String id = row.optString("id"), name = row.optString("name");
            long bytes = row.optLong("size");
            a.info(rows, a.stamp(row.optLong("created")) + " · " + android.text.format.Formatter.formatFileSize(a, bytes));
            if (!name.isEmpty()) a.title(rows, name);
            Button open = name.isEmpty() ? a.soft(a.getString(R.string.read_text), () ->
                    run(api -> api.sharedText(id), this::preview))
                    : a.soft(a.getString(R.string.save_as), () -> saveAs(id, name, bytes));
            a.pair(rows, open, a.button(a.getString(R.string.transfer_remove), Screen.PAPER, Screen.RED,
                    () -> a.confirm(a.getString(R.string.transfer_delete), () -> run(api -> {
                        api.deleteShared(id);
                        return api.transfers();
                    }, this::display))));
        }
    }

    private void preview(String text) {
        LinearLayout body = a.inset(16);
        a.info(body, text).setTextIsSelectable(true);
        a.dialog(a.getString(R.string.read_text), body, a.getString(R.string.append_note), d -> {
            if (a.scratch.length() > 0) a.scratch.append("\n");
            a.scratch.append(text);
            a.saveScratch();
            d.dismiss();
        });
    }

    private void choose() {
        if (busy) return;
        profile = a.journal.profile;
        a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true), SEND);
    }

    private void saveAs(String id, String name, long bytes) {
        if (busy) return;
        profile = a.journal.profile;
        item = id;
        size = bytes;
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        a.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime == null ? "application/octet-stream" : mime)
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true).putExtra(Intent.EXTRA_TITLE, name), SAVE);
    }

    void fileResult(int code, int result, Intent data) {
        if ((code != SEND && code != SAVE) || result != Activity.RESULT_OK || data == null || data.getData() == null
                || !a.paired() || !a.journal.profile.equals(profile)) return;
        Uri uri = data.getData();
        if (!"content".equals(uri.getScheme())) return;
        if (code == SAVE) {
            String id = item;
            long bytes = size;
            run(api -> {
                try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new IOException();
                    api.download(id, bytes, out);
                }
                return true;
            }, ok -> a.toast(a.getString(R.string.transfer_done)));
        } else {
            a.confirm(a.getString(R.string.send_file_confirm, a.journal.config().optString("name")), () ->
                    run(api -> {
                        String[] fields = {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
                        try (Cursor cursor = a.getContentResolver().query(uri, fields, null, null, null);
                             InputStream input = a.getContentResolver().openInputStream(uri)) {
                            if (cursor == null || !cursor.moveToFirst() || input == null || cursor.isNull(0) || cursor.isNull(1))
                                throw Issue.TOO_LARGE.invalid();
                            api.send(cursor.getString(0), input, cursor.getLong(1));
                        }
                        return true;
                    }, ok -> sent()));
        }
    }
}

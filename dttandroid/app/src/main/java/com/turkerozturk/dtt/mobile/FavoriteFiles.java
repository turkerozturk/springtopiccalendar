package com.turkerozturk.dtt.mobile;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.widget.LinearLayout;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Android's document picker also works offline and needs no broad storage permission. */
final class FavoriteFiles {
    private static final int EXPORT = 72, IMPORT = 73;
    private final MainActivity a;
    private String profile;

    FavoriteFiles(MainActivity a, Bundle saved) {
        this.a = a;
        if (saved != null) profile = saved.getString("layoutProfile");
    }

    void saveState(Bundle out) { out.putString("layoutProfile", profile); }

    void choose(boolean export) {
        if (a.catalog.unavailable || a.catalog.topics.isEmpty()) {
            a.toast(a.getString(R.string.catalog_retry));
            return;
        }
        profile = a.journal.profile;
        Intent picker = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/json" : "*/*")
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (export) picker.putExtra(Intent.EXTRA_TITLE, "DTT-Favorites-" + a.journal.today() + ".json");
        try { a.startActivityForResult(picker, export ? EXPORT : IMPORT); }
        catch (android.content.ActivityNotFoundException e) { a.toast(a.getString(R.string.layout_io)); }
    }

    void result(int code, int result, Intent data) {
        if ((code != EXPORT && code != IMPORT) || result != Activity.RESULT_OK || data == null
                || !a.paired() || !a.journal.profile.equals(profile)) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        Journal journal = a.journal;
        Sync.worker.execute(() -> {
            try {
                Catalog catalog = new Catalog(journal.catalog());
                if (catalog.unavailable || catalog.topics.isEmpty()) throw Issue.CATALOG_INCOMPLETE.invalid();
                if (code == EXPORT) {
                    byte[] bytes = FavoriteBackup.export(Favorites.load(journal), catalog).toString().getBytes(StandardCharsets.UTF_8);
                    if (bytes.length > FavoriteBackup.LIMIT) throw Issue.TOO_LARGE.invalid();
                    try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new IOException();
                        out.write(bytes);
                    }
                    post(journal, () -> a.toast(a.getString(R.string.layout_saved)));
                } else {
                    String json;
                    try (InputStream stream = a.getContentResolver().openInputStream(uri)) {
                        if (stream == null) throw new IOException();
                        json = new String(MobileApi.read(stream, FavoriteBackup.LIMIT), StandardCharsets.UTF_8);
                    }
                    FavoriteBackup plan = new FavoriteBackup(Json.parse(json), catalog);
                    post(journal, () -> preview(journal, json, plan));
                }
            } catch (Exception failure) {
                Issue issue = Issue.find(failure.getMessage());
                int message = issue == Issue.CATALOG_INCOMPLETE ? R.string.catalog_retry
                        : failure instanceof IllegalArgumentException ? R.string.layout_invalid : R.string.layout_io;
                post(journal, () -> a.toast(a.getString(message)));
            }
        });
    }

    private void post(Journal j, Runnable action) {
        a.runOnUiThread(() -> {
            if (!a.isFinishing() && !a.isDestroyed() && a.journal == j) action.run();
        });
    }

    private void details(LinearLayout body, int label, List<String> rows) {
        if (!rows.isEmpty()) a.info(body, a.getString(label, rows.size()) + "\n"
                + String.join("\n", rows.subList(0, Math.min(12, rows.size()))) + (rows.size() > 12 ? "\n…" : ""));
    }

    private void preview(Journal journal, String json, FavoriteBackup plan) {
        LinearLayout body = a.inset(16);
        if (plan.count() > 0) details(body, R.string.layout_matches, plan.matched);
        details(body, R.string.layout_skip, plan.skipped);
        details(body, R.string.layout_moved, plan.moved);
        if (plan.count() == 0) {
            a.info(body, a.getString(R.string.layout_none));
            a.dialog(a.getString(R.string.layout_restore), body, null, null);
            return;
        }
        var keep = a.check(body, a.getString(R.string.layout_keep), true);
        a.info(body, a.getString(R.string.layout_replace));
        a.dialog(a.getString(R.string.layout_restore), body, a.getString(R.string.layout_restore), dialog -> {
            synchronized (a.vault) {
                if (journal != a.journal || !journal.profile.equals(Journal.active(a.vault))) throw Issue.EDIT_CHANGED.state();
                FavoriteBackup fresh = new FavoriteBackup(Json.parse(json), new Catalog(journal.catalog()));
                if (!plan.sameTargets(fresh)) throw Issue.EDIT_CHANGED.state();
                try {
                    plan.restore(Favorites.load(journal), keep.isChecked()).save(journal);
                } catch (RuntimeException failure) {
                    throw Issue.STORAGE_ACCESS.state(failure);
                }
            }
            dialog.dismiss();
            a.show(MainActivity.FAVORITES);
        });
    }
}

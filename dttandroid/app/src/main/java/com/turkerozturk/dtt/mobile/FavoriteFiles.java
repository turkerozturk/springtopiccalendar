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
    private String profile, page;

    FavoriteFiles(MainActivity a, Bundle saved) {
        this.a = a;
        if (saved != null) {
            profile = saved.getString("layoutProfile");
            page = saved.getString("layoutPage");
        }
    }

    void saveState(Bundle out) {
        out.putString("layoutProfile", profile);
        out.putString("layoutPage", page);
    }

    void exportAll() { choose(true,null); }

    void choose(boolean export, String target) {
        page = target;
        if (a.catalog.unavailable || a.catalog.topics.isEmpty()) {
            a.toast(a.getString(R.string.catalog_retry));
            return;
        }
        profile = a.journal.profile;
        Intent picker = new Intent(export ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType(export ? "application/json" : "*/*")
                .putExtra(Intent.EXTRA_LOCAL_ONLY, true);
        if (export) picker.putExtra(Intent.EXTRA_TITLE, (page == null ? "DTT-Routines-" : "DTT-Favorites-") + a.journal.today() + ".json");
        try { a.startActivityForResult(picker, export ? EXPORT : IMPORT); }
        catch (android.content.ActivityNotFoundException e) { a.toast(a.getString(R.string.layout_io)); }
    }

    void result(int code, int result, Intent data) {
        if ((code != EXPORT && code != IMPORT) || result != Activity.RESULT_OK || data == null
                || !a.paired() || !a.journal.profile.equals(profile)) return;
        Uri uri = data.getData();
        if (uri == null || !"content".equals(uri.getScheme())) return;
        Journal journal = a.journal;
        String target = page;
        Sync.worker.execute(() -> {
            try {
                Catalog catalog = new Catalog(journal.catalog());
                if (catalog.unavailable || catalog.topics.isEmpty()) throw Issue.CATALOG_INCOMPLETE.invalid();
                if (code == EXPORT) {
                    byte[] bytes = RoutineTransfer.export(new Routines(journal), target, catalog).toString().getBytes(StandardCharsets.UTF_8);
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
                    RoutineTransfer plan = new RoutineTransfer(Json.parse(json), catalog);
                    post(journal, () -> preview(journal, json, plan, target));
                }
            } catch (Exception failure) {
                Issue issue = Issue.find(failure.getMessage());
                int message = issue == Issue.CATALOG_INCOMPLETE ? R.string.catalog_retry
                        : issue == Issue.TOO_LARGE ? R.string.layout_io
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

    private void preview(Journal journal, String json, RoutineTransfer file, String target) {
        var body = a.inset(16);
        Routines pages;
        try { pages = new Routines(journal); }
        catch (RuntimeException invalid) { a.toast(a.getString(R.string.fav_unavailable)); return; }
        String fallback = a.getString(R.string.r_import);
        var first = file.items.get(0);
        var asNew = a.check(body,a.getString(R.string.r_create),true);
        var create = a.column();
        var name = a.input(create,a.getString(R.string.r_name),
                pages.unique(first.name.isEmpty() ? fallback : first.name),false);
        if (file.batch) {
            asNew.setVisibility(android.view.View.GONE);
            create.removeAllViews();
        }
        a.info(create,a.getString(R.string.r_added));
        body.addView(create);
        var replace = a.column();
        var original = pages.find(target);
        if (original != null) a.title(replace,original.id.isEmpty() ? a.getString(R.string.r_default) : original.name);
        var keep = a.check(replace,a.getString(R.string.layout_keep),true);
        a.info(replace,a.getString(R.string.r_layout));
        a.info(replace,a.getString(R.string.layout_replace));
        body.addView(replace);
        replace.setVisibility(android.view.View.GONE);
        asNew.setEnabled(!file.batch && !first.empty && original!=null);
        asNew.setOnCheckedChangeListener((b,on) -> {
            create.setVisibility(on ? android.view.View.VISIBLE : android.view.View.GONE);
            replace.setVisibility(on ? android.view.View.GONE : android.view.View.VISIBLE);
        });
        for (var item : file.items) {
            if (file.batch) a.title(body,item.name.isEmpty() ? fallback : item.name);
            if (item.lost) a.info(body,a.getString(R.string.r_lost));
            if (item.empty) a.info(body,a.getString(R.string.r_empty));
            details(body,R.string.layout_matches,item.plan.matched);
            details(body,R.string.layout_skip,item.plan.skipped);
            details(body,R.string.layout_moved,item.plan.moved);
        }
        if (file.count()==0) {
            a.info(body,a.getString(R.string.layout_none));
            a.dialog(a.getString(R.string.layout_restore),body,null,null);
            return;
        }
        a.dialog(a.getString(R.string.layout_restore),body,a.getString(R.string.layout_restore),dialog -> {
            if (file.batch) {
                if (pages.pages().size()-1+file.count()>Routines.MAX_PAGES) { a.toast(a.getString(R.string.r_limit)); return; }
                String loading = a.getString(R.string.r_importing);
                dialog.setCancelable(false);
                dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setEnabled(false);
                dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setEnabled(false);
                dialog.setTitle(loading);
                Sync.worker.execute(() -> {
                    try {
                        var fresh = new RoutineTransfer(Json.parse(json),new Catalog(journal.catalog()));
                        if (!file.sameTargets(fresh)) throw Issue.EDIT_CHANGED.state();
                        synchronized (journal.vault) {
                            if (!journal.profile.equals(Journal.active(journal.vault))) throw Issue.EDIT_CHANGED.state();
                            fresh.append(journal,fallback,null);
                        }
                        post(journal, () -> { dialog.dismiss(); a.show(MainActivity.FAVORITES); });
                    } catch (RuntimeException failure) {
                        post(journal, () -> { dialog.dismiss(); a.toast(a.getString(R.string.r_retry)); });
                    }
                });
                return;
            }
            synchronized (a.vault) {
                if (journal != a.journal || !journal.profile.equals(Journal.active(a.vault))) throw Issue.EDIT_CHANGED.state();
                var fresh = new RoutineTransfer(Json.parse(json),new Catalog(journal.catalog()));
                if (!file.sameTargets(fresh)) throw Issue.EDIT_CHANGED.state();
                var latest = new Routines(journal);
                String title = name.getText().toString().trim();
                if (asNew.isChecked() && (!latest.available(title,null) || title.equalsIgnoreCase(a.getString(R.string.r_default)))) {
                    name.setError(a.getString(R.string.r_bad_name));
                    return;
                }
                if (asNew.isChecked() && latest.pages().size()-1+file.count()>Routines.MAX_PAGES) {
                    a.toast(a.getString(R.string.r_limit));
                    return;
                }
                if (asNew.isChecked()) fresh.append(journal,fallback,title);
                else latest.save(target,fresh.items.get(0).plan.restore(latest.load(target),keep.isChecked()));
            }
            dialog.dismiss();
            a.show(MainActivity.FAVORITES);
        });
    }
}

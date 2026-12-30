package com.turkerozturk.dtt.mobile;

final class FoodMove {
    static void ask(MainActivity a, Journal journal, String date, String source, String target, String revision) {
        if (journal.day(date).has(target)) { a.toast(a.getString(R.string.qf_taken)); return; }
        a.confirm(a.getString(R.string.qf_confirm, date, a.editor.name(source), a.editor.name(target)), () -> {
            if (a.journal != journal) return;
            Sync.worker.execute(() -> {
                try {
                    boolean local = journal.moveFood(date, source, target, revision, null);
                    if (!local) {
                        var result = new MobileApi(journal.config()).moveFood(Json.obj("date", date,
                                "source", Long.parseLong(source), "target", Long.parseLong(target), "revision", revision));
                        journal.moveFood(date, source, target, revision, result);
                    }
                    Sync.generation++;
                    a.runOnUiThread(() -> {
                        if (a.isDestroyed() || a.journal != journal) return;
                        a.foodMoved(local);
                    });
                } catch (Exception problem) {
                    a.runOnUiThread(() -> {
                        if (a.isDestroyed() || a.journal != journal) return;
                        a.toast(SyncStatus.describe(a, SyncStatus.failure(problem)));
                    });
                }
            });
        });
    }
}

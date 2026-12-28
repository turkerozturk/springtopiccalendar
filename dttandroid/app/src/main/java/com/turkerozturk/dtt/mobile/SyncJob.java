package com.turkerozturk.dtt.mobile;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SyncJob extends JobService {
    private static final int ID = 703;
    private AtomicBoolean cancelled;

    static void schedule(Context context) {
        JobInfo job = new JobInfo.Builder(ID, new ComponentName(context, SyncJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
                .setBackoffCriteria(60000, JobInfo.BACKOFF_POLICY_EXPONENTIAL).build();
        context.getSystemService(JobScheduler.class).schedule(job);
    }

    @Override public boolean onStartJob(JobParameters params) {
        AtomicBoolean stop = cancelled = new AtomicBoolean();
        Sync.worker.execute(() -> {
            boolean retry = false;
            try {
                Vault store = DeviceVault.open(this);
                for (String key : store.keys("server/")) {
                    if (stop.get()) return;
                    String id = key.substring(7);
                    Journal journal = new Journal(store, id);
                    TimerBook watches = new TimerBook(journal);
                    if (!journal.config().optBoolean("auto")
                            || (journal.pendingCount() == 0 && (!watches.automatic() || watches.waiting() == 0))) continue;
                    try {
                        long previous = journal.clock().optLong("since");
                        Sync.run(journal, false, false, stop::get);
                        if (id.equals(Journal.active(store)) && previous != journal.clock().optLong("since"))
                            IdleAlarm.reschedule(this);
                        if (journal.photos().retryPending()) retry = true;
                        for (Journal.Pending item : journal.pending()) {
                            if (!item.slot.has("conflict") && !item.slot.has("rejected")) retry = true;
                        }
                    } catch (IOException | RuntimeException e) {
                        retry = true;
                        store.put("sync/" + id, SyncStatus.failure(e));
                    }
                }
            } finally {
                boolean again = retry;
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (!stop.get()) jobFinished(params, again);
                });
            }
        });
        return true;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (cancelled != null) cancelled.set(true);
        return true;
    }
}

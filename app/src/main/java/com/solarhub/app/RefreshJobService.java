package com.solarhub.app;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;

import java.util.Map;

/** Periodic background refresh: keeps the widget current and drives alerts. */
public class RefreshJobService extends JobService {
    static final int JOB_ID = 4217;

    static void schedule(Context ctx) {
        int minutes = new Store(ctx).settings().refreshMinutes;
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        JobInfo existing = js.getPendingJob(JOB_ID);
        long interval = Math.max(15, minutes) * 60_000L;
        if (existing != null && existing.getIntervalMillis() == interval) return;
        JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(ctx, RefreshJobService.class))
                .setPeriodic(interval)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build();
        js.schedule(job);
    }

    /** One-off refresh as soon as possible (used by the widget's refresh button). */
    static void runNow(Context ctx) {
        JobScheduler js = (JobScheduler) ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
        if (js == null) return;
        JobInfo job = new JobInfo.Builder(JOB_ID + 1, new ComponentName(ctx, RefreshJobService.class))
                .setOverrideDeadline(2_000)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .build();
        js.schedule(job);
    }

    @Override
    public boolean onStartJob(final JobParameters params) {
        Refresher.run(this, "background", new Refresher.Done() {
            @Override public void done(Map<String, Object> combined) {
                jobFinished(params, false);
            }
        });
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return true;
    }
}

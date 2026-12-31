package com.secureshot.shizuku;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.Log;

/**
 * Zero-battery periodic watchdog (15-min JobScheduler) that re-binds Shizuku gestures if Android
 * killed the app process. Automatically cancels itself when gestures and floating bar are OFF.
 */
public class KeepAliveJobService extends JobService {
    private static final String TAG = "ShizuKeepAlive";
    private static final int JOB_ID = 7401;
    private static final int JOB_RECONNECT = 7402;
    private static final int JOB_ADB_CHANGED = 7403;
    // Shizuku hands its binder to an app only when that app wakes up, so after Shizuku restarts the
    // gestures stay dead until something wakes us. The periodic job takes over after the last delay.
    private static final long[] RECONNECT_DELAYS_MS = {15_000L, 30_000L, 60_000L, 120_000L, 240_000L, 480_000L};

    /** Wakes the app a few times with growing delays until Shizuku answers. */
    public static void scheduleReconnect(Context ctx, int attempt) {
        try {
            Context appCtx = ctx.getApplicationContext();
            JobScheduler js = appCtx.getSystemService(JobScheduler.class);
            if (js == null || attempt >= RECONNECT_DELAYS_MS.length || !Prefs.isAnyGestureEnabled(appCtx)) return;
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putInt("attempt", attempt);
            js.schedule(new JobInfo.Builder(JOB_RECONNECT, new ComponentName(appCtx, KeepAliveJobService.class))
                    .setMinimumLatency(RECONNECT_DELAYS_MS[attempt])
                    .setOverrideDeadline(RECONNECT_DELAYS_MS[attempt] * 2)
                    .setExtras(extras)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule reconnect: " + t.getMessage());
        }
    }

    /** Starting Shizuku without root switches wireless debugging, which is our cue to reconnect. */
    private static void watchAdbSetting(Context appCtx, JobScheduler js) {
        if (js.getPendingJob(JOB_ADB_CHANGED) != null) return;
        js.schedule(new JobInfo.Builder(JOB_ADB_CHANGED, new ComponentName(appCtx, KeepAliveJobService.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(
                        android.provider.Settings.Global.getUriFor("adb_wifi_enabled"), 0))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(
                        android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ADB_ENABLED), 0))
                .build());
    }

    public static void schedule(Context ctx) {
        if (ctx == null) return;
        try {
            Context appCtx = ctx.getApplicationContext();
            JobScheduler js = (JobScheduler) appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            boolean wantAny = Prefs.isAnyGestureEnabled(appCtx) || Prefs.isHoverButtonEnabled(appCtx);
            if (!wantAny) {
                js.cancel(JOB_ID);
                js.cancel(JOB_RECONNECT);
                js.cancel(JOB_ADB_CHANGED);
                return;
            }
            watchAdbSetting(appCtx, js);
            JobInfo existing = js.getPendingJob(JOB_ID);
            if (existing != null) return;
            JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(appCtx, KeepAliveJobService.class))
                    .setPeriodic(15L * 60L * 1000L)
                    .setPersisted(true)
                    .build();
            js.schedule(job);
            Log.i(TAG, "Scheduled periodic gesture watchdog job");
        } catch (Throwable t) {
            Log.w(TAG, "Failed to schedule keep-alive job: " + t.getMessage());
        }
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        final Context appCtx = getApplicationContext();
        if (params.getJobId() == JOB_ADB_CHANGED) {
            scheduleReconnect(appCtx, 0);
            new android.os.Handler(getMainLooper()).post(() -> schedule(appCtx)); // re-arm the trigger
            return false;
        }
        // Stay awake briefly: the binder arrives a moment after the process does
        new Thread(() -> {
            try {
                if (CaptureController.waitForShizuku(4000L)) {
                    CaptureController.get().prewarm(appCtx);
                    Thread.sleep(3000L);
                } else if (params.getJobId() == JOB_RECONNECT) {
                    scheduleReconnect(appCtx, params.getExtras().getInt("attempt", 0) + 1);
                }
            } catch (Throwable ignored) {
            } finally {
                jobFinished(params, false);
            }
        }, "ShizuReconnect").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}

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

    public static void schedule(Context ctx) {
        if (ctx == null) return;
        try {
            Context appCtx = ctx.getApplicationContext();
            JobScheduler js = (JobScheduler) appCtx.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) return;
            boolean wantAny = (Prefs.getThreeFingerAction(appCtx) > 0 && Prefs.getGestureType(appCtx) > 0)
                    || (Prefs.getGesture2Action(appCtx) > 0 && Prefs.getGesture2Type(appCtx) > 0)
                    || Prefs.isHoverButtonEnabled(appCtx);
            if (!wantAny) {
                js.cancel(JOB_ID);
                return;
            }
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
        try {
            CaptureController.get().prewarm(getApplicationContext());
        } catch (Throwable ignored) {}
        jobFinished(params, false);
        return false;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return false;
    }
}

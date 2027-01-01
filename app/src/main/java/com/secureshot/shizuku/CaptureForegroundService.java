package com.secureshot.shizuku;

import android.Manifest;
import android.app.Activity;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.ServiceCompat;
import androidx.core.content.ContextCompat;

public class CaptureForegroundService extends Service {
    public static final String ACTION_SCREENSHOT = "com.secureshot.shizuku.ACTION_SCREENSHOT";
    public static final String ACTION_SCROLL_SHOT = "com.secureshot.shizuku.ACTION_SCROLL_SHOT";
    public static final String ACTION_PARTIAL_SCREENSHOT = "com.secureshot.shizuku.ACTION_PARTIAL_SCREENSHOT";
    public static final String ACTION_PARTIAL_RECORD_PICKER = "com.secureshot.shizuku.ACTION_PARTIAL_RECORD_PICKER";
    public static final String ACTION_AREA_RECORD = "com.secureshot.shizuku.ACTION_AREA_RECORD";
    public static final String ACTION_TOGGLE_RECORD = "com.secureshot.shizuku.ACTION_TOGGLE_RECORD";
    public static final String ACTION_STOP_RECORD = "com.secureshot.shizuku.ACTION_STOP_RECORD";
    public static final String EXTRA_DELAY_MS = "delay_ms";
    public static final String EXTRA_CROP_L = "crop_l";
    public static final String EXTRA_CROP_T = "crop_t";
    public static final String EXTRA_CROP_R = "crop_r";
    public static final String EXTRA_CROP_B = "crop_b";
    public static final String EXTRA_PROJ_CODE = "proj_code";
    public static final String EXTRA_PROJ_DATA = "proj_data";
    public static final String EXTRA_DAEMON_TOKEN = "daemon_token";

    private BroadcastReceiver screenOffReceiver;
    // While a recording uses system audio, every startForeground call must keep the projection type:
    // Android stops the projection, and the sound with it, when the type disappears.
    private boolean projectionActive = false;
    // Screenshots and recordings overlap, and the service has to outlive all of them (main thread only)
    private int shotsRunning = 0;
    private int recordingId = 0;
    private boolean recordingBusy = false; // from the moment it is requested until its file is complete

    private void shotDone() {
        shotsRunning = Math.max(0, shotsRunning - 1);
        stopWhenIdle();
    }

    private int recordingRequested() {
        recordingBusy = true;
        return ++recordingId;
    }

    /** Ignored when a newer recording has been requested in the meantime. */
    private void recordingDone(int id) {
        if (id == recordingId) recordingBusy = false;
        stopWhenIdle();
    }

    private void stopWhenIdle() {
        if (shotsRunning == 0 && !recordingBusy && !CaptureController.get().isRecording()
                && !CaptureController.get().isScrollCapturing()) {
            stopSelfSafely();
        }
    }

    private static Intent baseIntent(Context ctx, String action) {
        Intent i = new Intent(ctx, CaptureForegroundService.class);
        i.setAction(action);
        i.putExtra(EXTRA_DAEMON_TOKEN, Prefs.getDaemonToken(ctx));
        return i;
    }

    public static void requestScreenshot(Context ctx, long delayMs) {
        Intent i = baseIntent(ctx, ACTION_SCREENSHOT);
        i.putExtra(EXTRA_DELAY_MS, delayMs);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestScrollScreenshot(Context ctx, long delayMs) {
        Intent i = baseIntent(ctx, ACTION_SCROLL_SHOT);
        i.putExtra(EXTRA_DELAY_MS, delayMs);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestPartialScreenshot(Context ctx, long delayMs) {
        Intent i = baseIntent(ctx, ACTION_PARTIAL_SCREENSHOT);
        i.putExtra(EXTRA_DELAY_MS, delayMs);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestPartialRecordPicker(Context ctx, long delayMs) {
        Intent i = baseIntent(ctx, ACTION_PARTIAL_RECORD_PICKER);
        i.putExtra(EXTRA_DELAY_MS, delayMs);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestAreaRecording(Context ctx, int l, int t, int r, int b, int projCode, Intent projData) {
        Intent i = baseIntent(ctx, ACTION_AREA_RECORD);
        i.putExtra(EXTRA_CROP_L, l);
        i.putExtra(EXTRA_CROP_T, t);
        i.putExtra(EXTRA_CROP_R, r);
        i.putExtra(EXTRA_CROP_B, b);
        i.putExtra(EXTRA_PROJ_CODE, projCode);
        if (projData != null) i.putExtra(EXTRA_PROJ_DATA, projData);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestToggleRecording(Context ctx, long delayMs) {
        requestToggleRecording(ctx, delayMs, 0, null);
    }

    public static void requestToggleRecording(Context ctx, long delayMs, int projCode, Intent projData) {
        Intent i = baseIntent(ctx, ACTION_TOGGLE_RECORD);
        i.putExtra(EXTRA_DELAY_MS, delayMs);
        i.putExtra(EXTRA_PROJ_CODE, projCode);
        if (projData != null) i.putExtra(EXTRA_PROJ_DATA, projData);
        ContextCompat.startForegroundService(ctx, i);
    }

    public static void requestStopRecording(Context ctx) {
        Intent i = baseIntent(ctx, ACTION_STOP_RECORD);
        ContextCompat.startForegroundService(ctx, i);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        String tok = intent != null ? intent.getStringExtra(EXTRA_DAEMON_TOKEN) : null;
        if (action == null || tok == null || !tok.equals(Prefs.getDaemonToken(this))) {
            startFgs(false, false);
            stopWhenIdle();
            return START_NOT_STICKY;
        }
        CaptureController ctrl = CaptureController.get();

        if (ACTION_STOP_RECORD.equals(action)) {
            unregisterScreenOff();
            startFgs(true, false);
            final int id = recordingId;
            ctrl.stopRecording(this, () -> recordingDone(id));
            return START_NOT_STICKY;
        }

        if (ACTION_TOGGLE_RECORD.equals(action)) {
            if (ctrl.isRecording()) {
                unregisterScreenOff();
                startFgs(true, false);
                final int id = recordingId;
                ctrl.stopRecording(this, () -> recordingDone(id));
            } else {
                long delay = intent.getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
                int projCode = intent.getIntExtra(EXTRA_PROJ_CODE, 0);
                Intent projData = extractProjData(intent);
                boolean hasProj = (projCode == Activity.RESULT_OK && projData != null);
                final int id = recordingRequested();
                registerScreenOff();
                startFgs(true, hasProj);
                MediaProjection mp = createProjection(projCode, projData);
                ctrl.startRecording(this, delay, 0, 0, 0, 0, mp, () -> recordingDone(id));
            }
            return START_NOT_STICKY;
        }

        if (ACTION_AREA_RECORD.equals(action)) {
            int cl = intent.getIntExtra(EXTRA_CROP_L, 0);
            int ct = intent.getIntExtra(EXTRA_CROP_T, 0);
            int cr = intent.getIntExtra(EXTRA_CROP_R, 0);
            int cb = intent.getIntExtra(EXTRA_CROP_B, 0);
            int projCode = intent.getIntExtra(EXTRA_PROJ_CODE, 0);
            Intent projData = extractProjData(intent);
            boolean hasProj = (projCode == Activity.RESULT_OK && projData != null);
            final int id = recordingRequested();
            registerScreenOff();
            startFgs(true, hasProj);
            MediaProjection mp = createProjection(projCode, projData);
            ctrl.startRecording(this, 180, cl, ct, cr, cb, mp, () -> recordingDone(id));
            return START_NOT_STICKY;
        }

        if (ACTION_SCREENSHOT.equals(action)) {
            long delay = intent.getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
            shotsRunning++;
            startFgs(ctrl.isRecording() || recordingBusy, false);
            ctrl.takeScreenshot(this, delay, this::shotDone);
            return START_NOT_STICKY;
        }

        if (ACTION_SCROLL_SHOT.equals(action)) {
            long delay = intent.getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
            shotsRunning++;
            startFgs(ctrl.isRecording() || recordingBusy, false);
            ctrl.takeScrollScreenshot(this, delay, this::shotDone);
            return START_NOT_STICKY;
        }

        if (ACTION_PARTIAL_SCREENSHOT.equals(action)) {
            long delay = intent.getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
            shotsRunning++;
            startFgs(ctrl.isRecording() || recordingBusy, false);
            ctrl.captureForPartial(this, delay, false, this::shotDone);
            return START_NOT_STICKY;
        }

        if (ACTION_PARTIAL_RECORD_PICKER.equals(action)) {
            long delay = intent.getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
            shotsRunning++;
            startFgs(ctrl.isRecording() || recordingBusy, false);
            ctrl.captureForPartial(this, delay, true, this::shotDone);
            return START_NOT_STICKY;
        }

        stopWhenIdle();
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private Intent extractProjData(Intent intent) {
        if (intent == null) return null;
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(EXTRA_PROJ_DATA, Intent.class);
        }
        return intent.getParcelableExtra(EXTRA_PROJ_DATA);
    }

    private MediaProjection createProjection(int projCode, Intent projData) {
        if (projCode != Activity.RESULT_OK || projData == null) return null;
        try {
            MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
            return mpm != null ? mpm.getMediaProjection(projCode, projData) : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void registerScreenOff() {
        unregisterScreenOff();
        if (!Prefs.isStopOnScreenOff(this)) return;
        screenOffReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction()) && CaptureController.get().isRecording()) {
                    requestStopRecording(context);
                }
            }
        };
        ContextCompat.registerReceiver(
                this,
                screenOffReceiver,
                new IntentFilter(Intent.ACTION_SCREEN_OFF),
                ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    private void unregisterScreenOff() {
        if (screenOffReceiver != null) {
            try { unregisterReceiver(screenOffReceiver); } catch (Throwable ignored) {}
            screenOffReceiver = null;
        }
    }

    private void startFgs(boolean recording, boolean withProjection) {
        final int plainType = (Build.VERSION.SDK_INT >= 34)
                ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                : 0;
        int baseType = plainType;
        if ((recording || projectionActive) && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            baseType |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        }
        if (withProjection) projectionActive = true;
        int projection = projectionActive ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION : 0;
        // Android 14+ can refuse the microphone type in the background, so retry without it.
        for (int type : new int[]{baseType | projection, plainType | projection, plainType}) {
            try {
                ServiceCompat.startForeground(
                        this,
                        CaptureController.NOTIF_ID_ONGOING,
                        CaptureController.get().buildOngoingNotification(this, recording),
                        type);
                return;
            } catch (RuntimeException e) {
                Log.w("CaptureFgs", "startForeground type=" + type + " refused: " + e.getMessage());
            }
        }
    }

    private void stopSelfSafely() {
        projectionActive = false;
        unregisterScreenOff();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        KeepAliveJobService.schedule(getApplicationContext());
        CaptureController.get().syncThreeFingerGesture(getApplicationContext());
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public void onDestroy() {
        unregisterScreenOff();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

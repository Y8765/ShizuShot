package com.secureshot.shizuku;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Insets;
import android.media.MediaActionSound;
import android.media.MediaMetadataRetriever;
import android.media.projection.MediaProjection;
import android.net.Uri;
import android.os.Binder;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.service.quicksettings.TileService;
import android.util.Log;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.widget.Toast;

import androidx.core.app.NotificationCompat;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import rikka.shizuku.Shizuku;

public final class CaptureController {
    private static final String TAG = "CaptureController";
    public static final String CHANNEL_RESULTS = "secureshot_results";
    public static final String CHANNEL_ONGOING = "secureshot_ongoing";
    public static final int NOTIF_ID_ONGOING = 2001;
    private static final int NOTIF_ID_SAVED = 2003; // tagged with the media URI

    private static final CaptureController INSTANCE = new CaptureController();
    private volatile Runnable onMediaChangedListener;

    public void setOnMediaChangedListener(Runnable r) {
        this.onMediaChangedListener = r;
    }

    private void notifyMediaChanged() {
        Runnable r = onMediaChangedListener;
        if (r != null) mainHandler.post(r);
    }
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    // Screenshots never wait behind service binding, gesture syncs or a scrolling capture
    private final ExecutorService captureExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService slowExecutor = Executors.newSingleThreadExecutor();
    private final ExecutorService stopExecutor = Executors.newSingleThreadExecutor();
    private final ScheduledExecutorService timerExecutor = Executors.newSingleThreadScheduledExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Binder clientToken = new Binder();

    private volatile ISecureCaptureService remoteService;
    private volatile CountDownLatch bindLatch;
    private volatile boolean isRecordingActive = false;
    private volatile boolean micActive = false;
    private volatile long recordingShownSince = 0L;
    private volatile boolean sysAudioActive = true;
    private final AudioPipeStreamer audioStreamer = new AudioPipeStreamer();
    private volatile Uri currentVideoUri;
    private ScheduledFuture<?> timerFuture;
    private volatile Context appContextRef;

    private volatile String cachedSystemConflicts = "";
    private volatile long lastConflictsFetchMs = 0L;

    public String getSystemGestureConflicts() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastConflictsFetchMs == 0L || (now - lastConflictsFetchMs) >= 60_000L) {
            lastConflictsFetchMs = now;
            slowExecutor.execute(() -> {
                ISecureCaptureService svc = remoteService;
                if (svc != null) {
                    try {
                        String fresh = svc.getSystemGestureConflicts();
                        if (fresh != null) cachedSystemConflicts = fresh;
                    } catch (Throwable ignored) {}
                }
            });
        }
        return cachedSystemConflicts;
    }

    private volatile ScrollShotEngine activeScrollEngine;

    public boolean isScrollCapturing() {
        return activeScrollEngine != null;
    }

    public void stopScrollScreenshot() {
        ScrollShotEngine eng = activeScrollEngine;
        if (eng != null) eng.requestStop();
    }

    private static boolean isAppInForeground(Context ctx) {
        try {
            android.app.ActivityManager.RunningAppProcessInfo info =
                    new android.app.ActivityManager.RunningAppProcessInfo();
            android.app.ActivityManager.getMyMemoryState(info);
            return info.importance <= android.app.ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static boolean blocksBackgroundActivities() {
        String oem = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).toLowerCase(Locale.US);
        for (String s : new String[]{"xiaomi", "redmi", "poco", "vivo", "iqoo", "honor", "huawei"}) {
            if (oem.contains(s)) return true;
        }
        return false;
    }

    private boolean dispatchGestureAction(Context ctx, int action) {
        if (ctx == null || action <= 0) return false;
        // Some OEMs silently drop background activity starts even with the overlay permission, so
        // there the shell daemon must launch the activity (returning false asks it to).
        boolean canLaunchActivity = isAppInForeground(ctx)
                || (!blocksBackgroundActivities() && android.provider.Settings.canDrawOverlays(ctx));
        try {
            if (action == 1) {
                CaptureForegroundService.requestScreenshot(ctx, 50);
                return true;
            } else if (action == 2) {
                if (!canLaunchActivity) return false;
                CaptureForegroundService.requestPartialScreenshot(ctx, 50);
                return true;
            } else if (action == 3) {
                if (isRecordingActive) {
                    CaptureForegroundService.requestStopRecording(ctx);
                    return true;
                }
                if (!canLaunchActivity) return false;
                Intent rec = new Intent(ctx, QuickRecordActivity.class);
                rec.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(rec);
                return true;
            } else if (action == 4) {
                if (!canLaunchActivity) return false;
                CaptureForegroundService.requestPartialRecordPicker(ctx, 50);
                return true;
            } else if (action == 5) {
                if (isScrollCapturing()) {
                    stopScrollScreenshot();
                } else {
                    CaptureForegroundService.requestScrollScreenshot(ctx, 50);
                }
                return true;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Direct gesture dispatch blocked (" + t.getClass().getSimpleName() + "), delegating to daemon wake");
            return false;
        }
        return false;
    }

    private final IGestureCallback.Stub gestureCallback = new IGestureCallback.Stub() {
        @Override
        public boolean onGestureAction(int action) {
            Context ctx = appContextRef;
            if (ctx == null) return false;
            int effAction = action > 0 ? action : Prefs.getThreeFingerAction(ctx);
            return dispatchGestureAction(ctx, effAction);
        }
    };

    private final IGestureCallback.Stub gestureCallback2 = new IGestureCallback.Stub() {
        @Override
        public boolean onGestureAction(int action) {
            Context ctx = appContextRef;
            if (ctx == null) return false;
            int effAction = action > 0 ? action : Prefs.getGesture2Action(ctx);
            return dispatchGestureAction(ctx, effAction);
        }
    };

    private static boolean isFreshInstall(Context ctx) {
        try {
            android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.firstInstallTime == pi.lastUpdateTime;
        } catch (Throwable t) {
            return false;
        }
    }

    private void syncGestureStateLocked(ISecureCaptureService svc, Context ctx) {
        try {
            svc.setCustomGesturePattern(Prefs.getCustomGestureFingers(ctx), Prefs.getCustomGesturePoints(ctx));
            int gAct1 = Prefs.getThreeFingerAction(ctx);
            int gType1 = gAct1 > 0 ? Prefs.getGestureType(ctx) : 0;
            int gAct2 = Prefs.getGesture2Action(ctx);
            int gType2 = gAct2 > 0 ? Prefs.getGesture2Type(ctx) : 0;
            if (gType2 > 0 && gType2 == gType1) {
                gType2 = 0; // Never register the exact same gesture twice
            }
            svc.configureWakeTarget(ctx.getPackageName(), Prefs.getDaemonToken(ctx), gAct1, gAct2);
            svc.setGestureMode(gType1, gType1 > 0 ? gestureCallback : null);
            svc.setGestureMode2(gType2, gType2 > 0 ? gestureCallback2 : null);
            gestureRetry = 0;
            KeepAliveJobService.schedule(ctx);
            refreshSystemConflicts(svc, ctx);
        } catch (Throwable ignored) {}
    }

    /** Reads the phone's own gestures. Slow (three `settings` processes), so never on ioExecutor. */
    private void refreshSystemConflicts(ISecureCaptureService svc, Context ctx) {
        lastConflictsFetchMs = android.os.SystemClock.elapsedRealtime();
        slowExecutor.execute(() -> {
            try {
                String conflicts = svc.getSystemGestureConflicts();
                cachedSystemConflicts = conflicts != null ? conflicts : "";
                // Motorola phones split the screen with a sideways swipe and have no known setting to check
                String taken = "motorola".equalsIgnoreCase(android.os.Build.MANUFACTURER)
                        ? cachedSystemConflicts + ",1,2,3" : cachedSystemConflicts;
                if (isFreshInstall(ctx) && Prefs.avoidSystemGestures(ctx, taken)) {
                    syncThreeFingerGesture(ctx);
                }
            } catch (Throwable ignored) {}
        });
    }

    private final ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            ISecureCaptureService incoming = ISecureCaptureService.Stub.asInterface(binder);
            ISecureCaptureService current = remoteService;
            if (current != null && current.asBinder() != binder && current.asBinder().pingBinder()) {
                // Both the primary and the fallback service came up: silence the extra one,
                // otherwise every gesture would fire twice.
                ioExecutor.execute(() -> {
                    try {
                        incoming.setGestureMode(0, null);
                        incoming.setGestureMode2(0, null);
                    } catch (Throwable ignored) {}
                });
                return;
            }
            remoteService = incoming;
            CountDownLatch l = bindLatch;
            if (l != null) l.countDown();
            try {
                isRecordingActive = remoteService != null && remoteService.isRecording();
                Context ctx = appContextRef;
                if (ctx != null && remoteService != null) {
                    ioExecutor.execute(() -> syncGestureStateLocked(remoteService, ctx));
                }
            } catch (Throwable ignored) {}
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            ISecureCaptureService current = remoteService;
            if (current != null && current.asBinder().pingBinder()) return; // the unused twin went away
            remoteService = null;
            Context ctx = appContextRef;
            if (isRecordingActive && ctx != null) {
                try { CaptureForegroundService.requestStopRecording(ctx); } catch (Throwable ignored) {}
            }
            isRecordingActive = false;
            boolean wantAny = ctx != null && Prefs.isAnyGestureEnabled(ctx);
            if (wantAny) {
                mainHandler.postDelayed(() -> syncThreeFingerGesture(ctx), 2500L);
            }
        }
    };

    private CaptureController() {}

    public static CaptureController get() {
        return INSTANCE;
    }

    public boolean isRecording() {
        return isRecordingActive;
    }

    public void prewarm(Context ctx) {
        appContextRef = ctx.getApplicationContext();
        HoverButtonManager.syncVisibility(appContextRef);
        ioExecutor.execute(() -> {
            try {
                if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    ISecureCaptureService svc = ensureBound(ctx.getApplicationContext(), 2000);
                    if (svc != null) {
                        syncGestureStateLocked(svc, ctx.getApplicationContext());
                        recoverInterruptedRecording(ctx.getApplicationContext(), svc);
                    } else {
                        scheduleGestureRetry(ctx.getApplicationContext());
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    private volatile int gestureRetry = 0;

    /** Retries a failed service connection after 5s, 15s, 45s and 135s instead of waiting for the 15-minute job. */
    private void scheduleGestureRetry(Context appCtx) {
        int attempt = gestureRetry;
        if (attempt >= 4) {
            gestureRetry = 0;
            return;
        }
        gestureRetry = attempt + 1;
        mainHandler.postDelayed(() -> syncThreeFingerGesture(appCtx), 5000L * (long) Math.pow(3, attempt));
    }

    private boolean recoveryChecked = false; // ioExecutor only
    private int recoveryAttempts = 0;        // ioExecutor only

    private void syncAfterRecording(Context appCtx) {
        ioExecutor.execute(() -> {
            ISecureCaptureService svc = remoteService;
            if (svc != null) recoverInterruptedRecording(appCtx, svc);
        });
    }

    /** If the app was killed while recording, the daemon still finalized the file: publish it. */
    private void recoverInterruptedRecording(Context appCtx, ISecureCaptureService svc) {
        if (recoveryChecked || isRecordingActive) return;
        try {
            if (svc.isRecording()) return;
            String saved = Prefs.getPendingVideo(appCtx);
            if (saved.isEmpty()) {
                recoveryChecked = true;
                return;
            }
            Uri uri = Uri.parse(saved);
            ContentResolver cr = appCtx.getContentResolver();
            if (extractVideoThumb(appCtx, uri) == null) {
                // The service may still be finishing the file, so try again on the next syncs
                if (++recoveryAttempts >= 5 || !mediaExists(appCtx, uri)) {
                    recoveryChecked = true;
                    Prefs.setPendingVideo(appCtx, "");
                } else {
                    mainHandler.postDelayed(() -> syncAfterRecording(appCtx), 4000L);
                }
                return;
            }
            recoveryChecked = true;
            Prefs.setPendingVideo(appCtx, "");
            markMediaReady(cr, uri);
            triggerMediaScanner(appCtx, cr, uri, "video/mp4");
            notifyMediaChanged();
        } catch (Throwable t) {
            Log.w(TAG, "Recording recovery failed: " + t.getMessage());
        }
    }

    public void syncThreeFingerGesture(Context ctx) {
        appContextRef = ctx.getApplicationContext();
        ioExecutor.execute(() -> {
            try {
                if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                    ISecureCaptureService svc = ensureBound(ctx.getApplicationContext(), 2500);
                    if (svc != null) {
                        syncGestureStateLocked(svc, ctx.getApplicationContext());
                    } else {
                        scheduleGestureRetry(ctx.getApplicationContext());
                    }
                }
            } catch (Throwable ignored) {}
        });
    }

    private static Context loc(Context ctx) {
        try {
            androidx.core.os.LocaleListCompat locales = androidx.appcompat.app.AppCompatDelegate.getApplicationLocales();
            if (!locales.isEmpty() && locales.get(0) != null) {
                android.content.res.Configuration cfg = new android.content.res.Configuration(ctx.getResources().getConfiguration());
                cfg.setLocale(locales.get(0));
                return ctx.createConfigurationContext(cfg);
            }
        } catch (Throwable ignored) {}
        return ctx;
    }

    public void collectDiagnostics(Context ctx, java.util.function.Consumer<String> onDone) {
        final Context appCtx = ctx.getApplicationContext();
        ioExecutor.execute(() -> {
            StringBuilder sb = new StringBuilder();
            sb.append("=== ShizuShot Diagnostics ===\n");
            sb.append("App Version: v").append(AppUpdater.getInstalledVersionName(appCtx)).append("\n");
            sb.append("Signature: ").append(AppUpdater.isOfficialY8765Signature(appCtx) ? "Official (Y8765)" : "Third-Party / Custom").append("\n");
            sb.append("Device: ").append(android.os.Build.MANUFACTURER).append(" ").append(android.os.Build.MODEL)
                    .append(" (").append(android.os.Build.DEVICE).append(")\n");
            sb.append("Android: ").append(android.os.Build.VERSION.RELEASE).append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n");
            boolean shizukuAlive = false;
            boolean shizukuGranted = false;
            try {
                shizukuAlive = Shizuku.pingBinder();
                shizukuGranted = shizukuAlive && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
            } catch (Throwable ignored) {}
            boolean overlayOk = android.provider.Settings.canDrawOverlays(appCtx);
            android.os.PowerManager pm = appCtx.getSystemService(android.os.PowerManager.class);
            boolean batteryExempt = pm != null && pm.isIgnoringBatteryOptimizations(appCtx.getPackageName());
            sb.append("Shizuku Running: ").append(shizukuAlive).append(", Granted: ").append(shizukuGranted);
            if (shizukuAlive) {
                try { sb.append(", API: ").append(Shizuku.getVersion()); } catch (Throwable ignored) {}
            }
            sb.append("\n");
            sb.append("Overlay Permission: ").append(overlayOk).append(", Battery Exempt: ").append(batteryExempt).append("\n");
            sb.append("Configured Gesture: type=").append(Prefs.getGestureType(appCtx))
                    .append(", action=").append(Prefs.getThreeFingerAction(appCtx)).append("\n");
            sb.append("Save Folder: ").append(Prefs.getImageRelativePath(appCtx)).append("\n");
            if (ScrollShotEngine.lastDebugSummary != null && !ScrollShotEngine.lastDebugSummary.isEmpty()) {
                sb.append("Last ScrollShot: ").append(ScrollShotEngine.lastDebugSummary).append("\n");
            }
            sb.append("\n");
            if (shizukuGranted) {
                try {
                    ISecureCaptureService svc = ensureBound(appCtx, 2500);
                    if (svc != null) {
                        sb.append(svc.getGestureDiagnostics());
                    } else {
                        sb.append("Shizuku UserService: failed to bind\n");
                    }
                } catch (Throwable t) {
                    sb.append("Shizuku UserService error: ").append(t.getMessage()).append("\n");
                }
            } else {
                sb.append("Shizuku UserService: not available (grant Shizuku first)\n");
            }
            String report = sb.toString();
            mainHandler.post(() -> onDone.accept(report));
        });
    }

    public void ensureChannels(Context ctx) {
        Context lCtx = loc(ctx);
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel results = new NotificationChannel(
                CHANNEL_RESULTS, lCtx.getString(R.string.notif_channel_results), NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(results);

        NotificationChannel ongoing = new NotificationChannel(
                CHANNEL_ONGOING, lCtx.getString(R.string.notif_channel_ongoing), NotificationManager.IMPORTANCE_LOW);
        nm.createNotificationChannel(ongoing);
    }

    /**
     * Shizuku keeps running the old service until this number changes. The install time changes on every
     * update, even between builds that share a version code.
     */
    private static int getServiceVersion(Context ctx) {
        try {
            long updated = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).lastUpdateTime;
            return (int) (updated / 1000L);
        } catch (Throwable ignored) {
            return 41;
        }
    }

    private static volatile boolean xiaomiBindFailedFlag = false;
    private static volatile boolean xiaomiHelpShownSession = false;

    public static boolean isXiaomiDevice() {
        String mfg = android.os.Build.MANUFACTURER == null ? "" : android.os.Build.MANUFACTURER.toLowerCase(Locale.US);
        String brand = android.os.Build.BRAND == null ? "" : android.os.Build.BRAND.toLowerCase(Locale.US);
        return mfg.contains("xiaomi") || mfg.contains("redmi") || mfg.contains("poco")
                || brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco");
    }

    public static boolean consumeXiaomiBindFailure() {
        if (xiaomiBindFailedFlag && !xiaomiHelpShownSession && isXiaomiDevice()) {
            xiaomiBindFailedFlag = false;
            xiaomiHelpShownSession = true;
            return true;
        }
        return false;
    }

    private ISecureCaptureService ensureBound(Context ctx, long timeoutMs) {
        ISecureCaptureService ready = remoteService;
        if (ready != null && ready.asBinder().pingBinder()) return ready; // no lock: another thread may be binding
        return bindService(ctx, timeoutMs);
    }

    private synchronized ISecureCaptureService bindService(Context ctx, long timeoutMs) {
        ISecureCaptureService svc = remoteService;
        if (svc != null && svc.asBinder().pingBinder()) {
            return svc;
        }
        // Primary attempt: daemon(true)
        // Slow phones need several seconds here; giving up early would start a second service
        svc = bindUserServiceOnce(ctx, true, getServiceVersion(ctx), Math.max(timeoutMs, 5000L));
        if (svc != null) return svc;

        // Automatic fallback for HyperOS / restrictive OEMs that kill detached daemons: daemon(false)
        Log.w(TAG, "Primary daemon(true) bind timed out, retrying with daemon(false)");
        svc = bindUserServiceOnce(ctx, false, getServiceVersion(ctx), Math.min(timeoutMs, 3500L));
        if (svc != null) {
            // Both attempts share one Shizuku record and the fallback marked it as non-daemon, which would
            // end the service together with the app. Mark it as a daemon again.
            try {
                Shizuku.bindUserService(serviceArgs(ctx, true, getServiceVersion(ctx)), serviceConnection);
            } catch (Throwable ignored) {}
        }
        if (svc == null && isXiaomiDevice()) {
            xiaomiBindFailedFlag = true;
        }
        return svc;
    }

    private static Shizuku.UserServiceArgs serviceArgs(Context ctx, boolean daemon, int version) {
        return new Shizuku.UserServiceArgs(
                new ComponentName(ctx.getPackageName(), SecureCaptureService.class.getName()))
                .daemon(daemon)
                .debuggable(false)
                .processNameSuffix(daemon ? "secureshot_svc" : "secureshot_svc_nd")
                .version(version);
    }

    private ISecureCaptureService bindUserServiceOnce(Context ctx, boolean daemon, int version, long timeoutMs) {
        remoteService = null;
        bindLatch = new CountDownLatch(1);
        Shizuku.UserServiceArgs args = serviceArgs(ctx, daemon, version);
        try {
            Shizuku.bindUserService(args, serviceConnection);
            bindLatch.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } catch (Throwable t) {
            Log.e(TAG, "bindUserServiceOnce failed (daemon=" + daemon + ")", t);
        }
        return remoteService;
    }

    public void takeScreenshot(Context ctx, long delayMs, Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        ensureChannels(appCtx);
        captureExecutor.execute(() -> {
            boolean dockHidden = false;
            try {
                // Our own floating windows must not end up in the picture
                dockHidden = !isRecordingActive && HoverButtonManager.isShowing();
                if (dockHidden) HoverButtonManager.setTemporarilyHidden(appCtx, true);
                boolean cleared = OverlayHelper.removeBeforeCapture(appCtx) || dockHidden;
                ISecureCaptureService svc = prepareService(appCtx, cleared ? Math.max(delayMs, 90L) : delayMs);
                if (svc == null) return;

                boolean asJpeg = Prefs.isJpegFormat(appCtx);
                String ext = asJpeg ? ".jpg" : ".png";
                String mime = asJpeg ? "image/jpeg" : "image/png";
                String fileName = "ShizuShot_" + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new Date()) + ext;

                ContentResolver cr = appCtx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, mime);
                putMediaLocation(values, Prefs.getImageRelativePath(appCtx), fileName);

                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    toast(appCtx, loc(appCtx).getString(R.string.toast_create_file_err));
                    return;
                }

                int[] crop = computeSystemBarCrop(appCtx);
                java.util.concurrent.atomic.AtomicReference<Bitmap> earlyThumb = new java.util.concurrent.atomic.AtomicReference<>();
                String result;
                try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "rw")) {
                    if (pfd == null) {
                        cr.delete(uri, null, null);
                        toast(appCtx, loc(appCtx).getString(R.string.toast_open_file_err));
                        return;
                    }
                    result = svc.captureWithCallback(pfd, asJpeg, crop[0], crop[1], crop[2], crop[3],
                            new ICaptureCallback.Stub() {
                                @Override
                                public void onCaptured() {
                                    triggerFeedback(appCtx);
                                    OverlayHelper.showFlash(appCtx);
                                }

                                @Override
                                public void onThumbnail(Bitmap thumb) {
                                    earlyThumb.set(thumb);
                                }
                            });
                }

                if (result != null && result.startsWith("OK:")) {
                    explainBlockedCapture(appCtx, result);
                    markMediaReady(cr, uri);
                    notifyMediaChanged();

                    Bitmap thumb = earlyThumb.get();
                    if (thumb == null) thumb = decodeThumb(appCtx, uri, 512);
                    OverlayHelper.showPreviewCard(appCtx, uri, mime, thumb);
                    postSavedNotification(appCtx, uri, mime, thumb, false);
                } else {
                    Log.e(TAG, "takeScreenshot failed: " + result);
                    cr.delete(uri, null, null);
                    toast(appCtx, loc(appCtx).getString(R.string.toast_capture_failed, result));
                }
            } catch (Throwable t) {
                Log.e(TAG, "takeScreenshot error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_generic_err, t.getMessage()));
            } finally {
                if (dockHidden) HoverButtonManager.setTemporarilyHidden(appCtx, isRecordingActive);
                if (onDone != null) mainHandler.post(onDone);
            }
        });
    }

    public void takeScrollScreenshot(Context ctx, long delayMs, Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        if (activeScrollEngine != null) {
            activeScrollEngine.requestStop();
            if (onDone != null) mainHandler.post(onDone);
            return;
        }
        ensureChannels(appCtx);
        ioExecutor.execute(() -> {
            ScrollShotEngine engine = new ScrollShotEngine();
            activeScrollEngine = engine;
            File stitchedFile = null;
            try {
                HoverButtonManager.setTemporarilyHidden(appCtx, true);
                ISecureCaptureService svc = prepareService(appCtx, delayMs);
                if (svc == null) return;

                boolean asJpeg = Prefs.isJpegFormat(appCtx);
                int[] crop = computeSystemBarCrop(appCtx);

                OverlayHelper.showScrollProgress(appCtx, engine::requestStop);
                stitchedFile = engine.captureAndStitch(appCtx, svc, asJpeg, crop,
                        new ScrollShotEngine.ProgressListener() {
                            @Override
                            public void onBeforeFrameCapture() {
                                OverlayHelper.setScrollProgressVisible(false);
                            }

                            @Override
                            public void onAfterFrameCapture() {
                                if (!engine.isStopRequested()) {
                                    OverlayHelper.setScrollProgressVisible(true);
                                }
                            }
                        });
                OverlayHelper.dismissScrollProgress(appCtx);

                if (stitchedFile == null || !stitchedFile.exists() || stitchedFile.length() == 0) {
                    toast(appCtx, loc(appCtx).getString(R.string.toast_capture_failed, "scroll"));
                    return;
                }

                String ext = asJpeg ? ".jpg" : ".png";
                String mime = asJpeg ? "image/jpeg" : "image/png";
                String fileName = "ShizuShot_Scroll_" + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new Date()) + ext;

                ContentResolver cr = appCtx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, mime);
                putMediaLocation(values, Prefs.getImageRelativePath(appCtx), fileName);

                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    toast(appCtx, loc(appCtx).getString(R.string.toast_create_file_err));
                    return;
                }

                try (java.io.FileInputStream fis = new java.io.FileInputStream(stitchedFile);
                     java.io.OutputStream os = cr.openOutputStream(uri)) {
                    if (os == null) {
                        cr.delete(uri, null, null);
                        toast(appCtx, loc(appCtx).getString(R.string.toast_open_file_err));
                        return;
                    }
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = fis.read(buf)) != -1) {
                        os.write(buf, 0, n);
                    }
                    os.flush();
                }

                markMediaReady(cr, uri);
                notifyMediaChanged();
                triggerFeedback(appCtx);
                OverlayHelper.showFlash(appCtx);

                Bitmap thumb = decodeThumb(appCtx, uri, 512);
                OverlayHelper.showPreviewCard(appCtx, uri, mime, thumb);
                postSavedNotification(appCtx, uri, mime, thumb, false);
            } catch (Throwable t) {
                Log.e(TAG, "takeScrollScreenshot error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_generic_err, t.getMessage()));
            } finally {
                activeScrollEngine = null;
                OverlayHelper.dismissScrollProgress(appCtx);
                HoverButtonManager.setTemporarilyHidden(appCtx, false);
                if (stitchedFile != null) {
                    //noinspection ResultOfMethodCallIgnored
                    stitchedFile.delete();
                }
                if (onDone != null) mainHandler.post(onDone);
            }
        });
    }

    public void captureForPartial(Context ctx, long delayMs, boolean forRecording, Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        appContextRef = appCtx;
        ensureChannels(appCtx);
        captureExecutor.execute(() -> {
            boolean dockHidden = false;
            try {
                // Our own floating windows must not end up in the picture
                dockHidden = !isRecordingActive && HoverButtonManager.isShowing();
                if (dockHidden) HoverButtonManager.setTemporarilyHidden(appCtx, true);
                boolean cleared = OverlayHelper.removeBeforeCapture(appCtx) || dockHidden;
                ISecureCaptureService svc = prepareService(appCtx, cleared ? Math.max(delayMs, 90L) : delayMs);
                if (svc == null) return;

                File tmpFile = new File(appCtx.getCacheDir(), "partial_source.jpg");
                String result;
                try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(
                        tmpFile, ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_TRUNCATE | ParcelFileDescriptor.MODE_READ_WRITE)) {
                    result = svc.captureToFd(pfd, true, 0, 0, 0, 0);
                }
                if (result != null && result.startsWith("OK:")) {
                    explainBlockedCapture(appCtx, result);
                    Intent i = new Intent(appCtx, PartialCropActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    i.putExtra(PartialCropActivity.EXTRA_IMAGE_PATH, tmpFile.getAbsolutePath());
                    i.putExtra(PartialCropActivity.EXTRA_FOR_RECORDING, forRecording);
                    appCtx.startActivity(i);
                } else {
                    toast(appCtx, loc(appCtx).getString(R.string.toast_capture_failed, result));
                }
            } catch (Throwable t) {
                Log.e(TAG, "captureForPartial error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_generic_err, t.getMessage()));
            } finally {
                if (dockHidden) HoverButtonManager.setTemporarilyHidden(appCtx, isRecordingActive);
                if (onDone != null) mainHandler.post(onDone);
            }
        });
    }

    public void saveCroppedBitmap(Context ctx, Bitmap cropped, boolean transparentPng) {
        final Context appCtx = ctx.getApplicationContext();
        ensureChannels(appCtx);
        ioExecutor.execute(() -> {
            try {
                boolean usePng = transparentPng || !Prefs.isJpegFormat(appCtx);
                String ext = usePng ? ".png" : ".jpg";
                String mime = usePng ? "image/png" : "image/jpeg";
                String fileName = "ShizuShot_Area_" + new SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(new Date()) + ext;

                ContentResolver cr = appCtx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Images.Media.MIME_TYPE, mime);
                putMediaLocation(values, Prefs.getImageRelativePath(appCtx), fileName);

                Uri uri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return;
                try (OutputStream os = cr.openOutputStream(uri)) {
                    if (os != null) {
                        if (!cropped.compress(usePng ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, usePng ? 100 : 95, os)) {
                            cr.delete(uri, null, null);
                            throw new java.io.IOException("storage full?");
                        }
                        os.flush();
                    }
                }
                markMediaReady(cr, uri);
                notifyMediaChanged();

                triggerFeedback(appCtx);
                Bitmap thumb = decodeThumb(appCtx, uri, 512);
                OverlayHelper.showPreviewCard(appCtx, uri, mime, thumb);
                postSavedNotification(appCtx, uri, mime, thumb, false);
            } catch (Throwable t) {
                Log.e(TAG, "saveCroppedBitmap error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_save_err, t.getMessage()));
            } finally {
                if (!cropped.isRecycled()) cropped.recycle();
            }
        });
    }

    public IBinder obtainSilentProjectionToken(Context ctx) {
        try {
            if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                return null;
            }
            ISecureCaptureService svc = ensureBound(ctx.getApplicationContext(), 2500);
            if (svc == null) return null;
            return svc.createSilentProjection(android.os.Process.myUid(), ctx.getPackageName());
        } catch (Throwable t) {
            Log.w(TAG, "obtainSilentProjectionToken failed: " + t.getMessage());
            return null;
        }
    }

    public void startRecording(Context ctx, long delayMs, int cropL, int cropT, int cropR, int cropB,
                               MediaProjection projection, Runnable onStopped) {
        final Context appCtx = ctx.getApplicationContext();
        appContextRef = appCtx;
        ensureChannels(appCtx);
        ioExecutor.execute(() -> {
            try {
                if (isRecordingActive) {
                    if (projection != null) try { projection.stop(); } catch (Throwable ignored) {}
                    return;
                }
                ISecureCaptureService svc = prepareService(appCtx, delayMs);
                if (svc == null) {
                    if (projection != null) try { projection.stop(); } catch (Throwable ignored) {}
                    if (onStopped != null) mainHandler.post(onStopped);
                    return;
                }

                recoverInterruptedRecording(appCtx, svc);
                String fileName = "ShizuRec_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4";
                ContentResolver cr = appCtx.getContentResolver();
                ContentValues values = new ContentValues();
                values.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
                values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                putMediaLocation(values, Prefs.getVideoRelativePath(appCtx), fileName);

                Uri uri = cr.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) {
                    if (projection != null) try { projection.stop(); } catch (Throwable ignored) {}
                    toast(appCtx, loc(appCtx).getString(R.string.toast_create_file_err));
                    if (onStopped != null) mainHandler.post(onStopped);
                    return;
                }

                int fps = Prefs.getRecordFps(appCtx);
                int maxW = Prefs.getRecordMaxWidth(appCtx);
                int bitrate = Prefs.getRecordBitrateMbps(appCtx);
                boolean useHevc = Prefs.isUseHevc(appCtx);
                boolean recMic = Prefs.isRecordMic(appCtx);
                boolean recSys = Prefs.isRecordSysAudio(appCtx);
                boolean showTouches = Prefs.isShowTouches(appCtx);

                ParcelFileDescriptor audioReadFd = audioStreamer.start(appCtx, projection, recSys, recMic);

                String res;
                try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "rw")) {
                    if (pfd == null) {
                        audioStreamer.stop();
                        cr.delete(uri, null, null);
                        toast(appCtx, loc(appCtx).getString(R.string.toast_open_file_err));
                        if (onStopped != null) mainHandler.post(onStopped);
                        return;
                    }
                    res = svc.startRecording(pfd, audioReadFd, fps, maxW, bitrate, useHevc, showTouches,
                            cropL, cropT, cropR, cropB, clientToken);
                } finally {
                    if (audioReadFd != null) {
                        try { audioReadFd.close(); } catch (Throwable ignored) {}
                    }
                }

                if (res != null && res.startsWith("OK:")) {
                    currentVideoUri = uri;
                    recoveryChecked = true;
                    Prefs.setPendingVideo(appCtx, uri.toString());
                    isRecordingActive = true;
                    micActive = recMic && audioStreamer.hasMicrophone();
                    sysAudioActive = recSys && audioStreamer.hasSystemAudio();
                    audioStreamer.setOnSystemAudioLost(() -> {
                        sysAudioActive = false;
                        toast(appCtx, loc(appCtx).getString(R.string.toast_sys_audio_stopped));
                    });
                    recordingShownSince = System.currentTimeMillis();
                    HoverButtonManager.setTemporarilyHidden(appCtx, true);
                    vibrateClick(appCtx);
                    refreshTiles(appCtx);

                    OverlayHelper.showLiveAlertRecording(appCtx, micActive, sysAudioActive, new OverlayHelper.RecordingCallbacks() {
                        @Override public void onPauseToggle() { togglePause(); }
                        @Override public void onStop() { CaptureForegroundService.requestStopRecording(appCtx); }
                        @Override public void onMicToggle() { toggleMicMute(); }
                        @Override public void onSysAudioToggle() { toggleSysAudioMute(); }
                    });
                    startTimerTicker();
                } else {
                    audioStreamer.stop();
                    cr.delete(uri, null, null);
                    toast(appCtx, res != null && res.endsWith("lowspace") ? loc(appCtx).getString(R.string.toast_low_space)
                            : loc(appCtx).getString(R.string.toast_record_failed, res));
                    if (onStopped != null) mainHandler.post(onStopped);
                }
            } catch (Throwable t) {
                audioStreamer.stop();
                Log.e(TAG, "startRecording error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_record_failed, t.getMessage()));
                if (onStopped != null) mainHandler.post(onStopped);
            }
        });
    }

    public void togglePause() {
        timerExecutor.execute(() -> {
            try {
                ISecureCaptureService svc = remoteService;
                if (svc != null && isRecordingActive) {
                    boolean next = !svc.isPaused();
                    audioStreamer.setPaused(next);
                    svc.setPaused(next);
                    OverlayHelper.updateLiveAlertState(svc.getElapsedMs(), next, micActive, sysAudioActive);
                }
            } catch (Throwable ignored) {}
        });
    }

    public void toggleMicMute() {
        timerExecutor.execute(() -> {
            try {
                ISecureCaptureService svc = remoteService;
                if (svc != null && isRecordingActive && audioStreamer.hasMicrophone()) {
                    micActive = !micActive;
                    audioStreamer.setMicMuted(!micActive);
                    OverlayHelper.updateLiveAlertState(svc.getElapsedMs(), svc.isPaused(), micActive, sysAudioActive);
                }
            } catch (Throwable ignored) {}
        });
    }

    public void toggleSysAudioMute() {
        timerExecutor.execute(() -> {
            try {
                ISecureCaptureService svc = remoteService;
                if (svc != null && isRecordingActive && audioStreamer.hasSystemAudio()) {
                    sysAudioActive = !sysAudioActive;
                    audioStreamer.setSysMuted(!sysAudioActive);
                    OverlayHelper.updateLiveAlertState(svc.getElapsedMs(), svc.isPaused(), micActive, sysAudioActive);
                }
            } catch (Throwable ignored) {}
        });
    }

    public void stopRecording(Context ctx, Runnable onDone) {
        final Context appCtx = ctx.getApplicationContext();
        stopTimerTicker();
        OverlayHelper.hideAllRecordingOverlays(appCtx);
        stopExecutor.execute(() -> {
            Uri uri = currentVideoUri;
            currentVideoUri = null;
            isRecordingActive = false;
            HoverButtonManager.setTemporarilyHidden(appCtx, false);
            refreshTiles(appCtx);
            try {
                // Stop audio pipe FIRST so SecureCaptureService reads EOF & flushes AAC EOS cleanly!
                audioStreamer.stop();
                ISecureCaptureService svc = remoteService;
                String res = svc != null ? svc.stopRecording() : "ERR:not bound";
                if (uri != null) {
                    ContentResolver cr = appCtx.getContentResolver();
                    if (res != null && res.startsWith("OK:")) {
                        long fileSize = queryMediaSize(cr, uri);
                        if (fileSize <= 0L) {
                            cr.delete(uri, null, null);
                            toast(appCtx, loc(appCtx).getString(R.string.toast_record_stop_failed, "empty video file"));
                        } else {
                            if (res.endsWith("lowspace")) toast(appCtx, loc(appCtx).getString(R.string.toast_low_space));
                            markMediaReady(cr, uri);
                            triggerMediaScanner(appCtx, cr, uri, "video/mp4");
                            notifyMediaChanged();

                            vibrateClick(appCtx);
                            OverlayHelper.showSavedBanner(appCtx, uri);
                            Bitmap thumb = extractVideoThumb(appCtx, uri);
                            postSavedNotification(appCtx, uri, "video/mp4", thumb, true);
                        }
                    } else {
                        cr.delete(uri, null, null);
                        toast(appCtx, loc(appCtx).getString(R.string.toast_record_stop_failed, res));
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "stopRecording error", t);
                toast(appCtx, loc(appCtx).getString(R.string.toast_generic_err, t.getMessage()));
            } finally {
                if (uri != null && uri.toString().equals(Prefs.getPendingVideo(appCtx))) Prefs.setPendingVideo(appCtx, "");
                if (onDone != null) mainHandler.post(onDone);
            }
        });
    }

    /** A process that was just woken by a gesture receives the Shizuku binder a moment later. */
    static boolean waitForShizuku(long timeoutMs) {
        long deadline = android.os.SystemClock.elapsedRealtime() + timeoutMs;
        while (!Shizuku.pingBinder()) {
            if (android.os.SystemClock.elapsedRealtime() >= deadline) return false;
            try { Thread.sleep(50); } catch (InterruptedException ignored) { return false; }
        }
        return true;
    }

    private ISecureCaptureService prepareService(Context appCtx, long delayMs) {
        delayMs = Math.max(0L, Math.min(10_000L, delayMs));
        if (!waitForShizuku(2500L)) {
            toast(appCtx, loc(appCtx).getString(R.string.toast_shizuku_inactive));
            return null;
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            toast(appCtx, loc(appCtx).getString(R.string.toast_shizuku_perm_needed));
            return null;
        }
        long startMs = System.currentTimeMillis();
        ISecureCaptureService svc = ensureBound(appCtx, 4000);
        if (svc == null) {
            toast(appCtx, loc(appCtx).getString(R.string.toast_shizuku_bind_failed));
            return null;
        }
        long remaining = delayMs - (System.currentTimeMillis() - startMs);
        if (remaining > 0) {
            try { Thread.sleep(remaining); } catch (InterruptedException ignored) {}
        }
        return svc;
    }

    static void putMediaLocation(ContentValues values, String relPath, String fileName) {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, relPath);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        } else {
            File dir = new File(android.os.Environment.getExternalStorageDirectory(), relPath);
            if (!dir.exists()) dir.mkdirs();
            values.put(MediaStore.MediaColumns.DATA, new File(dir, fileName).getAbsolutePath());
        }
    }

    static void markMediaReady(ContentResolver cr, Uri uri) {
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        }
    }

    private static long queryMediaSize(ContentResolver cr, Uri uri) {
        try (ParcelFileDescriptor pfd = cr.openFileDescriptor(uri, "r")) {
            if (pfd != null) {
                long sz = pfd.getStatSize();
                if (sz >= 0L) return sz;
            }
        } catch (Throwable ignored) {}
        return 1L; // assume valid if stat unavailable
    }

    private static void triggerMediaScanner(Context appCtx, ContentResolver cr, Uri uri, String mime) {
        try (android.database.Cursor c = cr.query(uri, new String[]{MediaStore.MediaColumns.DATA}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                String path = c.getString(0);
                if (path != null && !path.isEmpty()) {
                    android.media.MediaScannerConnection.scanFile(appCtx, new String[]{path}, new String[]{mime}, null);
                }
            }
        } catch (Throwable ignored) {}
    }

    private int[] computeSystemBarCrop(Context ctx) {
        if (!Prefs.isHideSystemBars(ctx) || android.os.Build.VERSION.SDK_INT < 30) {
            return new int[]{0, 0, 0, 0};
        }
        try {
            WindowManager wm = ctx.getSystemService(WindowManager.class);
            if (wm != null) {
                WindowMetrics metrics = wm.getCurrentWindowMetrics();
                Insets bars = metrics.getWindowInsets().getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
                int w = metrics.getBounds().width();
                int h = metrics.getBounds().height();
                if (w > 0 && h > (bars.top + bars.bottom + 100)) {
                    return new int[]{bars.left, bars.top, w - bars.right, h - bars.bottom};
                }
            }
        } catch (Throwable ignored) {}
        return new int[]{0, 0, 0, 0};
    }

    private void startTimerTicker() {
        stopTimerTicker();
        timerFuture = timerExecutor.scheduleAtFixedRate(() -> {
            if (!isRecordingActive) return;
            try {
                ISecureCaptureService svc = remoteService;
                if (svc != null && svc.isRecording()) {
                    OverlayHelper.updateLiveAlertState(svc.getElapsedMs(), svc.isPaused(), micActive, sysAudioActive);
                } else if (svc != null && appContextRef != null) {
                    // The recorder stopped by itself: finish normally so the file is saved
                    CaptureForegroundService.requestStopRecording(appContextRef);
                }
            } catch (Throwable ignored) {}
        }, 500, 1000, TimeUnit.MILLISECONDS);
    }

    private void stopTimerTicker() {
        ScheduledFuture<?> f = timerFuture;
        timerFuture = null;
        if (f != null) f.cancel(false);
    }

    public Notification buildOngoingNotification(Context ctx, boolean recording) {
        ensureChannels(ctx);
        Context lCtx = loc(ctx);
        if (recording && android.os.Build.VERSION.SDK_INT >= 36) {
            try {
                Notification.Builder nb = new Notification.Builder(ctx, CHANNEL_ONGOING)
                        .setSmallIcon(R.drawable.ic_qs_record)
                        .setContentTitle(lCtx.getString(R.string.notif_recording_title))
                        .setContentText(lCtx.getString(R.string.notif_tap_controls))
                        .setOngoing(true)
                        .setUsesChronometer(true)
                        .setWhen(isRecordingActive ? recordingShownSince : System.currentTimeMillis())
                        .setColor(0xFFF54E3B)
                        .setColorized(true);

                Intent expandIntent = new Intent(ctx, NotificationActionReceiver.class);
                expandIntent.setAction(NotificationActionReceiver.ACTION_EXPAND_CONTROLS);
                PendingIntent expandPi = PendingIntent.getBroadcast(
                        ctx, 11, expandIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                nb.setContentIntent(expandPi);

                Intent stopIntent = new Intent(ctx, NotificationActionReceiver.class);
                stopIntent.setAction(NotificationActionReceiver.ACTION_STOP_RECORD);
                PendingIntent stopPi = PendingIntent.getBroadcast(
                        ctx, 10, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
                nb.addAction(new Notification.Action.Builder(null, lCtx.getString(R.string.card_record_stop), stopPi).build());

                // Android 16/17 Native Live Update / Dynamic Island promotion around camera cutout
                nb.setShortCriticalText("REC");
                nb.getClass().getMethod("setRequestPromotedOngoing", boolean.class).invoke(nb, true);
                return nb.build();
            } catch (Throwable ignored) {}
        }

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_ONGOING)
                .setSmallIcon(recording ? R.drawable.ic_qs_record : R.drawable.ic_qs_shot)
                .setContentTitle(recording ? lCtx.getString(R.string.notif_recording_title_dots) : lCtx.getString(R.string.notif_capturing_title))
                .setContentText(recording ? lCtx.getString(R.string.notif_tap_controls) : "ShizuShot · Shizuku")
                .setOngoing(true)
                .setSilent(true);

        if (recording) {
            if (isRecordingActive) b.setWhen(recordingShownSince);
            b.setUsesChronometer(true).setColor(0xFFF54E3B);
            Intent expandIntent = new Intent(ctx, NotificationActionReceiver.class);
            expandIntent.setAction(NotificationActionReceiver.ACTION_EXPAND_CONTROLS);
            PendingIntent expandPi = PendingIntent.getBroadcast(
                    ctx, 11, expandIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.setContentIntent(expandPi);

            Intent stopIntent = new Intent(ctx, NotificationActionReceiver.class);
            stopIntent.setAction(NotificationActionReceiver.ACTION_STOP_RECORD);
            PendingIntent stopPi = PendingIntent.getBroadcast(
                    ctx, 10, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            b.addAction(0, lCtx.getString(R.string.card_record_stop), stopPi);
        }
        return b.build();
    }

    public static final int REQUEST_DELETE = 4401;

    /** Lets Android ask the user about files this install does not own. False when that is not possible. */
    public static boolean askSystemToDelete(android.app.Activity activity, java.util.List<Uri> uris) {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        try {
            PendingIntent pi = MediaStore.createDeleteRequest(activity.getContentResolver(), uris);
            activity.startIntentSenderForResult(pi.getIntentSender(), REQUEST_DELETE, null, 0, 0, 0);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Delete request failed: " + t.getMessage());
            return false;
        }
    }

    /** Fingers on the screen now, most seen, touch reports. Null while the service is not connected. */
    public int[] readTouchStats(boolean reset) {
        try {
            ISecureCaptureService svc = remoteService;
            return svc != null ? svc.getTouchStats(reset) : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** Deletes a capture together with its notification. Every delete button must use this. */
    public static boolean deleteMedia(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return false;
        int rows = 0;
        try {
            rows = ctx.getContentResolver().delete(uri, null, null);
        } catch (Throwable t) {
            Log.w(TAG, "Delete failed: " + t.getMessage());
        }
        if (rows > 0) {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(uri.toString(), NOTIF_ID_SAVED);
        }
        return rows > 0;
    }

    private static boolean mediaExists(Context ctx, Uri uri) {
        try (ParcelFileDescriptor pfd = ctx.getContentResolver().openFileDescriptor(uri, "r")) {
            return pfd != null;
        } catch (Throwable t) {
            return false;
        }
    }

    private void postSavedNotification(Context ctx, Uri uri, String mime, Bitmap thumb, boolean isVideo) {
        Context lCtx = loc(ctx);
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (nm == null) return;
        if (!mediaExists(ctx, uri)) return; // deleted from the preview in the meantime
        int notifId = (int) (System.currentTimeMillis() & 0x7FFFFFFF);

        Intent viewIntent = new Intent(Intent.ACTION_VIEW);
        viewIntent.setDataAndType(uri, mime);
        viewIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PendingIntent viewPi = PendingIntent.getActivity(
                ctx, notifId, viewIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType(mime);
        shareIntent.putExtra(Intent.EXTRA_STREAM, uri);
        shareIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        PendingIntent sharePi = PendingIntent.getActivity(
                ctx, notifId + 1, Intent.createChooser(shareIntent, lCtx.getString(R.string.action_share)),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent delIntent = new Intent(ctx, NotificationActionReceiver.class);
        delIntent.setAction(NotificationActionReceiver.ACTION_DELETE);
        delIntent.putExtra(NotificationActionReceiver.EXTRA_URI, uri.toString());
        PendingIntent delPi = PendingIntent.getBroadcast(
                ctx, notifId + 2, delIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CHANNEL_RESULTS)
                .setSmallIcon(isVideo ? R.drawable.ic_qs_record : R.drawable.ic_qs_shot)
                .setContentTitle(isVideo ? lCtx.getString(R.string.banner_saved_photos) : lCtx.getString(R.string.notif_shot_saved))
                .setContentText(isVideo ? lCtx.getString(R.string.banner_tap_to_view) : lCtx.getString(R.string.notif_saved_in)
                        .replace("Pictures/Screenshots", Prefs.getImageRelativePath(ctx)))
                .setContentIntent(viewPi)
                .setAutoCancel(true)
                .addAction(0, lCtx.getString(R.string.action_share), sharePi)
                .addAction(0, lCtx.getString(R.string.action_delete), delPi);

        if (thumb != null) {
            b.setLargeIcon(thumb);
            b.setStyle(new NotificationCompat.BigPictureStyle().bigPicture(thumb).bigLargeIcon((Bitmap) null));
        }

        try {
            nm.notify(uri.toString(), NOTIF_ID_SAVED, b.build());
        } catch (SecurityException ignored) {}
    }

    private static volatile boolean captureLimitShown = false;

    /** Tells the user why protected apps come out black, instead of leaving them with a black image. */
    private void explainBlockedCapture(Context ctx, String result) {
        try {
            Context lCtx = loc(ctx);
            String title;
            String msg;
            int sdk = android.os.Build.VERSION.SDK_INT;
            if (result.endsWith(":hyperos_opt") && isXiaomiDevice()) {
                xiaomiBindFailedFlag = true; // MainActivity then opens the full guide
                title = lCtx.getString(R.string.hyperos_help_title);
                msg = lCtx.getString(R.string.hyperos_help_msg);
            } else if (sdk >= 31 && sdk <= 33 && Shizuku.getUid() != 0 && !Prefs.isRootNoticeShown(ctx)) {
                Prefs.setRootNoticeShown(ctx);
                title = "ShizuShot";
                msg = lCtx.getString(R.string.notice_android12_root);
            } else {
                return;
            }
            if (captureLimitShown) return;
            captureLimitShown = true;
            Intent open = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(
                    ctx, 12, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return;
            nm.notify(2002, new NotificationCompat.Builder(ctx, CHANNEL_RESULTS)
                    .setSmallIcon(R.drawable.ic_qs_shot)
                    .setContentTitle(title)
                    .setContentText(msg)
                    .setStyle(new NotificationCompat.BigTextStyle().bigText(msg))
                    .setContentIntent(pi)
                    .setAutoCancel(true)
                    .build());
        } catch (Throwable t) {
            Log.w(TAG, "Capture notice failed: " + t.getMessage());
        }
    }

    private static Bitmap decodeThumb(Context ctx, Uri uri, int maxDim) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(is, null, opts);
            }
            int sample = 1;
            while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) {
                sample *= 2;
            }
            BitmapFactory.Options opts2 = new BitmapFactory.Options();
            opts2.inSampleSize = sample;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(is, null, opts2);
            }
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Bitmap extractVideoThumb(Context ctx, Uri uri) {
        MediaMetadataRetriever mmr = new MediaMetadataRetriever();
        try {
            mmr.setDataSource(ctx, uri);
            return mmr.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
        } catch (Throwable ignored) {
            return null;
        } finally {
            try { mmr.release(); } catch (Throwable ignored) {}
        }
    }

    private static void triggerFeedback(Context ctx) {
        vibrateClick(ctx);
        if (Prefs.isShutterSoundEnabled(ctx)) {
            try {
                MediaActionSound sound = new MediaActionSound();
                sound.play(MediaActionSound.SHUTTER_CLICK);
            } catch (Throwable ignored) {}
        }
    }

    private static void vibrateClick(Context ctx) {
        if (!Prefs.isHapticEnabled(ctx)) return;
        try {
            Vibrator v = ctx.getSystemService(Vibrator.class);
            if (v != null && v.hasVibrator()) {
                VibrationEffect effect = (android.os.Build.VERSION.SDK_INT >= 29)
                        ? VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                        : VibrationEffect.createOneShot(25, VibrationEffect.DEFAULT_AMPLITUDE);
                v.vibrate(effect);
            }
        } catch (Throwable ignored) {}
    }

    public static void refreshTiles(Context ctx) {
        try {
            TileService.requestListeningState(ctx, new ComponentName(ctx, SecureRecordTileService.class));
            TileService.requestListeningState(ctx, new ComponentName(ctx, SecureShotTileService.class));
            TileService.requestListeningState(ctx, new ComponentName(ctx, PartialShotTileService.class));
            TileService.requestListeningState(ctx, new ComponentName(ctx, AreaRecordTileService.class));
        } catch (Throwable ignored) {}
    }

    private void toast(Context ctx, String msg) {
        mainHandler.post(() -> Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show());
    }
}

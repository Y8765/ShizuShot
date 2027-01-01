package com.secureshot.shizuku;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;

import java.io.BufferedReader;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicBoolean;

public class SecureCaptureService extends ISecureCaptureService.Stub {
    private static final String TAG = "SecureCaptureSvc";

    private final AtomicBoolean recording = new AtomicBoolean(false);
    private final AtomicBoolean paused = new AtomicBoolean(false);

    private Thread recordThread;
    private volatile Thread activeRecordThread;
    private volatile java.util.concurrent.CountDownLatch firstFrameLatch;
    private volatile String lastRecordError = null;
    private volatile int recordedFrames = 0;
    private volatile boolean stoppedForSpace = false;
    private static final long MIN_FREE_BYTES = 200L * 1024 * 1024; // a full disk would lose the whole file
    private volatile long activeElapsedMs = 0L;

    // Pause PTS drift compensation (microseconds)
    private volatile long pauseStartedUs = 0L;
    private volatile long accumulatedPauseUs = 0L;

    private IBinder linkedClient;
    private IBinder.DeathRecipient deathRecipient;

    // Multi-gesture detector via /dev/input (UID 2000 group input, 0% CPU when idle)
    // 0=Off, 1=3F Down, 2=3F Right, 3=3F Left, 4=3F Up, 5=3F Long-Press, 6=4F Down, 7=Custom
    private final AtomicBoolean gestureEnabled = new AtomicBoolean(false);
    private volatile int activeGestureType = 0;
    private volatile int activeGestureType2 = 0;
    private volatile int[] gestureModes = new int[2]; // types that are really active, by slot
    private volatile int activeGestureAction = 1;
    private volatile int activeGestureAction2 = 3;
    private volatile String wakeAppPackage = "com.shizushot.app";
    private volatile String wakeDaemonToken = "";
    private volatile int customGestureFingers = 3;
    private volatile float[] customGesturePattern = null;
    private volatile IGestureCallback gestureCallback;
    private volatile IGestureCallback gestureCallback2;
    // One supervisor thread owns the getevent readers and restarts them whenever they die.
    private final Object detectorLock = new Object();
    private Thread detectorThread;
    private volatile int detectorRestarts = 0;
    private volatile int detectorGeneration = 0;
    private volatile String lastDispatchResult = "none";
    private volatile long touchReports = 0L;
    private volatile int maxFingersSeen = 0;
    private volatile int fingersNow = 0;
    private final java.util.concurrent.ExecutorService dispatchExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private final java.util.List<Process> gestureProcesses = new java.util.concurrent.CopyOnWriteArrayList<>();
    private volatile long lastGlobalTriggerMs = 0L;
    private volatile String lastGestureStatus = "idle";
    private volatile String lastGestureDevice = "none";
    private volatile String lastGestureError = "";
    private final boolean[] liveTouchActive = new boolean[10];
    private final float[] liveTouchNormX = new float[10];
    private final float[] liveTouchNormY = new float[10];
    private volatile boolean touchTrackingForRecording = false;
    private final Paint touchShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint touchFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint touchRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float lastTouchPaintRadius = -1f;
    private static volatile Object cachedWmForRotation;
    private static volatile Method cachedRotationMethod;
    private static volatile int cachedRotationMethodArgs = -1; // 0 = no-arg, 1 = (int displayId)
    private final java.util.concurrent.ScheduledExecutorService holdTimer =
            java.util.concurrent.Executors.newSingleThreadScheduledExecutor();

    public SecureCaptureService() {
        Thread slowStart = new Thread(SecureCaptureService::restoreShowTouches, "RestoreTouches");
        touchShadowPaint.setStyle(Paint.Style.STROKE);
        touchShadowPaint.setColor(0x4D000000);
        touchFillPaint.setStyle(Paint.Style.FILL);
        touchFillPaint.setColor(0xB8FFFFFF);
        touchRingPaint.setStyle(Paint.Style.STROKE);
        touchRingPaint.setColor(0xF2FFFFFF);
        slowStart.start();
    }

    private interface CaptureStrategy {
        RawCapture capture() throws Exception;
    }

    private volatile CaptureStrategy cachedStrategy;
    private volatile String lastCaptureStrategy = "none";
    private volatile String lastCaptureResult = "none";
    private volatile String lastCaptureTrace = "";
    private volatile String lastShotTiming = "none";

    @Override
    public void destroy() {
        setGestureMode(0, null);
        setGestureMode2(0, null);
        stopRecording();
        System.exit(0);
    }

    @Override
    public synchronized void setCustomGesturePattern(int fingers, String pointsCsv) {
        customGestureFingers = Math.max(1, Math.min(4, fingers));
        customGesturePattern = GestureShapeUtil.deserialize(pointsCsv);
        Log.i(TAG, "Updated custom gesture pattern: fingers=" + customGestureFingers + " valid=" + (customGesturePattern != null));
    }

    @Override
    public synchronized void configureWakeTarget(String appPackage, String daemonToken, int action1, int action2) {
        if (appPackage != null && !appPackage.isEmpty()) wakeAppPackage = appPackage;
        if (daemonToken != null) wakeDaemonToken = daemonToken;
        activeGestureAction = action1;
        activeGestureAction2 = action2;
    }

    private void dispatchGestureTrigger(int action, IGestureCallback cb) {
        if (action <= 0) return;
        final long triggeredAt = SystemClock.elapsedRealtime();
        // Never block the getevent reader on the app process or on `am start`.
        dispatchExecutor.execute(() -> deliverGesture(action, cb, triggeredAt));
    }

    private void deliverGesture(int action, IGestureCallback cb, long triggeredAt) {
        if (SystemClock.elapsedRealtime() - triggeredAt > 2000L) {
            lastDispatchResult = "dropped stale action=" + action;
            return;
        }
        final String pkg = wakeAppPackage;
        final String tok = wakeDaemonToken;
        String error = "no wake target";
        if (pkg != null && !pkg.isEmpty() && tok != null && !tok.isEmpty()) {
            // Go through the system first. Calling straight into a background app that Android has
            // frozen blocks for about a second and gets the app killed.
            String serviceAction = null;
            if (action == 1) serviceAction = "ACTION_SCREENSHOT";
            else if (action == 5) serviceAction = "ACTION_SCROLL_SHOT";
            else if (action == 3 && recording.get()) serviceAction = "ACTION_STOP_RECORD";
            else if (action == 2 && !CaptureController.blocksBackgroundActivities()) serviceAction = "ACTION_PARTIAL_SCREENSHOT";
            else if (action == 4 && !CaptureController.blocksBackgroundActivities()) serviceAction = "ACTION_PARTIAL_RECORD_PICKER";
            if (serviceAction != null) {
                error = runAm("start-foreground-service",
                        "-n", pkg + "/com.secureshot.shizuku.CaptureForegroundService",
                        "-a", "com.secureshot.shizuku." + serviceAction,
                        "--es", "daemon_token", tok,
                        "--el", "delay_ms", "50");
            }
            if (serviceAction == null || !error.isEmpty()) {
                error = runAm("start",
                        "-n", pkg + "/com.secureshot.shizuku.GestureTriggerActivity",
                        "--ei", "action", String.valueOf(action),
                        "--es", "daemon_token", tok,
                        "--activity-no-animation",
                        "--activity-exclude-from-recents");
            }
            if (error.isEmpty()) {
                lastDispatchResult = "action=" + action + " delivered in " + (SystemClock.elapsedRealtime() - triggeredAt) + " ms";
                return;
            }
            Log.w(TAG, "Gesture wake failed: " + error);
        }
        try {
            if (cb != null && cb.asBinder().pingBinder() && cb.onGestureAction(action)) {
                lastDispatchResult = "action=" + action + " delivered by binder (" + error + ")";
                return;
            }
        } catch (Throwable t) {
            error += ", binder: " + t.getMessage();
        }
        lastDispatchResult = "action=" + action + " failed: " + error;
    }

    /** Runs `am`. Returns "" on success or a short reason (am often exits 0 while printing an error). */
    private static String runAm(String... args) {
        Process p = null;
        try {
            java.util.List<String> cmd = new java.util.ArrayList<>();
            cmd.add("am");
            cmd.addAll(java.util.Arrays.asList(args));
            p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String error = "";
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String l = line.toLowerCase(java.util.Locale.US);
                    if (error.isEmpty() && (l.startsWith("error") || l.contains("exception"))) error = line.trim();
                }
            }
            if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) return "timeout";
            return !error.isEmpty() ? error : (p.exitValue() == 0 ? "" : "exit " + p.exitValue());
        } catch (Throwable t) {
            return String.valueOf(t.getMessage());
        } finally {
            if (p != null) { try { p.destroy(); } catch (Throwable ignored) {} }
        }
    }

    @Override
    public synchronized void setGestureMode(int gestureType, IGestureCallback callback) {
        gestureCallback = callback;
        activeGestureType = gestureType;
        syncGestureLoopState();
    }

    @Override
    public synchronized void setGestureMode2(int gestureType2, IGestureCallback callback2) {
        gestureCallback2 = callback2;
        activeGestureType2 = gestureType2;
        syncGestureLoopState();
    }

    private void syncGestureLoopState() {
        int[] m = {
                gestureCallback != null ? activeGestureType : 0,
                gestureCallback2 != null ? activeGestureType2 : 0
        };
        gestureModes = m;
        boolean anyActive = m[0] > 0 || m[1] > 0;
        gestureEnabled.set(anyActive);
        if (anyActive) {
            ensureDetectorRunning();
        } else if (!touchTrackingForRecording) {
            stopAllGestureProcesses();
        }
    }

    private boolean wantsDetector() {
        return gestureEnabled.get() || touchTrackingForRecording || touchTestActive();
    }

    private volatile long touchTestUntilMs = 0L;

    private boolean touchTestActive() {
        return SystemClock.elapsedRealtime() < touchTestUntilMs;
    }

    private synchronized void stopDetectorIfUnused() {
        if (!wantsDetector()) stopAllGestureProcesses();
    }

    private void ensureDetectorRunning() {
        synchronized (detectorLock) {
            if (detectorThread != null && detectorThread.isAlive()) {
                detectorLock.notifyAll(); // skip any remaining restart backoff
                return;
            }
            detectorThread = new Thread(this::superviseDetectors, "SecureGestureSupervisor");
            detectorThread.start();
        }
    }

    /** Keeps getevent alive for as long as gestures (or touch indicators) are wanted. */
    private void superviseDetectors() {
        long backoffMs = 500L;
        // Readers of a previous service that was killed are adopted by init (parent 1) and, on touch
        // nodes that never report anything, would stay alive until reboot.
        try {
            Runtime.getRuntime().exec(new String[]{"pkill", "-P", "1", "-x", "getevent"})
                    .waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable ignored) {}
        while (true) {
            synchronized (detectorLock) {
                if (!wantsDetector()) {
                    detectorThread = null;
                    return;
                }
            }
            long startedAt = SystemClock.elapsedRealtime();
            int generation = detectorGeneration;
            try {
                launchGestureDetectors();
            } catch (Throwable t) {
                lastGestureError = "detector crashed: " + t.getMessage();
            }
            backoffMs = nextBackoff(backoffMs, SystemClock.elapsedRealtime() - startedAt);
            synchronized (detectorLock) {
                if (!wantsDetector()) {
                    detectorThread = null;
                    return;
                }
                if (generation != detectorGeneration) continue; // stopped on purpose, start again at once
                detectorRestarts++;
                try { detectorLock.wait(backoffMs); } catch (InterruptedException ignored) {}
            }
        }
    }

    private static long nextBackoff(long currentMs, long ranForMs) {
        return ranForMs > 30_000L ? 500L : Math.min(currentMs * 2L, 30_000L);
    }

    private volatile String lastMatchedGestureKeys = "";

    @Override
    public boolean injectScrollSwipe(int x, int yStart, int yEnd, int durationMs) {
        Process p = null;
        try {
            int dur = Math.max(150, Math.min(1200, durationMs));
            p = Runtime.getRuntime().exec(new String[]{
                    "input", "swipe",
                    String.valueOf(x),
                    String.valueOf(yStart),
                    String.valueOf(x),
                    String.valueOf(yEnd),
                    String.valueOf(dur)
            });
            boolean ok = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
            return ok && p.exitValue() == 0;
        } catch (Throwable ignored) {
            return false;
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    @Override
    public String getSystemGestureConflicts() {
        java.util.Set<String> conflicts = new java.util.LinkedHashSet<>();
        java.util.List<String> matchedKeys = new java.util.ArrayList<>();
        boolean[] oplusExplicitDisabled = new boolean[6]; // [1]=down, [4]=up, [5]=longPress
        try {
            // Fast 3-pass scan of system, secure & global settings across all OEMs
            for (String ns : new String[]{"system", "secure", "global"}) {
                scanSettingsNamespace(ns, conflicts, matchedKeys, oplusExplicitDisabled);
            }
            // On OnePlus / OPPO / Realme (OxygenOS / ColorOS), 3-Finger Down (full screenshot)
            // and 3-Finger Long Press (partial screenshot, Android 12+) are ON by default and often
            // absent from Settings until toggled off explicitly.
            String mfg = android.os.Build.MANUFACTURER == null
                    ? "" : android.os.Build.MANUFACTURER.toLowerCase(java.util.Locale.US);
            if (mfg.contains("oneplus") || mfg.contains("oppo") || mfg.contains("realme")) {
                if (!oplusExplicitDisabled[1]) conflicts.add("1");
                if (android.os.Build.VERSION.SDK_INT >= 31 && !oplusExplicitDisabled[5]) {
                    conflicts.add("5");
                }
            }
        } catch (Throwable ignored) {}
        lastMatchedGestureKeys = android.text.TextUtils.join(", ", matchedKeys);
        return android.text.TextUtils.join(",", conflicts);
    }

    private static void scanSettingsNamespace(String ns, java.util.Set<String> conflicts,
                                              java.util.List<String> matchedKeys,
                                              boolean[] oplusExplicitDisabled) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"settings", "list", ns});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    String k = line.substring(0, eq).trim();
                    String v = line.substring(eq + 1).trim();
                    String kl = k.toLowerCase(java.util.Locale.US);
                    if (!kl.contains("three_finger") && !kl.contains("3finger")
                            && !kl.contains("three_gesture") && !kl.contains("plength")
                            && !kl.contains("smart_screenshot") && !kl.contains("screenshot_gesture")
                            && !(kl.contains("gesture") && kl.contains("screenshot"))
                            && !(kl.contains("gesture") && kl.contains("split_screen"))) {
                        continue;
                    }
                    if (matchedKeys.size() < 16) {
                        matchedKeys.add(ns + ":" + k + "=" + v);
                    }
                    // Ignore non-gesture helper flags (e.g. game anti-mistouch)
                    if (kl.contains("prevent") || kl.contains("mistouch") || kl.contains("guide")) {
                        continue;
                    }
                    String vl = v.toLowerCase(java.util.Locale.US);
                    boolean disabled = "0".equals(vl) || "false".equals(vl) || "none".equals(vl);
                    boolean enabled = "1".equals(vl) || "true".equals(vl)
                            || vl.contains("screen_shot") || vl.contains("screenshot")
                            || vl.contains("partial") || vl.contains("split");

                    if (kl.contains("horizontal_ltr") || vl.contains("split_ltr")) {
                        if (!disabled && enabled) conflicts.add("2"); // 3-Finger Swipe Right
                    } else if (kl.contains("horizontal_rtl") || vl.contains("split_rtl")) {
                        if (!disabled && enabled) conflicts.add("3"); // 3-Finger Swipe Left
                    } else if (kl.contains("partial") || kl.contains("long") || kl.contains("hold")
                            || kl.contains("plength") || vl.contains("partial")) {
                        if (disabled) oplusExplicitDisabled[5] = true;
                        else if (enabled) conflicts.add("5"); // 3-Finger Long Press
                    } else if (kl.contains("split") || kl.contains("swipe_up")
                            || kl.contains("three_gesture_up") || kl.contains("flash_memory")
                            || kl.contains("switch_app") || vl.contains("split")) {
                        if (disabled) oplusExplicitDisabled[4] = true;
                        else if (enabled) conflicts.add("4"); // 3-Finger Swipe Up
                    } else if (kl.contains("screenshot") || kl.contains("screen_shot")
                            || kl.contains("three_gesture_down") || kl.equals("three_finger_gesture")) {
                        if (disabled) oplusExplicitDisabled[1] = true;
                        else if (enabled) conflicts.add("1"); // 3-Finger Swipe Down
                    }
                }
            }
            p.waitFor(2, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Throwable ignored) {
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private void stopAllGestureProcesses() {
        synchronized (detectorLock) {
            detectorGeneration++;
            detectorLock.notifyAll();
        }
        for (Process p : gestureProcesses) {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
        gestureProcesses.clear();
    }

    @Override
    public String getGestureDiagnostics() {
        StringBuilder sb = new StringBuilder();
        int uid = android.os.Process.myUid();
        sb.append("Shizuku Service UID: ").append(uid)
                .append(uid == 0 ? " (root)" : (uid == 2000 ? " (shell)" : " (other)")).append("\n");
        sb.append("Gesture Enabled: ").append(gestureEnabled.get())
                .append(", Mode: ").append(activeGestureType)
                .append(", Gesture2 Mode: ").append(activeGestureType2).append("\n");
        sb.append("System Conflicts: ").append(getSystemGestureConflicts()).append("\n");
        if (lastMatchedGestureKeys != null && !lastMatchedGestureKeys.isEmpty()) {
            sb.append("System Gesture Keys: ").append(lastMatchedGestureKeys).append("\n");
        }
        sb.append("Detector Status: ").append(lastGestureStatus).append("\n");
        sb.append("Detector Restarts: ").append(detectorRestarts)
                .append(", Last Dispatch: ").append(lastDispatchResult).append("\n");
        sb.append("Touch Reports: ").append(touchReports)
                .append(", Max Fingers Seen: ").append(maxFingersSeen).append("\n");
        sb.append("Display Rotation: ").append(getCurrentDisplayRotation() * 90).append(" deg\n");
        sb.append("Selected Touch Device: ").append(lastGestureDevice).append("\n");
        if (lastGestureError != null && !lastGestureError.isEmpty()) {
            sb.append("Last Gesture Error: ").append(lastGestureError).append("\n");
        }
        sb.append("\n--- Capture Engine ---\n");
        sb.append("Active Capture Strategy: ").append(lastCaptureStrategy).append("\n");
        sb.append("Last Capture Result: ").append(lastCaptureResult).append("\n");
        sb.append("Last Shot Timing: ").append(lastShotTiming).append("\n");
        if (lastCaptureTrace != null && !lastCaptureTrace.isEmpty()) {
            sb.append("Strategy Probe Trace: ").append(lastCaptureTrace).append("\n");
        }
        appendCaptureApiProbe(sb);
        sb.append("\n--- getevent -p probe ---\n");
        try {
            ProcessBuilder pb = new ProcessBuilder("getevent", "-p");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            int lines = 0;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (t.startsWith("add device") || t.startsWith("name:")
                            || t.contains("0035") || t.contains("0036")
                            || t.contains("002f") || t.contains("0039")
                            || t.toLowerCase(java.util.Locale.US).contains("denied")
                            || t.toLowerCase(java.util.Locale.US).contains("could not open")
                            || t.toLowerCase(java.util.Locale.US).contains("error")) {
                        sb.append(t).append("\n");
                        if (++lines >= 45) {
                            sb.append("... (truncated)\n");
                            break;
                        }
                    }
                }
            }
            p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
            sb.append("getevent -p exit: ").append(p.isAlive() ? "timeout" : p.exitValue()).append("\n");
            if (p.isAlive()) p.destroy();
        } catch (Throwable t) {
            sb.append("getevent -p exception: ").append(t.getMessage()).append("\n");
        }
        return sb.toString();
    }

    private static void appendCaptureApiProbe(StringBuilder sb) {
        exemptHiddenApis();
        try {
            StringBuilder scInfo = new StringBuilder();
            for (String clsName : new String[]{"android.window.ScreenCaptureInternal", "android.window.ScreenCapture"}) {
                try {
                    Class.forName(clsName);
                    if (scInfo.length() > 0) scInfo.append(", ");
                    scInfo.append(clsName.substring(clsName.lastIndexOf('.') + 1)).append("[");
                    try {
                        Class<?> cab = Class.forName(clsName + "$CaptureArgs$Builder");
                        boolean first = true;
                        for (Method m : cab.getMethods()) {
                            String mn = m.getName();
                            if (mn.contains("Secure") || mn.contains("Protected") || mn.contains("Policy")) {
                                if (!first) scInfo.append(",");
                                scInfo.append(mn).append("(");
                                Class<?>[] pts = m.getParameterTypes();
                                for (int k = 0; k < pts.length; k++) {
                                    if (k > 0) scInfo.append(",");
                                    scInfo.append(pts[k].getSimpleName());
                                }
                                scInfo.append(")");
                                first = false;
                            }
                        }
                    } catch (Throwable ignored) {}
                    scInfo.append("]");
                } catch (Throwable ignored) {}
            }
            sb.append("ScreenCapture APIs: ").append(scInfo.length() > 0 ? scInfo : "none").append("\n");
        } catch (Throwable ignored) {}

        try {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            StringBuilder wmMethods = new StringBuilder();
            for (Method m : wm.getClass().getMethods()) {
                if (m.getName().toLowerCase(java.util.Locale.US).contains("capture")) {
                    if (wmMethods.length() > 0) wmMethods.append(" | ");
                    wmMethods.append(m.getName()).append("(");
                    Class<?>[] pts = m.getParameterTypes();
                    for (int k = 0; k < pts.length; k++) {
                        if (k > 0) wmMethods.append(",");
                        wmMethods.append(pts[k].getSimpleName());
                    }
                    wmMethods.append(")");
                }
            }
            sb.append("IWindowManager capture*: ").append(wmMethods.length() > 0 ? wmMethods : "none").append("\n");
        } catch (Throwable t) {
            sb.append("IWindowManager probe err: ").append(rootMessage(t)).append("\n");
        }

        try {
            String mfg = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).toLowerCase(java.util.Locale.US);
            if (mfg.contains("xiaomi") || mfg.contains("poco") || mfg.contains("redmi")) {
                String adbInput = readSysProp("persist.security.adbinput");
                String miuiOpt = readSysProp("persist.sys.miui_optimization");
                String hyperVer = readSysProp("ro.mi.os.version.name");
                String miuiVer = readSysProp("ro.miui.ui.version.name");
                sb.append("Xiaomi/HyperOS: os=").append(!hyperVer.isEmpty() ? hyperVer : miuiVer)
                        .append(", adbinput(SecuritySettings)=").append(adbInput.isEmpty() ? "unset" : adbInput)
                        .append(", miui_opt=").append(miuiOpt.isEmpty() ? "default(true)" : miuiOpt)
                        .append("\n");
            }
        } catch (Throwable ignored) {}
    }

    private static String readSysProp(String key) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[]{"getprop", key});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor(1, java.util.concurrent.TimeUnit.SECONDS);
                return line == null ? "" : line.trim();
            }
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (p != null) {
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    private void launchGestureDetectors() {
        lastGestureStatus = "probing";
        lastGestureError = "";
        java.util.List<String[]> devices = findTouchscreenDevices();
        if (devices.isEmpty()) {
            Log.w(TAG, "No multitouch input device found for custom gesture");
            lastGestureStatus = "no_touchscreen_found";
            lastGestureError = "getevent -p found no readable multitouch device";
            return;
        }
        StringBuilder devSummary = new StringBuilder();
        for (int i = 0; i < devices.size(); i++) {
            String[] d = devices.get(i);
            if (i > 0) devSummary.append(", ");
            devSummary.append(d[0]).append(" (").append(d[3]).append(" ").append(d[1]).append("x").append(d[2]).append(")");
        }
        lastGestureDevice = devSummary.toString();
        lastGestureStatus = "listening (" + devices.size() + " panel" + (devices.size() == 1 ? "" : "s") + ")";
        Log.i(TAG, "Starting gesture detector on " + devices.size() + " panel(s): " + lastGestureDevice);

        // Single panel runs inline (the supervisor re-probes and restarts it when it exits).
        if (devices.size() == 1) {
            runGestureDetectorOnDevice(devices.get(0));
            return;
        }
        // Foldables: every panel restarts on its own, so one bad panel never stops the other.
        final int generation = detectorGeneration; // turning gestures off and on restarts every worker
        java.util.List<Thread> workers = new java.util.ArrayList<>();
        for (int i = 0; i < devices.size(); i++) {
            final String[] info = devices.get(i);
            Thread t = new Thread(() -> {
                long backoffMs = 500L;
                while (wantsDetector() && generation == detectorGeneration) {
                    long startedAt = SystemClock.elapsedRealtime();
                    runGestureDetectorOnDevice(info);
                    if (!wantsDetector() || generation != detectorGeneration) break;
                    detectorRestarts++;
                    backoffMs = nextBackoff(backoffMs, SystemClock.elapsedRealtime() - startedAt);
                    synchronized (detectorLock) {
                        try { detectorLock.wait(backoffMs); } catch (InterruptedException ignored) { break; }
                    }
                }
            }, "SecureGestureLoop-" + i);
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            try { t.join(); } catch (InterruptedException ignored) { break; }
        }
    }

    /**
     * Reads touch events from getevent. On Android 9 getevent holds its output back until a few
     * kilobytes have gathered, so gestures arrived much later or never. There the events are read raw.
     */
    private final class TouchEventReader implements java.io.Closeable {
        private final Process process;
        private final BufferedReader text;
        private final java.io.DataInputStream binary;
        private final java.nio.ByteBuffer record;

        TouchEventReader(Process process, boolean raw) {
            this.process = process;
            // struct input_event: a timestamp of two longs, then type, code and value
            int size = android.os.Build.SUPPORTED_64_BIT_ABIS.length > 0 ? 24 : 16;
            record = java.nio.ByteBuffer.allocate(size).order(java.nio.ByteOrder.nativeOrder());
            binary = raw ? new java.io.DataInputStream(process.getInputStream()) : null;
            text = raw ? null : new BufferedReader(new InputStreamReader(process.getInputStream()));
        }

        /** Waits for the next event. False when the listener has ended. */
        boolean next(long[] event) throws java.io.IOException {
            if (binary != null) {
                try {
                    binary.readFully(record.array());
                } catch (java.io.EOFException ended) {
                    BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream()));
                    reportError(err.readLine());
                    return false;
                }
                int at = record.capacity() - 8;
                event[0] = record.getShort(at) & 0xffff;
                event[1] = record.getShort(at + 2) & 0xffff;
                event[2] = record.getInt(at + 4) & 0xffffffffL;
                return true;
            }
            String line;
            while ((line = text.readLine()) != null) {
                if (parseEvent(line, event)) return true;
                reportError(line.trim());
            }
            return false;
        }

        private void reportError(String line) {
            if (line == null || (!line.contains("could not open") && !line.contains("Permission denied"))) return;
            lastGestureError = line;
            lastGestureStatus = "permission_denied";
            Log.w(TAG, "Touch listener error: " + line);
        }

        @Override
        public void close() throws java.io.IOException {
            if (binary != null) binary.close();
            else text.close();
        }
    }

    private void runGestureDetectorOnDevice(String[] touchInfo) {
        Process p = null;
        try {
            String devPath = touchInfo[0];
            int maxX = Integer.parseInt(touchInfo[1]);
            int maxY = Integer.parseInt(touchInfo[2]);
            int threshX = Math.max(100, (int) (maxX * 0.10f));
            int threshY = Math.max(120, (int) (maxY * 0.08f));
            int holdMaxMove = Math.max(60, (int) (Math.min(maxX, maxY) * 0.04f));
            Log.i(TAG, "Gesture detector listening on " + devPath + " maxX=" + maxX + " maxY=" + maxY + " types=" + java.util.Arrays.toString(gestureModes));

            boolean raw = android.os.Build.VERSION.SDK_INT <= 28;
            ProcessBuilder pb = raw ? new ProcessBuilder("cat", devPath) : new ProcessBuilder("getevent", devPath);
            pb.redirectErrorStream(!raw);
            p = pb.start();
            gestureProcesses.add(p);
            try (TouchEventReader events = new TouchEventReader(p, raw)) {
                int currentSlot = 0;
                boolean[] slotActive = new boolean[10];
                boolean[] slotStartSet = new boolean[10];
                int[] slotStartX = new int[10];
                int[] slotCurX = new int[10];
                int[] slotStartY = new int[10];
                int[] slotCurY = new int[10];
                boolean[] slotHasCurX = new boolean[10];
                boolean[] slotHasCurY = new boolean[10];
                int heldSlot = -1;
                java.util.concurrent.ScheduledFuture<?> holdFuture = null;
                int prevActiveCount = 0;
                int cachedRotation = 0;
                long lastRotationCheckMs = 0L;
                float[] strokeX = new float[256];
                float[] strokeY = new float[256];
                int strokeCount = 0;
                boolean recordingCustomStroke = false;
                boolean protocolA = false;      // older drivers list contacts without slots
                boolean contactHasPos = false;
                final AtomicBoolean armed = new AtomicBoolean(true); // one trigger per touch

                final long[] event = new long[3];
                long[] slotDownMs = new long[10];
                boolean[] slotPalm = new boolean[10]; // like positions, only sent when it changes
                int landed = 0;                       // slots touched since the last report, one bit each
                boolean movedFingerLifted = false;    // what is still down is the end of a larger gesture

                while (wantsDetector() && events.next(event)) {
                    int type = (int) event[0];
                    int code = (int) event[1];
                    long val = event[2];

                    if (type == 3) { // EV_ABS
                        if (code == 0x2f) { // ABS_MT_SLOT
                            currentSlot = (int) Math.max(0, Math.min(9, val));
                        } else if (code == 0x39) { // ABS_MT_TRACKING_ID
                            if (val == 0xffffffffL) {
                                // Keep the last position: the kernel does not resend a coordinate that is
                                // unchanged, so clearing it would make the next touch at the same X or Y invisible.
                                if (!slotPalm[currentSlot] && hasMoved(currentSlot, slotStartSet, slotStartX, slotCurX,
                                        slotStartY, slotCurY, holdMaxMove)) movedFingerLifted = true;
                                slotActive[currentSlot] = false;
                                slotStartSet[currentSlot] = false;
                            } else {
                                slotActive[currentSlot] = true;
                                slotStartSet[currentSlot] = false;
                                slotDownMs[currentSlot] = SystemClock.elapsedRealtime();
                                landed |= 1 << currentSlot;
                            }
                        } else if (code == 0x37) { // ABS_MT_TOOL_TYPE
                            slotPalm[currentSlot] = val == 2; // MT_TOOL_PALM
                        } else if (code == 0x35) { // ABS_MT_POSITION_X
                            contactHasPos = true;
                            // First value ever seen on this axis: it has not moved until now
                            if (!slotHasCurX[currentSlot]) slotStartX[currentSlot] = (int) val;
                            slotCurX[currentSlot] = (int) val;
                            slotHasCurX[currentSlot] = true;
                        } else if (code == 0x36) { // ABS_MT_POSITION_Y
                            if (!slotHasCurY[currentSlot]) slotStartY[currentSlot] = (int) val;
                            slotCurY[currentSlot] = (int) val;
                            slotHasCurY[currentSlot] = true;
                        }
                    } else if (type == 0 && code == 2) { // SYN_MT_REPORT: end of one protocol A contact
                        protocolA = true;
                        if (contactHasPos) {
                            if (!slotActive[currentSlot]) {
                                slotStartSet[currentSlot] = false;
                                slotDownMs[currentSlot] = SystemClock.elapsedRealtime();
                                landed |= 1 << currentSlot;
                            }
                            slotActive[currentSlot] = true;
                            currentSlot = Math.min(9, currentSlot + 1);
                        }
                        contactHasPos = false;
                    } else if (type == 0 && code == 3) { // SYN_DROPPED: kernel lost events, forget stale fingers
                        java.util.Arrays.fill(slotActive, false);
                        java.util.Arrays.fill(slotStartSet, false);
                        movedFingerLifted = false;
                        landed = 0;
                    } else if (type == 0 && code == 0) { // EV_SYN SYN_REPORT
                        if (protocolA) {
                            for (int s = currentSlot; s < 10; s++) {
                                if (hasMoved(s, slotStartSet, slotStartX, slotCurX, slotStartY, slotCurY, holdMaxMove)) movedFingerLifted = true;
                                slotActive[s] = false;
                                slotStartSet[s] = false;
                                slotHasCurX[s] = false;
                                slotHasCurY[s] = false;
                            }
                            currentSlot = 0;
                        }
                        if (landed != 0) {
                            // Whatever was down long before, such as the thumb that holds the phone, is not part
                            // of this gesture. Measure its movement from where it is now.
                            long landedAt = SystemClock.elapsedRealtime();
                            boolean newGesture = true;
                            for (int s = 0; s < 10; s++) {
                                if (!slotActive[s] || slotPalm[s] || (landed & (1 << s)) != 0) continue;
                                if (landedAt - slotDownMs[s] <= SWIPE_MAX_MS) newGesture = false;
                                else slotStartSet[s] = false;
                            }
                            landed = 0;
                            if (newGesture) {
                                movedFingerLifted = false;
                                armed.set(true);
                            }
                        }
                        // Snapshot starting coordinates on SYN_REPORT so event order (0035/0036 before or after 0039) never breaks tracking
                        for (int s = 0; s < 10; s++) {
                            if (slotActive[s] && !slotStartSet[s] && (slotHasCurX[s] || slotHasCurY[s])) {
                                slotStartX[s] = slotCurX[s];
                                slotStartY[s] = slotCurY[s];
                                slotStartSet[s] = true;
                            }
                        }

                        final int[] modes = gestureModes;
                        boolean wantTouches = touchTrackingForRecording;
                        boolean anyMode = modes[0] > 0 || modes[1] > 0;
                        if (!anyMode && !wantTouches && !touchTestActive()) continue;

                        long now = SystemClock.elapsedRealtime();
                        int fingers = 0; // one bit for every finger on the screen
                        long lastDown = 0L;
                        for (int s = 0; s < 10; s++) {
                            if (!slotActive[s] || slotPalm[s]) continue;
                            fingers |= 1 << s;
                            lastDown = Math.max(lastDown, slotDownMs[s]);
                        }
                        int activeCount = Integer.bitCount(fingers);
                        fingersNow = activeCount;
                        if (activeCount < 3) armed.set(true);
                        touchReports++;
                        if (activeCount > maxFingersSeen) maxFingersSeen = activeCount;
                        // Refresh display rotation once at the start of a new touch gesture (0 overhead during swipes/idle)
                        if (activeCount > 0 && (prevActiveCount == 0 || (now - lastRotationCheckMs > 800L))) {
                            cachedRotation = getCurrentDisplayRotation();
                            lastRotationCheckMs = now;
                        }
                        prevActiveCount = activeCount;

                        final int rot = cachedRotation;

                        // Publish live normalized screen-space touch points so Show Screen Touches renders into the recorded MP4
                        if (wantTouches) {
                            float fMaxX = Math.max(1f, (float) maxX);
                            float fMaxY = Math.max(1f, (float) maxY);
                            for (int s = 0; s < 10; s++) {
                                if (slotActive[s] && slotHasCurX[s] && slotHasCurY[s]) {
                                    float px = slotCurX[s];
                                    float py = slotCurY[s];
                                    float nx, ny;
                                    if (rot == 1) {
                                        nx = py / fMaxY;
                                        ny = (fMaxX - px) / fMaxX;
                                    } else if (rot == 2) {
                                        nx = (fMaxX - px) / fMaxX;
                                        ny = (fMaxY - py) / fMaxY;
                                    } else if (rot == 3) {
                                        nx = (fMaxY - py) / fMaxY;
                                        ny = px / fMaxX;
                                    } else {
                                        nx = px / fMaxX;
                                        ny = py / fMaxY;
                                    }
                                    liveTouchNormX[s] = Math.max(0f, Math.min(1f, nx));
                                    liveTouchNormY[s] = Math.max(0f, Math.min(1f, ny));
                                    liveTouchActive[s] = true;
                                } else {
                                    liveTouchActive[s] = false;
                                }
                            }
                        }

                        if (!gestureEnabled.get() || !anyMode) continue;

                        final int effThreshX = (rot == 1 || rot == 3) ? threshY : threshX;
                        final int effThreshY = (rot == 1 || rot == 3) ? threshX : threshY;

                        int down = 0, up = 0, right = 0, left = 0, still = 0, landedTogether = 0;
                        for (int s = 0; s < 10; s++) {
                            final int bit = 1 << s;
                            if ((fingers & bit) == 0) continue;
                            int dxRaw = slotStartSet[s] ? (slotCurX[s] - slotStartX[s]) : 0;
                            int dyRaw = slotStartSet[s] ? (slotCurY[s] - slotStartY[s]) : 0;
                            int dx, dy;
                            if (rot == 1) { // ROTATION_90 (CCW 90 deg)
                                dx = dyRaw;
                                dy = -dxRaw;
                            } else if (rot == 2) { // ROTATION_180
                                dx = -dxRaw;
                                dy = -dyRaw;
                            } else if (rot == 3) { // ROTATION_270 (CW 90 deg)
                                dx = -dyRaw;
                                dy = dxRaw;
                            } else { // ROTATION_0
                                dx = dxRaw;
                                dy = dyRaw;
                            }
                            if (dy > effThreshY && Math.abs(dy) > Math.abs(dx)) down |= bit;
                            if (dy < -effThreshY && Math.abs(dy) > Math.abs(dx)) up |= bit;
                            if (dx > effThreshX && Math.abs(dx) > Math.abs(dy)) right |= bit;
                            if (dx < -effThreshX && Math.abs(dx) > Math.abs(dy)) left |= bit;
                            if (Math.abs(dx) < holdMaxMove && Math.abs(dy) < holdMaxMove) still |= bit;
                            if (lastDown - slotDownMs[s] <= LAND_TOGETHER_MS) landedTogether |= bit;
                        }

                        int triggered = -1;
                        for (int g = 0; !movedFingerLifted && g < modes.length && triggered < 0; g++) {
                            final int mode = modes[g];
                            int moving = (mode == 1 || mode == 6) ? down : mode == 2 ? right : mode == 3 ? left : mode == 4 ? up : 0;
                            if (isSwipe(mode == 6 ? 4 : 3, moving, still, fingers, slotDownMs, now)) triggered = g;
                        }

                        final int customSlot = slotOf(modes, 7);
                        if (customSlot >= 0) {
                            float[] pat = customGesturePattern;
                            int reqFingers = customGestureFingers;
                            if (pat != null) {
                                if (activeCount >= reqFingers) {
                                    float sumX = 0f, sumY = 0f;
                                    int cnt = 0;
                                    for (int s = 0; s < 10; s++) {
                                        if (slotActive[s] && slotHasCurX[s] && slotHasCurY[s]) {
                                            float px = slotCurX[s];
                                            float py = slotCurY[s];
                                            float sx, sy;
                                            if (rot == 1) {
                                                sx = py;
                                                sy = maxX - px;
                                            } else if (rot == 2) {
                                                sx = maxX - px;
                                                sy = maxY - py;
                                            } else if (rot == 3) {
                                                sx = maxY - py;
                                                sy = px;
                                            } else {
                                                sx = px;
                                                sy = py;
                                            }
                                            sumX += sx;
                                            sumY += sy;
                                            cnt++;
                                        }
                                    }
                                    if (cnt >= reqFingers) {
                                        recordingCustomStroke = true;
                                        float ax = sumX / cnt;
                                        float ay = sumY / cnt;
                                        if (strokeCount < strokeX.length && (strokeCount == 0
                                                || Math.hypot(ax - strokeX[strokeCount - 1], ay - strokeY[strokeCount - 1]) > holdMaxMove * 0.4f)) {
                                            strokeX[strokeCount] = ax;
                                            strokeY[strokeCount] = ay;
                                            strokeCount++;
                                        }
                                    }
                                } else if (activeCount == 0 && recordingCustomStroke) {
                                    recordingCustomStroke = false;
                                    int minPts = (reqFingers == 1) ? 12 : 6;
                                    float minSim = (reqFingers == 1) ? 0.88f : 0.80f;
                                    if (strokeCount >= minPts) {
                                        float[] drawn = GestureShapeUtil.normalize(strokeX, strokeY, strokeCount);
                                        float sim = GestureShapeUtil.similarity(drawn, pat);
                                        if (sim >= minSim) {
                                            triggered = customSlot;
                                        }
                                    }
                                    strokeCount = 0;
                                }
                            }
                        }

                        // Long press: 3 fingers held still for 420 ms
                        int holding = (!movedFingerLifted && still == fingers && Integer.bitCount(landedTogether) == 3) ? slotOf(modes, 5) : -1;
                        if (holding != heldSlot) {
                            heldSlot = holding;
                            if (holdFuture != null) holdFuture.cancel(false);
                            holdFuture = null;
                            if (holding >= 0) {
                                final int slot = holding;
                                final int holdType = modes[slot];
                                holdFuture = holdTimer.schedule(() -> {
                                    long fireNow = SystemClock.elapsedRealtime();
                                    if (!gestureEnabled.get() || gestureModes[slot] != holdType
                                            || !armed.get() || !claimTrigger(fireNow)) return;
                                    armed.set(false);
                                    dispatchSlot(slot);
                                }, 420L, java.util.concurrent.TimeUnit.MILLISECONDS);
                            }
                        }

                        if (triggered >= 0 && armed.get() && claimTrigger(now)) {
                            armed.set(false);
                            java.util.Arrays.fill(slotStartSet, false);
                            dispatchSlot(triggered);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Gesture detector stopped: " + t.getMessage());
        } finally {
            if (p != null) {
                gestureProcesses.remove(p);
                try { p.destroy(); } catch (Throwable ignored) {}
            }
        }
    }

    /** Several readers can see the same touch, but only one of them may act on it. */
    private synchronized boolean claimTrigger(long now) {
        if (now - lastGlobalTriggerMs <= 1000L) return false;
        lastGlobalTriggerMs = now;
        return true;
    }

    @Override
    public int[] getTouchStats(boolean reset) {
        // The test shows what the phone allows, so it also has to listen while both gestures are switched off
        touchTestUntilMs = SystemClock.elapsedRealtime() + 2000L;
        if (!gestureEnabled.get() && !touchTrackingForRecording) {
            ensureDetectorRunning();
            holdTimer.schedule(this::stopDetectorIfUnused, 2500L, java.util.concurrent.TimeUnit.MILLISECONDS);
        }
        if (reset) {
            maxFingersSeen = 0;
            touchReports = 0L;
        }
        return new int[]{fingersNow, maxFingersSeen, (int) touchReports};
    }

    /** Reads "0003 0035 000001a2" without creating objects: fast panels send thousands of these a second. */
    private static boolean parseEvent(String line, long[] out) {
        int i = 0;
        int n = line.length();
        for (int field = 0; field < 3; field++) {
            while (i < n && line.charAt(i) <= ' ') i++;
            int start = i;
            long v = 0L;
            while (i < n && line.charAt(i) > ' ') {
                int d = Character.digit(line.charAt(i++), 16);
                if (d < 0) return false;
                v = (v << 4) | d;
            }
            if (i == start) return false;
            out[field] = v;
        }
        return true;
    }

    private static int slotOf(int[] modes, int type) {
        for (int i = 0; i < modes.length; i++) if (modes[i] == type) return i;
        return -1;
    }

    private void dispatchSlot(int slot) {
        if (slot == 0) dispatchGestureTrigger(activeGestureAction, gestureCallback);
        else dispatchGestureTrigger(activeGestureAction2, gestureCallback2);
    }

    private static final long LAND_TOGETHER_MS = 350L; // the fingers of one gesture touch the screen within this time
    private static final long SWIPE_MAX_MS = 1200L;    // and have to move soon after that

    /**
     * True when exactly this many fingers make one quick swipe together. Anything else that touches the screen,
     * like the thumb of the hand that holds the phone, does not matter as long as it stays still.
     * All parameters except the first hold one bit per finger.
     */
    private static boolean isSwipe(int count, int moving, int still, int fingers, long[] downMs, long now) {
        if (Integer.bitCount(moving) != count || (moving | still) != fingers) return false;
        long first = Long.MAX_VALUE;
        long last = 0L;
        for (int s = 0; s < 10; s++) {
            if ((moving & (1 << s)) != 0) {
                first = Math.min(first, downMs[s]);
                last = Math.max(last, downMs[s]);
            } else if ((fingers & (1 << s)) != 0 && now - downMs[s] < 120L) {
                return false; // just landed: it may turn out to be one more finger of a larger swipe
            }
        }
        return last - first <= LAND_TOGETHER_MS && now - last <= SWIPE_MAX_MS;
    }

    private static boolean hasMoved(int s, boolean[] startSet, int[] startX, int[] x, int[] startY, int[] y, int tolerance) {
        return startSet[s] && (Math.abs(x[s] - startX[s]) >= tolerance || Math.abs(y[s] - startY[s]) >= tolerance);
    }

    /**
     * Returns ALL real multitouch finger touchscreens (1 on bar phones, 2 on Foldables like
     * Samsung Z Fold, Honor Magic V, OnePlus Open, Pixel Fold) while excluding S-Pen/stylus/mouse/FP.
     */
    private static java.util.List<String[]> findTouchscreenDevices() {
        java.util.List<Object[]> scored = new java.util.ArrayList<>();
        java.util.List<Object[]> rejected = new java.util.ArrayList<>();
        try {
            ProcessBuilder pb = new ProcessBuilder("getevent", "-p");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String currentDev = null;
                String currentName = "";
                int maxX = 0;
                int maxY = 0;
                int maxSlots = 0;
                boolean hasMtSlot = false;
                boolean hasTrackingId = false;

                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("add device")) {
                        if (currentDev != null && maxX > 0 && maxY > 0) {
                            int score = scoreTouchDevice(currentName, maxX, maxY, hasMtSlot, hasTrackingId, maxSlots);
                            Log.i(TAG, "Input candidate: " + currentDev + " name=" + currentName + " maxX=" + maxX + " maxY=" + maxY + " slots=" + maxSlots + " score=" + score);
                            if (score >= 20) {
                                scored.add(new Object[]{score, new String[]{currentDev, String.valueOf(maxX), String.valueOf(maxY), currentName}});
                            } else if (hasMtSlot && maxSlots >= 2) {
                                rejected.add(new Object[]{score, new String[]{currentDev, String.valueOf(maxX), String.valueOf(maxY), currentName}});
                            }
                        }
                        int idx = line.indexOf("/dev/input/");
                        currentDev = idx >= 0 ? line.substring(idx).trim() : null;
                        currentName = "";
                        maxX = 0;
                        maxY = 0;
                        maxSlots = 0;
                        hasMtSlot = false;
                        hasTrackingId = false;
                    } else if (line.contains("name:")) {
                        int q1 = line.indexOf('"');
                        int q2 = line.lastIndexOf('"');
                        if (q1 >= 0 && q2 > q1) {
                            currentName = line.substring(q1 + 1, q2);
                        }
                    } else if (line.contains("0035") && line.contains("max ")) {
                        maxX = extractMaxVal(line);
                    } else if (line.contains("0036") && line.contains("max ")) {
                        maxY = extractMaxVal(line);
                    } else if (line.contains("002f") && line.contains("max ")) {
                        hasMtSlot = true;
                        maxSlots = extractMaxVal(line);
                    } else if (line.contains("0039") && line.contains("max ")) {
                        hasTrackingId = true;
                    }
                }
                if (currentDev != null && maxX > 0 && maxY > 0) {
                    int score = scoreTouchDevice(currentName, maxX, maxY, hasMtSlot, hasTrackingId, maxSlots);
                    Log.i(TAG, "Input candidate: " + currentDev + " name=" + currentName + " maxX=" + maxX + " maxY=" + maxY + " slots=" + maxSlots + " score=" + score);
                    if (score >= 20) {
                        scored.add(new Object[]{score, new String[]{currentDev, String.valueOf(maxX), String.valueOf(maxY), currentName}});
                    } else if (hasMtSlot && maxSlots >= 2) {
                        rejected.add(new Object[]{score, new String[]{currentDev, String.valueOf(maxX), String.valueOf(maxY), currentName}});
                    }
                }
            }
        } catch (Throwable ignored) {}

        // Nothing looked like a finger panel: use the best multitouch device rather than give up
        if (scored.isEmpty()) scored.addAll(rejected);
        // Sort highest score first
        scored.sort((a, b) -> Integer.compare((Integer) b[0], (Integer) a[0]));
        java.util.List<String[]> result = new java.util.ArrayList<>();
        // Listen to every candidate: some devices expose many touch nodes and only one is the real screen
        for (int i = 0; i < Math.min(16, scored.size()); i++) {
            result.add((String[]) scored.get(i)[1]);
        }
        return result;
    }

    private static int scoreTouchDevice(String name, int maxX, int maxY, boolean hasMtSlot, boolean hasTrackingId, int maxSlots) {
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.US);
        int score = 0;
        // Strongly penalize S-Pen / stylus / mouse / trackpad / virtual / fingerprint devices
        if (lower.contains("pen") || lower.contains("stylus") || lower.contains("e-pen")
                || lower.contains("mouse") || lower.contains("trackpad") || lower.contains("touchpad")
                || lower.contains("keyboard") || lower.contains("fingerprint") || lower.contains("goodix_fp")
                || lower.contains("fp_input") || lower.contains("uinput") || lower.contains("virtual")
                || lower.contains("hall")) {
            score -= 1000;
        }
        // Strongly prefer real multitouch finger touchscreens (Samsung, OnePlus, Honor/Huawei, Pixel, Xiaomi)
        if (lower.contains("sec_touchscreen")) score += 200;
        else if (lower.contains("touchscreen") || lower.contains("touch_screen") || lower.contains("touchpanel")
                || lower.contains("ts_kit") || lower.contains("thp") || lower.contains("honor") || lower.contains("huawei")
                || lower.contains("fts") || lower.contains("synaptics") || lower.contains("goodix_ts")
                || lower.contains("novatek") || lower.contains("nt36") || lower.contains("himax")
                || lower.contains("focaltech") || lower.contains("ilitek") || lower.contains("atmel")
                || lower.contains("touch")) {
            score += 100;
        }
        if (hasMtSlot) score += 80;
        if (hasTrackingId) score += 60;
        if (maxSlots >= 4) score += 40;
        if (maxX >= 400 && maxY >= 400) score += 20;
        return score;
    }

    private static int extractMaxVal(String line) {
        int mIdx = line.indexOf("max ");
        if (mIdx < 0) return 0;
        String rest = line.substring(mIdx + 4).trim();
        int comma = rest.indexOf(',');
        if (comma > 0) rest = rest.substring(0, comma).trim();
        try { return Integer.parseInt(rest); } catch (Throwable ignored) { return 0; }
    }

    private static int getCurrentDisplayRotation() {
        try {
            if (cachedWmForRotation == null || cachedRotationMethod == null) {
                IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("getService", String.class).invoke(null, "window");
                if (binder == null) return 0;
                Object wm = Class.forName("android.view.IWindowManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, binder);
                if (wm == null) return 0;
                Method m = null;
                int argCount = 0;
                try {
                    m = wm.getClass().getMethod("getDefaultDisplayRotation");
                    argCount = 0;
                } catch (NoSuchMethodException ignored) {
                    try {
                        m = wm.getClass().getMethod("getDisplayRotation", int.class);
                        argCount = 1;
                    } catch (NoSuchMethodException ignored2) {
                        m = wm.getClass().getMethod("getRotation");
                        argCount = 0;
                    }
                }
                cachedWmForRotation = wm;
                cachedRotationMethod = m;
                cachedRotationMethodArgs = argCount;
            }
            Object res = (cachedRotationMethodArgs == 1)
                    ? cachedRotationMethod.invoke(cachedWmForRotation, 0)
                    : cachedRotationMethod.invoke(cachedWmForRotation);
            if (res instanceof Integer) {
                int r = (Integer) res;
                return (r >= 0 && r <= 3) ? r : 0;
            }
        } catch (Throwable ignored) {
            cachedWmForRotation = null;
            cachedRotationMethod = null;
        }
        return 0;
    }

    @Override
    public boolean isRecording() {
        return recording.get();
    }

    @Override
    public void setPaused(boolean p) {
        boolean prev = paused.getAndSet(p);
        if (!prev && p) {
            pauseStartedUs = System.nanoTime() / 1000L;
        } else if (prev && !p && pauseStartedUs > 0L) {
            long delta = (System.nanoTime() / 1000L) - pauseStartedUs;
            if (delta > 0L) {
                accumulatedPauseUs += delta;
            }
            pauseStartedUs = 0L;
        }
    }

    @Override
    public boolean isPaused() {
        return paused.get();
    }

    @Override
    public long getElapsedMs() {
        return activeElapsedMs;
    }

    @Override
    public IBinder createSilentProjection(int appUid, String packageName) {
        try {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class)
                    .invoke(null, "media_projection");
            if (binder == null) return null;
            Object mpm = Class.forName("android.media.projection.IMediaProjectionManager$Stub")
                    .getMethod("asInterface", IBinder.class)
                    .invoke(null, binder);
            if (mpm == null) return null;

            Object proj = null;
            // Android 14-17: createProjection(int uid, String packageName, int type, boolean permanentGrant, int displayId)
            try {
                Method m5 = mpm.getClass().getMethod("createProjection",
                        int.class, String.class, int.class, boolean.class, int.class);
                proj = m5.invoke(mpm, appUid, packageName, 0, false, 0);
            } catch (NoSuchMethodException ignored) {
                // Android 11-13: createProjection(int uid, String packageName, int type, boolean permanentGrant)
                Method m4 = mpm.getClass().getMethod("createProjection",
                        int.class, String.class, int.class, boolean.class);
                proj = m4.invoke(mpm, appUid, packageName, 0, false);
            }

            if (proj instanceof android.os.IInterface) {
                IBinder token = ((android.os.IInterface) proj).asBinder();
                Log.i(TAG, "Created silent MediaProjection token for " + packageName + " uid=" + appUid);
                return token;
            }
        } catch (Throwable t) {
            Log.w(TAG, "createSilentProjection failed: " + rootMessage(t));
        }
        return null;
    }

    @Override
    public String captureToFd(ParcelFileDescriptor pfd, boolean asJpeg,
                              int cropLeft, int cropTop, int cropRight, int cropBottom) {
        return captureWithCallback(pfd, asJpeg, cropLeft, cropTop, cropRight, cropBottom, null);
    }

    @Override
    public String captureWithCallback(ParcelFileDescriptor pfd, boolean asJpeg,
                                      int cropLeft, int cropTop, int cropRight, int cropBottom,
                                      ICaptureCallback callback) {
        final long startedAt = SystemClock.elapsedRealtime();
        if (pfd == null) {
            return "ERR:null fd";
        }
        try (ParcelFileDescriptor autoClose = pfd;
             FileOutputStream fos = new FileOutputStream(autoClose.getFileDescriptor())) {
            RawCapture raw = captureRaw(true);
            if (raw == null || raw.bitmap == null) {
                return "ERR:capture returned null on all API paths";
            }
            final long capturedAt = SystemClock.elapsedRealtime();
            if (callback != null) {
                // The picture is taken: let the app react now, encoding a large PNG takes much longer
                try { callback.onCaptured(); } catch (Throwable ignored) {}
            }
            Bitmap swBmp = null;
            Bitmap outBmp = null;
            try {
                swBmp = raw.bitmap.getConfig() == Bitmap.Config.HARDWARE
                        ? raw.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                        : raw.bitmap;
                if (swBmp == null) {
                    return "ERR:bitmap copy failed";
                }
                outBmp = swBmp;
                if (cropRight > cropLeft && cropBottom > cropTop) {
                    int cl = Math.max(0, Math.min(swBmp.getWidth() - 1, cropLeft));
                    int ct = Math.max(0, Math.min(swBmp.getHeight() - 1, cropTop));
                    int cr = Math.max(cl + 1, Math.min(swBmp.getWidth(), cropRight));
                    int cb = Math.max(ct + 1, Math.min(swBmp.getHeight(), cropBottom));
                    outBmp = Bitmap.createBitmap(swBmp, cl, ct, cr - cl, cb - ct);
                }

                if (callback != null) {
                    try {
                        float k = 512f / Math.max(outBmp.getWidth(), outBmp.getHeight());
                        Bitmap thumb = Bitmap.createScaledBitmap(outBmp, Math.max(1, Math.round(outBmp.getWidth() * k)),
                                Math.max(1, Math.round(outBmp.getHeight() * k)), true);
                        callback.onThumbnail(thumb);
                    } catch (Throwable ignored) {}
                }

                Bitmap.CompressFormat fmt = asJpeg ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG;
                int quality = asJpeg ? 95 : 100;
                boolean ok = outBmp.compress(fmt, quality, fos);
                fos.flush();
                if (!ok) {
                    return "ERR:compress failed";
                }
                lastShotTiming = "capture " + (capturedAt - startedAt) + " ms, save " + (SystemClock.elapsedRealtime() - capturedAt) + " ms";
                boolean hyperOsBlocked = false;
                if ("Fallback:screencap".equals(lastCaptureStrategy)) {
                    String mfg = (android.os.Build.MANUFACTURER + " " + android.os.Build.BRAND).toLowerCase(java.util.Locale.US);
                    if (mfg.contains("xiaomi") || mfg.contains("poco") || mfg.contains("redmi")) {
                        String opt = readSysProp("persist.sys.miui_optimization").toLowerCase(java.util.Locale.US);
                        if (!"false".equals(opt) && !"0".equals(opt)) {
                            hyperOsBlocked = true;
                        }
                    }
                }
                return "OK:" + outBmp.getWidth() + "x" + outBmp.getHeight() + ":" + raw.containsSecure
                        + (hyperOsBlocked ? ":hyperos_opt" : "");
            } finally {
                if (outBmp != null && outBmp != swBmp && !outBmp.isRecycled()) outBmp.recycle();
                if (swBmp != null && swBmp != raw.bitmap && !swBmp.isRecycled()) swBmp.recycle();
                raw.close();
            }
        } catch (Throwable t) {
            Log.e(TAG, "captureToFd failed", t);
            return "ERR:" + rootMessage(t);
        }
    }

    @Override
    public String startRecording(ParcelFileDescriptor pfd, ParcelFileDescriptor audioPcmInFd,
                                 int fps, int maxWidth, int bitrateMbps,
                                 boolean useHevc, boolean showTouches,
                                 int cropLeft, int cropTop, int cropRight, int cropBottom,
                                 IBinder clientToken) {
        if (pfd == null) {
            closeQuietly(audioPcmInFd);
            return "ERR:null fd";
        }
        // The previous recording may still be writing its file; two at once would stop each other
        Thread previous = activeRecordThread;
        if (previous != null && previous.isAlive()) {
            try { previous.join(5000); } catch (InterruptedException ignored) {}
        }
        if ((previous != null && previous.isAlive()) || !recording.compareAndSet(false, true)) {
            closeQuietly(pfd);
            closeQuietly(audioPcmInFd);
            return "ERR:already recording";
        }
        paused.set(false);
        activeElapsedMs = 0L;
        pauseStartedUs = 0L;
        accumulatedPauseUs = 0L;
        lastRecordError = null;
        recordedFrames = 0;

        stoppedForSpace = freeBytes(pfd) < MIN_FREE_BYTES;
        if (stoppedForSpace) {
            recording.set(false);
            closeQuietly(pfd);
            closeQuietly(audioPcmInFd);
            return "ERR:lowspace";
        }

        unlinkClientDeath();
        if (clientToken != null) {
            deathRecipient = () -> {
                Log.w(TAG, "Client process died during recording — auto-stopping cleanly");
                stopRecording();
            };
            try {
                clientToken.linkToDeath(deathRecipient, 0);
                linkedClient = clientToken;
            } catch (Throwable t) {
                Log.w(TAG, "linkToDeath failed: " + t.getMessage());
            }
        }

        final int targetFps = Math.max(10, Math.min(30, fps));
        final int targetMaxWidth = Math.max(480, Math.min(1440, maxWidth));
        final int bitrate = Math.max(2, Math.min(32, bitrateMbps)) * 1_000_000;

        RawCapture first;
        try {
            first = captureRaw(true);
        } catch (Throwable t) {
            recording.set(false);
            unlinkClientDeath();
            closeQuietly(pfd);
            closeQuietly(audioPcmInFd);
            return "ERR:" + rootMessage(t);
        }
        if (first == null || first.bitmap == null) {
            recording.set(false);
            unlinkClientDeath();
            closeQuietly(pfd);
            closeQuietly(audioPcmInFd);
            return "ERR:initial capture failed";
        }

        final int fullW = first.bitmap.getWidth();
        final int fullH = first.bitmap.getHeight();
        Rect srcCrop = null;
        int srcW = fullW;
        int srcH = fullH;
        if (cropRight > cropLeft && cropBottom > cropTop) {
            int cl = Math.max(0, Math.min(fullW - 16, cropLeft));
            int ct = Math.max(0, Math.min(fullH - 16, cropTop));
            int cr = Math.max(cl + 16, Math.min(fullW, cropRight));
            int cb = Math.max(ct + 16, Math.min(fullH, cropBottom));
            srcCrop = new Rect(cl, ct, cr, cb);
            srcW = cr - cl;
            srcH = cb - ct;
        }
        // "1080p" describes the short edge, so landscape and tablets keep their full detail.
        int shortEdge = Math.min(srcW, srcH);
        float scale = shortEdge > targetMaxWidth ? ((float) targetMaxWidth / (float) shortEdge) : 1.0f;
        final int encW = Math.max(16, ((int) (srcW * scale)) & ~15);
        final int encH = Math.max(16, ((int) (srcH * scale)) & ~15);

        final RawCapture firstCapture = first;
        final Rect finalCrop = srcCrop;
        recordThread = new Thread(
                () -> runRecordLoop(pfd, audioPcmInFd, firstCapture, finalCrop, encW, encH, targetFps, bitrate, useHevc, showTouches),
                "SecureRecLoop");
        activeRecordThread = recordThread;
        final java.util.concurrent.CountDownLatch firstFrame = new java.util.concurrent.CountDownLatch(1);
        firstFrameLatch = firstFrame;
        recordThread.start();
        // Report success only once frames are really being recorded, so nothing shown after the
        // "recording" sign appears is missing and start-up failures reach the user
        try { firstFrame.await(8, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) {}
        if (!recording.get() && recordedFrames == 0) {
            return "ERR:" + (lastRecordError != null ? lastRecordError : "recorder did not start");
        }
        return "OK:" + encW + "x" + encH + "@" + targetFps + (useHevc ? ":HEVC" : ":AVC");
    }

    @Override
    public String stopRecording() {
        boolean wasRecording = recording.getAndSet(false);
        paused.set(false);
        Thread t = recordThread;
        recordThread = null;
        if (t != null) {
            try {
                t.join(15000);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        unlinkClientDeath();
        if (!wasRecording && lastRecordError == null) {
            return stoppedForSpace ? "OK:idle:lowspace" : "OK:idle";
        }
        if (lastRecordError != null) {
            return "ERR:" + lastRecordError;
        }
        return "OK:frames=" + recordedFrames + ":ms=" + activeElapsedMs + (stoppedForSpace ? ":lowspace" : "");
    }

    private static long freeBytes(ParcelFileDescriptor pfd) {
        try {
            android.system.StructStatVfs s = android.system.Os.fstatvfs(pfd.getFileDescriptor());
            return s.f_bavail * s.f_frsize;
        } catch (Throwable t) {
            return Long.MAX_VALUE; // unknown: do not get in the way
        }
    }

    private synchronized void unlinkClientDeath() {
        if (linkedClient != null && deathRecipient != null) {
            try {
                linkedClient.unlinkToDeath(deathRecipient, 0);
            } catch (Throwable ignored) {}
        }
        linkedClient = null;
        deathRecipient = null;
    }

    // Coordinates MediaMuxer start across Video + optional Audio tracks cleanly
    private static final class MuxerState {
        final MediaMuxer muxer;
        final int expectedTracks;
        int addedTracks = 0;
        boolean hasVideoTrack = false;
        boolean started = false;
        int videoTrack = -1;
        int videoSamples = 0;
        long videoBaseUs = -1L; // capture time of the first video frame (monotonic clock)

        MuxerState(MediaMuxer muxer, int expectedTracks) {
            this.muxer = muxer;
            this.expectedTracks = expectedTracks;
        }

        synchronized int addTrackAndMaybeStart(MediaFormat fmt, boolean isVideo) {
            if (started) return -1;
            int idx = muxer.addTrack(fmt);
            addedTracks++;
            if (isVideo) {
                hasVideoTrack = true;
                videoTrack = idx;
            }
            if (addedTracks >= expectedTracks && hasVideoTrack && !started) {
                muxer.start();
                started = true;
                notifyAll();
            }
            return idx;
        }

        synchronized boolean waitUntilStarted(long timeoutMs, boolean isVideo) {
            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
            while (!started) {
                long rem = deadline - SystemClock.elapsedRealtime();
                if (rem <= 0) {
                    // Failsafe: ONLY the video track may force-start muxer if audio never arrives.
                    // Never allow audio to start an audio-only muxer before the video track is added!
                    if (isVideo && hasVideoTrack && !started) {
                        muxer.start();
                        started = true;
                        notifyAll();
                    }
                    break;
                }
                try { wait(rem); } catch (InterruptedException ignored) { break; }
            }
            return started;
        }

        synchronized void writeSample(int trackIndex, ByteBuffer data, MediaCodec.BufferInfo info) {
            if (started && trackIndex >= 0) {
                muxer.writeSampleData(trackIndex, data, info);
                if (trackIndex == videoTrack) videoSamples++;
            }
        }

        synchronized void setVideoBase(long us) {
            videoBaseUs = us;
            notifyAll();
        }

        /** Capture time of the first video frame, or -1 when no frame arrives in time. */
        synchronized long awaitVideoBase(long timeoutMs) {
            long deadline = SystemClock.elapsedRealtime() + timeoutMs;
            while (videoBaseUs < 0L) {
                long rem = deadline - SystemClock.elapsedRealtime();
                if (rem <= 0) break;
                try { wait(rem); } catch (InterruptedException ignored) { break; }
            }
            return videoBaseUs;
        }

        /** Writes the MP4 index. Returns null when the file is playable, otherwise the reason it is not. */
        synchronized String finish() {
            if (!started) return "no video was encoded";
            started = false;
            try {
                muxer.stop();
            } catch (Throwable t) {
                return "could not finalize MP4: " + t.getMessage();
            }
            return videoSamples > 0 ? null : "no video frames were written";
        }
    }

    private static boolean shouldAvoidHardwareRecordCanvas() {
        try {
            String hw = (android.os.Build.HARDWARE == null ? "" : android.os.Build.HARDWARE).toLowerCase(java.util.Locale.US);
            String plat = readSysProp("ro.board.platform").toLowerCase(java.util.Locale.US);
            // Only older MediaTek Helio G/P chips (Mali-G52 / PowerVR, e.g. Realme C55 mt6768)
            // have lockHardwareCanvas() black-frame issues on MediaCodec surfaces.
            // Modern Helio G99 (mt6789, Mali-G57) works smoothly with hardware canvas!
            for (String chip : new String[]{"mt6765", "mt6768", "mt6769", "mt6771", "mt6779", "mt6785"}) {
                if (hw.startsWith(chip) || plat.startsWith(chip)) return true;
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private String canvasProbeKey = "";
    private boolean canvasProbeResult = true;

    /**
     * Some GPUs silently render black when a hardware bitmap is drawn onto an encoder surface.
     * Encodes the real first frame both ways and compares sizes: a black picture compresses to
     * almost nothing. Runs once per recording size for the lifetime of this service.
     */
    private boolean hardwareCanvasWorks(Bitmap frame, Rect crop, int w, int h, int bitrate, int fps) {
        if (frame.getConfig() != Bitmap.Config.HARDWARE) return true;
        String key = w + "x" + h;
        if (key.equals(canvasProbeKey)) return canvasProbeResult;
        int hardware;
        try {
            hardware = encodedSize(frame, crop, w, h, bitrate, fps, true);
        } catch (Throwable t) {
            Log.w(TAG, "Hardware canvas probe failed: " + rootMessage(t));
            hardware = 0;
        }
        int software;
        try {
            software = encodedSize(frame, crop, w, h, bitrate, fps, false);
        } catch (Throwable t) {
            return true; // the software path is unusable here, so there is nothing to switch to
        }
        if (software < 8192) return true; // nearly blank screen: inconclusive, probe again next time
        canvasProbeKey = key;
        canvasProbeResult = hardware * 5L >= software;
        Log.i(TAG, "Canvas probe " + key + ": hardware=" + hardware + "B software=" + software + "B");
        return canvasProbeResult;
    }

    private int encodedSize(Bitmap frame, Rect crop, int w, int h, int bitrate, int fps, boolean hardware) throws Exception {
        VideoEncoder enc = createVideoEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, null, w, h, bitrate, fps);
        try {
            Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            int biggest = 0;
            // Hardware drawing is asynchronous and some encoders hold frames back, so send several
            for (int i = 0; i < 4; i++) {
                boolean usedHardware = drawFrameAspectFit(enc.surface, frame, crop, enc.width, enc.height, paint, hardware, false);
                if (hardware && !usedHardware) return 0;
                Thread.sleep(40);
            }
            enc.codec.signalEndOfInputStream();
            long deadline = SystemClock.elapsedRealtime() + 1200L;
            while (SystemClock.elapsedRealtime() < deadline) {
                int idx = enc.codec.dequeueOutputBuffer(info, 20_000L);
                if (idx < 0) continue;
                if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) biggest = Math.max(biggest, info.size);
                enc.codec.releaseOutputBuffer(idx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
            return biggest;
        } finally {
            enc.release();
        }
    }

    private void runRecordLoop(ParcelFileDescriptor pfd, ParcelFileDescriptor audioPcmInFd,
                               RawCapture firstCapture, Rect srcCrop,
                               int encW, int encH, int fps, int bitrate, boolean useHevc, boolean showTouches) {
        MediaCodec videoCodec = null;
        Surface inputSurface = null;
        MediaMuxer muxer = null;
        MuxerState muxerState = null;
        Thread audioThread = null;
        Thread audioDiscard = null;
        AtomicBoolean audioReady = new AtomicBoolean(false);
        MediaCodec audioCodec = null;

        int prevShowTouches = -1;
        if (showTouches) {
            prevShowTouches = readShowTouches();
            rememberShowTouches(prevShowTouches);
            setShowTouches(1);
            java.util.Arrays.fill(liveTouchActive, false);
            touchTrackingForRecording = true;
            ensureDetectorRunning();
        }

        int videoTrackIndex = -1;
        MediaCodec.BufferInfo videoInfo = new MediaCodec.BufferInfo();
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);
        long framePeriodMs = 1000L / fps;
        boolean useHardwareCanvas = !shouldAvoidHardwareRecordCanvas();
        long[] lastVideoPtsUs = new long[]{-1L, -1L}; // [0]=lastAdjustedPts, [1]=firstRawPts

        // A chosen area only makes sense in the orientation it was chosen in
        final int areaScreenW = firstCapture.bitmap.getWidth();
        final int areaScreenH = firstCapture.bitmap.getHeight();

        try {
            if (audioPcmInFd != null) audioDiscard = discardAudioUntil(audioPcmInFd, audioReady);
            if (useHardwareCanvas) {
                useHardwareCanvas = hardwareCanvasWorks(firstCapture.bitmap, srcCrop, encW, encH, bitrate, fps);
            }
            VideoEncoder encoder = createBestVideoEncoder(useHevc, encW, encH, bitrate, fps);
            videoCodec = encoder.codec;
            inputSurface = encoder.surface;
            encW = encoder.width;
            encH = encoder.height;

            boolean hasAudio = false;
            if (audioPcmInFd != null) {
                try {
                    MediaFormat aFmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, 44100, 1);
                    aFmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                    aFmt.setInteger(MediaFormat.KEY_BIT_RATE, 128_000);
                    aFmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
                    audioCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
                    audioCodec.configure(aFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                    audioCodec.start();
                    hasAudio = true;
                } catch (Throwable audioErr) {
                    Log.w(TAG, "AAC encoder init failed, continuing video-only: " + audioErr.getMessage());
                    if (audioCodec != null) { try { audioCodec.release(); } catch (Throwable ignored) {} audioCodec = null; }
                    audioReady.set(true);
                    if (audioDiscard != null) audioDiscard.join(500);
                    closeQuietly(audioPcmInFd);
                    audioPcmInFd = null;
                }
            }

            muxer = new MediaMuxer(pfd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            muxerState = new MuxerState(muxer, hasAudio ? 2 : 1);

            if (hasAudio) {
                final ParcelFileDescriptor fAudioIn = audioPcmInFd;
                final MediaCodec acFinal = audioCodec;
                final MuxerState msFinal = muxerState;
                audioPcmInFd = null; // owned by audioThread
                audioReady.set(true);
                if (audioDiscard != null) audioDiscard.join(500);
                audioThread = new Thread(() -> runAudioPipeEncodeLoop(fAudioIn, acFinal, msFinal), "SecureAudioEncLoop");
                audioThread.start();
            }

            useHardwareCanvas = drawFrameAspectFit(inputSurface, firstCapture.bitmap, srcCrop, encW, encH, paint, useHardwareCanvas, showTouches);
            firstCapture.close();
            firstCapture = null;
            recordedFrames++;
            firstFrameLatch.countDown();
            videoTrackIndex = drainVideoEncoder(videoCodec, muxerState, videoInfo, videoTrackIndex, lastVideoPtsUs, false);

            long lastTickMs = SystemClock.elapsedRealtime();
            long lastGoodFrameMs = lastTickMs;
            long lastSpaceCheckMs = lastTickMs;

            while (recording.get()) {
                long now = SystemClock.elapsedRealtime();
                if (paused.get()) {
                    lastTickMs = now;
                    lastGoodFrameMs = now;
                    try { Thread.sleep(80); } catch (InterruptedException ignored) { break; }
                    continue;
                }
                if (now - lastSpaceCheckMs > 2000L) {
                    lastSpaceCheckMs = now;
                    if (freeBytes(pfd) < MIN_FREE_BYTES) {
                        stoppedForSpace = true;
                        recording.set(false);
                        break;
                    }
                }
                activeElapsedMs += Math.max(0L, now - lastTickMs);
                lastTickMs = now;

                videoTrackIndex = drainVideoEncoder(videoCodec, muxerState, videoInfo, videoTrackIndex, lastVideoPtsUs, false);

                long frameStart = SystemClock.elapsedRealtime();
                RawCapture raw = null;
                try {
                    raw = captureRaw(false);
                    if (raw != null && raw.bitmap != null) {
                        boolean turned = raw.bitmap.getWidth() != areaScreenW || raw.bitmap.getHeight() != areaScreenH;
                        useHardwareCanvas = drawFrameAspectFit(inputSurface, raw.bitmap, turned ? null : srcCrop, encW, encH, paint, useHardwareCanvas, showTouches);
                        recordedFrames++;
                        lastGoodFrameMs = SystemClock.elapsedRealtime();
                    }
                } catch (Throwable frameErr) {
                    Log.w(TAG, "Skipped one frame: " + rootMessage(frameErr));
                } finally {
                    if (raw != null) raw.close();
                }
                if (SystemClock.elapsedRealtime() - lastGoodFrameMs > 15_000L) {
                    Log.w(TAG, "No frame captured for 15s, saving what was recorded so far");
                    recording.set(false);
                    break;
                }

                // Yield at least 12ms so WindowManagerService & touch input stay responsive while allowing 24-30 FPS
                long elapsed = SystemClock.elapsedRealtime() - frameStart;
                long sleepMs = Math.max(12L, framePeriodMs - elapsed);
                try {
                    Thread.sleep(sleepMs);
                } catch (InterruptedException ignored) {
                    break;
                }
            }

            if (audioThread != null) {
                try { audioThread.join(2500); } catch (InterruptedException ignored) {}
            }

            videoCodec.signalEndOfInputStream();
            drainVideoEncoder(videoCodec, muxerState, videoInfo, videoTrackIndex, lastVideoPtsUs, true);
            Log.i(TAG, "Recording done: frames=" + recordedFrames + " ms=" + activeElapsedMs + " audio=" + hasAudio + " hw=" + useHardwareCanvas);
        } catch (Throwable t) {
            Log.e(TAG, "record loop failed", t);
            lastRecordError = rootMessage(t);
        } finally {
            recording.set(false);
            firstFrameLatch.countDown();
            paused.set(false);
            audioReady.set(true);
            if (audioDiscard != null) {
                try { audioDiscard.join(500); } catch (InterruptedException ignored) {}
            }
            touchTrackingForRecording = false;
            java.util.Arrays.fill(liveTouchActive, false);
            if (showTouches && !gestureEnabled.get()) {
                stopAllGestureProcesses();
            }
            if (showTouches && prevShowTouches >= 0) {
                setShowTouches(prevShowTouches);
                rememberShowTouches(-1);
            }
            if (firstCapture != null) {
                firstCapture.close();
            }
            closeQuietly(audioPcmInFd);
            if (audioThread != null) {
                // The audio thread must be done with the codec and muxer before they are released.
                try { audioThread.join(2500); } catch (InterruptedException ignored) {}
            }
            if (muxer != null) {
                String unplayable = muxerState == null ? "recorder did not start" : muxerState.finish();
                if (unplayable == null) {
                    if (lastRecordError != null) Log.w(TAG, "Recording ended early but was saved: " + lastRecordError);
                    lastRecordError = null; // a playable file must never be reported as a failure and deleted
                } else if (lastRecordError == null) {
                    lastRecordError = unplayable;
                }
                try { muxer.release(); } catch (Throwable ignored) {}
            }
            // The file is complete now, so nothing below can damage it. Release the surface before the
            // codec (see VideoEncoder.release).
            if (inputSurface != null) {
                try { inputSurface.release(); } catch (Throwable ignored) {}
            }
            if (videoCodec != null) {
                try { videoCodec.stop(); } catch (Throwable ignored) {}
                try { videoCodec.release(); } catch (Throwable ignored) {}
            }
            if (audioCodec != null) {
                try { audioCodec.stop(); } catch (Throwable ignored) {}
                try { audioCodec.release(); } catch (Throwable ignored) {}
            }
            closeQuietly(pfd);
        }
    }

    /**
     * Discards audio while the encoder is still being prepared. A full pipe would block the app's
     * audio thread, lose samples and leave the whole recording out of sync.
     */
    private static Thread discardAudioUntil(ParcelFileDescriptor audioInFd, AtomicBoolean ready) {
        Thread t = new Thread(() -> {
            byte[] sink = new byte[8192];
            // Not closed here: the encoder loop takes over the same descriptor
            FileInputStream in = new FileInputStream(audioInFd.getFileDescriptor());
            try {
                while (!ready.get()) {
                    int available = in.available();
                    if (available > 0) {
                        if (in.read(sink, 0, Math.min(available, sink.length)) <= 0) return;
                    } else {
                        Thread.sleep(5);
                    }
                }
            } catch (Throwable ignored) {}
        }, "SecureAudioDiscard");
        t.start();
        return t;
    }

    private void runAudioPipeEncodeLoop(ParcelFileDescriptor audioInFd, MediaCodec ac, MuxerState ms) {
        byte[] pcm = new byte[4096];
        MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();
        int audioTrackIndex = -1;
        long totalSamples = 0L;
        long[] audioPtsState = new long[]{-1L, 0L}; // [0]=last written PTS, [1]=capture time of sample 0
        final long sampleRate = 44100L;

        try (ParcelFileDescriptor autoClose = audioInFd;
             FileInputStream fis = new FileInputStream(autoClose.getFileDescriptor())) {
            // Audio queued while the encoder was starting is older than the first video frame.
            int stale;
            while (recording.get() && (stale = fis.available()) > 0) {
                if (fis.read(pcm, 0, Math.min(stale, pcm.length)) <= 0) break;
            }
            audioPtsState[1] = System.nanoTime() / 1000L;
            while (recording.get()) {
                int read = fis.read(pcm, 0, pcm.length);
                if (read <= 0) break;

                int offset = 0;
                while (offset < read && recording.get()) {
                    int inIdx = ac.dequeueInputBuffer(10_000L);
                    if (inIdx >= 0) {
                        ByteBuffer inBuf = ac.getInputBuffer(inIdx);
                        if (inBuf != null) {
                            inBuf.clear();
                            int chunk = Math.min(read - offset, inBuf.remaining());
                            inBuf.put(pcm, offset, chunk);
                            long ptsUs = (totalSamples * 1_000_000L) / sampleRate;
                            totalSamples += (chunk / 2);
                            ac.queueInputBuffer(inIdx, 0, chunk, ptsUs, 0);
                            offset += chunk;
                        }
                    }
                    audioTrackIndex = drainAudioEncoder(ac, ms, aInfo, audioTrackIndex, audioPtsState, false);
                }
            }

            int eosIdx = ac.dequeueInputBuffer(10_000L);
            if (eosIdx >= 0) {
                long ptsUs = (totalSamples * 1_000_000L) / sampleRate;
                ac.queueInputBuffer(eosIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            }
            drainAudioEncoder(ac, ms, aInfo, audioTrackIndex, audioPtsState, true);
            Log.i(TAG, "Audio pipe encoded cleanly: totalSamples=" + totalSamples + " trackIdx=" + audioTrackIndex);
        } catch (Throwable t) {
            Log.w(TAG, "Audio pipe encode ended: " + t.getMessage());
        }
    }

    private static int drainAudioEncoder(MediaCodec codec, MuxerState ms, MediaCodec.BufferInfo info,
                                         int trackIndex, long[] audioPtsState, boolean endOfStream) {
        final long timeoutUs = endOfStream ? 10_000L : 0L;
        int spins = 0;
        while (true) {
            int outIdx = codec.dequeueOutputBuffer(info, timeoutUs);
            if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream || ++spins > 50) break;
            } else if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                if (trackIndex < 0) {
                    trackIndex = ms.addTrackAndMaybeStart(codec.getOutputFormat(), false);
                }
            } else if (outIdx >= 0) {
                spins = 0;
                ByteBuffer data = codec.getOutputBuffer(outIdx);
                if (data != null && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && info.size > 0) {
                    long base = ms.waitUntilStarted(200, false) ? ms.awaitVideoBase(200) : -1L;
                    // Both tracks share the clock of the first video frame, however slowly it was drawn
                    long offset = audioPtsState[1] - base;
                    if (Math.abs(offset) > 10_000_000L) offset = 0L; // encoder uses its own clock
                    if (base >= 0L && info.presentationTimeUs + offset >= 0L) {
                        long adj = info.presentationTimeUs + offset;
                        if (audioPtsState[0] >= 0L && adj <= audioPtsState[0]) {
                            adj = audioPtsState[0] + 1000L;
                        }
                        audioPtsState[0] = adj;
                        info.presentationTimeUs = adj;
                        data.position(info.offset);
                        data.limit(info.offset + info.size);
                        ms.writeSample(trackIndex, data, info);
                    }
                }
                codec.releaseOutputBuffer(outIdx, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break;
            }
        }
        return trackIndex;
    }

    private static final class VideoEncoder {
        final MediaCodec codec;
        final Surface surface;
        final int width;
        final int height;

        VideoEncoder(MediaCodec codec, Surface surface, int width, int height) {
            this.codec = codec;
            this.surface = surface;
            this.width = width;
            this.height = height;
        }

        void release() {
            // Surface first: it waits for the render thread, which crashes the process if it is
            // still drawing when the codec side of the surface disappears.
            try { surface.release(); } catch (Throwable ignored) {}
            try { codec.stop(); } catch (Throwable ignored) {}
            try { codec.release(); } catch (Throwable ignored) {}
        }
    }

    /** Returns the first encoder that really starts, not merely one that accepts its configuration. */
    private static VideoEncoder createBestVideoEncoder(boolean useHevc, int encW, int encH, int bitrate, int fps) throws Exception {
        Throwable lastErr = null;
        if (useHevc) {
            try {
                VideoEncoder hevc = createVideoEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC, null, encW, encH, bitrate, fps);
                // Reject HEVC if VideoCapabilities forced severe downscaling (<70% of requested width)
                if (hevc.width >= (int) (encW * 0.70f)) return hevc;
                Log.w(TAG, "HEVC clamped to " + hevc.width + "x" + hevc.height + ", falling back to AVC");
                hevc.release();
            } catch (Throwable t) {
                lastErr = t;
                Log.w(TAG, "HEVC encoder failed, falling back to AVC hardware: " + t.getMessage());
            }
        }
        try {
            return createVideoEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, null, encW, encH, bitrate, fps);
        } catch (Throwable t) {
            lastErr = t;
            Log.w(TAG, "Default AVC encoder failed: " + t.getMessage());
        }
        int[] small = fitLongEdge(encW, encH, 1280);
        int smallBitrate = Math.min(bitrate, 6_000_000);
        int smallFps = Math.min(fps, 24);
        // null = the default (hardware) encoder at 720p, then the AOSP software encoders
        for (String name : new String[]{null, "c2.android.avc.encoder", "OMX.google.h264.encoder"}) {
            try {
                VideoEncoder enc = createVideoEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, name, small[0], small[1], smallBitrate, smallFps);
                Log.i(TAG, "Using fallback AVC encoder: " + (name == null ? "default" : name) + " (" + enc.width + "x" + enc.height + ")");
                return enc;
            } catch (Throwable t) {
                lastErr = t;
                Log.w(TAG, "Fallback encoder " + name + " unavailable: " + t.getMessage());
            }
        }
        if (lastErr instanceof Exception) throw (Exception) lastErr;
        throw new IllegalStateException("No working video encoder found", lastErr);
    }

    private static int[] fitLongEdge(int w, int h, int maxEdge) {
        int longEdge = Math.max(w, h);
        if (longEdge <= maxEdge) return new int[]{w, h};
        float scale = (float) maxEdge / longEdge;
        return new int[]{Math.max(16, ((int) (w * scale)) & ~15), Math.max(16, ((int) (h * scale)) & ~15)};
    }

    private static VideoEncoder createVideoEncoder(String mime, String specificCodecName, int encW, int encH, int bitrate, int fps) throws Exception {
        MediaCodec codec = (specificCodecName != null)
                ? MediaCodec.createByCodecName(specificCodecName)
                : MediaCodec.createEncoderByType(mime);
        Surface surface = null;
        try {
            int w = encW;
            int h = encH;
            int br = bitrate;
            try {
                MediaCodecInfo.CodecCapabilities caps = codec.getCodecInfo().getCapabilitiesForType(mime);
                MediaCodecInfo.VideoCapabilities vcaps = caps != null ? caps.getVideoCapabilities() : null;
                if (vcaps != null) {
                    // Small steps from the original size: keep as much detail as the encoder allows
                    for (int step = 1; step <= 30 && !vcaps.isSizeSupported(w, h); step++) {
                        float scale = 1f - step * 0.025f;
                        if (Math.min(encW, encH) * scale < 240f) break;
                        w = Math.max(16, ((int) (encW * scale)) & ~15);
                        h = Math.max(16, ((int) (encH * scale)) & ~15);
                    }
                    if (w != encW || h != encH) {
                        Log.i(TAG, "Clamped video size to encoder VideoCapabilities: " + encW + "x" + encH + " -> " + w + "x" + h);
                    }
                    android.util.Range<Integer> brRange = vcaps.getBitrateRange();
                    if (brRange != null) {
                        int clampedBr = brRange.clamp(br);
                        if (clampedBr != br) {
                            Log.i(TAG, "Clamped bitrate to encoder VideoCapabilities: " + br + " -> " + clampedBr);
                            br = clampedBr;
                        }
                    }
                }
            } catch (Throwable ignored) {}

            MediaFormat format = MediaFormat.createVideoFormat(mime, w, h);
            format.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, br);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = codec.createInputSurface();
            codec.start();
            return new VideoEncoder(codec, surface, w, h);
        } catch (Throwable t) {
            try { codec.release(); } catch (Throwable ignored) {}
            if (surface != null) { try { surface.release(); } catch (Throwable ignored) {} }
            throw t;
        }
    }

    /**
     * Aspect-fit centered drawing: preserves proper proportions with clean black letterboxing
     * if screen rotates mid-recording, while staying GPU-to-GPU via lockHardwareCanvas().
     */
    private boolean drawFrameAspectFit(Surface surface, Bitmap bmp, Rect srcCrop, int encW, int encH, Paint paint, boolean tryHw, boolean showTouches) {
        int bw = (srcCrop != null) ? srcCrop.width() : bmp.getWidth();
        int bh = (srcCrop != null) ? srcCrop.height() : bmp.getHeight();
        RectF dst = computeAspectFitRect(bw, bh, encW, encH);
        boolean needsLetterbox = (Math.abs(dst.width() - encW) > 2f || Math.abs(dst.height() - encH) > 2f);

        if (tryHw) {
            try {
                Canvas canvas = surface.lockHardwareCanvas();
                try {
                    if (needsLetterbox) canvas.drawColor(Color.BLACK);
                    canvas.drawBitmap(bmp, srcCrop, dst, paint);
                    if (showTouches) drawTouchIndicators(canvas, bmp, srcCrop, dst, encW, encH);
                } finally {
                    surface.unlockCanvasAndPost(canvas);
                }
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "Hardware canvas unavailable, switching to software: " + t.getMessage());
            }
        }
        Bitmap swBmp = bmp.getConfig() == Bitmap.Config.HARDWARE
                ? bmp.copy(Bitmap.Config.ARGB_8888, false)
                : bmp;
        if (swBmp != null) {
            try {
                Canvas canvas = surface.lockCanvas(null);
                try {
                    if (needsLetterbox) canvas.drawColor(Color.BLACK);
                    canvas.drawBitmap(swBmp, srcCrop, dst, paint);
                    if (showTouches) drawTouchIndicators(canvas, swBmp, srcCrop, dst, encW, encH);
                } finally {
                    surface.unlockCanvasAndPost(canvas);
                }
            } finally {
                if (swBmp != bmp) swBmp.recycle();
            }
        }
        return false;
    }

    private void drawTouchIndicators(Canvas canvas, Bitmap bmp, Rect srcCrop, RectF dst, int encW, int encH) {
        int bmpW = bmp.getWidth();
        int bmpH = bmp.getHeight();
        if (bmpW <= 0 || bmpH <= 0) return;

        float radius = Math.max(14f, Math.min(encW, encH) * 0.022f);
        if (Math.abs(radius - lastTouchPaintRadius) > 0.5f) {
            lastTouchPaintRadius = radius;
            touchShadowPaint.setStrokeWidth(Math.max(2.5f, radius * 0.16f));
            touchRingPaint.setStrokeWidth(Math.max(2f, radius * 0.12f));
        }

        for (int s = 0; s < 10; s++) {
            if (!liveTouchActive[s]) continue;
            float bx = liveTouchNormX[s] * bmpW;
            float by = liveTouchNormY[s] * bmpH;
            float vx, vy;
            if (srcCrop != null) {
                if (bx < srcCrop.left - radius || bx > srcCrop.right + radius
                        || by < srcCrop.top - radius || by > srcCrop.bottom + radius) {
                    continue;
                }
                vx = dst.left + ((bx - srcCrop.left) / Math.max(1f, (float) srcCrop.width())) * dst.width();
                vy = dst.top + ((by - srcCrop.top) / Math.max(1f, (float) srcCrop.height())) * dst.height();
            } else {
                vx = dst.left + (bx / bmpW) * dst.width();
                vy = dst.top + (by / bmpH) * dst.height();
            }
            canvas.drawCircle(vx, vy, radius + 1.5f, touchShadowPaint);
            canvas.drawCircle(vx, vy, radius, touchFillPaint);
            canvas.drawCircle(vx, vy, radius, touchRingPaint);
        }
    }

    private static RectF computeAspectFitRect(int srcW, int srcH, int dstW, int dstH) {
        if (srcW <= 0 || srcH <= 0) return new RectF(0, 0, dstW, dstH);
        float scale = Math.min((float) dstW / srcW, (float) dstH / srcH);
        float w = srcW * scale;
        float h = srcH * scale;
        float left = (dstW - w) * 0.5f;
        float top = (dstH - h) * 0.5f;
        return new RectF(left, top, left + w, top + h);
    }

    private int drainVideoEncoder(MediaCodec codec, MuxerState ms, MediaCodec.BufferInfo info,
                                  int trackIndex, long[] lastPtsUs, boolean endOfStream) {
        final long timeoutUs = endOfStream ? 10_000L : 0L;
        int eosSpins = 0;
        while (true) {
            int outIndex = codec.dequeueOutputBuffer(info, timeoutUs);
            if (outIndex == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!endOfStream || ++eosSpins > 150) {
                    break;
                }
            } else if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                eosSpins = 0;
                if (trackIndex < 0) {
                    trackIndex = ms.addTrackAndMaybeStart(codec.getOutputFormat(), true);
                }
            } else if (outIndex >= 0) {
                eosSpins = 0;
                ByteBuffer encodedData = codec.getOutputBuffer(outIndex);
                if (encodedData != null) {
                    if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                        info.size = 0;
                    }
                    if (info.size != 0) {
                        ms.waitUntilStarted(1500, true);
                        // Rebase Surface uptime PTS to 00:00:00 so Video & Audio share the exact same timeline!
                        if (lastPtsUs[1] < 0L) {
                            lastPtsUs[1] = info.presentationTimeUs;
                            ms.setVideoBase(info.presentationTimeUs);
                        }
                        // Subtract first frame uptime AND paused duration
                        long adjustedPts = Math.max(0L, (info.presentationTimeUs - lastPtsUs[1]) - accumulatedPauseUs);
                        if (lastPtsUs[0] >= 0L && adjustedPts <= lastPtsUs[0]) {
                            adjustedPts = lastPtsUs[0] + 1000L;
                        }
                        lastPtsUs[0] = adjustedPts;
                        info.presentationTimeUs = adjustedPts;

                        encodedData.position(info.offset);
                        encodedData.limit(info.offset + info.size);
                        ms.writeSample(trackIndex, encodedData, info);
                    }
                }
                codec.releaseOutputBuffer(outIndex, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                    break;
                }
            }
        }
        return trackIndex;
    }

    private static final java.io.File SHOW_TOUCHES_BACKUP = new java.io.File("/data/local/tmp/.shizushot_show_touches");

    /** Keeps the user's own "show touches" value on disk in case this service dies while recording. */
    private static void rememberShowTouches(int value) {
        if (value < 0) {
            //noinspection ResultOfMethodCallIgnored
            SHOW_TOUCHES_BACKUP.delete();
            return;
        }
        try (FileOutputStream fos = new FileOutputStream(SHOW_TOUCHES_BACKUP)) {
            fos.write('0' + value);
        } catch (Throwable ignored) {}
    }

    private static void restoreShowTouches() {
        if (!SHOW_TOUCHES_BACKUP.exists()) return;
        try (FileInputStream fis = new FileInputStream(SHOW_TOUCHES_BACKUP)) {
            setShowTouches(fis.read() == '1' ? 1 : 0);
        } catch (Throwable ignored) {}
        rememberShowTouches(-1);
    }

    private static int readShowTouches() {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"settings", "get", "system", "show_touches"});
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line = br.readLine();
                p.waitFor();
                if (line != null && line.trim().equals("1")) return 1;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static void setShowTouches(int val) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"settings", "put", "system", "show_touches", String.valueOf(val)});
            p.waitFor();
        } catch (Throwable ignored) {}
    }

    private static final class RawCapture {
        final Bitmap bitmap;
        final AutoCloseable hardwareBuffer;
        final boolean containsSecure;

        RawCapture(Bitmap bitmap, AutoCloseable hardwareBuffer, boolean containsSecure) {
            this.bitmap = bitmap;
            this.hardwareBuffer = hardwareBuffer;
            this.containsSecure = containsSecure;
        }

        void close() {
            if (bitmap != null && !bitmap.isRecycled()) {
                try { bitmap.recycle(); } catch (Throwable ignored) {}
            }
            if (hardwareBuffer != null) {
                try { hardwareBuffer.close(); } catch (Throwable ignored) {}
            }
        }
    }

    private static volatile boolean hiddenApisExempted = false;

    private static void exemptHiddenApis() {
        if (hiddenApisExempted) return;
        hiddenApisExempted = true;
        try {
            Class<?> vmRuntime = Class.forName("dalvik.system.VMRuntime");
            Object runtime = vmRuntime.getDeclaredMethod("getRuntime").invoke(null);
            vmRuntime.getDeclaredMethod("setHiddenApiExemptions", String[].class)
                    .invoke(runtime, (Object) new String[]{"Landroid/window/", "Landroid/view/", "Landroid/hardware/"});
        } catch (Throwable ignored) {}
    }

    private int cachedFailures = 0;
    private volatile long lastProbeAtMs = 0L;
    private final AtomicBoolean upgradeRunning = new AtomicBoolean(false);
    private int[] probedDisplaySize = null;

    /**
     * screencap cannot see protected apps, so look for a better API again once it had to be used.
     * Runs in the background: refused APIs can take seconds to answer and must not delay a capture.
     */
    private void upgradeFromScreencap() {
        if (!"Fallback:screencap".equals(lastCaptureStrategy)
                || SystemClock.elapsedRealtime() - lastProbeAtMs < 5_000L
                || !upgradeRunning.compareAndSet(false, true)) return;
        Thread t = new Thread(() -> {
            try {
                CaptureStrategy[] better = {
                        buildWindowManagerStrategy("android.window.ScreenCaptureInternal", true),
                        buildWindowManagerStrategy("android.window.ScreenCapture", false),
                        buildDisplayArgsStrategy("android.window.ScreenCaptureInternal", true),
                        buildDisplayArgsStrategy("android.window.ScreenCapture", false),
                        buildDisplayArgsStrategy("android.view.SurfaceControl", false)};
                String[] names = {"WM:ScreenCaptureInternal", "WM:ScreenCapture", "DisplayArgs:ScreenCaptureInternal",
                        "DisplayArgs:ScreenCapture", "DisplayArgs:SurfaceControl"};
                for (int i = 0; i < better.length; i++) {
                    if (better[i] == null) continue;
                    RawCapture test = null;
                    try { test = better[i].capture(); } catch (Throwable ignored) {}
                    if (test == null) continue;
                    boolean ok = test.bitmap != null;
                    test.close();
                    if (!ok) continue;
                    synchronized (this) {
                        cachedStrategy = better[i];
                        lastCaptureStrategy = names[i];
                        probedDisplaySize = getDefaultDisplaySize();
                    }
                    Log.i(TAG, "Capture upgraded from screencap to " + names[i]);
                    break;
                }
            } finally {
                lastProbeAtMs = SystemClock.elapsedRealtime();
                upgradeRunning.set(false);
            }
        }, "CaptureUpgrade");
        t.setDaemon(true);
        t.start();
    }

    private boolean shouldReprobe() {
        if (lastCaptureStrategy.startsWith("DisplayArgs:") || lastCaptureStrategy.startsWith("Legacy:")) {
            // These strategies bake in the display size, which changes on rotation and fold.
            int[] now = getDefaultDisplaySize();
            return now != null && !java.util.Arrays.equals(now, probedDisplaySize);
        }
        return false;
    }

    /** @param oneShot true for a screenshot or first frame, false for frames inside a recording */
    private synchronized RawCapture captureRaw(boolean oneShot) throws Exception {
        exemptHiddenApis();
        CaptureStrategy s = cachedStrategy;
        if (s != null && !shouldReprobe()) {
            try {
                RawCapture r = s.capture();
                if (r != null && r.bitmap != null) {
                    cachedFailures = 0;
                    upgradeFromScreencap();
                    lastCaptureResult = r.bitmap.getWidth() + "x" + r.bitmap.getHeight()
                            + " cfg=" + r.bitmap.getConfig() + " secure=" + r.containsSecure;
                    return r;
                }
            } catch (Throwable t) {
                Log.w(TAG, "Strategy[" + lastCaptureStrategy + "] failed: " + rootMessage(t));
            }
            // One lost frame must not downgrade a whole recording to the slow fallback.
            if (!oneShot && ++cachedFailures < 3) return null;
        }
        cachedStrategy = null;
        cachedFailures = 0;
        probedDisplaySize = getDefaultDisplaySize();

        CaptureStrategy[] candidates = new CaptureStrategy[]{
                buildWindowManagerStrategy("android.window.ScreenCaptureInternal", true),
                buildWindowManagerStrategy("android.window.ScreenCapture", false),
                buildDisplayArgsStrategy("android.window.ScreenCaptureInternal", true),
                buildDisplayArgsStrategy("android.window.ScreenCapture", false),
                buildDisplayArgsStrategy("android.view.SurfaceControl", false),
                buildVirtualDisplayStrategy(true), // before Legacy: more than twice as fast on Android 9
                buildLegacySurfaceControlStrategy(),
                buildVirtualDisplayStrategy(false),
                buildScreencapFallbackStrategy()
        };

        String[] names = {
                "WM:ScreenCaptureInternal", "WM:ScreenCapture",
                "DisplayArgs:ScreenCaptureInternal", "DisplayArgs:ScreenCapture",
                "DisplayArgs:SurfaceControl", "VirtualDisplay:secure",
                "Legacy:SurfaceControl", "VirtualDisplay:standard",
                "Fallback:screencap"
        };
        StringBuilder trace = new StringBuilder();
        for (int i = 0; i < candidates.length; i++) {
            CaptureStrategy candidate = candidates[i];
            if (trace.length() > 0) trace.append(" | ");
            if (candidate == null) {
                trace.append(names[i]).append("=unavail");
                Log.w(TAG, "Strategy[" + names[i] + "] not built (null)");
                continue;
            }
            try {
                RawCapture res = candidate.capture();
                if (res != null && res.bitmap != null) {
                    String summary = res.bitmap.getWidth() + "x" + res.bitmap.getHeight()
                            + " cfg=" + res.bitmap.getConfig() + " secure=" + res.containsSecure;
                    trace.append(names[i]).append("=OK(").append(summary).append(")");
                    lastCaptureStrategy = names[i];
                    lastCaptureResult = summary;
                    lastCaptureTrace = trace.toString();
                    lastProbeAtMs = SystemClock.elapsedRealtime();
                    Log.i(TAG, "Strategy[" + names[i] + "] SUCCEEDED: " + summary);
                    cachedStrategy = candidate;
                    return res;
                }
                trace.append(names[i]).append("=null");
                Log.w(TAG, "Strategy[" + names[i] + "] returned null bitmap");
            } catch (Throwable t) {
                String err = rootMessage(t);
                trace.append(names[i]).append("=err(").append(err).append(")");
                Log.w(TAG, "Strategy[" + names[i] + "] threw: " + err);
            }
        }
        lastCaptureStrategy = "failed";
        lastCaptureResult = "none";
        lastCaptureTrace = trace.toString();
        return null;
    }

    private static CaptureStrategy buildWindowManagerStrategy(String screenCaptureClassName, boolean policyIntApi) {
        try {
            Class<?> sc = Class.forName(screenCaptureClassName);
            Class<?> caCls = Class.forName(screenCaptureClassName + "$CaptureArgs");
            Class<?> cabCls = Class.forName(screenCaptureClassName + "$CaptureArgs$Builder");
            Class<?> lisCls = Class.forName(screenCaptureClassName + "$ScreenCaptureListener");

            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class)
                    .invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class)
                    .invoke(null, binder);

            Object builder = cabCls.getDeclaredConstructor().newInstance();
            invokeOptional(builder, "setCaptureSecureLayers", new Class[]{boolean.class}, true);
            invokeOptional(builder, "setAllowProtected", new Class[]{boolean.class}, true);
            invokeOptional(builder, "setSecureContentPolicy", new Class[]{int.class}, 1);
            invokeOptional(builder, "setProtectedContentPolicy", new Class[]{int.class}, 1);
            final Object captureArgs = cabCls.getMethod("build").invoke(builder);
            final Method createListener = sc.getMethod("createSyncCaptureListener");
            final Method capMethod = wm.getClass().getMethod("captureDisplay", int.class, caCls, lisCls);

            return () -> {
                Object listener = createListener.invoke(null);
                capMethod.invoke(wm, 0, captureArgs, listener);
                Object shb = readBufferWithTimeout(listener, 3500L);
                return bufferToRawCapture(shb);
            };
        } catch (Throwable t) {
            Log.w(TAG, "Strategy init err: " + rootMessage(t));
            return null;
        }
    }

    /** Prevents 8s binder hang on OEMs like Xiaomi HyperOS when a protected window is refused. */
    private static Object readBufferWithTimeout(Object listener, long timeoutMs) {
        final java.util.concurrent.atomic.AtomicReference<Object> ref = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean abandoned = new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        Thread t = new Thread(() -> {
            try {
                Object buf = listener.getClass().getMethod("getBuffer").invoke(listener);
                if (abandoned.get()) {
                    try {
                        Object hb = buf.getClass().getMethod("getHardwareBuffer").invoke(buf);
                        if (hb instanceof AutoCloseable) ((AutoCloseable) hb).close();
                    } catch (Throwable ignored) {}
                } else {
                    ref.set(buf);
                }
            } catch (Throwable ignored) {
            } finally {
                latch.countDown();
            }
        }, "CaptureWait");
        t.setDaemon(true);
        t.start();
        try {
            if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                abandoned.set(true);
                Log.w(TAG, "Capture listener timed out after " + timeoutMs + "ms");
                return null;
            }
        } catch (InterruptedException ignored) {
            abandoned.set(true);
            return null;
        }
        return ref.get();
    }

    private static CaptureStrategy buildDisplayArgsStrategy(String hostClassName, boolean policyIntApi) {
        try {
            Class<?> hostCls = Class.forName(hostClassName);
            Class<?> argsCls = Class.forName(hostClassName + "$DisplayCaptureArgs");
            Class<?> builderCls = Class.forName(hostClassName + "$DisplayCaptureArgs$Builder");
            IBinder token = getInternalDisplayToken();
            if (token == null) return null;

            Constructor<?> ctor = builderCls.getDeclaredConstructor(IBinder.class);
            ctor.setAccessible(true);
            Object builder = ctor.newInstance(token);
            invokeOptional(builder, "setCaptureSecureLayers", new Class[]{boolean.class}, true);
            invokeOptional(builder, "setAllowProtected", new Class[]{boolean.class}, true);
            invokeOptional(builder, "setSecureContentPolicy", new Class[]{int.class}, 1);
            invokeOptional(builder, "setProtectedContentPolicy", new Class[]{int.class}, 1);
            int[] sz = getDefaultDisplaySize();
            if (sz != null && sz[0] > 0 && sz[1] > 0) {
                invokeOptional(builder, "setSize", new Class[]{int.class, int.class}, sz[0], sz[1]);
                invokeOptional(builder, "setSourceCrop", new Class[]{Rect.class}, new Rect(0, 0, sz[0], sz[1]));
            }
            final Object displayArgs = builderCls.getMethod("build").invoke(builder);
            final Method capDisplay = hostCls.getMethod("captureDisplay", argsCls);

            return () -> {
                Object shb = capDisplay.invoke(null, displayArgs);
                return bufferToRawCapture(shb);
            };
        } catch (Throwable t) {
            Log.w(TAG, "Strategy init err: " + rootMessage(t));
            return null;
        }
    }

    /** These calls work in the panel's own orientation, so the rotation and crop have to be turned back. */
    private static RawCapture legacyCapture(Method m, IBinder token, Rect crop, int w, int h) throws Exception {
        int rotation = getCurrentDisplayRotation();
        boolean sideways = rotation == 1 || rotation == 3;
        Rect panelCrop = sideways ? new Rect(crop.top, crop.left, crop.bottom, crop.right) : crop;
        int panelRotation = sideways ? 4 - rotation : rotation;
        return bufferToRawCapture(m.invoke(null, token, panelCrop, w, h, false, panelRotation));
    }

    private static CaptureStrategy buildLegacySurfaceControlStrategy() {
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            int[] sz = getDefaultDisplaySize();
            final int dw = (sz != null && sz[0] > 0) ? sz[0] : 0;
            final int dh = (sz != null && sz[1] > 0) ? sz[1] : 0;
            final Rect crop = (dw > 0 && dh > 0) ? new Rect(0, 0, dw, dh) : new Rect();

            // Android 9 finds the display by itself and has no token to ask for
            if (android.os.Build.VERSION.SDK_INT <= 28) {
                Method m = sc.getDeclaredMethod("screenshot", Rect.class, int.class, int.class, int.class);
                m.setAccessible(true);
                return () -> {
                    Bitmap b = (Bitmap) m.invoke(null, new Rect(), dw, dh, getCurrentDisplayRotation());
                    return b != null ? new RawCapture(b, null, false) : null;
                };
            }
            IBinder token = getInternalDisplayToken();
            if (token == null) return null;

            // Android 11 (API 30): explicit secure-layers capture API
            try {
                Method m = sc.getDeclaredMethod("screenshotToBufferWithSecureLayersUnsafe",
                        IBinder.class, Rect.class, int.class, int.class, boolean.class, int.class);
                m.setAccessible(true);
                return () -> legacyCapture(m, token, crop, dw, dh);
            } catch (NoSuchMethodException ignored) {}

            try {
                Method m = sc.getDeclaredMethod("screenshotToBuffer", IBinder.class, Rect.class, int.class, int.class, boolean.class, int.class);
                m.setAccessible(true);
                return () -> legacyCapture(m, token, crop, dw, dh);
            } catch (NoSuchMethodException ignored) {}

        } catch (Throwable ignored) {}
        return null;
    }

    /**
     * Android 11-13 Virtual Display capture via SurfaceControl.createDisplay("ShizuShot", secure)
     * piped into an RGBA_8888 ImageReader (canonical scrcpy technique for API 30-33).
     */
    private CaptureStrategy buildVirtualDisplayStrategy(boolean secure) {
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            Method createDisplay = sc.getDeclaredMethod("createDisplay", String.class, boolean.class);
            Method openTx = sc.getDeclaredMethod("openTransaction");
            Method closeTx = sc.getDeclaredMethod("closeTransaction");
            Method setSurface = sc.getDeclaredMethod("setDisplaySurface", IBinder.class, android.view.Surface.class);
            Method setProj = sc.getDeclaredMethod("setDisplayProjection", IBinder.class, int.class, Rect.class, Rect.class);
            Method setStack = sc.getDeclaredMethod("setDisplayLayerStack", IBinder.class, int.class);
            Method destroyDisplay = sc.getDeclaredMethod("destroyDisplay", IBinder.class);
            createDisplay.setAccessible(true);
            openTx.setAccessible(true);
            closeTx.setAccessible(true);
            setSurface.setAccessible(true);
            setProj.setAccessible(true);
            setStack.setAccessible(true);
            destroyDisplay.setAccessible(true);

            return new CaptureStrategy() {
                // Opening a display for every frame limits recordings to about 18 fps, so keep it for a while
                private android.media.ImageReader reader;
                private IBinder display;
                private int width, height;
                private Bitmap latest; // a still screen sends no new frames
                private long lastUseMs;

                @Override
                public synchronized RawCapture capture() throws Exception {
                    int[] sz = getDefaultDisplaySize();
                    int w = (sz != null && sz[0] > 0) ? sz[0] : 1080;
                    int h = (sz != null && sz[1] > 0) ? sz[1] : 2280;
                    if (display == null || w != width || h != height) {
                        close();
                        open(w, h);
                        if (display == null) return null;
                    }
                    android.media.Image img = reader.acquireLatestImage();
                    for (int i = 0; img == null && latest == null && i < 100; i++) {
                        Thread.sleep(10);
                        img = reader.acquireLatestImage();
                    }
                    if (img != null) {
                        try {
                            android.media.Image.Plane plane = img.getPlanes()[0];
                            int rowPixels = plane.getRowStride() / plane.getPixelStride();
                            if (latest == null || latest.getWidth() != rowPixels) {
                                latest = Bitmap.createBitmap(rowPixels, h, Bitmap.Config.ARGB_8888);
                            }
                            latest.copyPixelsFromBuffer(plane.getBuffer());
                        } finally {
                            img.close();
                        }
                    }
                    if (latest == null) {
                        close();
                        return null;
                    }
                    lastUseMs = SystemClock.elapsedRealtime();
                    holdTimer.schedule(this::closeWhenIdle, 2500L, java.util.concurrent.TimeUnit.MILLISECONDS);
                    return new RawCapture(Bitmap.createBitmap(latest, 0, 0, w, h), null, secure);
                }

                private void open(int w, int h) throws Exception {
                    width = w;
                    height = h;
                    reader = android.media.ImageReader.newInstance(w, h, android.graphics.PixelFormat.RGBA_8888, 3);
                    display = (IBinder) createDisplay.invoke(null, "ShizuShotVD", secure);
                    if (display == null) {
                        close();
                        return;
                    }
                    Rect rect = new Rect(0, 0, w, h);
                    openTx.invoke(null);
                    try {
                        setSurface.invoke(null, display, reader.getSurface());
                        setProj.invoke(null, display, 0, rect, rect);
                        setStack.invoke(null, display, 0);
                    } finally {
                        closeTx.invoke(null);
                    }
                }

                private synchronized void closeWhenIdle() {
                    if (SystemClock.elapsedRealtime() - lastUseMs >= 2400L) close();
                }

                private void close() {
                    if (display != null) {
                        try { destroyDisplay.invoke(null, display); } catch (Throwable ignored) {}
                        display = null;
                    }
                    if (reader != null) {
                        try { reader.close(); } catch (Throwable ignored) {}
                        reader = null;
                    }
                    latest = null;
                }
            };
        } catch (Throwable t) {
            Log.w(TAG, "buildVirtualDisplayStrategy(" + secure + ") init err: " + rootMessage(t));
            return null;
        }
    }

    private static CaptureStrategy buildScreencapFallbackStrategy() {
        return () -> {
            Process p = new ProcessBuilder("/system/bin/screencap", "-p").start();
            try (java.io.InputStream is = p.getInputStream()) {
                Bitmap bmp = android.graphics.BitmapFactory.decodeStream(is);
                p.waitFor();
                return bmp != null ? new RawCapture(bmp, null, false) : null;
            } finally {
                p.destroy();
            }
        };
    }

    private static int[] getDefaultDisplaySize() {
        try {
            Class<?> dmgCls = Class.forName("android.hardware.display.DisplayManagerGlobal");
            Object dmg = dmgCls.getMethod("getInstance").invoke(null);
            Object info = dmgCls.getMethod("getDisplayInfo", int.class).invoke(dmg, 0);
            if (info != null) {
                int w = info.getClass().getField("logicalWidth").getInt(info);
                int h = info.getClass().getField("logicalHeight").getInt(info);
                if (w > 0 && h > 0) return new int[]{w, h};
            }
        } catch (Throwable ignored) {}
        try {
            IBinder binder = (IBinder) Class.forName("android.os.ServiceManager")
                    .getMethod("getService", String.class).invoke(null, "window");
            Object wm = Class.forName("android.view.IWindowManager$Stub")
                    .getMethod("asInterface", IBinder.class).invoke(null, binder);
            android.graphics.Point pt = new android.graphics.Point();
            wm.getClass().getMethod("getBaseDisplaySize", int.class, android.graphics.Point.class).invoke(wm, 0, pt);
            if (pt.x > 0 && pt.y > 0) return new int[]{pt.x, pt.y};
        } catch (Throwable ignored) {}
        return null;
    }

    private static IBinder getInternalDisplayToken() {
        try {
            Class<?> sc = Class.forName("android.view.SurfaceControl");
            try {
                Method getIds = sc.getDeclaredMethod("getPhysicalDisplayIds");
                getIds.setAccessible(true);
                long[] ids = (long[]) getIds.invoke(null);
                if (ids != null && ids.length > 0) {
                    Method getTok = sc.getDeclaredMethod("getPhysicalDisplayToken", long.class);
                    getTok.setAccessible(true);
                    return (IBinder) getTok.invoke(null, ids[0]);
                }
            } catch (Throwable ignored) {}
            Method getInt = sc.getDeclaredMethod("getInternalDisplayToken");
            getInt.setAccessible(true);
            return (IBinder) getInt.invoke(null);
        } catch (Throwable t) {
            Log.w(TAG, "Strategy init err: " + rootMessage(t));
            return null;
        }
    }

    private static RawCapture bufferToRawCapture(Object shb) throws Exception {
        if (shb == null) return null;
        boolean containsSecure = false;
        try {
            containsSecure = (boolean) shb.getClass().getMethod("containsSecureLayers").invoke(shb);
        } catch (Throwable ignored) {}
        AutoCloseable hwBuf = null;
        try {
            Object hb = shb.getClass().getMethod("getHardwareBuffer").invoke(shb);
            if (hb instanceof AutoCloseable) {
                hwBuf = (AutoCloseable) hb;
            }
        } catch (Throwable ignored) {}
        Bitmap bmp = null;
        try {
            bmp = (Bitmap) shb.getClass().getMethod("asBitmap").invoke(shb);
        } catch (NoSuchMethodException ignored) {
            // Android 11 (API 30): ScreenshotGraphicBuffer has getGraphicBuffer() + Bitmap.createHardwareBitmap(...)
            try {
                Object gb = shb.getClass().getMethod("getGraphicBuffer").invoke(shb);
                if (gb != null) {
                    Method createHw = Bitmap.class.getMethod("createHardwareBitmap", gb.getClass());
                    bmp = (Bitmap) createHw.invoke(null, gb);
                }
            } catch (Throwable t2) {
                Log.w(TAG, "ScreenshotGraphicBuffer conversion failed: " + rootMessage(t2));
            }
        }
        if (bmp == null && android.os.Build.VERSION.SDK_INT >= 29 && hwBuf instanceof android.hardware.HardwareBuffer) {
            try {
                bmp = Bitmap.wrapHardwareBuffer((android.hardware.HardwareBuffer) hwBuf, null);
            } catch (Throwable ignored) {}
        }
        if (bmp == null) {
            if (hwBuf != null) { try { hwBuf.close(); } catch (Throwable ignored) {} }
            return null;
        }
        return new RawCapture(bmp, hwBuf, containsSecure);
    }

    private static void invokeOptional(Object target, String name, Class<?>[] types, Object... args) {
        try {
            Method m = target.getClass().getMethod(name, types);
            m.setAccessible(true);
            m.invoke(target, args);
        } catch (Throwable ignored) {}
    }

    private static void closeQuietly(ParcelFileDescriptor pfd) {
        if (pfd != null) {
            try { pfd.close(); } catch (Throwable ignored) {}
        }
    }

    private static String rootMessage(Throwable t) {
        Throwable cur = t;
        while (cur instanceof InvocationTargetException && cur.getCause() != null) {
            cur = cur.getCause();
        }
        return cur.getClass().getSimpleName() + ": " + cur.getMessage();
    }
}

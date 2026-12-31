package com.secureshot.shizuku;

import android.content.Context;
import android.content.SharedPreferences;

public final class Prefs {
    private static final String NAME = "secureshot_prefs";
    private static final String KEY_DELAY_MS = "delay_ms";
    private static final String KEY_FPS = "record_fps";
    private static final String KEY_MAX_WIDTH = "record_max_width";
    private static final String KEY_BITRATE = "record_bitrate_mbps";
    private static final String KEY_USE_HEVC = "record_use_hevc";
    private static final String KEY_RECORD_MIC = "record_mic";
    private static final String KEY_RECORD_SYS = "record_sys_audio";
    private static final String KEY_SHOW_TOUCHES = "show_touches";
    private static final String KEY_STOP_SCREEN_OFF = "stop_screen_off";
    private static final String KEY_PRE_RECORD_DIALOG = "pre_record_dialog";
    private static final String KEY_FLOATING_PREVIEW = "floating_preview";
    private static final String KEY_PREVIEW_RIGHT = "preview_right";
    private static final String KEY_HIDE_SYS_BARS = "hide_sys_bars";
    private static final String KEY_HAPTIC = "haptic";
    private static final String KEY_SHUTTER_SOUND = "shutter_sound";
    private static final String KEY_USE_JPEG = "use_jpeg";
    private static final String KEY_THREE_FINGER = "three_finger_action";
    private static final String KEY_GESTURE_TYPE = "gesture_type";
    private static final String KEY_GESTURE2_ACTION = "gesture2_action";
    private static final String KEY_GESTURE2_TYPE = "gesture2_type";
    private static final String KEY_GESTURE3_TYPE = "gesture3_type";
    private static final String KEY_GESTURE4_TYPE = "gesture4_type";
    private static final String KEY_DAEMON_TOKEN = "daemon_wake_token";
    private static final String KEY_SETUP_DONE = "setup_completed";
    private static final String KEY_HOVER_ENABLED = "hover_enabled";
    private static final String KEY_HOVER_RIGHT = "hover_on_right";
    private static final String KEY_HOVER_Y = "hover_pos_y";
    private static final String KEY_SAVE_FOLDER = "save_folder";
    private static final String KEY_CUSTOM_GESTURE_FINGERS = "custom_gesture_fingers";
    private static final String KEY_CUSTOM_GESTURE_PTS = "custom_gesture_pts";

    private Prefs() {}

    private static SharedPreferences sp(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public static int getDelayMs(Context ctx) { return sp(ctx).getInt(KEY_DELAY_MS, 250); }
    public static void setDelayMs(Context ctx, int ms) { sp(ctx).edit().putInt(KEY_DELAY_MS, ms).apply(); }

    // Optimal default: 24 FPS (smooth, low CPU/GPU, zero UI stutter)
    public static int getRecordFps(Context ctx) { return sp(ctx).getInt(KEY_FPS, 24); }
    public static void setRecordFps(Context ctx, int fps) { sp(ctx).edit().putInt(KEY_FPS, fps).apply(); }

    public static int getRecordMaxWidth(Context ctx) { return sp(ctx).getInt(KEY_MAX_WIDTH, 1080); }
    public static void setRecordMaxWidth(Context ctx, int w) { sp(ctx).edit().putInt(KEY_MAX_WIDTH, w).apply(); }

    public static int getRecordBitrateMbps(Context ctx) { return sp(ctx).getInt(KEY_BITRATE, 16); }
    public static void setRecordBitrateMbps(Context ctx, int mbps) { sp(ctx).edit().putInt(KEY_BITRATE, mbps).apply(); }

    public static boolean isUseHevc(Context ctx) { return sp(ctx).getBoolean(KEY_USE_HEVC, false); }
    public static void setUseHevc(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_USE_HEVC, v).apply(); }

    public static boolean isRecordMic(Context ctx) { return sp(ctx).getBoolean(KEY_RECORD_MIC, false); }
    public static void setRecordMic(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_RECORD_MIC, v).apply(); }

    public static boolean isRecordSysAudio(Context ctx) { return sp(ctx).getBoolean(KEY_RECORD_SYS, true); }
    public static void setRecordSysAudio(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_RECORD_SYS, v).apply(); }

    public static boolean isShowTouches(Context ctx) { return sp(ctx).getBoolean(KEY_SHOW_TOUCHES, false); }
    public static void setShowTouches(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_SHOW_TOUCHES, v).apply(); }

    public static boolean isStopOnScreenOff(Context ctx) { return sp(ctx).getBoolean(KEY_STOP_SCREEN_OFF, true); }
    public static void setStopOnScreenOff(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_STOP_SCREEN_OFF, v).apply(); }

    public static boolean isPreRecordDialogEnabled(Context ctx) { return sp(ctx).getBoolean(KEY_PRE_RECORD_DIALOG, true); }
    public static void setPreRecordDialogEnabled(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_PRE_RECORD_DIALOG, v).apply(); }

    public static boolean isFloatingPreviewEnabled(Context ctx) { return sp(ctx).getBoolean(KEY_FLOATING_PREVIEW, true); }
    public static void setFloatingPreviewEnabled(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_FLOATING_PREVIEW, v).apply(); }

    public static boolean isPreviewOnRight(Context ctx) { return sp(ctx).getBoolean(KEY_PREVIEW_RIGHT, true); }
    public static void setPreviewOnRight(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_PREVIEW_RIGHT, v).apply(); }

    public static boolean isHideSystemBars(Context ctx) { return sp(ctx).getBoolean(KEY_HIDE_SYS_BARS, false); }
    public static void setHideSystemBars(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_HIDE_SYS_BARS, v).apply(); }

    public static boolean isHapticEnabled(Context ctx) { return sp(ctx).getBoolean(KEY_HAPTIC, true); }
    public static void setHapticEnabled(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_HAPTIC, v).apply(); }

    public static boolean isShutterSoundEnabled(Context ctx) { return sp(ctx).getBoolean(KEY_SHUTTER_SOUND, false); }
    public static void setShutterSoundEnabled(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_SHUTTER_SOUND, v).apply(); }

    // Default PNG (lossless, crisp text in chats & incognito)
    public static boolean isJpegFormat(Context ctx) { return sp(ctx).getBoolean(KEY_USE_JPEG, false); }
    public static void setJpegFormat(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_USE_JPEG, v).apply(); }

    // 0 = Off, 1 = Full Screenshot, 2 = Partial Screenshot, 3 = Screen Record, 4 = Area Record
    public static int getThreeFingerAction(Context ctx) { return sp(ctx).getInt(KEY_THREE_FINGER, 1); }
    public static void setThreeFingerAction(Context ctx, int action) { sp(ctx).edit().putInt(KEY_THREE_FINGER, action).apply(); }

    // 0 = Off, 1 = 3-Finger Down, 2 = 3-Finger Right (default - no OnePlus conflict),
    // 3 = 3-Finger Left, 4 = 3-Finger Up, 5 = 3-Finger Long-Press, 6 = 4-Finger Down
    public static int getGestureType(Context ctx) { return sp(ctx).getInt(KEY_GESTURE_TYPE, 2); }
    public static void setGestureType(Context ctx, int type) { sp(ctx).edit().putInt(KEY_GESTURE_TYPE, type).apply(); }

    /**
     * On a fresh install, moves default gestures the phone itself already uses (for example split
     * screen on HyperOS) to free ones. Gestures the user picked are never touched.
     */
    public static boolean avoidSystemGestures(Context ctx, String conflictCsv) {
        SharedPreferences p = sp(ctx);
        if (p.contains(KEY_GESTURE_TYPE) || p.contains(KEY_GESTURE2_TYPE)) return false;
        java.util.Set<String> used = new java.util.HashSet<>(java.util.Arrays.asList(conflictCsv.split(",")));
        int first = getGestureType(ctx);
        int second = getGesture2Type(ctx);
        if (!used.contains(String.valueOf(first)) && !used.contains(String.valueOf(second))) return false;
        java.util.List<Integer> free = new java.util.ArrayList<>();
        for (int t : new int[]{first, second, 6, 8, 4, 1}) {
            if (!used.contains(String.valueOf(t)) && !free.contains(t)) free.add(t);
        }
        if (free.size() < 2) return false;
        p.edit().putInt(KEY_GESTURE_TYPE, free.get(0)).putInt(KEY_GESTURE2_TYPE, free.get(1)).apply();
        return true;
    }

    // Second independent gesture (default 3 = 3-Finger Left, default action = 3 Screen Record)
    public static int getGesture2Type(Context ctx) {
        SharedPreferences p = sp(ctx);
        if (p.contains(KEY_GESTURE2_TYPE)) return p.getInt(KEY_GESTURE2_TYPE, 3);
        return getGestureType(ctx) == 3 ? 0 : 3;
    }
    public static void setGesture2Type(Context ctx, int type) { sp(ctx).edit().putInt(KEY_GESTURE2_TYPE, type).apply(); }

    public static int getGesture2Action(Context ctx) { return sp(ctx).getInt(KEY_GESTURE2_ACTION, 3); }
    public static void setGesture2Action(Context ctx, int action) { sp(ctx).edit().putInt(KEY_GESTURE2_ACTION, action).apply(); }

    // Dedicated gestures, off by default: 3 = partial screenshot, 4 = scrolling screenshot
    public static int getGesture3Type(Context ctx) { return sp(ctx).getInt(KEY_GESTURE3_TYPE, 0); }
    public static void setGesture3Type(Context ctx, int type) { sp(ctx).edit().putInt(KEY_GESTURE3_TYPE, type).apply(); }
    public static int getGesture4Type(Context ctx) { return sp(ctx).getInt(KEY_GESTURE4_TYPE, 0); }
    public static void setGesture4Type(Context ctx, int type) { sp(ctx).edit().putInt(KEY_GESTURE4_TYPE, type).apply(); }

    public static boolean isAnyGestureEnabled(Context ctx) {
        return (getThreeFingerAction(ctx) > 0 && getGestureType(ctx) > 0)
                || (getGesture2Action(ctx) > 0 && getGesture2Type(ctx) > 0)
                || getGesture3Type(ctx) > 0 || getGesture4Type(ctx) > 0;
    }

    public static synchronized String getDaemonToken(Context ctx) {
        SharedPreferences p = sp(ctx);
        String tok = p.getString(KEY_DAEMON_TOKEN, null);
        if (tok == null || tok.isEmpty()) {
            tok = java.util.UUID.randomUUID().toString().replace("-", "");
            p.edit().putString(KEY_DAEMON_TOKEN, tok).apply();
        }
        return tok;
    }

    // URI of the recording in progress, so it can be recovered if the app is killed
    public static String getPendingVideo(Context ctx) { return sp(ctx).getString("pending_video", ""); }
    public static void setPendingVideo(Context ctx, String uri) { sp(ctx).edit().putString("pending_video", uri).apply(); }

    public static boolean isRootNoticeShown(Context ctx) { return sp(ctx).getBoolean("root_notice_shown", false); }
    public static void setRootNoticeShown(Context ctx) { sp(ctx).edit().putBoolean("root_notice_shown", true).apply(); }

    public static boolean isSetupCompleted(Context ctx) { return sp(ctx).getBoolean(KEY_SETUP_DONE, false); }
    public static void setSetupCompleted(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_SETUP_DONE, v).apply(); }

    public static boolean isHoverButtonEnabled(Context ctx) { return sp(ctx).getBoolean(KEY_HOVER_ENABLED, false); }
    public static void setHoverButtonEnabled(Context ctx, boolean v) { sp(ctx).edit().putBoolean(KEY_HOVER_ENABLED, v).apply(); }

    public static final int HOVER_POS_RIGHT = 0;
    public static final int HOVER_POS_LEFT = 1;
    public static final int HOVER_POS_TOP = 2;

    private static final String KEY_HOVER_POS = "hover_position";
    private static final String KEY_HOVER_X = "hover_pos_x";
    private static final String KEY_HOVER_HORIZONTAL = "hover_horizontal";

    public static int getHoverPosition(Context ctx) {
        if (sp(ctx).contains(KEY_HOVER_POS)) {
            return sp(ctx).getInt(KEY_HOVER_POS, HOVER_POS_RIGHT);
        }
        return isHoverOnRight(ctx) ? HOVER_POS_RIGHT : HOVER_POS_LEFT;
    }

    public static void setHoverPosition(Context ctx, int pos) {
        sp(ctx).edit()
                .putInt(KEY_HOVER_POS, pos)
                .putBoolean(KEY_HOVER_RIGHT, pos == HOVER_POS_RIGHT)
                .putBoolean(KEY_HOVER_HORIZONTAL, pos == HOVER_POS_TOP)
                .remove(KEY_HOVER_X)
                .remove(KEY_HOVER_Y)
                .apply();
    }

    public static boolean isHoverHorizontal(Context ctx) {
        if (sp(ctx).contains(KEY_HOVER_HORIZONTAL)) {
            return sp(ctx).getBoolean(KEY_HOVER_HORIZONTAL, false);
        }
        return getHoverPosition(ctx) == HOVER_POS_TOP;
    }

    public static void setHoverHorizontal(Context ctx, boolean h) {
        sp(ctx).edit().putBoolean(KEY_HOVER_HORIZONTAL, h).apply();
    }

    public static int getHoverX(Context ctx, int defaultX) { return sp(ctx).getInt(KEY_HOVER_X, defaultX); }
    public static void setHoverX(Context ctx, int x) { sp(ctx).edit().putInt(KEY_HOVER_X, x).apply(); }

    public static boolean isHoverOnRight(Context ctx) { return sp(ctx).getBoolean(KEY_HOVER_RIGHT, true); }
    public static void setHoverOnRight(Context ctx, boolean v) {
        sp(ctx).edit()
                .putBoolean(KEY_HOVER_RIGHT, v)
                .putInt(KEY_HOVER_POS, v ? HOVER_POS_RIGHT : HOVER_POS_LEFT)
                .apply();
    }

    public static int getHoverY(Context ctx, int defaultY) { return sp(ctx).getInt(KEY_HOVER_Y, defaultY); }
    public static void setHoverY(Context ctx, int y) { sp(ctx).edit().putInt(KEY_HOVER_Y, y).apply(); }

    public static String getSaveFolder(Context ctx) {
        String f = sp(ctx).getString(KEY_SAVE_FOLDER, "Screenshots");
        if (f == null || f.trim().isEmpty()) return "Screenshots";
        return f.trim();
    }

    public static void setSaveFolder(Context ctx, String folder) {
        String clean = folder == null ? "Screenshots" : folder.trim().replaceAll("^/+|/+$", "");
        if (clean.isEmpty()) clean = "Screenshots";
        sp(ctx).edit().putString(KEY_SAVE_FOLDER, clean).apply();
    }

    public static String getImageRelativePath(Context ctx) {
        String f = getSaveFolder(ctx);
        if (f.equals("DCIM") || f.equals("Pictures") || f.startsWith("DCIM/") || f.startsWith("Pictures/")) return f;
        if (f.startsWith("Movies/")) {
            String sub = f.substring("Movies/".length());
            return sub.isEmpty() ? android.os.Environment.DIRECTORY_PICTURES : android.os.Environment.DIRECTORY_PICTURES + "/" + sub;
        }
        return android.os.Environment.DIRECTORY_PICTURES + "/" + f;
    }

    public static String getVideoRelativePath(Context ctx) {
        String f = getSaveFolder(ctx);
        if (f.equals("DCIM") || f.equals("Movies") || f.startsWith("DCIM/") || f.startsWith("Movies/")) return f;
        if (f.startsWith("Pictures/")) {
            String sub = f.substring("Pictures/".length());
            return sub.isEmpty() ? android.os.Environment.DIRECTORY_MOVIES : android.os.Environment.DIRECTORY_MOVIES + "/" + sub;
        }
        return android.os.Environment.DIRECTORY_MOVIES + "/" + f;
    }

    public static int getCustomGestureFingers(Context ctx) { return sp(ctx).getInt(KEY_CUSTOM_GESTURE_FINGERS, 3); }
    public static void setCustomGestureFingers(Context ctx, int f) { sp(ctx).edit().putInt(KEY_CUSTOM_GESTURE_FINGERS, f).apply(); }

    public static String getCustomGesturePoints(Context ctx) { return sp(ctx).getString(KEY_CUSTOM_GESTURE_PTS, ""); }
    public static void setCustomGesturePoints(Context ctx, String csv) { sp(ctx).edit().putString(KEY_CUSTOM_GESTURE_PTS, csv == null ? "" : csv).apply(); }

    public static void resetCaptureDefaults(Context ctx) {
        sp(ctx).edit()
                .remove(KEY_DELAY_MS)
                .remove(KEY_FPS)
                .remove(KEY_MAX_WIDTH)
                .remove(KEY_BITRATE)
                .remove(KEY_USE_HEVC)
                .remove(KEY_RECORD_MIC)
                .remove(KEY_RECORD_SYS)
                .remove(KEY_SHOW_TOUCHES)
                .remove(KEY_STOP_SCREEN_OFF)
                .remove(KEY_PRE_RECORD_DIALOG)
                .remove(KEY_FLOATING_PREVIEW)
                .remove(KEY_PREVIEW_RIGHT)
                .remove(KEY_HIDE_SYS_BARS)
                .remove(KEY_HAPTIC)
                .remove(KEY_SHUTTER_SOUND)
                .remove(KEY_USE_JPEG)
                .remove(KEY_THREE_FINGER)
                .remove(KEY_GESTURE_TYPE)
                .remove(KEY_GESTURE2_ACTION)
                .remove(KEY_GESTURE2_TYPE)
                .remove(KEY_GESTURE3_TYPE)
                .remove(KEY_GESTURE4_TYPE)
                .remove(KEY_HOVER_ENABLED)
                .remove(KEY_HOVER_POS)
                .remove(KEY_HOVER_X)
                .remove(KEY_HOVER_Y)
                .remove(KEY_HOVER_HORIZONTAL)
                .apply();
    }

    public static void resetAll(Context ctx) {
        sp(ctx).edit().clear().apply();
    }
}

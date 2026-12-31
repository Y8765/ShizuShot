package com.secureshot.shizuku;

import android.app.Application;
import android.content.pm.PackageManager;
import android.util.Log;

import rikka.shizuku.Shizuku;

/**
 * Lightweight Application entry point: binds to the Shizuku daemon once when Shizuku's binder
 * arrives and schedules the persisted periodic watchdog without doing redundant startup work.
 */
public class ShizuShotApp extends Application {
    private static final String TAG = "ShizuShotApp";

    private final Shizuku.OnBinderReceivedListener binderReceivedListener = () -> {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                CaptureController.get().prewarm(this);
            }
        } catch (Throwable t) {
            Log.w(TAG, "BinderReceived prewarm error: " + t.getMessage());
        }
    };

    private final Shizuku.OnBinderDeadListener binderDeadListener = () -> {
        Log.w(TAG, "Shizuku binder died, waiting for reconnect");
        KeepAliveJobService.scheduleReconnect(this, 0);
    };

    @Override
    public void onCreate() {
        super.onCreate();
        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener);
            Shizuku.addBinderDeadListener(binderDeadListener);
        } catch (Throwable ignored) {}

        HoverButtonManager.syncVisibility(this);
        KeepAliveJobService.schedule(this);
    }
}

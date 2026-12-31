package com.secureshot.shizuku;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Re-binds Shizuku gestures, Floating Quick Bar, and the periodic watchdog on device boot,
 * app update, or explicit keep-alive revival.
 */
public class BootAndKeepAliveReceiver extends BroadcastReceiver {
    private static final String TAG = "ShizuBootRecv";
    public static final String ACTION_REVIVE = "com.secureshot.shizuku.ACTION_REVIVE";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) return;
        String action = intent.getAction();
        Log.i(TAG, "Received keep-alive event: " + action);
        Context appCtx = context.getApplicationContext();
        CaptureController.get().prewarm(appCtx);
        KeepAliveJobService.schedule(appCtx);
        KeepAliveJobService.scheduleReconnect(appCtx, 0);
    }
}

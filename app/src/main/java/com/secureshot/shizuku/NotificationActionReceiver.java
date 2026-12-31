package com.secureshot.shizuku;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

public class NotificationActionReceiver extends BroadcastReceiver {
    public static final String ACTION_DELETE = "com.secureshot.shizuku.ACTION_DELETE";
    public static final String ACTION_STOP_RECORD = "com.secureshot.shizuku.ACTION_STOP_RECORD";
    public static final String ACTION_EXPAND_CONTROLS = "com.secureshot.shizuku.ACTION_EXPAND_CONTROLS";
    public static final String EXTRA_URI = "uri";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (ACTION_STOP_RECORD.equals(action)) {
            CaptureForegroundService.requestStopRecording(context);
        } else if (ACTION_EXPAND_CONTROLS.equals(action)) {
            OverlayHelper.expandRecordingControls(context);
        } else if (ACTION_DELETE.equals(action)) {
            String uriStr = intent.getStringExtra(EXTRA_URI);
            if (uriStr != null) {
                try {
                    CaptureController.deleteMedia(context, Uri.parse(uriStr));
                    Toast.makeText(context, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            }
        }
    }
}

package com.secureshot.shizuku;

import android.app.NotificationManager;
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
    public static final String EXTRA_NOTIF_ID = "notif_id";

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
            int notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1);
            if (uriStr != null) {
                try {
                    context.getContentResolver().delete(Uri.parse(uriStr), null, null);
                    Toast.makeText(context, R.string.toast_deleted, Toast.LENGTH_SHORT).show();
                } catch (Throwable ignored) {}
            }
            if (notifId != -1) {
                NotificationManager nm = context.getSystemService(NotificationManager.class);
                if (nm != null) nm.cancel(notifId);
            }
        }
    }
}

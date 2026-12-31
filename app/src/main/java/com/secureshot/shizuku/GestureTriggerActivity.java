package com.secureshot.shizuku;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/**
 * Transparent, zero-animation Activity woken directly by the Shizuku UID-2000 daemon
 * when a gesture is triggered while the app was backgrounded, frozen, or swiped from Recents.
 * Protected by both android.permission.READ_FRAME_BUFFER and per-install daemonToken.
 */
public class GestureTriggerActivity extends Activity {
    private static final String TAG = "GestureTriggerAct";
    public static final String EXTRA_ACTION = "action";
    public static final String EXTRA_DAEMON_TOKEN = "daemon_token";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String tok = intent != null ? intent.getStringExtra(EXTRA_DAEMON_TOKEN) : null;
        String expected = Prefs.getDaemonToken(this);
        if (tok == null || !tok.equals(expected)) {
            Log.w(TAG, "Rejected unauthenticated external trigger");
            finish();
            overridePendingTransition(0, 0);
            return;
        }

        int action = intent.getIntExtra(EXTRA_ACTION, 0);
        CaptureController ctrl = CaptureController.get();
        ctrl.prewarm(this);

        if (action == 1) {
            CaptureForegroundService.requestScreenshot(this, 60);
        } else if (action == 2) {
            CaptureForegroundService.requestPartialScreenshot(this, 60);
        } else if (action == 3) {
            if (ctrl.isRecording()) {
                CaptureForegroundService.requestStopRecording(this);
            } else if (Prefs.isPreRecordDialogEnabled(this) || Prefs.isRecordSysAudio(this)) {
                Intent dlg = new Intent(this, PreRecordDialogActivity.class);
                dlg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                dlg.putExtra(PreRecordDialogActivity.EXTRA_AUTO_START, !Prefs.isPreRecordDialogEnabled(this));
                startActivity(dlg);
            } else {
                CaptureForegroundService.requestToggleRecording(this, 60);
            }
        } else if (action == 4) {
            CaptureForegroundService.requestPartialRecordPicker(this, 60);
        } else if (action == 5) {
            if (ctrl.isScrollCapturing()) {
                ctrl.stopScrollScreenshot();
            } else {
                CaptureForegroundService.requestScrollScreenshot(this, 60);
            }
        }

        finish();
        overridePendingTransition(0, 0);
    }
}

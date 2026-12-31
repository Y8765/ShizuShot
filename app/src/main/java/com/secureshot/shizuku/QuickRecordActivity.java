package com.secureshot.shizuku;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

public class QuickRecordActivity extends Activity {
    public static final String EXTRA_DELAY_MS = "delay_ms";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (!CaptureController.get().isRecording() &&
                (Prefs.isPreRecordDialogEnabled(this) || Prefs.isRecordSysAudio(this))) {
            Intent dlg = new Intent(this, PreRecordDialogActivity.class);
            dlg.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            dlg.putExtra(PreRecordDialogActivity.EXTRA_AUTO_START, !Prefs.isPreRecordDialogEnabled(this));
            startActivity(dlg);
        } else {
            long delay = getIntent().getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
            CaptureForegroundService.requestToggleRecording(this, delay);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}

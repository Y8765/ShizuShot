package com.secureshot.shizuku;

import android.app.Activity;
import android.os.Bundle;

public class QuickAreaRecordActivity extends Activity {
    public static final String EXTRA_DELAY_MS = "delay_ms";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        long delay = getIntent().getLongExtra(EXTRA_DELAY_MS, Prefs.getDelayMs(this));
        CaptureForegroundService.requestPartialRecordPicker(this, delay);
        finish();
        overridePendingTransition(0, 0);
    }
}

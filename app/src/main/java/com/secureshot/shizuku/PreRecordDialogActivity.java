package com.secureshot.shizuku;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.materialswitch.MaterialSwitch;

public class PreRecordDialogActivity extends AppCompatActivity {

    public static final String EXTRA_AUTO_START = "auto_start";
    public static final String EXTRA_CROP_L = "crop_l";
    public static final String EXTRA_CROP_T = "crop_t";
    public static final String EXTRA_CROP_R = "crop_r";
    public static final String EXTRA_CROP_B = "crop_b";

    private int cropL, cropT, cropR, cropB;
    private boolean startedFlow = false;

    private final ActivityResultLauncher<String> audioPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> proceedAfterAudioPerm());

    private final ActivityResultLauncher<Intent> projectionLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), res -> {
                int code = res.getResultCode();
                Intent data = res.getData();
                if (code == Activity.RESULT_OK && data != null) {
                    launchService(code, data);
                } else {
                    // User cancelled system audio consent: still allow video + optional mic recording
                    launchService(0, null);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cropL = getIntent().getIntExtra(EXTRA_CROP_L, 0);
        cropT = getIntent().getIntExtra(EXTRA_CROP_T, 0);
        cropR = getIntent().getIntExtra(EXTRA_CROP_R, 0);
        cropB = getIntent().getIntExtra(EXTRA_CROP_B, 0);
        boolean autoStart = getIntent().getBooleanExtra(EXTRA_AUTO_START, false);

        if (autoStart) {
            beginStartFlow();
            return;
        }

        setContentView(R.layout.dialog_pre_record);

        Window w = getWindow();
        if (w != null) {
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.setDimAmount(0.45f);
        }

        MaterialSwitch swSys = findViewById(R.id.sw_pre_sys_audio);
        MaterialSwitch swMic = findViewById(R.id.sw_pre_mic);

        swSys.setChecked(Prefs.isRecordSysAudio(this));
        swMic.setChecked(Prefs.isRecordMic(this));

        swSys.setOnCheckedChangeListener((b, c) -> Prefs.setRecordSysAudio(this, c));
        swMic.setOnCheckedChangeListener((b, c) -> Prefs.setRecordMic(this, c));

        findViewById(R.id.btn_pre_cancel).setOnClickListener(v -> finish());
        findViewById(R.id.btn_pre_start).setOnClickListener(v -> beginStartFlow());
    }

    private void beginStartFlow() {
        if (startedFlow) return;
        startedFlow = true;
        boolean wantAudio = Prefs.isRecordSysAudio(this) || Prefs.isRecordMic(this);
        if (wantAudio && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO);
        } else {
            proceedAfterAudioPerm();
        }
    }

    private void proceedAfterAudioPerm() {
        if (Prefs.isRecordSysAudio(this) &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
            if (mpm != null) {
                // Always lock to Default Display (Entire Screen) — never shows "Single App" picker!
                Intent capIntent = (Build.VERSION.SDK_INT >= 34)
                        ? mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                        : mpm.createScreenCaptureIntent();
                projectionLauncher.launch(capIntent);
                return;
            }
        }
        launchService(0, null);
    }

    private void launchService(int projCode, Intent projData) {
        if (cropR > cropL && cropB > cropT) {
            CaptureForegroundService.requestAreaRecording(this, cropL, cropT, cropR, cropB, projCode, projData);
        } else {
            CaptureForegroundService.requestToggleRecording(this, 220, projCode, projData);
        }
        finish();
        overridePendingTransition(0, 0);
    }
}

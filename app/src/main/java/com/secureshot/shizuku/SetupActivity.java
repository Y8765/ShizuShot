package com.secureshot.shizuku;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.InstallSourceInfo;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import rikka.shizuku.Shizuku;

public class SetupActivity extends AppCompatActivity implements Shizuku.OnRequestPermissionResultListener {

    private View tourContainer, permissionsContainer;
    private ImageView tourIcon;
    private GesturePreviewView tourGesturePreview;
    private TextView tourTitle, tourDesc;
    private View dot1, dot2, dot3;
    private Button btnTourNext;
    private int tourStep = 0;

    private Button btnShizuku, btnOverlay, btnAudio, btnNotif, btnBattery;
    private TextView shizukuDesc, tvRestrictedHelp;
    private boolean showedRestrictedGuide = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_setup);
        Shizuku.addRequestPermissionResultListener(this);

        tourContainer = findViewById(R.id.tour_container);
        permissionsContainer = findViewById(R.id.permissions_container);
        tourIcon = findViewById(R.id.tour_icon);
        tourGesturePreview = findViewById(R.id.tour_gesture_preview);
        tourTitle = findViewById(R.id.tour_title);
        tourDesc = findViewById(R.id.tour_desc);
        dot1 = findViewById(R.id.tour_dot_1);
        dot2 = findViewById(R.id.tour_dot_2);
        dot3 = findViewById(R.id.tour_dot_3);
        btnTourNext = findViewById(R.id.btn_tour_next);

        btnShizuku = findViewById(R.id.btn_setup_shizuku);
        btnOverlay = findViewById(R.id.btn_setup_overlay);
        btnAudio = findViewById(R.id.btn_setup_audio);
        btnNotif = findViewById(R.id.btn_setup_notif);
        btnBattery = findViewById(R.id.btn_setup_battery);
        shizukuDesc = findViewById(R.id.setup_shizuku_desc);
        tvRestrictedHelp = findViewById(R.id.tv_restricted_help);

        btnTourNext.setOnClickListener(v -> {
            if (tourStep == 0) {
                showTourStep(1);
            } else {
                showPermissionsStep();
            }
        });
        findViewById(R.id.btn_tour_skip).setOnClickListener(v -> showPermissionsStep());

        btnShizuku.setOnClickListener(v -> {
            if (!Shizuku.pingBinder()) {
                Toast.makeText(this, R.string.toast_start_shizuku_first, Toast.LENGTH_LONG).show();
                Intent launch = getPackageManager().getLaunchIntentForPackage("moe.shizuku.privileged.api");
                if (launch == null) {
                    launch = getPackageManager().getLaunchIntentForPackage("af.shizuku.plus.api");
                }
                if (launch != null) startActivity(launch);
                return;
            }
            if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(1001);
            }
        });

        btnOverlay.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33
                    && !OverlayHelper.canDrawOverlays(this)
                    && isLikelySideloaded()
                    && !showedRestrictedGuide) {
                showedRestrictedGuide = true;
                showRestrictedSettingsGuide();
            } else {
                openOverlaySettings();
            }
        });
        if (tvRestrictedHelp != null) {
            tvRestrictedHelp.setOnClickListener(v -> showRestrictedSettingsGuide());
        }

        btnAudio.setOnClickListener(v -> {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                permissionAskedAt = android.os.SystemClock.elapsedRealtime();
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 3001);
            }
        });

        btnNotif.setOnClickListener(v -> {
            if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                permissionAskedAt = android.os.SystemClock.elapsedRealtime();
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 3002);
            }
        });

        btnBattery.setOnClickListener(v -> requestBatteryExclusion());

        View hyperOsCard = findViewById(R.id.card_setup_hyperos);
        if (hyperOsCard != null && CaptureController.isXiaomiDevice()) {
            hyperOsCard.setVisibility(View.VISIBLE);
            View btnDev = findViewById(R.id.btn_setup_hyperos_dev);
            if (btnDev != null) {
                btnDev.setOnClickListener(v -> {
                    try {
                        Intent devIntent = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
                        Bundle args = new Bundle();
                        args.putString(":settings:fragment_args_key", "miui_optimization");
                        devIntent.putExtra(":settings:fragment_args_key", "miui_optimization");
                        devIntent.putExtra(":settings:show_fragment_args", args);
                        startActivity(devIntent);
                    } catch (Throwable ignored) {}
                });
            }
        }

        findViewById(R.id.btn_setup_done).setOnClickListener(v -> finishSetup());
        findViewById(R.id.btn_setup_skip).setOnClickListener(v -> showTourStep(0));

        if (getIntent().getBooleanExtra("from_settings", false)) {
            showPermissionsStep();
        } else {
            showTourStep(0);
        }
    }

    private void showTourStep(int step) {
        tourStep = step;
        tourContainer.setVisibility(View.VISIBLE);
        permissionsContainer.setVisibility(View.GONE);
        if (step == 0) {
            tourIcon.setVisibility(View.VISIBLE);
            tourGesturePreview.setVisibility(View.GONE);
            tourTitle.setText(R.string.tour1_title);
            tourDesc.setText(R.string.tour1_desc);
            btnTourNext.setText(R.string.btn_next);
            dot1.setBackgroundResource(R.drawable.dot_green);
            dot2.setBackgroundResource(R.drawable.bg_oplus_card);
            dot3.setBackgroundResource(R.drawable.bg_oplus_card);
        } else {
            tourIcon.setVisibility(View.GONE);
            tourGesturePreview.setVisibility(View.VISIBLE);
            tourGesturePreview.setGestureType(2); // 3-Finger Right animated preview
            tourTitle.setText(R.string.tour2_title);
            tourDesc.setText(R.string.tour2_desc);
            btnTourNext.setText(R.string.btn_continue_perms);
            dot1.setBackgroundResource(R.drawable.bg_oplus_card);
            dot2.setBackgroundResource(R.drawable.dot_green);
            dot3.setBackgroundResource(R.drawable.bg_oplus_card);
        }
    }

    private void showPermissionsStep() {
        tourContainer.setVisibility(View.GONE);
        permissionsContainer.setVisibility(View.VISIBLE);
        refreshStates();
    }

    @SuppressLint("BatteryLife")
    private void requestBatteryExclusion() {
        try {
            Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            i.setData(Uri.parse("package:" + getPackageName()));
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Throwable ignored) {}
        }
    }

    private void finishSetup() {
        Prefs.setSetupCompleted(this, true);
        CaptureController.get().prewarm(this);
        if (getIntent().getBooleanExtra("from_settings", false)) {
            finish();
        } else {
            Intent i = new Intent(this, MainActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            finish();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStates();
    }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(this);
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionResult(int requestCode, int grantResult) {
        refreshStates();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        // After "don't allow" twice Android stops asking, and the button would seem broken
        for (int i = 0; i < permissions.length && i < grantResults.length; i++) {
            if (grantResults[i] != PackageManager.PERMISSION_GRANTED && !shouldShowRequestPermissionRationale(permissions[i])
                    && android.os.SystemClock.elapsedRealtime() - permissionAskedAt < 600L) {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        android.net.Uri.fromParts("package", getPackageName(), null)));
                break;
            }
        }
        refreshStates();
    }

    private long permissionAskedAt = 0L; // an answer this fast means Android did not show a question

    private void refreshStates() {
        boolean binderOk = Shizuku.pingBinder();
        boolean shizukuOk = binderOk && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        shizukuDesc.setText(binderOk ? R.string.setup_1_desc : R.string.setup_1_not_running);
        styleBtn(btnShizuku, shizukuOk, getString(binderOk ? R.string.btn_grant : R.string.action_open));

        boolean overlayOk = OverlayHelper.canDrawOverlays(this);
        styleBtn(btnOverlay, overlayOk, getString(R.string.btn_grant));
        if (tvRestrictedHelp != null) {
            tvRestrictedHelp.setVisibility(
                    (Build.VERSION.SDK_INT >= 33 && !overlayOk) ? View.VISIBLE : View.GONE);
        }

        boolean audioOk = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        styleBtn(btnAudio, audioOk, getString(R.string.btn_grant));

        boolean notifOk = Build.VERSION.SDK_INT < 33 ||
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        styleBtn(btnNotif, notifOk, getString(R.string.btn_grant));

        PowerManager pm = getSystemService(PowerManager.class);
        boolean batteryOk = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        styleBtn(btnBattery, batteryOk, getString(R.string.btn_exempt));
    }

    private void styleBtn(Button btn, boolean granted, String actionLabel) {
        if (granted) {
            btn.setText(R.string.btn_granted);
            btn.setEnabled(false);
            btn.setBackgroundTintList(ColorStateList.valueOf(0xFF1B5E3A));
            btn.setTextColor(0xFFFFFFFF);
        } else {
            btn.setText(actionLabel);
            btn.setEnabled(true);
            btn.setBackgroundTintList(ColorStateList.valueOf(0xFF1A8CFF));
            btn.setTextColor(0xFFFFFFFF);
        }
    }

    private void openOverlaySettings() {
        Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        startActivity(i);
    }

    private void openAppInfoSettings() {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:" + getPackageName()));
        startActivity(i);
    }

    private boolean isLikelySideloaded() {
        if (Build.VERSION.SDK_INT < 30) return false;
        try {
            InstallSourceInfo info = getPackageManager().getInstallSourceInfo(getPackageName());
            String installer = info.getInstallingPackageName();
            if (installer == null || installer.isEmpty()) return false; // ADB / shell install
            // Known trusted / session installers that do not trigger Android Restricted Settings
            if ("com.android.vending".equals(installer)
                    || "dev.imranr.obtainium".equals(installer)
                    || "dev.imranr.obtainium.fdroid".equals(installer)
                    || "dev.zwander.installwithoptions".equals(installer)
                    || "com.android.shell".equals(installer)) {
                return false;
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    private void showRestrictedSettingsGuide() {
        float dp = getResources().getDisplayMetrics().density;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(18f * dp);
        root.setPadding(pad, Math.round(12f * dp), pad, Math.round(4f * dp));

        RestrictedSettingsGuideView anim = new RestrictedSettingsGuideView(this);
        LinearLayout.LayoutParams animLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.round(190f * dp));
        animLp.bottomMargin = Math.round(14f * dp);
        root.addView(anim, animLp);

        TextView desc = new TextView(this);
        desc.setText(R.string.restricted_desc);
        desc.setTextColor(androidx.core.content.ContextCompat.getColor(this, R.color.oplus_text_primary));
        desc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        desc.setLineSpacing(Math.round(3f * dp), 1f);
        root.addView(desc);

        new AlertDialog.Builder(this)
                .setTitle(R.string.restricted_title)
                .setView(root)
                .setPositiveButton(R.string.restricted_btn_app_info, (d, w) -> openAppInfoSettings())
                .setNeutralButton(R.string.restricted_btn_overlay, (d, w) -> openOverlaySettings())
                .setNegativeButton(R.string.btn_cancel, null)
                .show();
    }
}

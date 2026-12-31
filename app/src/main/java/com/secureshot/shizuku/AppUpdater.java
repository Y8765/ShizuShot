package com.secureshot.shizuku;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lightweight, zero-dependency in-app updater using GitHub Releases API:
 * - Checks https://api.github.com/repos/Y8765/ShizuShot/releases/latest
 * - Silent auto-check on launch (throttled to once every 12 hours, 0% background battery)
 * - Manual "Check for Updates" button in Settings
 * - Interactive dialog with release notes, live download progress bar, and direct APK install
 */
public final class AppUpdater {

    private static final String REPO_LATEST_API =
            "https://api.github.com/repos/Y8765/ShizuShot/releases/latest";
    // Public SHA-256 fingerprint of the official Y8765 release signing certificate
    private static final String OFFICIAL_CERT_SHA256 =
            "bc32f9e582a419a7facbdd8b7735faf5be8432420a36d48ad3f48cb86a6c6464";
    private static final String PREF_NAME = "shizushot_updater";
    private static final String KEY_LAST_CHECK = "last_check_ms";
    private static final String KEY_SKIPPED_TAG = "skipped_tag";
    private static final long CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L; // Once per day

    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private AppUpdater() {}

    /** Returns true if the installed APK is signed with the official Y8765 release certificate. */
    public static boolean isOfficialY8765Signature(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(
                    ctx.getPackageName(),
                    android.content.pm.PackageManager.GET_SIGNING_CERTIFICATES);
            if (pi.signingInfo == null) return false;
            android.content.pm.Signature[] sigs = pi.signingInfo.hasMultipleSigners()
                    ? pi.signingInfo.getApkContentsSigners()
                    : pi.signingInfo.getSigningCertificateHistory();
            if (sigs == null || sigs.length == 0) return false;
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(sigs[0].toByteArray());
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(String.format(java.util.Locale.US, "%02x", b));
            }
            return OFFICIAL_CERT_SHA256.equalsIgnoreCase(hex.toString());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Returns true if installed via an F-Droid client (which manages its own updates). */
    private static boolean isManagedByFdroid(Context ctx) {
        try {
            String installer = Build.VERSION.SDK_INT >= 30
                    ? ctx.getPackageManager().getInstallSourceInfo(ctx.getPackageName()).getInstallingPackageName()
                    : ctx.getPackageManager().getInstallerPackageName(ctx.getPackageName());
            if (installer == null) return false;
            return installer.startsWith("org.fdroid.") || installer.equals("com.looker.droidify");
        } catch (Throwable ignored) {
            return false;
        }
    }

    public static void checkSilentlyIfDue(Activity activity) {
        // Skip silent self-update if installed via F-Droid or signed by a third-party/store key
        if (isManagedByFdroid(activity) || !isOfficialY8765Signature(activity)) {
            return;
        }
        SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (now - sp.getLong(KEY_LAST_CHECK, 0L) < CHECK_INTERVAL_MS) {
            return;
        }
        sp.edit().putLong(KEY_LAST_CHECK, now).apply();
        checkForUpdate(activity, false);
    }

    public static void checkForUpdate(Activity activity, boolean userInitiated) {
        if (userInitiated) {
            Toast.makeText(activity, R.string.update_checking, Toast.LENGTH_SHORT).show();
        }
        final String currentVersion = getInstalledVersionName(activity);

        EXEC.execute(() -> {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(REPO_LATEST_API);
                conn = (HttpURLConnection) url.openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("Accept", "application/vnd.github+json");
                conn.setRequestProperty("User-Agent", "ShizuShot/" + currentVersion);

                int code = conn.getResponseCode();
                if (code == 404 || code == 403) {
                    if (userInitiated) {
                        MAIN.post(() -> {
                            if (!activity.isFinishing()) {
                                Toast.makeText(activity, R.string.update_repo_private_or_unavailable,
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                    return;
                }
                if (code != 200) {
                    if (userInitiated) {
                        MAIN.post(() -> {
                            if (!activity.isFinishing()) {
                                Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                    return;
                }

                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line);
                }

                JSONObject json = new JSONObject(sb.toString());
                String tag = json.optString("tag_name", "").trim();
                String body = json.optString("body", "").trim();
                String htmlUrl = json.optString("html_url", "");
                String apkUrl = null;
                String apkName = "ShizuShot-" + tag + ".apk";
                long apkSize = 0L;

                JSONArray assets = json.optJSONArray("assets");
                if (assets != null) {
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject a = assets.getJSONObject(i);
                        String name = a.optString("name", "");
                        if (name.endsWith(".apk")) {
                            apkUrl = a.optString("browser_download_url", null);
                            apkName = name;
                            apkSize = a.optLong("size", 0L);
                            break;
                        }
                    }
                }

                if (tag.isEmpty() || compareVersions(tag, currentVersion) <= 0) {
                    if (userInitiated) {
                        MAIN.post(() -> {
                            if (!activity.isFinishing()) {
                                Toast.makeText(activity,
                                        activity.getString(R.string.update_up_to_date, currentVersion),
                                        Toast.LENGTH_SHORT).show();
                            }
                        });
                    }
                    return;
                }

                SharedPreferences sp = activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
                if (!userInitiated && tag.equals(sp.getString(KEY_SKIPPED_TAG, ""))) {
                    return;
                }

                final String finalApkUrl = apkUrl;
                final String finalApkName = apkName;
                final long finalApkSize = apkSize;
                MAIN.post(() -> {
                    if (!activity.isFinishing() && !activity.isDestroyed()) {
                        showUpdateDialog(activity, currentVersion, tag, body, finalApkUrl, finalApkName, finalApkSize, htmlUrl);
                    }
                });
            } catch (Throwable t) {
                if (userInitiated) {
                    MAIN.post(() -> {
                        if (!activity.isFinishing()) {
                            Toast.makeText(activity, R.string.update_check_failed, Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static String sanitizeReleaseNotes(Activity activity, String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return activity.getString(R.string.update_default_notes);
        }
        StringBuilder out = new StringBuilder();
        for (String line : raw.split("\n")) {
            String t = line.trim();
            if (t.isEmpty()) continue;
            // Skip auto-generated GitHub compare URLs so users see human release notes
            if (t.toLowerCase(java.util.Locale.US).contains("full changelog") && t.contains("http")) continue;
            t = t.replace("**", "").replace("## ", "").replace("### ", "");
            if (out.length() > 0) out.append("\n");
            out.append(t);
        }
        String clean = out.toString().trim();
        if (clean.isEmpty()) return activity.getString(R.string.update_default_notes);
        if (clean.length() > 1200) {
            clean = clean.substring(0, 1200) + "…";
        }
        return clean;
    }

    private static void showUpdateDialog(Activity activity, String currentVer, String newTag,
                                         String notes, String apkUrl, String apkName,
                                         long apkSize, String htmlUrl) {
        String cleanNotes = sanitizeReleaseNotes(activity, notes);
        String sizeStr = apkSize > 0
                ? String.format(java.util.Locale.US, " (%.1f MB)", apkSize / (1024.0 * 1024.0))
                : "";
        String msg = activity.getString(R.string.update_available_msg, "v" + currentVer, newTag + sizeStr, cleanNotes);

        float dp = activity.getResources().getDisplayMetrics().density;
        int screenH = activity.getResources().getDisplayMetrics().heightPixels;

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        int hPad = Math.round(20f * dp);
        root.setPadding(hPad, Math.round(8f * dp), hPad, Math.round(16f * dp));

        // Scrollable release notes area capped at measure time so buttons stay pinned & visible
        final int maxScrollH = Math.round(screenH * 0.42f);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                super.onMeasure(widthMeasureSpec,
                        android.view.View.MeasureSpec.makeMeasureSpec(maxScrollH, android.view.View.MeasureSpec.AT_MOST));
            }
        };
        TextView tv = new TextView(activity);
        tv.setText(msg);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setLineSpacing(0f, 1.3f);
        tv.setTextColor(androidx.core.content.ContextCompat.getColor(activity, R.color.oplus_text_primary));
        tv.setPadding(Math.round(4f * dp), Math.round(6f * dp), Math.round(4f * dp), Math.round(8f * dp));
        scroll.addView(tv);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        root.addView(scroll, scrollLp);

        // Pinned horizontal button bar (Skip | Later | Update Now) always side by side
        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = Math.round(14f * dp);

        int accentColor = androidx.core.content.ContextCompat.getColor(activity, R.color.oplus_accent);
        int secondaryColor = androidx.core.content.ContextCompat.getColor(activity, R.color.oplus_text_secondary);

        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.update_available_title, newTag))
                .setView(root)
                .create();

        TextView btnSkip = makeDialogActionButton(activity, R.string.update_btn_skip, secondaryColor, false, dp);
        btnSkip.setOnClickListener(v -> {
            activity.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                    .edit().putString(KEY_SKIPPED_TAG, newTag).apply();
            dlg.dismiss();
        });

        TextView btnLater = makeDialogActionButton(activity, R.string.update_btn_later, accentColor, false, dp);
        btnLater.setOnClickListener(v -> dlg.dismiss());

        TextView btnNow = makeDialogActionButton(activity, R.string.update_btn_now, 0xFFFFFFFF, true, dp);
        btnNow.setOnClickListener(v -> {
            dlg.dismiss();
            if (isOfficialY8765Signature(activity) && isTrustedGithubUrl(apkUrl)) {
                downloadAndInstall(activity, apkUrl, apkSize);
            } else if (isTrustedGithubUrl(htmlUrl)) {
                activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(htmlUrl)));
            }
        });

        LinearLayout.LayoutParams sideLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        LinearLayout.LayoutParams midLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        midLp.setMarginStart(Math.round(6f * dp));
        midLp.setMarginEnd(Math.round(6f * dp));
        LinearLayout.LayoutParams primaryLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.35f);

        btnRow.addView(btnSkip, sideLp);
        btnRow.addView(btnLater, midLp);
        btnRow.addView(btnNow, primaryLp);
        root.addView(btnRow, rowLp);

        dlg.show();
    }

    private static TextView makeDialogActionButton(Activity activity, int textRes, int textColor, boolean filled, float dp) {
        TextView btn = new TextView(activity);
        btn.setText(textRes);
        btn.setTextColor(textColor);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(null, android.graphics.Typeface.BOLD);
        btn.setGravity(android.view.Gravity.CENTER);
        btn.setSingleLine(true);
        btn.setEllipsize(android.text.TextUtils.TruncateAt.END);
        int vPad = Math.round(11f * dp);
        int hPad = Math.round(8f * dp);
        btn.setPadding(hPad, vPad, hPad, vPad);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(20f * dp);
        if (filled) {
            bg.setColor(androidx.core.content.ContextCompat.getColor(activity, R.color.oplus_accent));
        } else {
            bg.setColor(0x18FFFFFF);
        }
        btn.setBackground(bg);
        btn.setClickable(true);
        btn.setFocusable(true);
        return btn;
    }

    private static boolean isTrustedGithubUrl(String url) {
        return url != null && url.startsWith("https://github.com/Y8765/ShizuShot/");
    }

    private static void downloadAndInstall(Activity activity, String apkUrl, long expectedSize) {
        float dp = activity.getResources().getDisplayMetrics().density;
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(22f * dp);
        box.setPadding(pad, Math.round(14f * dp), pad, Math.round(8f * dp));

        TextView statusTv = new TextView(activity);
        statusTv.setText(R.string.update_downloading);
        statusTv.setTextColor(0xFFE5E7EB);
        statusTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        box.addView(statusTv);

        ProgressBar pb = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setIndeterminate(expectedSize <= 0);
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        pbLp.topMargin = Math.round(12f * dp);
        box.addView(pb, pbLp);

        final boolean[] cancelled = {false};
        AlertDialog dlg = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.update_downloading_title)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton(R.string.btn_cancel, (d, w) -> cancelled[0] = true)
                .show();

        EXEC.execute(() -> {
            HttpURLConnection conn = null;
            try {
                File dir = new File(activity.getCacheDir(), "updates");
                if (!dir.exists()) dir.mkdirs();
                // Clean old cached APKs
                File[] old = dir.listFiles();
                if (old != null) {
                    for (File f : old) f.delete();
                }
                File outFile = new File(dir, "ShizuShot-update.apk");

                URL url = new URL(apkUrl);
                conn = (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", "ShizuShot-Updater");
                int respCode = conn.getResponseCode();
                if (respCode < 200 || respCode >= 300) {
                    throw new java.io.IOException("HTTP " + respCode);
                }

                long total = conn.getContentLengthLong();
                if (total <= 0) total = expectedSize;

                try (InputStream in = conn.getInputStream();
                     FileOutputStream fos = new FileOutputStream(outFile)) {
                    byte[] buf = new byte[16384];
                    long downloaded = 0;
                    int lastPct = -1;
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        if (cancelled[0]) {
                            outFile.delete();
                            return;
                        }
                        fos.write(buf, 0, n);
                        downloaded += n;
                        if (total > 0) {
                            int pct = (int) Math.min(100, (downloaded * 100L) / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                long dlMb = downloaded;
                                long totMb = total;
                                MAIN.post(() -> {
                                    pb.setIndeterminate(false);
                                    pb.setProgress(pct);
                                    statusTv.setText(String.format(java.util.Locale.US,
                                            "%d%%  (%.1f / %.1f MB)",
                                            pct, dlMb / (1024.0 * 1024.0), totMb / (1024.0 * 1024.0)));
                                });
                            }
                        }
                    }
                    fos.flush();
                }

                MAIN.post(() -> {
                    try { dlg.dismiss(); } catch (Throwable ignored) {}
                    if (!activity.isFinishing() && !cancelled[0]) {
                        installApk(activity, outFile);
                    }
                });
            } catch (Throwable t) {
                MAIN.post(() -> {
                    try { dlg.dismiss(); } catch (Throwable ignored) {}
                    if (!activity.isFinishing() && !cancelled[0]) {
                        Toast.makeText(activity, R.string.update_download_failed, Toast.LENGTH_LONG).show();
                    }
                });
            } finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private static void installApk(Activity activity, File apkFile) {
        if (Build.VERSION.SDK_INT >= 26 && !activity.getPackageManager().canRequestPackageInstalls()) {
            Toast.makeText(activity, R.string.update_grant_install_perm, Toast.LENGTH_LONG).show();
            Intent perm = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(perm);
            return;
        }
        Uri contentUri = FileProvider.getUriForFile(
                activity, activity.getPackageName() + ".fileprovider", apkFile);
        Intent install = new Intent(Intent.ACTION_VIEW);
        install.setDataAndType(contentUri, "application/vnd.android.package-archive");
        install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        activity.startActivity(install);
    }

    public static String getInstalledVersionName(Context ctx) {
        try {
            PackageInfo pi = ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0);
            return pi.versionName != null ? pi.versionName : "0.0.0";
        } catch (Throwable t) {
            return "0.0.0";
        }
    }

    /** Compares semantic version strings like "v3.5.4" vs "3.5.3". Returns >0 if a > b. */
    static int compareVersions(String a, String b) {
        String[] pa = a.replaceFirst("^[vV]", "").split("[^0-9]+");
        String[] pb = b.replaceFirst("^[vV]", "").split("[^0-9]+");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = (i < pa.length && !pa[i].isEmpty()) ? Integer.parseInt(pa[i]) : 0;
            int vb = (i < pb.length && !pb[i].isEmpty()) ? Integer.parseInt(pb[i]) : 0;
            if (va != vb) return Integer.compare(va, vb);
        }
        return 0;
    }
}

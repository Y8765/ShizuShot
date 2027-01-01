package com.secureshot.shizuku;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.os.Bundle;
import android.os.LocaleList;
import android.provider.Settings;
import android.widget.Toast;

/** Guides Xiaomi users to the switch that stops HyperOS / MIUI from blocking captures. */
final class HyperOsHelp {
    private static final String SETTINGS = "com.android.settings";
    // The optimization switch is not on the screen until this row has been tapped four times, with less
    // than a second between taps. So this is the row to jump to, not the switch.
    private static final String RESET_ROW = "autofill_reset_developer_options";

    private HyperOsHelp() {}

    /** The fix itself, step by step. */
    static String steps(Context ctx) {
        return ctx.getString(R.string.hyperos_fix_steps, resetLabel(ctx), optimizationLabel(ctx),
                label(ctx, "debug_autofill_category", "Autofill"));
    }

    static String full(Context ctx) {
        String guide = steps(ctx) + "\n\n" + ctx.getString(R.string.hyperos_help_msg);
        // Everyone can open this guide, and the reset row exists on every phone, so say who it is for
        return CaptureController.isXiaomiDevice() ? guide : ctx.getString(R.string.hyperos_only) + "\n\n" + guide;
    }

    /** Opens developer options scrolled to the reset row, which Settings also highlights. */
    static void openDeveloperOptions(Activity activity) {
        Intent i = new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS);
        Bundle args = new Bundle();
        args.putString(":settings:fragment_args_key", RESET_ROW);
        i.putExtra(":settings:fragment_args_key", RESET_ROW);
        i.putExtra(":settings:show_fragment_args", args);
        try {
            activity.startActivity(i);
            if (!CaptureController.isXiaomiDevice()) return; // no hidden switch to look for
            // Stays visible on top of Settings. Short, because Android shows only two lines
            Toast.makeText(activity.getApplicationContext(),
                    "4× “" + resetLabel(activity) + "”\n“" + optimizationLabel(activity) + "” → OFF",
                    Toast.LENGTH_LONG).show();
        } catch (Throwable t) {
            Toast.makeText(activity, steps(activity), Toast.LENGTH_LONG).show();
        }
    }

    private static String resetLabel(Context ctx) {
        return label(ctx, RESET_ROW, "Reset to default values");
    }

    private static String optimizationLabel(Context ctx) {
        return label(ctx, "miui_experience_optimization", "Turn on system optimization");
    }

    /** Reads a text from the phone's own Settings, so it is exactly what the user sees there. */
    private static String label(Context ctx, String name, String fallback) {
        try {
            Configuration config = new Configuration(Resources.getSystem().getConfiguration());
            if (Build.VERSION.SDK_INT >= 33) {
                // Settings uses the phone's language even when ShizuShot has its own
                LocaleList phone = ctx.getSystemService(android.app.LocaleManager.class).getSystemLocales();
                if (!phone.isEmpty()) config.setLocales(phone);
            }
            Resources res = ctx.createPackageContext(SETTINGS, 0).createConfigurationContext(config).getResources();
            int id = res.getIdentifier(name, "string", SETTINGS);
            String text = id != 0 ? res.getString(id).trim() : "";
            return text.isEmpty() ? fallback : text;
        } catch (Throwable t) {
            return fallback;
        }
    }
}

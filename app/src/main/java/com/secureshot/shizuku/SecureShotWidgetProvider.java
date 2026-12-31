package com.secureshot.shizuku;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/**
 * Compact 4-button OxygenOS-style widget (Screenshot | Partial | Record | Area Record)
 * Keeps the app as ONE single launcher icon while providing 4 instant 1-tap buttons anywhere.
 */
public class SecureShotWidgetProvider extends AppWidgetProvider {

    public static final String ACTION_WIDGET_SHOT = "com.secureshot.shizuku.WIDGET_SHOT";
    public static final String ACTION_WIDGET_PARTIAL = "com.secureshot.shizuku.WIDGET_PARTIAL";
    public static final String ACTION_WIDGET_SCROLL = "com.secureshot.shizuku.WIDGET_SCROLL";
    public static final String ACTION_WIDGET_RECORD = "com.secureshot.shizuku.WIDGET_RECORD";
    public static final String ACTION_WIDGET_AREA_RECORD = "com.secureshot.shizuku.WIDGET_AREA_RECORD";

    @Override
    public void onUpdate(Context context, AppWidgetManager appWidgetManager, int[] appWidgetIds) {
        for (int id : appWidgetIds) {
            RemoteViews rv = new RemoteViews(context.getPackageName(), R.layout.widget_secureshot);
            rv.setOnClickPendingIntent(R.id.w_btn_shot, makePi(context, ACTION_WIDGET_SHOT, 1));
            rv.setOnClickPendingIntent(R.id.w_btn_partial, makePi(context, ACTION_WIDGET_PARTIAL, 2));
            rv.setOnClickPendingIntent(R.id.w_btn_scroll, makePi(context, ACTION_WIDGET_SCROLL, 5));
            rv.setOnClickPendingIntent(R.id.w_btn_record, makePi(context, ACTION_WIDGET_RECORD, 3));
            rv.setOnClickPendingIntent(R.id.w_btn_area_record, makePi(context, ACTION_WIDGET_AREA_RECORD, 4));
            appWidgetManager.updateAppWidget(id, rv);
        }
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        if (intent == null || intent.getAction() == null) return;
        switch (intent.getAction()) {
            case ACTION_WIDGET_SHOT:
                CaptureForegroundService.requestScreenshot(context, 180);
                break;
            case ACTION_WIDGET_PARTIAL:
                CaptureForegroundService.requestPartialScreenshot(context, 180);
                break;
            case ACTION_WIDGET_SCROLL:
                CaptureForegroundService.requestScrollScreenshot(context, 180);
                break;
            case ACTION_WIDGET_RECORD:
                Intent rec = new Intent(context, QuickRecordActivity.class);
                rec.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(rec);
                break;
            case ACTION_WIDGET_AREA_RECORD:
                CaptureForegroundService.requestPartialRecordPicker(context, 180);
                break;
        }
    }

    private static PendingIntent makePi(Context ctx, String action, int reqCode) {
        Intent i = new Intent(ctx, SecureShotWidgetProvider.class);
        i.setAction(action);
        return PendingIntent.getBroadcast(
                ctx, reqCode, i, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}

package com.brouken.player.widget;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.os.Bundle;

/** Draws a kind of Prism Player widget when the home screen asks (added, resized, the device turned). */
abstract class PrismWidgetProvider extends AppWidgetProvider {

    private final int kind;

    PrismWidgetProvider(int kind) {
        this.kind = kind;
    }

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] widgetIds) {
        // (added, or the device was started, or the app updated: that's when the listener may be missing)
        WidgetActionReceiver.scheduleChecks(context);
        final PendingResult pending = goAsync();
        PrismWidgets.update(context, kind, widgetIds, () -> MediaSessions.ensure(context, pending::finish));
    }

    @Override
    public void onAppWidgetOptionsChanged(Context context, AppWidgetManager manager, int widgetId, Bundle newOptions) {
        final PendingResult pending = goAsync();
        PrismWidgets.update(context, kind, new int[]{widgetId}, pending::finish);
    }

    @Override
    public void onDeleted(Context context, int[] widgetIds) {
        WidgetLook.forget(context, widgetIds);
    }
}

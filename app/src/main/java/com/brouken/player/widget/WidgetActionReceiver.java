package com.brouken.player.widget;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

/**
 * A widget's button: previous, play/pause, next, or back and forward 10 seconds. Also looks now and then, and
 * after an update of the app, whether what's playing is still being followed (see {@link MediaSessions#ensure}).
 */
public class WidgetActionReceiver extends BroadcastReceiver {

    static final String ACTION_PREFIX = "com.brouken.player.widget.";
    static final String EXTRA_PACKAGE = "package";
    /** Nothing playing, it says: a tap looks again. */
    static final String ACTION_LOOK = "look";
    private static final String ACTION_CHECK = "check";

    /** A look every quarter of an hour, while the device is awake (it doesn't wake it). */
    static void scheduleChecks(Context context) {
        final AlarmManager alarms = context.getSystemService(AlarmManager.class);
        if (alarms != null) {
            alarms.setInexactRepeating(AlarmManager.ELAPSED_REALTIME,
                    SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                    AlarmManager.INTERVAL_FIFTEEN_MINUTES, check(context));
        }
    }

    private static PendingIntent check(Context context) {
        return PendingIntent.getBroadcast(context, 90,
                new Intent(context, WidgetActionReceiver.class).setAction(ACTION_PREFIX + ACTION_CHECK),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        final String action = intent.getAction();
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action) || (ACTION_PREFIX + ACTION_CHECK).equals(action)
                || (ACTION_PREFIX + ACTION_LOOK).equals(action)) {
            if (!PrismWidgets.present(context, PrismWidgets.MUSIC) && !PrismWidgets.present(context, PrismWidgets.VIDEO)) {
                final AlarmManager alarms = context.getSystemService(AlarmManager.class);
                if (alarms != null) {
                    alarms.cancel(check(context));
                }
                return;
            }
            final PendingResult pending = goAsync();
            PrismWidgets.refreshMediaSoon(context);
            MediaSessions.ensure(context, pending::finish);
            return;
        }
        if (action == null || !action.startsWith(ACTION_PREFIX)) {
            return;
        }
        final PendingResult pending = goAsync();
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                MediaSessions.control(app, intent.getStringExtra(EXTRA_PACKAGE), action.substring(ACTION_PREFIX.length()));
            } catch (RuntimeException ignored) {
            } finally {
                // (the app tells its new state, and the widgets follow; this is in case it doesn't)
                PrismWidgets.refreshMediaSoon(app);
                pending.finish();
            }
        }, "WidgetAction").start();
    }
}

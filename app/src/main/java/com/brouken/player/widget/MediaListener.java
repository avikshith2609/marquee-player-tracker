package com.brouken.player.widget;

import android.service.notification.NotificationListenerService;

/**
 * Only there so that Android lets Prism Player see the media sessions of other apps, for the widgets
 * (Notification access). It reads no notification.
 */
public class MediaListener extends NotificationListenerService {

    /** Android has it connected: it tells when something starts or stops playing (see MediaSessions.ensure). */
    static volatile boolean connected;

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        connected = true;
        MediaSessions.start(this);
        PrismWidgets.refreshMediaSoon(this);
    }

    @Override
    public void onListenerDisconnected() {
        connected = false;
        MediaSessions.stop(this);
        PrismWidgets.refreshMediaSoon(this);
        super.onListenerDisconnected();
    }

    @Override
    public void onDestroy() {
        connected = false;
        super.onDestroy();
    }
}

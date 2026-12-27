package com.brouken.player;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

import androidx.annotation.Nullable;

/**
 * Quick taps on the small window's buttons. Two of them, one after the other, are Android's own double tap
 * wherever they land on that window, its buttons too: it's resized instead, and an app can't turn that off.
 * So from the first press of a 10-second button, a clear pane of ours lies over the row of buttons for a
 * moment and takes the taps that follow. That needs "Display over other apps", which the person gives in the
 * settings; without it nothing changes.
 */
final class PipTaps {

    interface Listener {
        /** -1: back 10 seconds, 0: play or pause, 1: forward 10 seconds. */
        void onTap(int button);
    }

    /** How long the pane stays after a tap: longer than a double tap may take. */
    static final long STAY_MS = 900L;
    /** The row of buttons, as a part of the window's height; the icons at its top stay free. */
    private static final float ROW = 0.5f;
    /** From the middle to where the play button ends, in dp (the others are about 150 dp from the middle). */
    private static final float MIDDLE_DP = 62f;

    private final Activity activity;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable away = this::hide;
    @Nullable
    private View pane;
    @Nullable
    private WindowManager manager;

    PipTaps(Activity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    static boolean allowed(Context context) {
        return Build.VERSION.SDK_INT >= 26 && Settings.canDrawOverlays(context);
    }

    /** A button of the small window was pressed: the pane is there for the next taps. */
    @SuppressLint({"ClickableViewAccessibility", "InlinedApi"})
    void pressed() {
        if (pane != null) {
            stay();
            return;
        }
        if (!allowed(activity)) {
            return;
        }
        final Rect window = window();
        if (window.width() <= 0 || window.height() <= 0) {
            return;
        }
        final int height = Math.round(window.height() * ROW);
        final WindowManager.LayoutParams at = new WindowManager.LayoutParams(window.width(), height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        at.gravity = Gravity.TOP | Gravity.LEFT;
        at.x = window.left;
        at.y = window.top + (window.height() - height) / 2;
        at.windowAnimations = 0;
        at.setTitle("Marquee: quick taps");
        if (Build.VERSION.SDK_INT >= 28) {
            at.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            at.setFitInsetsTypes(0);
        }
        final View view = new View(activity.getApplicationContext());
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        view.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                stay();
                listener.onTap(button(event.getX() - v.getWidth() / 2f, activity.getResources().getDisplayMetrics().density));
            }
            return true;
        });
        try {
            // (the app's own window manager: the small window's has it placed inside that window)
            manager = (WindowManager) activity.getApplicationContext().getSystemService(Context.WINDOW_SERVICE);
            manager.addView(view, at);
            pane = view;
            stay();
        } catch (RuntimeException e) {
            Log.w("PipTaps", "No pane over the small window", e);
        }
    }

    /** The button at this many pixels from the middle. */
    static int button(float fromMiddle, float density) {
        final float dp = fromMiddle / density;
        return Math.abs(dp) <= MIDDLE_DP ? 0 : dp < 0 ? -1 : 1;
    }

    void hide() {
        handler.removeCallbacks(away);
        if (pane != null && manager != null) {
            try {
                manager.removeViewImmediate(pane);
            } catch (RuntimeException ignored) {
            }
        }
        pane = null;
    }

    boolean showing() {
        return pane != null;
    }

    private void stay() {
        handler.removeCallbacks(away);
        handler.postDelayed(away, STAY_MS);
    }

    /** Where the small window is on the screen. */
    private Rect window() {
        if (Build.VERSION.SDK_INT >= 30) {
            return new Rect(activity.getWindowManager().getCurrentWindowMetrics().getBounds());
        }
        final View view = activity.getWindow().getDecorView();
        final int[] at = new int[2];
        view.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + view.getWidth(), at[1] + view.getHeight());
    }
}

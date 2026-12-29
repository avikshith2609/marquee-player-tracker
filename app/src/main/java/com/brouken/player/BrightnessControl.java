package com.brouken.player;

import android.app.Activity;
import android.provider.Settings;
import android.view.WindowManager;

class BrightnessControl {

    private final Activity activity;

    public int currentBrightnessLevel = -1;

    /** A step the eye sees anywhere on the scale (its levels are even to it): about two thirds more light in the middle. */
    static final int BRIGHTER = 5;

    public BrightnessControl(Activity activity) {
        this.activity = activity;
    }

    public float getScreenBrightness() {
        return activity.getWindow().getAttributes().screenBrightness;
    }

    public void setScreenBrightness(final float brightness) {
        WindowManager.LayoutParams lp = activity.getWindow().getAttributes();
        lp.screenBrightness = brightness;
        activity.getWindow().setAttributes(lp);
    }

    public void changeBrightness(final CustomPlayerView playerView, final boolean increase, final boolean canSetAuto) {
        // (from the device's own brightness: starts where the screen is, not at the darkest)
        final int from = currentBrightnessLevel == -1 ? deviceLevel() : currentBrightnessLevel;
        int newBrightnessLevel = increase ? Math.min(30, from + 1) : from - 1;

        if (canSetAuto && newBrightnessLevel < 0)
            currentBrightnessLevel = -1;
        else if (newBrightnessLevel >= 0 && newBrightnessLevel <= 30)
            currentBrightnessLevel = newBrightnessLevel;

        if (currentBrightnessLevel == -1 && canSetAuto)
            setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE);
        else if (currentBrightnessLevel != -1)
            setScreenBrightness(levelToBrightness(currentBrightnessLevel));

        playerView.setHighlight(false);

        if (currentBrightnessLevel == -1 && canSetAuto) {
            playerView.setIconBrightnessAuto();
            playerView.setCustomErrorMessage("");
        } else {
            playerView.setIconBrightness();
            playerView.setCustomErrorMessage(" " + currentBrightnessLevel);
        }
    }

    /** 0 to 30, or -1 for the device's own brightness. */
    public void setLevel(final int level) {
        currentBrightnessLevel = level;
        setScreenBrightness(level < 0 ? WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE : levelToBrightness(level));
    }

    /** The level for a video that's to be brighter than {@code level} (-1: than the screen is now). */
    int brighterThan(final int level) {
        return Math.min(30, (level < 0 ? deviceLevel() : level) + BRIGHTER);
    }

    /** The level closest to the screen's brightness now. */
    private int deviceLevel() {
        final int now = Settings.System.getInt(activity.getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
        // (some devices count further than 255: the middle, then)
        return now < 0 || now > 255 ? 15 : brightnessToLevel(now / 255f);
    }

    static int brightnessToLevel(final float brightness) {
        return Math.max(0, Math.min(30, (int) Math.round((Math.sqrt(brightness) - 0.064) * 30 / 0.936)));
    }

    static float levelToBrightness(final int level) {
        final double d = 0.064 + 0.936 / (double) 30 * (double) level;
        return (float) (d * d);
    }
}

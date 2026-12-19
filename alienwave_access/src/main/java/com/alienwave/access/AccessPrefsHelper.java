package com.alienwave.access;

import android.media.AudioManager;

/**
 * Pure Java preference keys and math helpers for volume and brightness scaling.
 */
public final class AccessPrefsHelper {

    public static final String PREFS = "alienwave_access_prefs";
    public static final String KEY_INVERTED = "inverted";
    public static final String KEY_VOL_STREAM = "vol_stream";
    public static final String KEY_SYS_VOL_UI = "sys_vol_ui";
    public static final String KEY_AUTO_HIDE = "auto_hide";

    public static final String STREAM_MEDIA = "MEDIA";
    public static final String STREAM_RING = "RING";
    public static final String STREAM_ALARM = "ALARM";

    public static final int MIN_BRIGHTNESS = 10;
    public static final int MAX_BRIGHTNESS = 255;

    private AccessPrefsHelper() {
    }

    public static int clampBrightness(int value) {
        if (value < MIN_BRIGHTNESS) {
            return MIN_BRIGHTNESS;
        }
        if (value > MAX_BRIGHTNESS) {
            return MAX_BRIGHTNESS;
        }
        return value;
    }

    public static int brightnessToPercent(int brightness255) {
        int clamped = clampBrightness(brightness255);
        int pct = Math.round(((clamped - MIN_BRIGHTNESS) * 90f) / (MAX_BRIGHTNESS - MIN_BRIGHTNESS)) + 10;
        return clampInt(pct, 10, 100);
    }

    public static int percentToBrightness(int percent) {
        int clampedPct = clampInt(percent, 10, 100);
        int val = Math.round(((clampedPct - 10) * (MAX_BRIGHTNESS - MIN_BRIGHTNESS)) / 90f) + MIN_BRIGHTNESS;
        return clampBrightness(val);
    }

    public static int volumeToPercent(int volume, int maxVolume) {
        if (maxVolume <= 0) {
            return 0;
        }
        int clamped = clampInt(volume, 0, maxVolume);
        return Math.round((clamped * 100f) / maxVolume);
    }

    public static int percentToVolume(int percent, int maxVolume) {
        if (maxVolume <= 0) {
            return 0;
        }
        int clampedPct = clampInt(percent, 0, 100);
        return clampInt(Math.round((clampedPct * maxVolume) / 100f), 0, maxVolume);
    }

    public static String normalizeStreamName(String raw) {
        if (STREAM_RING.equals(raw)) {
            return STREAM_RING;
        }
        if (STREAM_ALARM.equals(raw)) {
            return STREAM_ALARM;
        }
        return STREAM_MEDIA;
    }

    public static int streamTypeForName(String name) {
        String norm = normalizeStreamName(name);
        if (STREAM_RING.equals(norm)) {
            return AudioManager.STREAM_RING;
        }
        if (STREAM_ALARM.equals(norm)) {
            return AudioManager.STREAM_ALARM;
        }
        return AudioManager.STREAM_MUSIC;
    }

    public static int clampInt(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }
}

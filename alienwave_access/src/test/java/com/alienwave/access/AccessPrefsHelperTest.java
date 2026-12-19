package com.alienwave.access;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class AccessPrefsHelperTest {

    @Test
    public void clampBrightnessRespectsBounds() {
        assertEquals(10, AccessPrefsHelper.clampBrightness(-5));
        assertEquals(10, AccessPrefsHelper.clampBrightness(0));
        assertEquals(128, AccessPrefsHelper.clampBrightness(128));
        assertEquals(255, AccessPrefsHelper.clampBrightness(300));
    }

    @Test
    public void brightnessPercentRoundTrip() {
        assertEquals(10, AccessPrefsHelper.brightnessToPercent(10));
        assertEquals(100, AccessPrefsHelper.brightnessToPercent(255));
        assertEquals(10, AccessPrefsHelper.percentToBrightness(0));
        assertEquals(10, AccessPrefsHelper.percentToBrightness(10));
        assertEquals(255, AccessPrefsHelper.percentToBrightness(100));
        assertEquals(255, AccessPrefsHelper.percentToBrightness(140));
    }

    @Test
    public void volumePercentConversion() {
        assertEquals(0, AccessPrefsHelper.volumeToPercent(0, 15));
        assertEquals(100, AccessPrefsHelper.volumeToPercent(15, 15));
        assertEquals(53, AccessPrefsHelper.volumeToPercent(8, 15));
        assertEquals(0, AccessPrefsHelper.volumeToPercent(5, 0));

        assertEquals(0, AccessPrefsHelper.percentToVolume(0, 15));
        assertEquals(15, AccessPrefsHelper.percentToVolume(100, 15));
        assertEquals(8, AccessPrefsHelper.percentToVolume(50, 15));
        assertEquals(0, AccessPrefsHelper.percentToVolume(50, 0));
    }

    @Test
    public void normalizeStreamNameDefaultsToMedia() {
        assertEquals(AccessPrefsHelper.STREAM_RING, AccessPrefsHelper.normalizeStreamName("RING"));
        assertEquals(AccessPrefsHelper.STREAM_ALARM, AccessPrefsHelper.normalizeStreamName("ALARM"));
        assertEquals(AccessPrefsHelper.STREAM_MEDIA, AccessPrefsHelper.normalizeStreamName("MEDIA"));
        assertEquals(AccessPrefsHelper.STREAM_MEDIA, AccessPrefsHelper.normalizeStreamName("UNKNOWN"));
        assertEquals(AccessPrefsHelper.STREAM_MEDIA, AccessPrefsHelper.normalizeStreamName(null));
    }
}

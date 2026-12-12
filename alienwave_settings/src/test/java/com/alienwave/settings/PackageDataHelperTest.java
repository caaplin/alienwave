package com.alienwave.settings;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PackageDataHelperTest {

    @Test
    public void identifiesComAndroidPackagesOnly() {
        assertTrue(PackageDataHelper.isComAndroidPackage("com.android.settings"));
        assertTrue(PackageDataHelper.isComAndroidPackage("com.android.systemui"));
        assertFalse(PackageDataHelper.isComAndroidPackage("com.alienwave.settings"));
        assertFalse(PackageDataHelper.isComAndroidPackage("com.google.android.gms"));
        assertFalse(PackageDataHelper.isComAndroidPackage(null));
    }

    @Test
    public void formatsByteSizesCleanly() {
        assertEquals("0 B", PackageDataHelper.formatBytes(-5));
        assertEquals("512 B", PackageDataHelper.formatBytes(512));
        assertEquals("1.5 KB", PackageDataHelper.formatBytes(1536));
        assertEquals("2.0 MB", PackageDataHelper.formatBytes(2L * 1024L * 1024L));
        assertEquals("1.0 GB", PackageDataHelper.formatBytes(1024L * 1024L * 1024L));
    }

    @Test
    public void formatsScreenTimeouts() {
        assertEquals("15S", MainActivity.formatTimeout(15_000));
        assertEquals("30S", MainActivity.formatTimeout(30_000));
        assertEquals("5M", MainActivity.formatTimeout(300_000));
    }
}

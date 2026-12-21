package com.alienwave.store;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class StoreModelTest {

    @Test
    public void classifiesInstallStatusesCorrectly() {
        assertEquals(StoreModel.AppStatus.NOT_INSTALLED, StoreModel.classifyStatus(0, 3));
        assertEquals(StoreModel.AppStatus.UPDATE_AVAILABLE, StoreModel.classifyStatus(2, 3));
        assertEquals(StoreModel.AppStatus.UP_TO_DATE, StoreModel.classifyStatus(3, 3));
        assertEquals(StoreModel.AppStatus.LOCAL_NEWER, StoreModel.classifyStatus(4, 3));
    }

    @Test
    public void sortsUpdatesBeforeNewAndInstalled() {
        assertTrue(StoreModel.statusSortRank(StoreModel.AppStatus.UPDATE_AVAILABLE)
                < StoreModel.statusSortRank(StoreModel.AppStatus.NOT_INSTALLED));
        assertTrue(StoreModel.statusSortRank(StoreModel.AppStatus.NOT_INSTALLED)
                < StoreModel.statusSortRank(StoreModel.AppStatus.UP_TO_DATE));
    }

    @Test
    public void formatsBytesAndSha() {
        assertEquals("0 B", StoreModel.formatBytes(0));
        assertEquals("512 B", StoreModel.formatBytes(512));
        assertEquals("2.0 KB", StoreModel.formatBytes(2048));
        assertEquals("1.50 MB", StoreModel.formatBytes(1572864));

        String valid = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        assertTrue(StoreModel.isValidSha256(valid));
        assertFalse(StoreModel.isValidSha256("not-a-sha"));
        assertEquals("01234567...abcdef", StoreModel.shortSha(valid));
        assertEquals("0a1b", StoreModel.hexSha256(new byte[]{0x0a, 0x1b}));
    }

    @Test
    public void sanitizesUrlsAndFileNames() {
        assertTrue(StoreModel.isHttpsUrl("https://github.com/caaplin/alienwave/releases/latest"));
        assertFalse(StoreModel.isHttpsUrl("http://insecure.example.com/app.apk"));
        assertEquals("evil_path_app.apk", StoreModel.safeFileName("evil/path/app.apk", "com.alienwave.app"));
        assertEquals("com.alienwave.store.apk", StoreModel.safeFileName("", "com.alienwave.store"));
        assertEquals(
                "https://github.com/caaplin/alienwave/releases/latest/download/alienwave_store-v0.1.0.apk",
                StoreModel.fallbackApkUrl("caaplin/alienwave", "alienwave_store-v0.1.0.apk")
        );
    }

    @Test
    public void buildsBadges() {
        assertEquals("ST", StoreModel.badgeText("alienwave_store", "Alienwave Store"));
        assertEquals("FM", StoreModel.badgeText("alienwave_file_manager", "File Manager"));
        assertEquals("CH", StoreModel.badgeText("alienwave_chat", "Chat"));
    }
}

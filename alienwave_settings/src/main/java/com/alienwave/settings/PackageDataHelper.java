package com.alienwave.settings;

import android.app.AppOpsManager;
import android.app.usage.StorageStats;
import android.app.usage.StorageStatsManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Process;
import android.os.storage.StorageManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Inspects com.android.* package metadata, storage breakdown, and public Settings
 * tables strictly using public Android SDK APIs within permission boundaries.
 */
public final class PackageDataHelper {

    public static final String ANDROID_PKG_PREFIX = "com.android.";

    public static final class PackageRecord {
        public final String packageName;
        public final String label;
        public final String versionName;
        public final int uid;
        public final boolean enabled;
        public final long appBytes;
        public final long dataBytes;
        public final long cacheBytes;
        public final boolean hasStorageStats;

        public PackageRecord(String packageName, String label, String versionName, int uid,
                             boolean enabled, long appBytes, long dataBytes, long cacheBytes,
                             boolean hasStorageStats) {
            this.packageName = packageName;
            this.label = label;
            this.versionName = versionName;
            this.uid = uid;
            this.enabled = enabled;
            this.appBytes = appBytes;
            this.dataBytes = dataBytes;
            this.cacheBytes = cacheBytes;
            this.hasStorageStats = hasStorageStats;
        }
    }

    public static final class SettingRow {
        public final String name;
        public final String value;

        public SettingRow(String name, String value) {
            this.name = name;
            this.value = value;
        }
    }

    private PackageDataHelper() {
    }

    public static boolean isComAndroidPackage(String packageName) {
        return packageName != null && packageName.startsWith(ANDROID_PKG_PREFIX);
    }

    public static boolean isUsageAccessGranted(Context context) {
        AppOpsManager appOps = (AppOpsManager) context.getSystemService(Context.APP_OPS_SERVICE);
        if (appOps == null) {
            return false;
        }
        int mode;
        if (Build.VERSION.SDK_INT >= 29) {
            mode = appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.getPackageName());
        } else {
            mode = appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    Process.myUid(),
                    context.getPackageName());
        }
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    public static List<PackageRecord> loadComAndroidPackages(Context context, String query) {
        PackageManager pm = context.getPackageManager();
        List<PackageInfo> installed = pm.getInstalledPackages(PackageManager.MATCH_DISABLED_COMPONENTS);
        StorageStatsManager ssm = (StorageStatsManager) context.getSystemService(Context.STORAGE_STATS_SERVICE);
        boolean usageGranted = ssm != null && isUsageAccessGranted(context);
        String q = SettingsCatalog.normalize(query);

        List<PackageRecord> out = new ArrayList<>();
        for (PackageInfo info : installed) {
            if (!isComAndroidPackage(info.packageName)) {
                continue;
            }
            ApplicationInfo app = info.applicationInfo;
            String label = app != null ? String.valueOf(pm.getApplicationLabel(app)) : info.packageName;
            if (!q.isEmpty()) {
                String hay = (info.packageName + " " + label).toLowerCase(Locale.US);
                if (!hay.contains(q)) {
                    continue;
                }
            }

            long appBytes = 0L;
            long dataBytes = 0L;
            long cacheBytes = 0L;
            boolean hasStats = false;
            if (usageGranted && app != null) {
                try {
                    StorageStats stats = ssm.queryStatsForPackage(
                            StorageManager.UUID_DEFAULT,
                            info.packageName,
                            Process.myUserHandle());
                    appBytes = stats.getAppBytes();
                    dataBytes = stats.getDataBytes();
                    cacheBytes = stats.getCacheBytes();
                    hasStats = true;
                } catch (Exception ignored) {
                    hasStats = false;
                }
            }

            out.add(new PackageRecord(
                    info.packageName,
                    label,
                    info.versionName != null ? info.versionName : "?",
                    app != null ? app.uid : -1,
                    app == null || app.enabled,
                    appBytes,
                    dataBytes,
                    cacheBytes,
                    hasStats));
        }

        Collections.sort(out, new Comparator<PackageRecord>() {
            @Override
            public int compare(PackageRecord a, PackageRecord b) {
                if (a.hasStorageStats && b.hasStorageStats) {
                    long totalB = b.dataBytes + b.cacheBytes;
                    long totalA = a.dataBytes + a.cacheBytes;
                    int cmp = Long.compare(totalB, totalA);
                    if (cmp != 0) {
                        return cmp;
                    }
                }
                return a.packageName.compareTo(b.packageName);
            }
        });
        return out;
    }

    public static List<SettingRow> querySettingsTable(ContentResolver resolver, Uri tableUri, String query, int limit) {
        List<SettingRow> rows = new ArrayList<>();
        String q = SettingsCatalog.normalize(query);
        String[] projection = new String[]{"name", "value"};
        try (Cursor c = resolver.query(tableUri, projection, null, null, "name ASC")) {
            if (c == null) {
                return rows;
            }
            int nameIdx = c.getColumnIndex("name");
            int valIdx = c.getColumnIndex("value");
            while (c.moveToNext() && rows.size() < limit) {
                String name = nameIdx >= 0 ? c.getString(nameIdx) : "";
                String val = valIdx >= 0 ? c.getString(valIdx) : "";
                if (name == null) {
                    name = "";
                }
                if (val == null) {
                    val = "null";
                }
                if (!q.isEmpty()) {
                    String hay = (name + " " + val).toLowerCase(Locale.US);
                    if (!hay.contains(q)) {
                        continue;
                    }
                }
                rows.add(new SettingRow(name, val));
            }
        } catch (SecurityException ignored) {
            return rows;
        }
        return rows;
    }

    public static String formatBytes(long bytes) {
        if (bytes < 0L) {
            return "0 B";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        if (bytes < 1024L * 1024L * 1024L) {
            return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        }
        return String.format(Locale.US, "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}

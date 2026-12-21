package com.alienwave.store;

import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Pure Java models and helpers for Alienwave Store (unit-testable without Android stubs).
 */
public final class StoreModel {

    public enum AppStatus {
        UPDATE_AVAILABLE,
        NOT_INSTALLED,
        UP_TO_DATE,
        LOCAL_NEWER
    }

    public static final class AppEntry {
        public final String folder;
        public final String appName;
        public final String applicationId;
        public final String versionName;
        public final long versionCode;
        public final String apkFile;
        public final long sizeBytes;
        public final String sha256;
        public final String downloadUrl;

        public AppEntry(String folder, String appName, String applicationId, String versionName,
                        long versionCode, String apkFile, long sizeBytes, String sha256,
                        String downloadUrl) {
            this.folder = folder == null ? "" : folder;
            this.appName = (appName == null || appName.trim().isEmpty()) ? this.folder : appName.trim();
            this.applicationId = applicationId == null ? "" : applicationId.trim();
            this.versionName = (versionName == null || versionName.trim().isEmpty()) ? "0.0.0" : versionName.trim();
            this.versionCode = versionCode;
            this.apkFile = apkFile == null ? "" : apkFile.trim();
            this.sizeBytes = Math.max(0L, sizeBytes);
            this.sha256 = sha256 == null ? "" : sha256.trim().toLowerCase(Locale.US);
            this.downloadUrl = downloadUrl == null ? "" : downloadUrl.trim();
        }
    }

    public static final class Manifest {
        public final String generatedAt;
        public final String releaseRunId;
        public final String sourceLabel;
        public final List<AppEntry> apps;

        public Manifest(String generatedAt, String releaseRunId, String sourceLabel, List<AppEntry> apps) {
            this.generatedAt = generatedAt == null ? "" : generatedAt;
            this.releaseRunId = releaseRunId == null ? "" : releaseRunId;
            this.sourceLabel = sourceLabel == null ? "FEED" : sourceLabel;
            this.apps = apps == null ? Collections.<AppEntry>emptyList() : Collections.unmodifiableList(apps);
        }
    }

    private StoreModel() {
    }

    public static AppStatus classifyStatus(long installedCode, long latestCode) {
        if (installedCode <= 0L) {
            return AppStatus.NOT_INSTALLED;
        }
        if (installedCode < latestCode) {
            return AppStatus.UPDATE_AVAILABLE;
        }
        if (installedCode == latestCode) {
            return AppStatus.UP_TO_DATE;
        }
        return AppStatus.LOCAL_NEWER;
    }

    public static int statusSortRank(AppStatus status) {
        if (status == AppStatus.UPDATE_AVAILABLE) {
            return 0;
        }
        if (status == AppStatus.NOT_INSTALLED) {
            return 1;
        }
        if (status == AppStatus.UP_TO_DATE) {
            return 2;
        }
        return 3;
    }

    public static String formatBytes(long bytes) {
        if (bytes <= 0L) {
            return "0 B";
        }
        if (bytes < 1024L) {
            return bytes + " B";
        }
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0));
    }

    public static String hexSha256(byte[] digest) {
        if (digest == null) {
            return "";
        }
        char[] hex = "0123456789abcdef".toCharArray();
        char[] out = new char[digest.length * 2];
        for (int i = 0; i < digest.length; i++) {
            int v = digest[i] & 0xFF;
            out[i * 2] = hex[v >>> 4];
            out[i * 2 + 1] = hex[v & 0x0F];
        }
        return new String(out);
    }

    public static boolean isValidSha256(String value) {
        if (value == null || value.length() != 64) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean ok = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    public static String shortSha(String sha) {
        if (sha == null || sha.isEmpty()) {
            return "N/A";
        }
        if (sha.length() <= 16) {
            return sha;
        }
        return sha.substring(0, 8) + "..." + sha.substring(sha.length() - 6);
    }

    public static boolean isHttpsUrl(String url) {
        if (url == null) {
            return false;
        }
        String trimmed = url.trim().toLowerCase(Locale.US);
        return trimmed.startsWith("https://") && trimmed.length() > "https://".length();
    }

    public static String fallbackApkUrl(String repo, String apkFile) {
        if (repo == null || repo.trim().isEmpty() || apkFile == null || apkFile.trim().isEmpty()) {
            return "";
        }
        return "https://github.com/" + repo.trim() + "/releases/latest/download/" + apkFile.trim();
    }

    public static String safeFileName(String raw, String fallbackPkg) {
        String candidate = (raw == null || raw.trim().isEmpty())
                ? (fallbackPkg == null ? "app" : fallbackPkg) + ".apk"
                : raw.trim();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < candidate.length(); i++) {
            char c = candidate.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '.' || c == '_' || c == '-';
            sb.append(ok ? c : '_');
        }
        String cleaned = sb.toString();
        if (!cleaned.endsWith(".apk")) {
            cleaned = cleaned + ".apk";
        }
        if (cleaned.startsWith(".")) {
            cleaned = "app" + cleaned;
        }
        return cleaned;
    }

    public static String badgeText(String folder, String appName) {
        if ("alienwave_store".equals(folder)) {
            return "ST";
        }
        String src = (appName == null || appName.trim().isEmpty()) ? folder : appName.trim();
        if (src == null || src.trim().isEmpty()) {
            return "AW";
        }
        String clean = src.replace("Alienwave", "").trim();
        if (clean.isEmpty()) {
            clean = src.trim();
        }
        String[] parts = clean.split("[\\s_-]+");
        if (parts.length >= 2 && !parts[0].isEmpty() && !parts[1].isEmpty()) {
            return ("" + parts[0].charAt(0) + parts[1].charAt(0)).toUpperCase(Locale.US);
        }
        String u = clean.toUpperCase(Locale.US);
        return u.length() >= 2 ? u.substring(0, 2) : u;
    }
}

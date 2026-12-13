package com.alienwave.file_manager;

import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Pure Java storage listing, snapshot sorting, filtering, MIME, and file operation helpers.
 */
public final class FileOpsHelper {

    public static final int SORT_NAME = 0;
    public static final int SORT_SIZE = 1;
    public static final int SORT_DATE = 2;

    /**
     * Immutable directory entry snapshot so stat() is invoked once per file
     * rather than repeatedly during sorting and view binding.
     */
    public static final class FileEntry {
        public final File file;
        public final String name;
        public final boolean isDirectory;
        public final long sizeBytes;
        public final long lastModifiedMs;

        public FileEntry(File file, String name, boolean isDirectory, long sizeBytes, long lastModifiedMs) {
            this.file = file;
            this.name = name;
            this.isDirectory = isDirectory;
            this.sizeBytes = sizeBytes;
            this.lastModifiedMs = lastModifiedMs;
        }

        public static FileEntry fromFile(File f) {
            boolean dir = f.isDirectory();
            long size = dir ? 0L : f.length();
            long mtime = f.lastModified();
            return new FileEntry(f, f.getName(), dir, size, mtime);
        }
    }

    private FileOpsHelper() {
    }

    public static List<FileEntry> snapshotDirectory(File dir, boolean showHidden) {
        if (dir == null || !dir.isDirectory()) {
            return Collections.emptyList();
        }
        File[] raw = dir.listFiles();
        if (raw == null || raw.length == 0) {
            return Collections.emptyList();
        }
        List<FileEntry> out = new ArrayList<>(raw.length);
        for (File f : raw) {
            String name = f.getName();
            if (!showHidden && name.startsWith(".")) {
                continue;
            }
            out.add(FileEntry.fromFile(f));
        }
        return out;
    }

    public static List<FileEntry> filterAndSortEntries(List<FileEntry> snapshot, String query, final int sortMode) {
        if (snapshot == null || snapshot.isEmpty()) {
            return Collections.emptyList();
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        List<FileEntry> out = new ArrayList<>(snapshot.size());
        for (FileEntry e : snapshot) {
            if (!q.isEmpty() && !e.name.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            out.add(e);
        }

        Collections.sort(out, new Comparator<FileEntry>() {
            @Override
            public int compare(FileEntry a, FileEntry b) {
                if (a.isDirectory != b.isDirectory) {
                    return a.isDirectory ? -1 : 1;
                }
                if (sortMode == SORT_SIZE) {
                    int cmp = Long.compare(b.sizeBytes, a.sizeBytes);
                    if (cmp != 0) {
                        return cmp;
                    }
                } else if (sortMode == SORT_DATE) {
                    int cmp = Long.compare(b.lastModifiedMs, a.lastModifiedMs);
                    if (cmp != 0) {
                        return cmp;
                    }
                }
                return a.name.compareToIgnoreCase(b.name);
            }
        });
        return out;
    }

    public static List<File> listEntries(File dir, boolean showHidden, String query, int sortMode) {
        List<FileEntry> sorted = filterAndSortEntries(snapshotDirectory(dir, showHidden), query, sortMode);
        List<File> files = new ArrayList<>(sorted.size());
        for (FileEntry e : sorted) {
            files.add(e.file);
        }
        return files;
    }

    public static String sanitizeEntryName(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = raw.replace("/", "").replace("\\", "").replace("\0", "").trim();
        if (".".equals(cleaned) || "..".equals(cleaned)) {
            return "";
        }
        return cleaned;
    }

    public static File buildUniqueTarget(File destDir, String name) {
        File candidate = new File(destDir, name);
        if (!candidate.exists()) {
            return candidate;
        }
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            File next = new File(destDir, stem + " (" + i + ")" + ext);
            if (!next.exists()) {
                return next;
            }
        }
        return new File(destDir, stem + "_" + System.currentTimeMillis() + ext);
    }

    public static void copyRecursively(File src, File dst) throws IOException {
        if (src.isDirectory()) {
            if (!dst.exists() && !dst.mkdirs()) {
                throw new IOException("Cannot create directory: " + dst.getAbsolutePath());
            }
            File[] children = src.listFiles();
            if (children != null) {
                for (File child : children) {
                    copyRecursively(child, new File(dst, child.getName()));
                }
            }
            return;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("Cannot create parent: " + parent.getAbsolutePath());
        }
        byte[] buf = new byte[16384];
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(dst)) {
            int n;
            while ((n = in.read(buf)) >= 0) {
                out.write(buf, 0, n);
            }
        }
    }

    public static boolean deleteRecursively(File target) {
        if (target == null || !target.exists()) {
            return false;
        }
        if (target.isDirectory()) {
            File[] children = target.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (!deleteRecursively(child)) {
                        return false;
                    }
                }
            }
        }
        return target.delete();
    }

    public static void moveFile(File src, File dst) throws IOException {
        if (src.renameTo(dst)) {
            return;
        }
        copyRecursively(src, dst);
        if (!deleteRecursively(src)) {
            throw new IOException("Copied but failed to remove source: " + src.getAbsolutePath());
        }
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

    public static String guessMimeType(String fileName) {
        if (fileName == null) {
            return "application/octet-stream";
        }
        String lower = fileName.toLowerCase(Locale.US);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 && dot < lower.length() - 1 ? lower.substring(dot + 1) : "";
        if (ext.isEmpty()) {
            return "application/octet-stream";
        }
        switch (ext) {
            case "txt":
            case "md":
            case "log":
            case "csv":
            case "yaml":
            case "yml":
                return "text/plain";
            case "json":
                return "application/json";
            case "html":
            case "htm":
                return "text/html";
            case "xml":
                return "text/xml";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "webp":
                return "image/webp";
            case "pdf":
                return "application/pdf";
            case "apk":
                return "application/vnd.android.package-archive";
            case "zip":
                return "application/zip";
            case "mp3":
                return "audio/mpeg";
            case "mp4":
                return "video/mp4";
            default:
                MimeTypeMap map = MimeTypeMap.getSingleton();
                String sys = map != null ? map.getMimeTypeFromExtension(ext) : null;
                return sys != null ? sys : "application/octet-stream";
        }
    }
}

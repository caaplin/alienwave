package com.alienwave.file_manager;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Queries MediaStore images and videos and handles album grouping,
 * filtering, sorting, and thumbnail sample sizing.
 */
public final class MediaIndexHelper {

    public static final int SORT_NEWEST = 0;
    public static final int SORT_SIZE = 1;
    public static final int SORT_NAME = 2;

    public static final int FILTER_ALL = 0;
    public static final int FILTER_IMG = 1;
    public static final int FILTER_VID = 2;

    public static final class MediaItem {
        public final long id;
        public final Uri contentUri;
        public final String name;
        public final String album;
        public final boolean isVideo;
        public final long sizeBytes;
        public final int width;
        public final int height;
        public final long dateAddedSec;
        public final long durationMs;
        public final String mimeType;

        public MediaItem(long id, Uri contentUri, String name, String album, boolean isVideo,
                         long sizeBytes, int width, int height, long dateAddedSec,
                         long durationMs, String mimeType) {
            this.id = id;
            this.contentUri = contentUri;
            this.name = name;
            this.album = album;
            this.isVideo = isVideo;
            this.sizeBytes = sizeBytes;
            this.width = width;
            this.height = height;
            this.dateAddedSec = dateAddedSec;
            this.durationMs = durationMs;
            this.mimeType = mimeType;
        }
    }

    public static final class AlbumBucket {
        public final String name;
        public final int count;
        public final MediaItem cover;

        public AlbumBucket(String name, int count, MediaItem cover) {
            this.name = name;
            this.count = count;
            this.cover = cover;
        }
    }

    private MediaIndexHelper() {
    }

    public static List<MediaItem> queryAllMedia(ContentResolver resolver) {
        List<MediaItem> all = new ArrayList<>();
        queryCollection(resolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, false, all);
        queryCollection(resolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, all);
        return all;
    }

    private static void queryCollection(ContentResolver resolver, Uri collection, boolean isVideo, List<MediaItem> out) {
        List<String> cols = new ArrayList<>();
        cols.add(MediaStore.MediaColumns._ID);
        cols.add(MediaStore.MediaColumns.DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.SIZE);
        cols.add(MediaStore.MediaColumns.WIDTH);
        cols.add(MediaStore.MediaColumns.HEIGHT);
        cols.add(MediaStore.MediaColumns.DATE_ADDED);
        cols.add(MediaStore.MediaColumns.MIME_TYPE);
        if (isVideo) {
            cols.add(MediaStore.Video.VideoColumns.DURATION);
        }

        String[] projection = cols.toArray(new String[0]);
        try (Cursor c = resolver.query(collection, projection, null, null,
                MediaStore.MediaColumns.DATE_ADDED + " DESC")) {
            if (c == null) {
                return;
            }
            int idxId = c.getColumnIndex(MediaStore.MediaColumns._ID);
            int idxName = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int idxBucket = c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
            int idxSize = c.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int idxW = c.getColumnIndex(MediaStore.MediaColumns.WIDTH);
            int idxH = c.getColumnIndex(MediaStore.MediaColumns.HEIGHT);
            int idxDate = c.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED);
            int idxMime = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int idxDur = isVideo ? c.getColumnIndex(MediaStore.Video.VideoColumns.DURATION) : -1;

            while (c.moveToNext()) {
                long id = idxId >= 0 ? c.getLong(idxId) : 0L;
                String name = idxName >= 0 ? c.getString(idxName) : null;
                if (name == null || name.trim().isEmpty()) {
                    name = (isVideo ? "VID_" : "IMG_") + id;
                }
                String bucket = idxBucket >= 0 ? c.getString(idxBucket) : null;
                if (bucket == null || bucket.trim().isEmpty()) {
                    bucket = "Storage";
                }
                long size = idxSize >= 0 ? c.getLong(idxSize) : 0L;
                int w = idxW >= 0 ? c.getInt(idxW) : 0;
                int h = idxH >= 0 ? c.getInt(idxH) : 0;
                long date = idxDate >= 0 ? c.getLong(idxDate) : 0L;
                String mime = idxMime >= 0 ? c.getString(idxMime) : null;
                if (mime == null || mime.trim().isEmpty()) {
                    mime = isVideo ? "video/*" : "image/*";
                }
                long dur = idxDur >= 0 ? c.getLong(idxDur) : 0L;
                Uri uri = ContentUris.withAppendedId(collection, id);
                out.add(new MediaItem(id, uri, name, bucket, isVideo, size, w, h, date, dur, mime));
            }
        } catch (SecurityException ignored) {
        }
    }

    public static List<MediaItem> filterAndSort(List<MediaItem> source, String albumFilter,
                                                int mediaFilter, String query, final int sortMode) {
        if (source == null || source.isEmpty()) {
            return Collections.emptyList();
        }
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        boolean filterAlbum = albumFilter != null && !albumFilter.isEmpty() && !"ALL MEDIA".equals(albumFilter);

        List<MediaItem> out = new ArrayList<>();
        for (MediaItem m : source) {
            if (filterAlbum && !albumFilter.equals(m.album)) {
                continue;
            }
            if (mediaFilter == FILTER_IMG && m.isVideo) {
                continue;
            }
            if (mediaFilter == FILTER_VID && !m.isVideo) {
                continue;
            }
            if (!q.isEmpty()) {
                String hay = (m.name + " " + m.album).toLowerCase(Locale.US);
                if (!hay.contains(q)) {
                    continue;
                }
            }
            out.add(m);
        }

        Collections.sort(out, new Comparator<MediaItem>() {
            @Override
            public int compare(MediaItem a, MediaItem b) {
                if (sortMode == SORT_SIZE) {
                    int cmp = Long.compare(b.sizeBytes, a.sizeBytes);
                    if (cmp != 0) {
                        return cmp;
                    }
                } else if (sortMode == SORT_NAME) {
                    int cmp = a.name.compareToIgnoreCase(b.name);
                    if (cmp != 0) {
                        return cmp;
                    }
                } else {
                    int cmp = Long.compare(b.dateAddedSec, a.dateAddedSec);
                    if (cmp != 0) {
                        return cmp;
                    }
                }
                return Long.compare(b.id, a.id);
            }
        });
        return out;
    }

    public static List<AlbumBucket> buildAlbums(List<MediaItem> source, int mediaFilter, String query) {
        String q = query == null ? "" : query.trim().toLowerCase(Locale.US);
        List<MediaItem> sorted = filterAndSort(source, null, mediaFilter, "", SORT_NEWEST);

        Map<String, List<MediaItem>> grouped = new LinkedHashMap<>();
        for (MediaItem m : sorted) {
            List<MediaItem> bucket = grouped.get(m.album);
            if (bucket == null) {
                bucket = new ArrayList<>();
                grouped.put(m.album, bucket);
            }
            bucket.add(m);
        }

        List<AlbumBucket> albums = new ArrayList<>();
        if (q.isEmpty() || "all media".contains(q)) {
            albums.add(new AlbumBucket("ALL MEDIA", sorted.size(), sorted.isEmpty() ? null : sorted.get(0)));
        }
        for (Map.Entry<String, List<MediaItem>> entry : grouped.entrySet()) {
            String name = entry.getKey();
            if (!q.isEmpty() && !name.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            List<MediaItem> list = entry.getValue();
            albums.add(new AlbumBucket(name, list.size(), list.get(0)));
        }
        return albums;
    }

    public static int computeInSampleSize(int srcWidth, int srcHeight, int reqSize) {
        int inSampleSize = 1;
        if (srcHeight > reqSize || srcWidth > reqSize) {
            int halfH = srcHeight / 2;
            int halfW = srcWidth / 2;
            while ((halfH / inSampleSize) >= reqSize && (halfW / inSampleSize) >= reqSize) {
                inSampleSize *= 2;
            }
        }
        return Math.max(1, inSampleSize);
    }

    public static String formatDuration(long ms) {
        if (ms <= 0L) {
            return "0:00";
        }
        long totalSec = ms / 1000L;
        long hrs = totalSec / 3600L;
        long mins = (totalSec % 3600L) / 60L;
        long secs = totalSec % 60L;
        if (hrs > 0L) {
            return String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs);
        }
        return String.format(Locale.US, "%d:%02d", mins, secs);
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

    public static boolean isImageFileName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png")
                || lower.endsWith(".webp") || lower.endsWith(".gif") || lower.endsWith(".bmp")
                || lower.endsWith(".heic") || lower.endsWith(".heif");
    }

    public static boolean isVideoFileName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.toLowerCase(Locale.US);
        return lower.endsWith(".mp4") || lower.endsWith(".mkv") || lower.endsWith(".webm")
                || lower.endsWith(".mov") || lower.endsWith(".3gp") || lower.endsWith(".avi");
    }

    public static boolean isMediaFileName(String name) {
        return isImageFileName(name) || isVideoFileName(name);
    }

    public static File resolveParentFolder(ContentResolver resolver, MediaItem item, File fallbackRoot) {
        if (item == null || item.contentUri == null) {
            return fallbackRoot;
        }
        if ("file".equalsIgnoreCase(item.contentUri.getScheme()) && item.contentUri.getPath() != null) {
            File p = new File(item.contentUri.getPath()).getParentFile();
            return (p != null && p.exists()) ? p : fallbackRoot;
        }
        String[] proj = Build.VERSION.SDK_INT >= 29
                ? new String[]{MediaStore.MediaColumns.DATA, MediaStore.MediaColumns.RELATIVE_PATH}
                : new String[]{MediaStore.MediaColumns.DATA};
        try (Cursor c = resolver.query(item.contentUri, proj, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idxData = c.getColumnIndex(MediaStore.MediaColumns.DATA);
                if (idxData >= 0) {
                    String data = c.getString(idxData);
                    if (data != null && !data.trim().isEmpty()) {
                        File parent = new File(data).getParentFile();
                        if (parent != null && parent.exists()) {
                            return parent;
                        }
                    }
                }
                if (Build.VERSION.SDK_INT >= 29) {
                    int idxRel = c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH);
                    if (idxRel >= 0) {
                        String rel = c.getString(idxRel);
                        if (rel != null && !rel.trim().isEmpty()) {
                            File dir = new File(Environment.getExternalStorageDirectory(), rel.trim());
                            if (dir.exists()) {
                                return dir;
                            }
                        }
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return fallbackRoot;
    }
}

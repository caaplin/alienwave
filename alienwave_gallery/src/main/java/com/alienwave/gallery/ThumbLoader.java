package com.alienwave.gallery;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Dependency-less thumbnail and EXIF-aware full image loader backed by LruCache.
 */
public final class ThumbLoader {

    private final LruCache<String, Bitmap> cache;
    private final ExecutorService executor = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public ThumbLoader() {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.min(16 * 1024, Math.max(2048, maxKb / 8));
        cache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
    }

    public void loadThumbnail(final Context ctx, final MediaIndexHelper.MediaItem item, final ImageView target) {
        if (item == null || item.contentUri == null) {
            target.setImageDrawable(null);
            return;
        }
        final String key = (item.isVideo ? "V:" : "I:") + item.id;
        target.setTag(key);

        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setImageBitmap(cached);
            return;
        }
        target.setImageDrawable(null);

        final ContentResolver resolver = ctx.getContentResolver();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap bmp = decodeThumbnail(resolver, item);
                if (bmp != null) {
                    cache.put(key, bmp);
                    final Bitmap ready = bmp;
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (key.equals(target.getTag())) {
                                target.setImageBitmap(ready);
                            }
                        }
                    });
                }
            }
        });
    }

    @SuppressWarnings("deprecation")
    private Bitmap decodeThumbnail(ContentResolver resolver, MediaIndexHelper.MediaItem item) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                return resolver.loadThumbnail(item.contentUri, new Size(256, 256), null);
            }
            if (item.isVideo) {
                return MediaStore.Video.Thumbnails.getThumbnail(
                        resolver, item.id, MediaStore.Video.Thumbnails.MINI_KIND, null);
            }
            return MediaStore.Images.Thumbnails.getThumbnail(
                    resolver, item.id, MediaStore.Images.Thumbnails.MINI_KIND, null);
        } catch (Exception e) {
            return item.isVideo ? null : decodeSampledBitmap(resolver, item.contentUri, 256);
        }
    }

    public void loadFullImage(final Context ctx, final Uri uri, final ImageView target) {
        final String key = "FULL:" + uri.toString();
        target.setTag(key);
        target.setImageDrawable(null);

        final ContentResolver resolver = ctx.getContentResolver();
        executor.execute(new Runnable() {
            @Override
            public void run() {
                final Bitmap bmp = decodeSampledBitmap(resolver, uri, 1600);
                if (bmp != null) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (key.equals(target.getTag())) {
                                target.setImageBitmap(bmp);
                            }
                        }
                    });
                }
            }
        });
    }

    private Bitmap decodeSampledBitmap(ContentResolver resolver, Uri uri, int maxDim) {
        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            try (InputStream boundsIn = resolver.openInputStream(uri)) {
                if (boundsIn == null) {
                    return null;
                }
                BitmapFactory.decodeStream(boundsIn, null, opts);
            }
            opts.inSampleSize = MediaIndexHelper.computeInSampleSize(opts.outWidth, opts.outHeight, maxDim);
            opts.inJustDecodeBounds = false;

            Bitmap raw;
            try (InputStream imgIn = resolver.openInputStream(uri)) {
                if (imgIn == null) {
                    return null;
                }
                raw = BitmapFactory.decodeStream(imgIn, null, opts);
            }
            if (raw == null) {
                return null;
            }
            int rotation = readExifRotation(resolver, uri);
            if (rotation == 0) {
                return raw;
            }
            Matrix m = new Matrix();
            m.postRotate(rotation);
            Bitmap rotated = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            if (rotated != raw) {
                raw.recycle();
            }
            return rotated;
        } catch (Exception e) {
            return null;
        }
    }

    private int readExifRotation(ContentResolver resolver, Uri uri) {
        try (InputStream in = resolver.openInputStream(uri)) {
            if (in == null) {
                return 0;
            }
            ExifInterface exif = new ExifInterface(in);
            int orientation = exif.getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            if (orientation == ExifInterface.ORIENTATION_ROTATE_90) {
                return 90;
            }
            if (orientation == ExifInterface.ORIENTATION_ROTATE_180) {
                return 180;
            }
            if (orientation == ExifInterface.ORIENTATION_ROTATE_270) {
                return 270;
            }
            return 0;
        } catch (IOException e) {
            return 0;
        }
    }

    public void shutdown() {
        executor.shutdownNow();
        cache.evictAll();
    }
}

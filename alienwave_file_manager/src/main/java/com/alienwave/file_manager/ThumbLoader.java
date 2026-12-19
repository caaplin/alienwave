package com.alienwave.file_manager;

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
import java.lang.ref.WeakReference;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Dependency-less LIFO thumbnail and EXIF-aware full image loader backed by LruCache.
 */
public final class ThumbLoader {

    private static final class LifoDeque extends LinkedBlockingDeque<Runnable> {
        @Override
        public boolean offer(Runnable r) {
            return offerFirst(r);
        }
    }

    private final LruCache<String, Bitmap> cache;
    private final ExecutorService executor;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    public ThumbLoader() {
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024L);
        int cacheKb = Math.min(24 * 1024, Math.max(4096, maxKb / 6));
        cache = new LruCache<String, Bitmap>(cacheKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return Math.max(1, value.getByteCount() / 1024);
            }
        };
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors()));
        executor = new ThreadPoolExecutor(
                threads, threads, 30L, TimeUnit.SECONDS, new LifoDeque());
    }

    public void loadThumbnail(final Context ctx, final MediaIndexHelper.MediaItem item, final ImageView target) {
        if (item == null || item.contentUri == null) {
            target.setTag(null);
            target.setImageDrawable(null);
            return;
        }
        final String key = (item.isVideo ? "V:" : "I:") + item.id;
        Object currentTag = target.getTag();

        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) {
            target.setTag(key);
            if (!key.equals(currentTag) || target.getDrawable() == null) {
                target.setImageBitmap(cached);
            }
            return;
        }

        if (key.equals(currentTag) && target.getDrawable() != null) {
            return;
        }
        target.setTag(key);
        target.setImageDrawable(null);

        final ContentResolver resolver = ctx.getApplicationContext().getContentResolver();
        final WeakReference<ImageView> ref = new WeakReference<>(target);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                ImageView iv = ref.get();
                if (iv == null || !key.equals(iv.getTag())) {
                    return;
                }
                Bitmap cachedAgain = cache.get(key);
                final Bitmap bmp = (cachedAgain != null && !cachedAgain.isRecycled())
                        ? cachedAgain
                        : decodeThumbnail(resolver, item);
                if (bmp == null) {
                    return;
                }
                cache.put(key, bmp);
                iv = ref.get();
                if (iv == null || !key.equals(iv.getTag())) {
                    return;
                }
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        ImageView view = ref.get();
                        if (view != null && key.equals(view.getTag())) {
                            view.setImageBitmap(bmp);
                        }
                    }
                });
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
        loadFullImage(ctx, uri, target, 1600);
    }

    public void loadFullImage(final Context ctx, final Uri uri, final ImageView target, final int maxDim) {
        final String key = "FULL:" + maxDim + ":" + uri.toString();
        target.setTag(key);
        target.setImageDrawable(null);

        final ContentResolver resolver = ctx.getApplicationContext().getContentResolver();
        final WeakReference<ImageView> ref = new WeakReference<>(target);
        executor.execute(new Runnable() {
            @Override
            public void run() {
                ImageView iv = ref.get();
                if (iv == null || !key.equals(iv.getTag())) {
                    return;
                }
                final Bitmap bmp = decodeSampledBitmap(resolver, uri, maxDim);
                if (bmp != null) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            ImageView view = ref.get();
                            if (view != null && key.equals(view.getTag())) {
                                view.setImageBitmap(bmp);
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

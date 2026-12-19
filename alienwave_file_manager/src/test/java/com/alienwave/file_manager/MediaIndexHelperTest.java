package com.alienwave.file_manager;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;

public class MediaIndexHelperTest {

    private List<MediaIndexHelper.MediaItem> sample() {
        return Arrays.asList(
                new MediaIndexHelper.MediaItem(1L, null, "b.jpg", "Camera", false,
                        2000L, 1920, 1080, 100L, 0L, "image/jpeg"),
                new MediaIndexHelper.MediaItem(2L, null, "a.mp4", "Camera", true,
                        8000L, 1920, 1080, 300L, 24_000L, "video/mp4"),
                new MediaIndexHelper.MediaItem(3L, null, "shot.png", "Screenshots", false,
                        500L, 1080, 2400, 200L, 0L, "image/png")
        );
    }

    @Test
    public void filtersByAlbumTypeAndQueryAndSorts() {
        List<MediaIndexHelper.MediaItem> all = sample();

        List<MediaIndexHelper.MediaItem> newest = MediaIndexHelper.filterAndSort(
                all, "ALL MEDIA", MediaIndexHelper.FILTER_ALL, "", MediaIndexHelper.SORT_NEWEST);
        assertEquals(3, newest.size());
        assertEquals("a.mp4", newest.get(0).name);

        List<MediaIndexHelper.MediaItem> imgs = MediaIndexHelper.filterAndSort(
                all, "Camera", MediaIndexHelper.FILTER_IMG, "", MediaIndexHelper.SORT_NAME);
        assertEquals(1, imgs.size());
        assertEquals("b.jpg", imgs.get(0).name);

        List<MediaIndexHelper.MediaItem> bySize = MediaIndexHelper.filterAndSort(
                all, null, MediaIndexHelper.FILTER_VID, "mp4", MediaIndexHelper.SORT_SIZE);
        assertEquals(1, bySize.size());
        assertEquals(8000L, bySize.get(0).sizeBytes);
    }

    @Test
    public void buildsAlbumBucketsWithAllMediaFirst() {
        List<MediaIndexHelper.AlbumBucket> buckets = MediaIndexHelper.buildAlbums(sample(), MediaIndexHelper.FILTER_ALL, "");
        assertEquals(3, buckets.size());
        assertEquals("ALL MEDIA", buckets.get(0).name);
        assertEquals(3, buckets.get(0).count);
        assertEquals("Camera", buckets.get(1).name);
        assertEquals(2, buckets.get(1).count);
        assertEquals("Screenshots", buckets.get(2).name);
        assertEquals(1, buckets.get(2).count);

        List<MediaIndexHelper.AlbumBucket> vidBuckets = MediaIndexHelper.buildAlbums(sample(), MediaIndexHelper.FILTER_VID, "");
        assertEquals(2, vidBuckets.size());
        assertEquals("ALL MEDIA", vidBuckets.get(0).name);
        assertEquals(1, vidBuckets.get(0).count);
        assertEquals("Camera", vidBuckets.get(1).name);
        assertEquals(1, vidBuckets.get(1).count);
    }

    @Test
    public void formatsDurationsSizesAndSampleRates() {
        assertEquals("0:24", MediaIndexHelper.formatDuration(24_000L));
        assertEquals("1:02:05", MediaIndexHelper.formatDuration(3725_000L));
        assertEquals("1.5 KB", MediaIndexHelper.formatBytes(1536L));
        assertEquals(8, MediaIndexHelper.computeInSampleSize(4000, 3000, 256));
        assertEquals(1, MediaIndexHelper.computeInSampleSize(200, 200, 256));
    }
}

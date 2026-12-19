package com.alienwave.file_manager;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.inputmethod.InputMethodManager;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Brutalist black-and-white Android file manager with virtualized GridView/ListView
 * rendering and off-UI-thread directory loading.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "alienwave_file_manager_prefs";
    private static final String KEY_INVERTED = "inverted";
    private static final String KEY_VIEW_MODE = "view_mode";
    private static final String KEY_SHOW_HIDDEN = "show_hidden";
    private static final String KEY_SORT_BY = "sort_by";
    private static final String KEY_SAF_URI = "saf_tree_uri";
    private static final String KEY_APP_MODE = "app_mode";
    private static final String KEY_MEDIA_VIEW = "media_view_mode";
    private static final String KEY_MEDIA_FILTER = "media_filter";
    private static final String KEY_MEDIA_SORT = "media_sort";

    private static final String APP_MODE_FILES = "FILES";
    private static final String APP_MODE_MEDIA = "MEDIA";
    private static final String MVIEW_GRID = "GRID";
    private static final String MVIEW_ALBUMS = "ALBUMS";
    private static final String MVIEW_LIST = "LIST";

    private static final String VIEW_ICON = "ICON";
    private static final String VIEW_LIST = "LIST";
    private static final int REQ_LEGACY_PERM = 1001;
    private static final int REQ_SAF_TREE = 1002;
    private static final int REQ_MEDIA_PERMS = 2001;
    private static final int REQ_DELETE_MEDIA = 2002;

    private static final class SafEntry {
        final String name;
        final String mime;
        final long size;
        final boolean isDir;
        final Uri docUri;

        SafEntry(String name, String mime, long size, boolean isDir, Uri docUri) {
            this.name = name;
            this.mime = mime;
            this.size = size;
            this.isDir = isDir;
            this.docUri = docUri;
        }
    }

    private SharedPreferences prefs;
    private final ExecutorService ioExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger loadGeneration = new AtomicInteger(0);

    private boolean inverted;
    private String viewMode;
    private boolean showHidden;
    private int sortMode;

    private File rootDir;
    private File currentDir;
    private File loadedDir;
    private boolean loadedShowHidden;
    private String searchQuery = "";
    private boolean suppressSearchEvents = false;
    private List<FileOpsHelper.FileEntry> dirSnapshot = Collections.emptyList();
    private List<FileOpsHelper.FileEntry> displayedEntries = Collections.emptyList();
    private List<SafEntry> displayedSaf = Collections.emptyList();

    private File clipboardFile = null;
    private boolean clipboardMove = false;
    private Uri safTreeUri = null;
    private boolean safMode = false;

    private String appMode = APP_MODE_FILES;
    private String mediaViewMode = MVIEW_LIST;
    private int mediaFilter = MediaIndexHelper.FILTER_ALL;
    private int mediaSortMode = MediaIndexHelper.SORT_NEWEST;
    private String activeAlbum = "ALL MEDIA";
    private boolean mediaLoadedOnce = false;
    private boolean mediaDirty = true;
    private final AtomicInteger mediaGeneration = new AtomicInteger(0);
    private ThumbLoader thumbLoader;
    private int mediaTileSizePx;
    private List<MediaIndexHelper.MediaItem> allMedia = Collections.emptyList();
    private List<MediaIndexHelper.MediaItem> displayedMedia = Collections.emptyList();
    private List<MediaIndexHelper.AlbumBucket> displayedAlbums = Collections.emptyList();
    private MediaIndexHelper.MediaItem activeViewerItem = null;
    private File activeViewerFile = null;

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout filterBar;
    private View filterDivider;
    private EditText searchInput;
    private Button filterCloseBtn;
    private View pathDivider;
    private LinearLayout pathBar;
    private Button upBtn;
    private TextView pathTextView;

    private LinearLayout headerBannerGroup;
    private FrameLayout contentFrame;
    private GridView gridView;
    private ListView listView;
    private GridView mediaGridView;
    private GridView albumGridView;
    private ListView mediaListView;
    private LinearLayout permContainer;
    private TextView emptyTextView;
    private FileAdapter fileAdapter;
    private MediaAdapter mediaAdapter;
    private AlbumAdapter albumAdapter;

    private static final class ViewerTarget {
        final MediaIndexHelper.MediaItem item;
        final File directFile;

        ViewerTarget(MediaIndexHelper.MediaItem item, File directFile) {
            this.item = item;
            this.directFile = directFile;
        }
    }

    private FrameLayout viewerOverlay;
    private ImageView viewerPrevPreview;
    private ImageView viewerNextPreview;
    private ZoomImageView viewerImageView;
    private VideoView viewerVideoView;
    private LinearLayout viewerVideoControls;
    private Button videoPlayPauseBtn;
    private TextView videoTimeView;
    private SeekBar videoSeekBar;

    private boolean viewerControlsVisible = false;
    private boolean viewerAnimating = false;
    private boolean seekingVideo = false;
    private int videoDurationMs = 0;

    private final Runnable videoProgressTask = new Runnable() {
        @Override
        public void run() {
            if (viewerOverlay == null || viewerOverlay.getVisibility() != View.VISIBLE
                    || activeViewerItem == null || !activeViewerItem.isVideo || seekingVideo) {
                return;
            }
            updateVideoProgressUi();
            if (viewerVideoControls != null && viewerVideoControls.getVisibility() == View.VISIBLE) {
                mainHandler.postDelayed(this, 200);
            }
        }
    };

    private LinearLayout fabStack;
    private Button dollarFab;
    private Button plusFab;
    private FrameLayout modalBackdrop;
    private LinearLayout modalSheet;

    private final Runnable debouncedFilterTask = new Runnable() {
        @Override
        public void run() {
            if (APP_MODE_MEDIA.equals(appMode)) {
                applyMediaFilterAsync();
            } else if (safMode) {
                loadSafAsync();
            } else {
                applyFilterAndSortAsync();
            }
        }
    };

    private final class MediaAdapter extends BaseAdapter {
        private BrutalistUi.Palette palette = new BrutalistUi.Palette(false);

        void updatePalette(BrutalistUi.Palette p) {
            this.palette = p;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return displayedMedia.size();
        }

        @Override
        public Object getItem(int position) {
            return displayedMedia.get(position);
        }

        @Override
        public long getItemId(int position) {
            return displayedMedia.get(position).id;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final MediaIndexHelper.MediaItem item = displayedMedia.get(position);
            View.OnClickListener openClick = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openViewer(item, null);
                }
            };
            if (MVIEW_LIST.equals(mediaViewMode)) {
                BrutalistUi.MediaListHolder h;
                if (convertView != null && convertView.getTag() instanceof BrutalistUi.MediaListHolder) {
                    h = (BrutalistUi.MediaListHolder) convertView.getTag();
                } else {
                    h = BrutalistUi.createMediaListRow(MainActivity.this, palette);
                }
                BrutalistUi.bindMediaListRow(MainActivity.this, h, item, thumbLoader, palette, openClick);
                return h.root;
            } else {
                BrutalistUi.GridTileHolder h;
                if (convertView != null && convertView.getTag() instanceof BrutalistUi.GridTileHolder) {
                    h = (BrutalistUi.GridTileHolder) convertView.getTag();
                } else {
                    h = BrutalistUi.createMediaGridTile(MainActivity.this, mediaTileSizePx, palette);
                }
                BrutalistUi.bindMediaGridTile(MainActivity.this, h, mediaTileSizePx, item, thumbLoader, palette, openClick);
                return h.root;
            }
        }
    }

    private final class AlbumAdapter extends BaseAdapter {
        private BrutalistUi.Palette palette = new BrutalistUi.Palette(false);

        void updatePalette(BrutalistUi.Palette p) {
            this.palette = p;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return displayedAlbums.size();
        }

        @Override
        public Object getItem(int position) {
            return displayedAlbums.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            final MediaIndexHelper.AlbumBucket bucket = displayedAlbums.get(position);
            BrutalistUi.AlbumCardHolder h;
            if (convertView != null && convertView.getTag() instanceof BrutalistUi.AlbumCardHolder) {
                h = (BrutalistUi.AlbumCardHolder) convertView.getTag();
            } else {
                h = BrutalistUi.createAlbumCard(MainActivity.this, palette);
            }
            BrutalistUi.bindAlbumCard(MainActivity.this, h, bucket, thumbLoader, palette, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeAlbum = bucket.name;
                    mediaViewMode = MVIEW_LIST;
                    prefs.edit().putString(KEY_MEDIA_VIEW, mediaViewMode).apply();
                    clearSearchQuietly();
                    applyMediaFilterAsync();
                }
            });
            return h.root;
        }
    }

    private final class FileAdapter extends BaseAdapter {
        private BrutalistUi.Palette palette = new BrutalistUi.Palette(false);

        void updatePalette(BrutalistUi.Palette p) {
            this.palette = p;
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return safMode ? displayedSaf.size() : displayedEntries.size();
        }

        @Override
        public Object getItem(int position) {
            return safMode ? displayedSaf.get(position) : displayedEntries.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            boolean iconMode = VIEW_ICON.equals(viewMode) && !safMode;
            if (safMode) {
                final SafEntry d = displayedSaf.get(position);
                BrutalistUi.ListRowHolder h;
                if (convertView != null && convertView.getTag() instanceof BrutalistUi.ListRowHolder) {
                    h = (BrutalistUi.ListRowHolder) convertView.getTag();
                } else {
                    h = BrutalistUi.createListRow(MainActivity.this, palette);
                }
                View.OnClickListener click = new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (!d.isDir) {
                            openContentUri(d.docUri, d.mime);
                        } else {
                            toast("Grant All Files Access for nested tree ops");
                        }
                    }
                };
                BrutalistUi.bindListRow(
                        MainActivity.this,
                        h,
                        d.isDir ? "DIR" : "SAF",
                        d.isDir,
                        d.name,
                        d.isDir ? "Directory" : FileOpsHelper.formatBytes(d.size),
                        "OPEN",
                        palette,
                        click,
                        click);
                return h.root;
            }

            final FileOpsHelper.FileEntry entry = displayedEntries.get(position);
            final String meta = entry.isDirectory ? "DIR" : FileOpsHelper.formatBytes(entry.sizeBytes);
            View.OnClickListener openRow = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (entry.isDirectory) {
                        openDirectory(entry.file);
                    } else if (MediaIndexHelper.isMediaFileName(entry.name)) {
                        openFileInViewer(entry.file);
                    } else {
                        openFileActionsSheet(entry.file);
                    }
                }
            };
            View.OnClickListener openAct = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openFileActionsSheet(entry.file);
                }
            };

            if (iconMode) {
                BrutalistUi.IconTileHolder h;
                if (convertView != null && convertView.getTag() instanceof BrutalistUi.IconTileHolder) {
                    h = (BrutalistUi.IconTileHolder) convertView.getTag();
                } else {
                    h = BrutalistUi.createIconTile(MainActivity.this, BrutalistUi.dp(MainActivity.this, 114), palette);
                }
                BrutalistUi.bindIconTile(MainActivity.this, h, entry.isDirectory, entry.name, meta, palette, openRow, openAct);
                return h.root;
            } else {
                BrutalistUi.ListRowHolder h;
                if (convertView != null && convertView.getTag() instanceof BrutalistUi.ListRowHolder) {
                    h = (BrutalistUi.ListRowHolder) convertView.getTag();
                } else {
                    h = BrutalistUi.createListRow(MainActivity.this, palette);
                }
                BrutalistUi.bindListRow(
                        MainActivity.this,
                        h,
                        entry.isDirectory ? "DIR" : "FILE",
                        entry.isDirectory,
                        entry.name,
                        meta,
                        "ACT",
                        palette,
                        openRow,
                        openAct);
                return h.root;
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        thumbLoader = new ThumbLoader();
        inverted = prefs.getBoolean(KEY_INVERTED, false);
        viewMode = prefs.getString(KEY_VIEW_MODE, VIEW_LIST);
        showHidden = prefs.getBoolean(KEY_SHOW_HIDDEN, false);
        sortMode = prefs.getInt(KEY_SORT_BY, FileOpsHelper.SORT_NAME);
        appMode = prefs.getString(KEY_APP_MODE, APP_MODE_FILES);
        mediaViewMode = prefs.getString(KEY_MEDIA_VIEW, MVIEW_LIST);
        mediaFilter = prefs.getInt(KEY_MEDIA_FILTER, MediaIndexHelper.FILTER_ALL);
        mediaSortMode = prefs.getInt(KEY_MEDIA_SORT, MediaIndexHelper.SORT_NEWEST);

        int gap = BrutalistUi.dp(this, 6);
        int availPx = getResources().getDisplayMetrics().widthPixels - BrutalistUi.dp(this, 20) - gap * 2;
        mediaTileSizePx = Math.max(BrutalistUi.dp(this, 72), availPx / 3);

        String savedSaf = prefs.getString(KEY_SAF_URI, null);
        if (savedSaf != null && !savedSaf.isEmpty()) {
            safTreeUri = Uri.parse(savedSaf);
        }

        rootDir = Environment.getExternalStorageDirectory();
        currentDir = rootDir;

        buildSkeleton();
        applyPalette();
        if (APP_MODE_MEDIA.equals(appMode)) {
            reloadMediaIfNeeded(true);
        } else {
            refreshCurrentView(true);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (APP_MODE_MEDIA.equals(appMode)) {
            reloadMediaIfNeeded(false);
        } else {
            refreshCurrentView(false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(debouncedFilterTask);
        mainHandler.removeCallbacks(videoProgressTask);
        ioExecutor.shutdownNow();
        if (thumbLoader != null) {
            thumbLoader.shutdown();
        }
    }

    @Override
    public void onBackPressed() {
        if (modalBackdrop.getVisibility() == View.VISIBLE) {
            hideModal();
            return;
        }
        if (viewerOverlay.getVisibility() == View.VISIBLE) {
            closeViewer();
            return;
        }
        if (filterBar.getVisibility() == View.VISIBLE) {
            closeFilterBar();
            return;
        }
        if (APP_MODE_MEDIA.equals(appMode)) {
            if (!"ALL MEDIA".equals(activeAlbum) && !MVIEW_ALBUMS.equals(mediaViewMode)) {
                activeAlbum = "ALL MEDIA";
                clearSearchQuietly();
                applyMediaFilterAsync();
                return;
            }
            switchAppMode(APP_MODE_FILES);
            return;
        }
        if (!safMode && currentDir != null && !currentDir.equals(rootDir)) {
            File parent = currentDir.getParentFile();
            if (parent != null && parent.getAbsolutePath().startsWith(rootDir.getAbsolutePath())) {
                openDirectory(parent);
                return;
            }
        }
        if (safMode) {
            safMode = false;
            refreshCurrentView(true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_MEDIA_PERMS) {
            mediaDirty = true;
            reloadMediaIfNeeded(true);
        } else {
            refreshCurrentView(true);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE_MEDIA && resultCode == RESULT_OK) {
            closeViewer();
            mediaDirty = true;
            if (APP_MODE_MEDIA.equals(appMode)) {
                reloadMediaIfNeeded(true);
            } else {
                refreshCurrentView(true);
            }
            toast("Deleted media item");
            return;
        }
        if (requestCode == REQ_SAF_TREE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(
                        tree, Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (SecurityException e) {
                try {
                    getContentResolver().takePersistableUriPermission(
                            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (SecurityException ignored) {
                }
            }
            safTreeUri = tree;
            safMode = true;
            prefs.edit().putString(KEY_SAF_URI, tree.toString()).apply();
            refreshCurrentView(true);
        }
    }

    private void buildSkeleton() {
        rootFrame = new FrameLayout(this);

        mainColumn = new LinearLayout(this);
        mainColumn.setOrientation(LinearLayout.VERTICAL);
        mainColumn.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        headerBannerGroup = new LinearLayout(this);
        headerBannerGroup.setOrientation(LinearLayout.VERTICAL);
        headerBannerGroup.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 10), 0);
        mainColumn.addView(headerBannerGroup);

        contentFrame = new FrameLayout(this);
        contentFrame.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        fileAdapter = new FileAdapter();
        mediaAdapter = new MediaAdapter();
        albumAdapter = new AlbumAdapter();

        int pad = BrutalistUi.dp(this, 10);
        int bottomPad = BrutalistUi.dp(this, 128);
        int gap = BrutalistUi.dp(this, 8);
        int mediaGap = BrutalistUi.dp(this, 6);

        gridView = new GridView(this);
        gridView.setNumColumns(3);
        gridView.setHorizontalSpacing(gap);
        gridView.setVerticalSpacing(gap);
        gridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        gridView.setPadding(pad, pad, pad, bottomPad);
        gridView.setClipToPadding(false);
        gridView.setAdapter(fileAdapter);
        contentFrame.addView(gridView);

        listView = new ListView(this);
        listView.setDivider(null);
        listView.setDividerHeight(gap);
        listView.setPadding(pad, pad, pad, bottomPad);
        listView.setClipToPadding(false);
        listView.setAdapter(fileAdapter);
        contentFrame.addView(listView);

        mediaGridView = new GridView(this);
        mediaGridView.setNumColumns(3);
        mediaGridView.setHorizontalSpacing(mediaGap);
        mediaGridView.setVerticalSpacing(mediaGap);
        mediaGridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        mediaGridView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 78));
        mediaGridView.setClipToPadding(false);
        mediaGridView.setAdapter(mediaAdapter);
        mediaGridView.setVisibility(View.GONE);
        contentFrame.addView(mediaGridView);

        albumGridView = new GridView(this);
        albumGridView.setNumColumns(2);
        albumGridView.setHorizontalSpacing(gap);
        albumGridView.setVerticalSpacing(gap);
        albumGridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        albumGridView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 78));
        albumGridView.setClipToPadding(false);
        albumGridView.setAdapter(albumAdapter);
        albumGridView.setVisibility(View.GONE);
        contentFrame.addView(albumGridView);

        mediaListView = new ListView(this);
        mediaListView.setDivider(null);
        mediaListView.setDividerHeight(gap);
        mediaListView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 78));
        mediaListView.setClipToPadding(false);
        mediaListView.setAdapter(mediaAdapter);
        mediaListView.setVisibility(View.GONE);
        contentFrame.addView(mediaListView);

        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);
        permContainer.setPadding(pad, pad, pad, pad);
        permContainer.setVisibility(View.GONE);
        contentFrame.addView(permContainer);

        emptyTextView = BrutalistUi.monoText(this, "Empty directory", 13f, true, Color.BLACK);
        emptyTextView.setGravity(Gravity.CENTER);
        emptyTextView.setVisibility(View.GONE);
        contentFrame.addView(emptyTextView);

        mainColumn.addView(contentFrame);

        filterDivider = new View(this);
        filterDivider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 2)));
        filterDivider.setVisibility(View.GONE);
        mainColumn.addView(filterDivider);

        filterBar = new LinearLayout(this);
        filterBar.setOrientation(LinearLayout.HORIZONTAL);
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filterBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 44)));
        filterBar.setVisibility(View.GONE);

        searchInput = new EditText(this);
        searchInput.setHint("FILTER CURRENT FOLDER");
        searchInput.setSingleLine(true);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        searchInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        searchInput.setBackground(null);
        searchInput.setPadding(BrutalistUi.dp(this, 12), 0, BrutalistUi.dp(this, 10), 0);
        searchInput.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (suppressSearchEvents) {
                    return;
                }
                searchQuery = s != null ? s.toString() : "";
                mainHandler.removeCallbacks(debouncedFilterTask);
                mainHandler.postDelayed(debouncedFilterTask, 120);
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        filterBar.addView(searchInput);

        filterCloseBtn = new Button(this);
        filterCloseBtn.setText("X");
        filterCloseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        filterCloseBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        filterCloseBtn.setStateListAnimator(null);
        filterCloseBtn.setPadding(0, 0, 0, 0);
        filterCloseBtn.setLayoutParams(new LinearLayout.LayoutParams(
                BrutalistUi.dp(this, 46), LinearLayout.LayoutParams.MATCH_PARENT));
        filterCloseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeFilterBar();
            }
        });
        filterBar.addView(filterCloseBtn);
        mainColumn.addView(filterBar);

        pathDivider = new View(this);
        pathDivider.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3)));
        mainColumn.addView(pathDivider);

        pathBar = new LinearLayout(this);
        pathBar.setOrientation(LinearLayout.HORIZONTAL);
        pathBar.setGravity(Gravity.CENTER_VERTICAL);
        pathBar.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 48)));

        upBtn = new Button(this);
        upBtn.setText("UP");
        upBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        upBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        upBtn.setStateListAnimator(null);
        upBtn.setAllCaps(true);
        upBtn.setSingleLine(true);
        upBtn.setPadding(0, 0, 0, 0);
        upBtn.setGravity(Gravity.CENTER);
        upBtn.setLayoutParams(new LinearLayout.LayoutParams(
                BrutalistUi.dp(this, 72), LinearLayout.LayoutParams.MATCH_PARENT));
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigateUp();
            }
        });
        pathBar.addView(upBtn);

        pathTextView = new TextView(this);
        pathTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        pathTextView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        pathTextView.setSingleLine(true);
        pathTextView.setEllipsize(TextUtils.TruncateAt.START);
        pathTextView.setGravity(Gravity.CENTER_VERTICAL);
        pathTextView.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 12), 0);
        pathTextView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        pathBar.addView(pathTextView);
        mainColumn.addView(pathBar);

        rootFrame.addView(mainColumn);

        buildViewerOverlay();
        rootFrame.addView(viewerOverlay);

        fabStack = new LinearLayout(this);
        fabStack.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        stackLp.gravity = Gravity.BOTTOM | Gravity.END;
        stackLp.rightMargin = BrutalistUi.dp(this, 12);
        stackLp.bottomMargin = BrutalistUi.dp(this, 58);
        fabStack.setLayoutParams(stackLp);

        dollarFab = new Button(this);
        dollarFab.setStateListAnimator(null);
        dollarFab.setText("$");
        dollarFab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        dollarFab.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(
                BrutalistUi.dp(this, 52), BrutalistUi.dp(this, 52));
        dLp.bottomMargin = BrutalistUi.dp(this, 10);
        dollarFab.setLayoutParams(dLp);
        dollarFab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDollarMenu();
            }
        });
        fabStack.addView(dollarFab);

        plusFab = new Button(this);
        plusFab.setStateListAnimator(null);
        plusFab.setText("+");
        plusFab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        plusFab.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        plusFab.setLayoutParams(new LinearLayout.LayoutParams(
                BrutalistUi.dp(this, 52), BrutalistUi.dp(this, 52)));
        plusFab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCreateSheet();
            }
        });
        fabStack.addView(plusFab);
        rootFrame.addView(fabStack);

        modalBackdrop = new FrameLayout(this);
        modalBackdrop.setBackgroundColor(Color.argb(180, 0, 0, 0));
        modalBackdrop.setVisibility(View.GONE);
        modalBackdrop.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });

        modalSheet = new LinearLayout(this);
        modalSheet.setOrientation(LinearLayout.VERTICAL);
        modalSheet.setPadding(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 14),
                BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 14));
        FrameLayout.LayoutParams sheetLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        sheetLp.gravity = Gravity.BOTTOM;
        modalSheet.setLayoutParams(sheetLp);
        modalSheet.setClickable(true);
        modalBackdrop.addView(modalSheet);

        rootFrame.addView(modalBackdrop);
        setContentView(rootFrame);
    }

    private void applyPalette() {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        Window w = getWindow();
        if (w != null) {
            w.setStatusBarColor(p.invBg);
            w.setNavigationBarColor(p.invBg);
        }
        rootFrame.setBackgroundColor(p.bg);
        mainColumn.setBackgroundColor(p.bg);

        filterDivider.setBackgroundColor(p.fg);
        filterBar.setBackgroundColor(p.bg);
        searchInput.setTextColor(p.fg);
        searchInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        filterCloseBtn.setTextColor(p.invFg);
        filterCloseBtn.setBackgroundColor(p.invBg);

        pathDivider.setBackgroundColor(p.fg);
        pathBar.setBackgroundColor(p.bg);
        upBtn.setTextColor(p.invFg);
        upBtn.setBackgroundColor(p.invBg);
        pathTextView.setTextColor(p.fg);

        emptyTextView.setTextColor(p.fg);
        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        plusFab.setTextColor(p.invFg);
        plusFab.setBackground(BrutalistUi.box(p.invBg, p.fg, BrutalistUi.dp(this, 3)));

        viewerOverlay.setBackgroundColor(Color.BLACK);

        fileAdapter.updatePalette(p);
        mediaAdapter.updatePalette(p);
        albumAdapter.updatePalette(p);
    }

    private boolean hasStoragePermission() {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                intent.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(intent);
            } catch (ActivityNotFoundException e) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                } catch (ActivityNotFoundException ignored) {
                    launchSafPicker();
                }
            }
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_LEGACY_PERM);
        }
    }

    private void launchSafPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            startActivityForResult(intent, REQ_SAF_TREE);
        } catch (ActivityNotFoundException e) {
            toast("Folder picker unavailable");
        }
    }

    private void showModal() {
        modalBackdrop.setVisibility(View.VISIBLE);
        syncFabs();
    }

    private void hideModal() {
        modalBackdrop.setVisibility(View.GONE);
        syncFabs();
    }

    private void syncFabs() {
        boolean modalOpen = modalBackdrop != null && modalBackdrop.getVisibility() == View.VISIBLE;
        boolean viewing = viewerOverlay != null && viewerOverlay.getVisibility() == View.VISIBLE;
        boolean filterOpen = filterBar != null && filterBar.getVisibility() == View.VISIBLE;
        boolean isFiles = APP_MODE_FILES.equals(appMode);
        boolean showDollar = !modalOpen && (!viewing || viewerControlsVisible);
        if (fabStack != null) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fabStack.getLayoutParams();
            int targetBottom = BrutalistUi.dp(this, viewing ? 14 : (filterOpen ? 104 : 58));
            if (lp.bottomMargin != targetBottom) {
                lp.bottomMargin = targetBottom;
                fabStack.setLayoutParams(lp);
            }
            fabStack.setVisibility(showDollar ? View.VISIBLE : View.GONE);
        }
        if (dollarFab != null) {
            dollarFab.setVisibility(showDollar ? View.VISIBLE : View.GONE);
        }
        if (plusFab != null) {
            plusFab.setVisibility((!modalOpen && !viewing && isFiles) ? View.VISIBLE : View.GONE);
        }
        if (viewerVideoControls != null) {
            boolean showVidBar = viewing && !modalOpen && viewerControlsVisible
                    && activeViewerItem != null && activeViewerItem.isVideo;
            viewerVideoControls.setVisibility(showVidBar ? View.VISIBLE : View.GONE);
            if (showVidBar) {
                updateVideoProgressUi();
                mainHandler.removeCallbacks(videoProgressTask);
                mainHandler.post(videoProgressTask);
            } else {
                mainHandler.removeCallbacks(videoProgressTask);
            }
        }
    }

    private void toggleViewerControls() {
        if (viewerOverlay == null || viewerOverlay.getVisibility() != View.VISIBLE) {
            return;
        }
        viewerControlsVisible = !viewerControlsVisible;
        syncFabs();
    }

    private void openFilterBar() {
        filterDivider.setVisibility(View.VISIBLE);
        filterBar.setVisibility(View.VISIBLE);
        searchInput.requestFocus();
        syncFabs();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT);
        }
    }

    private void closeFilterBar() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) {
            imm.hideSoftInputFromWindow(searchInput.getWindowToken(), 0);
        }
        boolean hadQuery = !searchQuery.isEmpty();
        clearSearchQuietly();
        filterDivider.setVisibility(View.GONE);
        filterBar.setVisibility(View.GONE);
        syncFabs();
        if (hadQuery) {
            if (APP_MODE_MEDIA.equals(appMode)) {
                applyMediaFilterAsync();
            } else if (safMode) {
                loadSafAsync();
            } else {
                applyFilterAndSortAsync();
            }
        }
    }

    private void clearSearchQuietly() {
        mainHandler.removeCallbacks(debouncedFilterTask);
        searchQuery = "";
        if (searchInput != null && !searchInput.getText().toString().isEmpty()) {
            suppressSearchEvents = true;
            searchInput.setText("");
            suppressSearchEvents = false;
        }
    }

    private void switchAppMode(String newMode) {
        if (newMode.equals(appMode)) {
            return;
        }
        appMode = newMode;
        prefs.edit().putString(KEY_APP_MODE, appMode).apply();
        if (viewerOverlay != null && viewerOverlay.getVisibility() == View.VISIBLE) {
            closeViewer();
        }
        clearSearchQuietly();
        applyPalette();
        if (APP_MODE_MEDIA.equals(appMode)) {
            headerBannerGroup.setVisibility(View.GONE);
            searchInput.setHint("FILTER ALBUM OR FILENAME");
            gridView.setVisibility(View.GONE);
            listView.setVisibility(View.GONE);
            reloadMediaIfNeeded(true);
        } else {
            headerBannerGroup.setVisibility(View.VISIBLE);
            searchInput.setHint("FILTER CURRENT FOLDER");
            mediaGridView.setVisibility(View.GONE);
            albumGridView.setVisibility(View.GONE);
            mediaListView.setVisibility(View.GONE);
            permContainer.setVisibility(View.GONE);
            refreshCurrentView(true);
        }
        syncFabs();
    }

    private void openDirectory(File dir) {
        currentDir = dir;
        clearSearchQuietly();
        refreshCurrentView(true);
    }

    private void navigateUp() {
        if (APP_MODE_MEDIA.equals(appMode)) {
            mediaViewMode = MVIEW_ALBUMS.equals(mediaViewMode) ? MVIEW_LIST : MVIEW_ALBUMS;
            prefs.edit().putString(KEY_MEDIA_VIEW, mediaViewMode).apply();
            clearSearchQuietly();
            applyMediaFilterAsync();
            return;
        }
        if (safMode) {
            safMode = false;
            refreshCurrentView(true);
            return;
        }
        if (currentDir != null && !currentDir.equals(rootDir)) {
            File parent = currentDir.getParentFile();
            if (parent != null && parent.getAbsolutePath().startsWith(rootDir.getAbsolutePath())) {
                openDirectory(parent);
            }
        }
    }

    private void openDollarMenu() {
        if (viewerOverlay.getVisibility() == View.VISIBLE && activeViewerItem != null) {
            openViewerActionsSheet(activeViewerItem, activeViewerFile);
        } else {
            openConfigSheet();
        }
    }

    private void buildViewerOverlay() {
        viewerOverlay = new FrameLayout(this);
        viewerOverlay.setBackgroundColor(Color.BLACK);
        viewerOverlay.setVisibility(View.GONE);
        viewerOverlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        viewerPrevPreview = new ImageView(this);
        viewerPrevPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        viewerPrevPreview.setVisibility(View.INVISIBLE);
        viewerPrevPreview.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        viewerOverlay.addView(viewerPrevPreview);

        viewerNextPreview = new ImageView(this);
        viewerNextPreview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        viewerNextPreview.setVisibility(View.INVISIBLE);
        viewerNextPreview.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        viewerOverlay.addView(viewerNextPreview);

        viewerImageView = new ZoomImageView(this);
        viewerImageView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        viewerImageView.setOnSwipeListener(new ZoomImageView.OnSwipeListener() {
            @Override
            public void onSwipeDrag(float dx) {
                onViewerSwipeDrag(viewerImageView, dx);
            }

            @Override
            public void onSwipeRelease(float dx, float velocityX) {
                onViewerSwipeRelease(viewerImageView, dx, velocityX);
            }

            @Override
            public void onSingleTap() {
                toggleViewerControls();
            }
        });
        viewerOverlay.addView(viewerImageView);

        viewerVideoView = new VideoView(this);
        FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        vLp.gravity = Gravity.CENTER;
        viewerVideoView.setLayoutParams(vLp);
        viewerVideoView.setVisibility(View.GONE);
        attachVideoTouchHandler();
        viewerOverlay.addView(viewerVideoView);

        buildVideoControls();
        viewerOverlay.addView(viewerVideoControls);
    }

    private void buildVideoControls() {
        viewerVideoControls = new LinearLayout(this);
        viewerVideoControls.setOrientation(LinearLayout.VERTICAL);
        viewerVideoControls.setVisibility(View.GONE);
        viewerVideoControls.setBackground(BrutalistUi.box(Color.BLACK, Color.WHITE, BrutalistUi.dp(this, 2)));
        viewerVideoControls.setPadding(
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8));
        FrameLayout.LayoutParams ctrlLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        ctrlLp.gravity = Gravity.BOTTOM;
        ctrlLp.leftMargin = BrutalistUi.dp(this, 10);
        ctrlLp.rightMargin = BrutalistUi.dp(this, 10);
        ctrlLp.bottomMargin = BrutalistUi.dp(this, 74);
        viewerVideoControls.setLayoutParams(ctrlLp);
        viewerVideoControls.setClickable(true);

        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        videoPlayPauseBtn = new Button(this);
        videoPlayPauseBtn.setText("PAUSE");
        videoPlayPauseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        videoPlayPauseBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        videoPlayPauseBtn.setTextColor(Color.BLACK);
        videoPlayPauseBtn.setBackgroundColor(Color.WHITE);
        videoPlayPauseBtn.setStateListAnimator(null);
        videoPlayPauseBtn.setAllCaps(true);
        videoPlayPauseBtn.setPadding(
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 6),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 6));
        videoPlayPauseBtn.setMinHeight(0);
        videoPlayPauseBtn.setMinimumHeight(0);
        videoPlayPauseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (viewerVideoView.isPlaying()) {
                    viewerVideoView.pause();
                    videoPlayPauseBtn.setText("PLAY");
                } else {
                    viewerVideoView.start();
                    videoPlayPauseBtn.setText("PAUSE");
                    mainHandler.removeCallbacks(videoProgressTask);
                    mainHandler.post(videoProgressTask);
                }
            }
        });
        topRow.addView(videoPlayPauseBtn);

        videoTimeView = BrutalistUi.monoText(this, "0:00 / 0:00", 11f, true, Color.WHITE);
        videoTimeView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        videoTimeView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        topRow.addView(videoTimeView);
        viewerVideoControls.addView(topRow);

        videoSeekBar = new SeekBar(this);
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sbLp.topMargin = BrutalistUi.dp(this, 8);
        videoSeekBar.setLayoutParams(sbLp);
        videoSeekBar.setSplitTrack(false);
        videoSeekBar.setPadding(BrutalistUi.dp(this, 8), BrutalistUi.dp(this, 6),
                BrutalistUi.dp(this, 8), BrutalistUi.dp(this, 6));
        videoSeekBar.setProgressDrawable(buildBrutalistSeekDrawable());
        videoSeekBar.setThumb(buildBrutalistThumb());
        videoSeekBar.setMax(1000);
        videoSeekBar.setProgress(0);
        videoSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser || videoDurationMs <= 0) {
                    return;
                }
                viewerVideoView.seekTo(progress);
                videoTimeView.setText(MediaIndexHelper.formatDuration(progress)
                        + " / " + MediaIndexHelper.formatDuration(videoDurationMs));
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
                seekingVideo = true;
                mainHandler.removeCallbacks(videoProgressTask);
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                seekingVideo = false;
                if (videoDurationMs > 0) {
                    viewerVideoView.seekTo(seekBar.getProgress());
                }
                updateVideoProgressUi();
                if (viewerVideoControls.getVisibility() == View.VISIBLE) {
                    mainHandler.removeCallbacks(videoProgressTask);
                    mainHandler.post(videoProgressTask);
                }
            }
        });
        viewerVideoControls.addView(videoSeekBar);
    }

    private Drawable buildBrutalistSeekDrawable() {
        int stroke = BrutalistUi.dp(this, 1);
        int insetV = BrutalistUi.dp(this, 7);

        GradientDrawable track = new GradientDrawable();
        track.setShape(GradientDrawable.RECTANGLE);
        track.setColor(Color.rgb(32, 32, 32));
        track.setStroke(stroke, Color.WHITE);

        GradientDrawable fill = new GradientDrawable();
        fill.setShape(GradientDrawable.RECTANGLE);
        fill.setColor(Color.WHITE);

        ClipDrawable progress = new ClipDrawable(fill, Gravity.START, ClipDrawable.HORIZONTAL);
        LayerDrawable layer = new LayerDrawable(new Drawable[]{
                new InsetDrawable(track, 0, insetV, 0, insetV),
                new InsetDrawable(progress, 0, insetV, 0, insetV)
        });
        layer.setId(0, android.R.id.background);
        layer.setId(1, android.R.id.progress);
        return layer;
    }

    private Drawable buildBrutalistThumb() {
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.RECTANGLE);
        thumb.setColor(Color.WHITE);
        thumb.setStroke(BrutalistUi.dp(this, 1), Color.BLACK);
        thumb.setSize(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 22));
        return thumb;
    }

    private void updateVideoProgressUi() {
        if (viewerVideoView == null || videoSeekBar == null || videoTimeView == null) {
            return;
        }
        int dur = videoDurationMs;
        if (dur <= 0) {
            try {
                dur = viewerVideoView.getDuration();
                if (dur > 0) {
                    videoDurationMs = dur;
                    videoSeekBar.setMax(dur);
                }
            } catch (IllegalStateException ignored) {
            }
        }
        int pos = 0;
        try {
            pos = Math.max(0, viewerVideoView.getCurrentPosition());
        } catch (IllegalStateException ignored) {
        }
        if (dur > 0) {
            pos = Math.min(pos, dur);
            videoSeekBar.setMax(dur);
            videoSeekBar.setProgress(pos);
            videoTimeView.setText(MediaIndexHelper.formatDuration(pos)
                    + " / " + MediaIndexHelper.formatDuration(dur));
        } else {
            videoTimeView.setText("0:00 / 0:00");
        }
        if (videoPlayPauseBtn != null) {
            videoPlayPauseBtn.setText(viewerVideoView.isPlaying() ? "PAUSE" : "PLAY");
        }
    }

    private void attachVideoTouchHandler() {
        final int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        final GestureDetector tapDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleViewerControls();
                return true;
            }
        });
        viewerVideoView.setOnTouchListener(new View.OnTouchListener() {
            private float downRawX = 0f;
            private float downRawY = 0f;
            private boolean dragging = false;
            private VelocityTracker vt = null;

            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    dragging = false;
                    if (vt != null) {
                        vt.recycle();
                    }
                    vt = VelocityTracker.obtain();
                    vt.addMovement(event);
                } else if (vt != null) {
                    vt.addMovement(event);
                }

                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - downRawX;
                    float dy = event.getRawY() - downRawY;
                    if (!dragging && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.15f) {
                        dragging = true;
                    }
                    if (dragging) {
                        onViewerSwipeDrag(viewerVideoView, dx);
                        return true;
                    }
                }

                if (!dragging) {
                    tapDetector.onTouchEvent(event);
                }

                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    float vx = 0f;
                    if (vt != null) {
                        vt.computeCurrentVelocity(1000);
                        vx = vt.getXVelocity();
                        vt.recycle();
                        vt = null;
                    }
                    if (dragging) {
                        dragging = false;
                        float dx = event.getRawX() - downRawX;
                        onViewerSwipeRelease(viewerVideoView, dx, action == MotionEvent.ACTION_CANCEL ? 0f : vx);
                    }
                }
                return true;
            }
        });
    }

    private ViewerTarget resolveViewerNeighbor(int delta) {
        if (activeViewerItem == null) {
            return null;
        }
        if (activeViewerFile != null) {
            List<FileOpsHelper.FileEntry> mediaFiles = new ArrayList<>();
            int idx = -1;
            String curPath = activeViewerFile.getAbsolutePath();
            for (FileOpsHelper.FileEntry entry : displayedEntries) {
                if (!entry.isDirectory && MediaIndexHelper.isMediaFileName(entry.name)) {
                    if (entry.file.getAbsolutePath().equals(curPath)) {
                        idx = mediaFiles.size();
                    }
                    mediaFiles.add(entry);
                }
            }
            if (mediaFiles.size() <= 1 || idx < 0) {
                return null;
            }
            int nextIdx = (idx + delta + mediaFiles.size()) % mediaFiles.size();
            File f = mediaFiles.get(nextIdx).file;
            return new ViewerTarget(buildFileMediaItem(f), f);
        }
        if (displayedMedia.size() <= 1) {
            return null;
        }
        int idx = -1;
        for (int i = 0; i < displayedMedia.size(); i++) {
            if (displayedMedia.get(i).id == activeViewerItem.id) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return null;
        }
        int nextIdx = (idx + delta + displayedMedia.size()) % displayedMedia.size();
        return new ViewerTarget(displayedMedia.get(nextIdx), null);
    }

    private void preloadViewerNeighbors() {
        loadNeighborPreview(resolveViewerNeighbor(-1), viewerPrevPreview);
        loadNeighborPreview(resolveViewerNeighbor(1), viewerNextPreview);
    }

    private void loadNeighborPreview(ViewerTarget target, ImageView previewView) {
        previewView.animate().cancel();
        previewView.setVisibility(View.INVISIBLE);
        if (target == null || target.item == null) {
            previewView.setTag(null);
            previewView.setImageDrawable(null);
            return;
        }
        if (target.item.isVideo) {
            if (target.directFile == null) {
                thumbLoader.loadThumbnail(this, target.item, previewView);
            } else {
                previewView.setTag(null);
                previewView.setImageDrawable(null);
            }
        } else {
            thumbLoader.loadFullImage(this, target.item.contentUri, previewView, 960);
        }
    }

    private void onViewerSwipeDrag(View activeView, float dx) {
        if (viewerAnimating) {
            return;
        }
        activeView.animate().cancel();
        viewerPrevPreview.animate().cancel();
        viewerNextPreview.animate().cancel();

        int w = viewerOverlay.getWidth() > 0
                ? viewerOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        int delta = dx < 0 ? 1 : -1;
        ViewerTarget neighbor = resolveViewerNeighbor(delta);
        if (neighbor == null) {
            activeView.setTranslationX(dx * 0.25f);
            viewerPrevPreview.setVisibility(View.INVISIBLE);
            viewerNextPreview.setVisibility(View.INVISIBLE);
            return;
        }
        activeView.setTranslationX(dx);
        if (dx < 0) {
            viewerPrevPreview.setVisibility(View.INVISIBLE);
            viewerNextPreview.setTranslationX(w + dx);
            viewerNextPreview.setVisibility(View.VISIBLE);
        } else {
            viewerNextPreview.setVisibility(View.INVISIBLE);
            viewerPrevPreview.setTranslationX(-w + dx);
            viewerPrevPreview.setVisibility(View.VISIBLE);
        }
    }

    private void onViewerSwipeRelease(final View activeView, float dx, float velocityX) {
        if (viewerAnimating) {
            return;
        }
        final int w = viewerOverlay.getWidth() > 0
                ? viewerOverlay.getWidth()
                : getResources().getDisplayMetrics().widthPixels;
        final int delta = dx < 0 ? 1 : -1;
        final ViewerTarget target = resolveViewerNeighbor(delta);
        boolean opposingFlick = Math.abs(velocityX) > 600f && (dx * velocityX < 0f);
        boolean commit = target != null && !opposingFlick
                && (Math.abs(dx) > w * 0.24f || Math.abs(velocityX) > 450f);

        if (commit) {
            viewerAnimating = true;
            float exitX = delta > 0 ? -w : w;
            final ImageView incoming = delta > 0 ? viewerNextPreview : viewerPrevPreview;
            incoming.setVisibility(View.VISIBLE);
            incoming.animate().translationX(0f).setDuration(150).start();
            activeView.animate().translationX(exitX).setDuration(150).withEndAction(new Runnable() {
                @Override
                public void run() {
                    viewerAnimating = false;
                    activeView.setTranslationX(0f);
                    viewerPrevPreview.setTranslationX(-w);
                    viewerNextPreview.setTranslationX(w);
                    viewerPrevPreview.setVisibility(View.INVISIBLE);
                    viewerNextPreview.setVisibility(View.INVISIBLE);
                    if (viewerOverlay.getVisibility() == View.VISIBLE) {
                        openViewer(target.item, target.directFile, false);
                    }
                }
            }).start();
        } else {
            activeView.animate().translationX(0f).setDuration(140).start();
            viewerPrevPreview.animate().translationX(-w).setDuration(140).withEndAction(new Runnable() {
                @Override
                public void run() {
                    viewerPrevPreview.setVisibility(View.INVISIBLE);
                }
            }).start();
            viewerNextPreview.animate().translationX(w).setDuration(140).withEndAction(new Runnable() {
                @Override
                public void run() {
                    viewerNextPreview.setVisibility(View.INVISIBLE);
                }
            }).start();
        }
    }

    private MediaIndexHelper.MediaItem buildFileMediaItem(File file) {
        Uri uri = FileShareProvider.uriForFile(file);
        String mime = FileOpsHelper.guessMimeType(file.getName());
        boolean isVid = MediaIndexHelper.isVideoFileName(file.getName());
        String album = file.getParentFile() != null ? file.getParentFile().getName() : "Files";
        return new MediaIndexHelper.MediaItem(
                file.getAbsolutePath().hashCode(), uri, file.getName(), album, isVid,
                file.length(), 0, 0, file.lastModified() / 1000L, 0L, mime);
    }

    private void openFileInViewer(File file) {
        openViewer(buildFileMediaItem(file), file, true);
    }

    private void openViewer(MediaIndexHelper.MediaItem item, File directFile) {
        openViewer(item, directFile, true);
    }

    private void openViewer(final MediaIndexHelper.MediaItem item, File directFile, boolean resetControls) {
        activeViewerItem = item;
        activeViewerFile = directFile;
        if (resetControls) {
            viewerControlsVisible = false;
        }
        viewerAnimating = false;
        seekingVideo = false;
        videoDurationMs = 0;
        mainHandler.removeCallbacks(videoProgressTask);

        viewerImageView.animate().cancel();
        viewerVideoView.animate().cancel();
        viewerImageView.setTranslationX(0f);
        viewerVideoView.setTranslationX(0f);

        if (item.isVideo) {
            viewerImageView.setVisibility(View.GONE);
            viewerImageView.setImageDrawable(null);
            viewerVideoView.setVisibility(View.VISIBLE);
            videoSeekBar.setProgress(0);
            videoSeekBar.setMax(1000);
            videoTimeView.setText("0:00 / 0:00");
            videoPlayPauseBtn.setText("PAUSE");
            viewerVideoView.setVideoURI(item.contentUri);
            viewerVideoView.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    if (viewerOverlay.getVisibility() != View.VISIBLE || activeViewerItem != item) {
                        return;
                    }
                    mp.setLooping(true);
                    videoDurationMs = Math.max(0, mp.getDuration());
                    if (videoDurationMs > 0) {
                        videoSeekBar.setMax(videoDurationMs);
                    }
                    viewerVideoView.start();
                    updateVideoProgressUi();
                    if (viewerVideoControls.getVisibility() == View.VISIBLE) {
                        mainHandler.removeCallbacks(videoProgressTask);
                        mainHandler.post(videoProgressTask);
                    }
                }
            });
            viewerVideoView.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override
                public boolean onError(MediaPlayer mp, int what, int extra) {
                    toast("Opening video in external player");
                    openContentUri(item.contentUri, item.mimeType);
                    return true;
                }
            });
        } else {
            viewerVideoView.stopPlayback();
            viewerVideoView.setVisibility(View.GONE);
            viewerImageView.setVisibility(View.VISIBLE);
            viewerImageView.setImageDrawable(null);
            thumbLoader.loadFullImage(this, item.contentUri, viewerImageView);
        }
        viewerOverlay.setVisibility(View.VISIBLE);
        syncFabs();
        preloadViewerNeighbors();
    }

    private void closeViewer() {
        mainHandler.removeCallbacks(videoProgressTask);
        viewerAnimating = false;
        seekingVideo = false;
        videoDurationMs = 0;
        viewerControlsVisible = false;

        viewerImageView.animate().cancel();
        viewerVideoView.animate().cancel();
        viewerPrevPreview.animate().cancel();
        viewerNextPreview.animate().cancel();
        viewerImageView.setTranslationX(0f);
        viewerVideoView.setTranslationX(0f);
        viewerPrevPreview.setVisibility(View.INVISIBLE);
        viewerNextPreview.setVisibility(View.INVISIBLE);
        viewerPrevPreview.setTag(null);
        viewerNextPreview.setTag(null);
        viewerPrevPreview.setImageDrawable(null);
        viewerNextPreview.setImageDrawable(null);
        viewerImageView.setTag(null);
        viewerImageView.setImageDrawable(null);

        viewerVideoView.stopPlayback();
        viewerVideoControls.setVisibility(View.GONE);
        viewerOverlay.setVisibility(View.GONE);
        activeViewerItem = null;
        activeViewerFile = null;
        if (modalBackdrop.getVisibility() == View.VISIBLE) {
            hideModal();
        } else {
            syncFabs();
        }
    }

    private void openViewerActionsSheet(final MediaIndexHelper.MediaItem item, final File directFile) {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));
        TextView ht = BrutalistUi.monoText(this, item.name, 13f, true, p.fg);
        ht.setSingleLine(true);
        ht.setEllipsize(TextUtils.TruncateAt.END);
        ht.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button xBtn = BrutalistUi.actionButton(this, "X", false, p);
        xBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        head.addView(ht);
        head.addView(xBtn);
        modalSheet.addView(head);

        View div = new View(this);
        div.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3));
        divLp.bottomMargin = BrutalistUi.dp(this, 10);
        div.setLayoutParams(divLp);
        modalSheet.addView(div);

        addActionPair(
                "SHARE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                        shareContentUri(item.contentUri, item.mimeType);
                    }
                },
                item.isVideo ? "OPEN" : "SET AS",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                        if (item.isVideo) {
                            openContentUri(item.contentUri, item.mimeType);
                        } else {
                            setAsUri(item.contentUri, item.mimeType);
                        }
                    }
                }, p);

        addActionPair(
                item.isVideo ? "INFO" : "EXIF",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showExifSheet(item);
                    }
                },
                "DELETE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (directFile != null) {
                            openDeleteConfirmSheet(directFile);
                        } else {
                            requestMediaDelete(item);
                        }
                    }
                }, p);
        showModal();
    }

    private void setAsUri(Uri uri, String mime) {
        try {
            Intent i = new Intent(Intent.ACTION_ATTACH_DATA);
            i.setDataAndType(uri, mime);
            i.putExtra("mimeType", mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Set As"));
        } catch (ActivityNotFoundException e) {
            toast("No target available for Set As");
        }
    }

    private void showExifSheet(MediaIndexHelper.MediaItem item) {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        StringBuilder sb = new StringBuilder();
        sb.append("File: ").append(item.name).append("\n");
        sb.append("Album: ").append(item.album).append("\n");
        sb.append("MIME: ").append(item.mimeType).append("\n");
        sb.append("Size: ").append(MediaIndexHelper.formatBytes(item.sizeBytes));
        if (item.width > 0 && item.height > 0) {
            sb.append("\nDims: ").append(item.width).append("x").append(item.height);
        }
        if (!item.isVideo) {
            try (InputStream in = getContentResolver().openInputStream(item.contentUri)) {
                if (in != null) {
                    ExifInterface exif = new ExifInterface(in);
                    String model = exif.getAttribute(ExifInterface.TAG_MODEL);
                    String dt = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
                    String iso = exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS);
                    String fnum = exif.getAttribute(ExifInterface.TAG_F_NUMBER);
                    if (model != null) sb.append("\nCamera: ").append(model);
                    if (dt != null) sb.append("\nTaken: ").append(dt);
                    if (fnum != null || iso != null) {
                        sb.append("\nExposure: ");
                        if (fnum != null) sb.append("f/").append(fnum).append(" ");
                        if (iso != null) sb.append("ISO ").append(iso);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        modalSheet.addView(BrutalistUi.monoText(this, "METADATA & EXIF", 13f, true, p.fg));
        TextView body = BrutalistUi.monoText(this, sb.toString(), 11f, false, p.fg);
        body.setPadding(0, BrutalistUi.dp(this, 8), 0, BrutalistUi.dp(this, 10));
        modalSheet.addView(body);
        Button close = BrutalistUi.actionButton(this, "CLOSE", true, p);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        modalSheet.addView(close);
        showModal();
    }

    private void requestMediaDelete(final MediaIndexHelper.MediaItem item) {
        if (Build.VERSION.SDK_INT >= 30) {
            hideModal();
            try {
                PendingIntent pi = MediaStore.createDeleteRequest(
                        getContentResolver(), Collections.singletonList(item.contentUri));
                startIntentSenderForResult(pi.getIntentSender(), REQ_DELETE_MEDIA, null, 0, 0, 0);
                return;
            } catch (IntentSender.SendIntentException | SecurityException e) {
                toast("Delete prompt failed");
                return;
            }
        }
        hideModal();
        try {
            int n = getContentResolver().delete(item.contentUri, null, null);
            if (n > 0) {
                closeViewer();
                mediaDirty = true;
                reloadMediaIfNeeded(true);
                toast("Deleted");
            } else {
                toast("Could not delete item");
            }
        } catch (SecurityException e) {
            toast("Permission denied");
        }
    }

    private boolean hasMediaPermission() {
        if (Build.VERSION.SDK_INT >= 33) {
            boolean imgs = checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED;
            boolean vids = checkSelfPermission(Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED;
            boolean partial = Build.VERSION.SDK_INT >= 34
                    && checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) == PackageManager.PERMISSION_GRANTED;
            return imgs || vids || partial;
        }
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void requestMediaPermission() {
        if (Build.VERSION.SDK_INT >= 34) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            }, REQ_MEDIA_PERMS);
        } else if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{
                    Manifest.permission.READ_MEDIA_IMAGES,
                    Manifest.permission.READ_MEDIA_VIDEO
            }, REQ_MEDIA_PERMS);
        } else {
            requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQ_MEDIA_PERMS);
        }
    }

    private void reloadMediaIfNeeded(boolean force) {
        headerBannerGroup.setVisibility(View.GONE);
        gridView.setVisibility(View.GONE);
        listView.setVisibility(View.GONE);
        upBtn.setEnabled(true);
        upBtn.setAlpha(1f);
        if (!hasMediaPermission()) {
            allMedia = Collections.emptyList();
            displayedMedia = Collections.emptyList();
            displayedAlbums = Collections.emptyList();
            showMediaPermissionState();
            return;
        }
        permContainer.setVisibility(View.GONE);
        if (!force && mediaLoadedOnce && !mediaDirty) {
            updateMediaContainers();
            return;
        }
        final int gen = mediaGeneration.incrementAndGet();
        final String album = activeAlbum;
        final int filter = mediaFilter;
        final String q = searchQuery;
        final int sort = mediaSortMode;
        final boolean albumMode = MVIEW_ALBUMS.equals(mediaViewMode);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<MediaIndexHelper.MediaItem> queried =
                        MediaIndexHelper.queryAllMedia(getContentResolver());
                final List<MediaIndexHelper.MediaItem> filtered = albumMode
                        ? Collections.<MediaIndexHelper.MediaItem>emptyList()
                        : MediaIndexHelper.filterAndSort(queried, album, filter, q, sort);
                final List<MediaIndexHelper.AlbumBucket> buckets = albumMode
                        ? MediaIndexHelper.buildAlbums(queried, filter, q)
                        : Collections.<MediaIndexHelper.AlbumBucket>emptyList();
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != mediaGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        allMedia = queried;
                        mediaLoadedOnce = true;
                        mediaDirty = false;
                        displayedMedia = filtered;
                        displayedAlbums = buckets;
                        if (APP_MODE_MEDIA.equals(appMode)) {
                            updateMediaContainers();
                        }
                    }
                });
            }
        });
    }

    private void applyMediaFilterAsync() {
        if (!hasMediaPermission()) {
            showMediaPermissionState();
            return;
        }
        final int gen = mediaGeneration.incrementAndGet();
        final List<MediaIndexHelper.MediaItem> source = allMedia;
        final String album = activeAlbum;
        final int filter = mediaFilter;
        final String q = searchQuery;
        final int sort = mediaSortMode;
        final boolean albumMode = MVIEW_ALBUMS.equals(mediaViewMode);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<MediaIndexHelper.MediaItem> filtered = albumMode
                        ? Collections.<MediaIndexHelper.MediaItem>emptyList()
                        : MediaIndexHelper.filterAndSort(source, album, filter, q, sort);
                final List<MediaIndexHelper.AlbumBucket> buckets = albumMode
                        ? MediaIndexHelper.buildAlbums(source, filter, q)
                        : Collections.<MediaIndexHelper.AlbumBucket>emptyList();
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != mediaGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        displayedMedia = filtered;
                        displayedAlbums = buckets;
                        if (APP_MODE_MEDIA.equals(appMode)) {
                            updateMediaContainers();
                        }
                    }
                });
            }
        });
    }

    private void showMediaPermissionState() {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        upBtn.setText("ALBUMS");
        pathTextView.setText("SCOPED MEDIA ACCESS");
        mediaGridView.setVisibility(View.GONE);
        albumGridView.setVisibility(View.GONE);
        mediaListView.setVisibility(View.GONE);
        emptyTextView.setVisibility(View.GONE);
        permContainer.setVisibility(View.VISIBLE);
        permContainer.removeAllViews();

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        card.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12));
        card.addView(BrutalistUi.monoText(this, "MEDIA ACCESS NEEDED", 13f, true, p.fg));
        TextView msg = BrutalistUi.monoText(this,
                "Grant photo and video permission to browse MediaStore albums.", 11f, false, p.fg);
        msg.setPadding(0, BrutalistUi.dp(this, 6), 0, BrutalistUi.dp(this, 10));
        card.addView(msg);
        Button grant = BrutalistUi.actionButton(this, "GRANT PERMISSION", true, p);
        grant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestMediaPermission();
            }
        });
        card.addView(grant);
        permContainer.addView(card);
    }

    private void updateMediaContainers() {
        permContainer.setVisibility(View.GONE);
        gridView.setVisibility(View.GONE);
        listView.setVisibility(View.GONE);
        upBtn.setText(MVIEW_ALBUMS.equals(mediaViewMode) ? "MEDIA" : "ALBUMS");
        pathTextView.setText(MVIEW_ALBUMS.equals(mediaViewMode) ? "ALBUM BUCKETS" : activeAlbum);

        if (MVIEW_ALBUMS.equals(mediaViewMode)) {
            mediaGridView.setVisibility(View.GONE);
            mediaListView.setVisibility(View.GONE);
            albumAdapter.notifyDataSetChanged();
            if (displayedAlbums.isEmpty()) {
                albumGridView.setVisibility(View.GONE);
                emptyTextView.setText("No matching albums");
                emptyTextView.setVisibility(View.VISIBLE);
            } else {
                emptyTextView.setVisibility(View.GONE);
                albumGridView.setVisibility(View.VISIBLE);
            }
            return;
        }

        int count = displayedMedia.size();
        albumGridView.setVisibility(View.GONE);
        mediaAdapter.notifyDataSetChanged();

        if (count == 0) {
            mediaGridView.setVisibility(View.GONE);
            mediaListView.setVisibility(View.GONE);
            emptyTextView.setText("No matching media");
            emptyTextView.setVisibility(View.VISIBLE);
            return;
        }

        emptyTextView.setVisibility(View.GONE);
        if (MVIEW_LIST.equals(mediaViewMode)) {
            mediaGridView.setVisibility(View.GONE);
            mediaListView.setVisibility(View.VISIBLE);
        } else {
            mediaListView.setVisibility(View.GONE);
            mediaGridView.setVisibility(View.VISIBLE);
        }
    }

    private void refreshCurrentView(boolean forceDiskScan) {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        upBtn.setText("UP");
        renderHeaderBanners(p);

        if (safMode && safTreeUri != null) {
            pathTextView.setText("SAF: " + safTreeUri.getLastPathSegment());
            upBtn.setEnabled(true);
            upBtn.setAlpha(1f);
            loadSafAsync();
            return;
        }

        pathTextView.setText(currentDir.getAbsolutePath());
        boolean canUp = !currentDir.equals(rootDir);
        upBtn.setEnabled(canUp);
        upBtn.setAlpha(canUp ? 1f : 0.45f);

        if (!hasStoragePermission()) {
            displayedEntries = Collections.emptyList();
            gridView.setVisibility(View.GONE);
            listView.setVisibility(View.GONE);
            emptyTextView.setVisibility(View.GONE);
            return;
        }

        boolean dirChanged = !currentDir.equals(loadedDir) || showHidden != loadedShowHidden;
        if (forceDiskScan || dirChanged) {
            loadDirectoryAsync();
        } else {
            applyFilterAndSortAsync();
        }
    }

    private void loadDirectoryAsync() {
        final int gen = loadGeneration.incrementAndGet();
        final File targetDir = currentDir;
        final boolean hidden = showHidden;
        final String q = searchQuery;
        final int sort = sortMode;

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<FileOpsHelper.FileEntry> snap = FileOpsHelper.snapshotDirectory(targetDir, hidden);
                final List<FileOpsHelper.FileEntry> sorted = FileOpsHelper.filterAndSortEntries(snap, q, sort);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        loadedDir = targetDir;
                        loadedShowHidden = hidden;
                        dirSnapshot = snap;
                        displayedEntries = sorted;
                        updateAdapterAndVisibility();
                    }
                });
            }
        });
    }

    private void applyFilterAndSortAsync() {
        if (loadedDir == null || !loadedDir.equals(currentDir)) {
            return;
        }
        final int gen = loadGeneration.incrementAndGet();
        final List<FileOpsHelper.FileEntry> snap = dirSnapshot;
        final String q = searchQuery;
        final int sort = sortMode;

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                final List<FileOpsHelper.FileEntry> sorted = FileOpsHelper.filterAndSortEntries(snap, q, sort);
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        displayedEntries = sorted;
                        updateAdapterAndVisibility();
                    }
                });
            }
        });
    }

    private void loadSafAsync() {
        final int gen = loadGeneration.incrementAndGet();
        final Uri treeUri = safTreeUri;
        final boolean hidden = showHidden;
        final String q = searchQuery.trim().toLowerCase(Locale.US);

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String docId = DocumentsContract.getTreeDocumentId(treeUri);
                Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId);
                final List<SafEntry> docs = new ArrayList<>();
                boolean secError = false;
                try (Cursor c = getContentResolver().query(
                        childrenUri,
                        new String[]{
                                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                DocumentsContract.Document.COLUMN_MIME_TYPE,
                                DocumentsContract.Document.COLUMN_SIZE
                        },
                        null, null, null)) {
                    if (c != null) {
                        while (c.moveToNext()) {
                            String id = c.getString(0);
                            String name = c.getString(1);
                            String mime = c.getString(2);
                            long size = c.getLong(3);
                            if (name == null) {
                                continue;
                            }
                            if (!hidden && name.startsWith(".")) {
                                continue;
                            }
                            if (!q.isEmpty() && !name.toLowerCase(Locale.US).contains(q)) {
                                continue;
                            }
                            boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(mime);
                            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, id);
                            docs.add(new SafEntry(name, mime != null ? mime : "", size, isDir, docUri));
                        }
                    }
                } catch (SecurityException e) {
                    secError = true;
                }

                final boolean failed = secError;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (gen != loadGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (failed) {
                            safMode = false;
                            toast("SAF permission expired");
                            refreshCurrentView(true);
                            return;
                        }
                        displayedSaf = docs;
                        updateAdapterAndVisibility();
                    }
                });
            }
        });
    }

    private void updateAdapterAndVisibility() {
        int count = safMode ? displayedSaf.size() : displayedEntries.size();

        fileAdapter.notifyDataSetChanged();

        if (count == 0) {
            gridView.setVisibility(View.GONE);
            listView.setVisibility(View.GONE);
            emptyTextView.setVisibility(View.VISIBLE);
            return;
        }
        emptyTextView.setVisibility(View.GONE);
        if (VIEW_ICON.equals(viewMode) && !safMode) {
            listView.setVisibility(View.GONE);
            gridView.setVisibility(View.VISIBLE);
            gridView.setSelection(0);
        } else {
            gridView.setVisibility(View.GONE);
            listView.setVisibility(View.VISIBLE);
            listView.setSelection(0);
        }
    }

    private void renderHeaderBanners(BrutalistUi.Palette p) {
        headerBannerGroup.removeAllViews();

        if (!safMode) {
            renderStorageMeter(p);
        }

        if (!safMode && !hasStoragePermission()) {
            headerBannerGroup.addView(BrutalistUi.fileListRow(
                    this,
                    "PERM",
                    true,
                    "STORAGE ACCESS NEEDED",
                    Build.VERSION.SDK_INT >= 30
                            ? "Grant All Files Access or pick a folder via SAF"
                            : "Grant Storage Read/Write permission",
                    "GRANT",
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            requestStorageAccess();
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            requestStorageAccess();
                        }
                    }));

            headerBannerGroup.addView(BrutalistUi.fileListRow(
                    this,
                    "SAF",
                    false,
                    "STORAGE ACCESS FRAMEWORK",
                    safTreeUri != null ? "Open saved SAF folder" : "Pick folder without All Files Access",
                    "PICK",
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (safTreeUri != null) {
                                safMode = true;
                                refreshCurrentView(true);
                            } else {
                                launchSafPicker();
                            }
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            launchSafPicker();
                        }
                    }));
        }

        if (!safMode && clipboardFile != null && clipboardFile.exists()) {
            headerBannerGroup.addView(BrutalistUi.fileListRow(
                    this,
                    clipboardMove ? "CUT" : "COPY",
                    true,
                    "PASTE: " + clipboardFile.getName(),
                    "Tap PASTE to place in " + currentDir.getName(),
                    "PASTE",
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            performPaste();
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            performPaste();
                        }
                    }));
        }
    }

    private void renderStorageMeter(BrutalistUi.Palette p) {
        StatFs stat = new StatFs(rootDir.getAbsolutePath());
        long total = stat.getTotalBytes();
        long free = stat.getAvailableBytes();
        long used = Math.max(0L, total - free);

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        box.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8));
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        boxLp.bottomMargin = BrutalistUi.dp(this, 4);
        box.setLayoutParams(boxLp);

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        TextView left = BrutalistUi.monoText(this, "INTERNAL · StatFs", 10.5f, true, p.fg);
        left.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView right = BrutalistUi.monoText(this,
                FileOpsHelper.formatBytes(used) + " / " + FileOpsHelper.formatBytes(total),
                10.5f, true, p.fg);
        head.addView(left);
        head.addView(right);
        box.addView(head);

        LinearLayout barFrame = new LinearLayout(this);
        barFrame.setOrientation(LinearLayout.HORIZONTAL);
        barFrame.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 10));
        barLp.topMargin = BrutalistUi.dp(this, 5);
        barFrame.setLayoutParams(barLp);

        float ratio = total > 0 ? Math.max(0.02f, Math.min(1f, (float) used / (float) total)) : 0f;
        View fill = new View(this);
        fill.setBackgroundColor(p.fg);
        fill.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, ratio));
        View empty = new View(this);
        empty.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f - ratio));
        barFrame.addView(fill);
        barFrame.addView(empty);
        box.addView(barFrame);

        headerBannerGroup.addView(box);
    }

    private void performPaste() {
        if (clipboardFile == null || !clipboardFile.exists()) {
            clipboardFile = null;
            refreshCurrentView(false);
            return;
        }
        final File src = clipboardFile;
        final boolean move = clipboardMove;
        final File target = FileOpsHelper.buildUniqueTarget(currentDir, src.getName());
        toast((move ? "Moving " : "Copying ") + src.getName());

        ioExecutor.execute(new Runnable() {
            @Override
            public void run() {
                String err = null;
                try {
                    if (move) {
                        FileOpsHelper.moveFile(src, target);
                    } else {
                        FileOpsHelper.copyRecursively(src, target);
                    }
                } catch (IOException e) {
                    err = e.getMessage();
                }
                final String finalErr = err;
                mainHandler.post(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (finalErr != null) {
                            toast("Operation failed: " + finalErr);
                        } else {
                            clipboardFile = null;
                            clipboardMove = false;
                            toast((move ? "Moved " : "Copied ") + target.getName());
                        }
                        refreshCurrentView(true);
                    }
                });
            }
        });
    }

    private void openFileActionsSheet(final File file) {
        modalSheet.removeAllViews();
        final BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));

        TextView title = BrutalistUi.monoText(this, file.getName(), 13f, true, p.fg);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = BrutalistUi.actionButton(this, "X", false, p);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        head.addView(title);
        head.addView(closeBtn);
        modalSheet.addView(head);

        View div = new View(this);
        div.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3));
        divLp.bottomMargin = BrutalistUi.dp(this, 8);
        div.setLayoutParams(divLp);
        modalSheet.addView(div);

        String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(new Date(file.lastModified()));
        String perms = (file.canRead() ? "r" : "-") + (file.canWrite() ? "w" : "-") + (file.canExecute() ? "x" : "-");
        TextView info = BrutalistUi.monoText(
                this,
                file.getAbsolutePath() + "\n"
                        + (file.isDirectory() ? "DIR" : FileOpsHelper.formatBytes(file.length()))
                        + " · " + perms + " · " + dateStr,
                10.5f,
                false,
                p.fg);
        info.setPadding(0, 0, 0, BrutalistUi.dp(this, 10));
        modalSheet.addView(info);

        if (file.isDirectory()) {
            addActionPair(
                    "OPEN DIR",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideModal();
                            openDirectory(file);
                        }
                    },
                    "COPY",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            clipboardFile = file;
                            clipboardMove = false;
                            hideModal();
                            toast("Copied " + file.getName());
                            refreshCurrentView(false);
                        }
                    },
                    p);

            addActionPair(
                    "CUT / MOVE",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            clipboardFile = file;
                            clipboardMove = true;
                            hideModal();
                            toast("Cut " + file.getName());
                            refreshCurrentView(false);
                        }
                    },
                    "RENAME",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openRenameSheet(file);
                        }
                    },
                    p);

            Button delBtn = BrutalistUi.actionButton(this, "DELETE", true, p);
            LinearLayout.LayoutParams delLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            delBtn.setLayoutParams(delLp);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openDeleteConfirmSheet(file);
                }
            });
            modalSheet.addView(delBtn);
        } else {
            addActionPair(
                    "VIEW",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideModal();
                            openContentUri(FileShareProvider.uriForFile(file), FileOpsHelper.guessMimeType(file.getName()));
                        }
                    },
                    "SHARE",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideModal();
                            shareContentUri(FileShareProvider.uriForFile(file), FileOpsHelper.guessMimeType(file.getName()));
                        }
                    },
                    p);

            addActionPair(
                    "COPY",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            clipboardFile = file;
                            clipboardMove = false;
                            hideModal();
                            toast("Copied " + file.getName());
                            refreshCurrentView(false);
                        }
                    },
                    "CUT / MOVE",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            clipboardFile = file;
                            clipboardMove = true;
                            hideModal();
                            toast("Cut " + file.getName());
                            refreshCurrentView(false);
                        }
                    },
                    p);

            addActionPair(
                    "RENAME",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openRenameSheet(file);
                        }
                    },
                    "DELETE",
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            openDeleteConfirmSheet(file);
                        }
                    },
                    p);
        }

        showModal();
    }

    private void addActionPair(String labelA, View.OnClickListener onA,
                               String labelB, View.OnClickListener onB,
                               BrutalistUi.Palette p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.bottomMargin = BrutalistUi.dp(this, 8);
        row.setLayoutParams(rLp);

        Button a = BrutalistUi.actionButton(this, labelA, false, p);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        aLp.rightMargin = BrutalistUi.dp(this, 6);
        a.setLayoutParams(aLp);
        a.setOnClickListener(onA);

        Button b = BrutalistUi.actionButton(this, labelB, "DELETE".equals(labelB), p);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        b.setOnClickListener(onB);

        row.addView(a);
        row.addView(b);
        modalSheet.addView(row);
    }

    private void openRenameSheet(final File file) {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        modalSheet.addView(BrutalistUi.monoText(this, "RENAME", 13f, true, p.fg));

        final EditText input = new EditText(this);
        input.setText(file.getName());
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        input.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        input.setTextColor(p.fg);
        input.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        input.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = BrutalistUi.dp(this, 8);
        inLp.bottomMargin = BrutalistUi.dp(this, 10);
        input.setLayoutParams(inLp);
        modalSheet.addView(input);

        addActionPair(
                "CANCEL",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                    }
                },
                "SAVE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String clean = FileOpsHelper.sanitizeEntryName(input.getText().toString());
                        if (clean.isEmpty()) {
                            toast("Invalid name");
                            return;
                        }
                        File dst = new File(file.getParentFile(), clean);
                        if (dst.exists()) {
                            toast("Target already exists");
                            return;
                        }
                        if (file.renameTo(dst)) {
                            hideModal();
                            refreshCurrentView(true);
                        } else {
                            toast("Rename failed");
                        }
                    }
                },
                p);
        showModal();
    }

    private void openDeleteConfirmSheet(final File file) {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        modalSheet.addView(BrutalistUi.monoText(this, "CONFIRM DELETE", 13f, true, p.fg));
        TextView msg = BrutalistUi.monoText(this, "Delete " + file.getName() + " permanently?", 11.5f, false, p.fg);
        msg.setPadding(0, BrutalistUi.dp(this, 8), 0, BrutalistUi.dp(this, 12));
        modalSheet.addView(msg);

        addActionPair(
                "CANCEL",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                    }
                },
                "DELETE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                        ioExecutor.execute(new Runnable() {
                            @Override
                            public void run() {
                                final boolean ok = FileOpsHelper.deleteRecursively(file);
                                mainHandler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (isFinishing() || isDestroyed()) {
                                            return;
                                        }
                                        toast(ok ? "Deleted " + file.getName() : "Delete failed");
                                        refreshCurrentView(true);
                                    }
                                });
                            }
                        });
                    }
                },
                p);
        showModal();
    }

    private void openCreateSheet() {
        if (!hasStoragePermission()) {
            requestStorageAccess();
            return;
        }
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        modalSheet.addView(BrutalistUi.monoText(this, "NEW FILE OR FOLDER", 13f, true, p.fg));

        final EditText input = new EditText(this);
        input.setHint("notes.txt or FolderName");
        input.setSingleLine(true);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        input.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        input.setTextColor(p.fg);
        input.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        input.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        input.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8));
        LinearLayout.LayoutParams inLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inLp.topMargin = BrutalistUi.dp(this, 8);
        inLp.bottomMargin = BrutalistUi.dp(this, 10);
        input.setLayoutParams(inLp);
        modalSheet.addView(input);

        addActionPair(
                "NEW FILE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        createEntry(input.getText().toString(), false);
                    }
                },
                "NEW DIR",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        createEntry(input.getText().toString(), true);
                    }
                },
                p);
        showModal();
    }

    private void createEntry(String rawName, boolean isDir) {
        String clean = FileOpsHelper.sanitizeEntryName(rawName);
        if (clean.isEmpty()) {
            toast("Enter a valid name");
            return;
        }
        File target = new File(currentDir, clean);
        if (target.exists()) {
            toast("Already exists");
            return;
        }
        try {
            boolean ok = isDir ? target.mkdirs() : target.createNewFile();
            if (ok) {
                hideModal();
                refreshCurrentView(true);
            } else {
                toast("Creation failed");
            }
        } catch (IOException e) {
            toast("Error: " + e.getMessage());
        }
    }

    private void openConfigSheet() {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));
        TextView headTitle = BrutalistUi.monoText(this, "$ CONFIG", 13f, true, p.fg);
        headTitle.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button closeBtn = BrutalistUi.actionButton(this, "X", false, p);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        head.addView(headTitle);
        head.addView(closeBtn);
        modalSheet.addView(head);

        View divider = new View(this);
        divider.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams divLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3));
        divLp.bottomMargin = BrutalistUi.dp(this, 6);
        divider.setLayoutParams(divLp);
        modalSheet.addView(divider);

        // Zero boundary lines between config rows
        LinearLayout modeRow = makeConfigRow("MODE", p);
        LinearLayout modeBtns = new LinearLayout(this);
        modeBtns.setOrientation(LinearLayout.HORIZONTAL);
        addMiniChoice(modeBtns, APP_MODE_FILES, APP_MODE_FILES.equals(appMode), p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchAppMode(APP_MODE_FILES);
                openConfigSheet();
            }
        });
        addMiniChoice(modeBtns, APP_MODE_MEDIA, APP_MODE_MEDIA.equals(appMode), p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchAppMode(APP_MODE_MEDIA);
                openConfigSheet();
            }
        });
        modeRow.addView(modeBtns);
        modalSheet.addView(modeRow);

        if (APP_MODE_MEDIA.equals(appMode)) {
            LinearLayout mvRow = makeConfigRow("VIEW", p);
            LinearLayout mvBtns = new LinearLayout(this);
            mvBtns.setOrientation(LinearLayout.HORIZONTAL);
            String[] mvs = {MVIEW_GRID, MVIEW_ALBUMS, MVIEW_LIST};
            for (final String v : mvs) {
                addMiniChoice(mvBtns, v, v.equals(mediaViewMode), p, new View.OnClickListener() {
                    @Override
                    public void onClick(View view) {
                        mediaViewMode = v;
                        prefs.edit().putString(KEY_MEDIA_VIEW, mediaViewMode).apply();
                        applyMediaFilterAsync();
                        openConfigSheet();
                    }
                });
            }
            mvRow.addView(mvBtns);
            modalSheet.addView(mvRow);

            addConfigToggleRow("FILTER", "SEARCH", filterBar.getVisibility() == View.VISIBLE, p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideModal();
                            openFilterBar();
                        }
                    });

            LinearLayout mfRow = makeConfigRow("MEDIA", p);
            LinearLayout mfBtns = new LinearLayout(this);
            mfBtns.setOrientation(LinearLayout.HORIZONTAL);
            String[] mLabels = {"ALL", "IMG", "VID"};
            final int[] mIds = {MediaIndexHelper.FILTER_ALL, MediaIndexHelper.FILTER_IMG, MediaIndexHelper.FILTER_VID};
            for (int i = 0; i < mLabels.length; i++) {
                final int mid = mIds[i];
                addMiniChoice(mfBtns, mLabels[i], mediaFilter == mid, p, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        mediaFilter = mid;
                        prefs.edit().putInt(KEY_MEDIA_FILTER, mediaFilter).apply();
                        applyMediaFilterAsync();
                        openConfigSheet();
                    }
                });
            }
            mfRow.addView(mfBtns);
            modalSheet.addView(mfRow);

            LinearLayout msRow = makeConfigRow("SORT", p);
            LinearLayout msBtns = new LinearLayout(this);
            msBtns.setOrientation(LinearLayout.HORIZONTAL);
            String[] msLabels = {"NEWEST", "SIZE", "NAME"};
            final int[] msIds = {MediaIndexHelper.SORT_NEWEST, MediaIndexHelper.SORT_SIZE, MediaIndexHelper.SORT_NAME};
            for (int i = 0; i < msLabels.length; i++) {
                final int sid = msIds[i];
                addMiniChoice(msBtns, msLabels[i], mediaSortMode == sid, p, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        mediaSortMode = sid;
                        prefs.edit().putInt(KEY_MEDIA_SORT, mediaSortMode).apply();
                        applyMediaFilterAsync();
                        openConfigSheet();
                    }
                });
            }
            msRow.addView(msBtns);
            modalSheet.addView(msRow);
        } else {
            LinearLayout viewRow = makeConfigRow("VIEW", p);
            LinearLayout viewBtns = new LinearLayout(this);
            viewBtns.setOrientation(LinearLayout.HORIZONTAL);
            addMiniChoice(viewBtns, "ICON", VIEW_ICON.equals(viewMode), p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    viewMode = VIEW_ICON;
                    prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                    updateAdapterAndVisibility();
                    openConfigSheet();
                }
            });
            addMiniChoice(viewBtns, "LIST", VIEW_LIST.equals(viewMode), p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    viewMode = VIEW_LIST;
                    prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                    updateAdapterAndVisibility();
                    openConfigSheet();
                }
            });
            viewRow.addView(viewBtns);
            modalSheet.addView(viewRow);

            addConfigToggleRow("FILTER", "SEARCH", filterBar.getVisibility() == View.VISIBLE, p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            hideModal();
                            openFilterBar();
                        }
                    });

            LinearLayout sortRow = makeConfigRow("SORT", p);
            LinearLayout sortBtns = new LinearLayout(this);
            sortBtns.setOrientation(LinearLayout.HORIZONTAL);
            String[] sortLabels = {"NAME", "SIZE", "DATE"};
            final int[] sortIds = {FileOpsHelper.SORT_NAME, FileOpsHelper.SORT_SIZE, FileOpsHelper.SORT_DATE};
            for (int i = 0; i < sortLabels.length; i++) {
                final int sid = sortIds[i];
                addMiniChoice(sortBtns, sortLabels[i], sortMode == sid, p, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        sortMode = sid;
                        prefs.edit().putInt(KEY_SORT_BY, sortMode).apply();
                        applyFilterAndSortAsync();
                        openConfigSheet();
                    }
                });
            }
            sortRow.addView(sortBtns);
            modalSheet.addView(sortRow);

            addConfigToggleRow("HIDDEN", showHidden ? "SHOW" : "HIDE", showHidden, p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showHidden = !showHidden;
                    prefs.edit().putBoolean(KEY_SHOW_HIDDEN, showHidden).apply();
                    refreshCurrentView(true);
                    openConfigSheet();
                }
            });
        }

        addConfigToggleRow("INVERT", inverted ? "B/W" : "W/B", inverted, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(KEY_INVERTED, inverted).apply();
                applyPalette();
                renderHeaderBanners(new BrutalistUi.Palette(inverted));
                openConfigSheet();
            }
        });

        addConfigToggleRow("STORAGE", hasStoragePermission() ? "ALL FILES" : "SAF", hasStoragePermission(), p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        hideModal();
                        if (hasStoragePermission()) {
                            launchSafPicker();
                        } else {
                            requestStorageAccess();
                        }
                    }
                });

        showModal();
    }

    private LinearLayout makeConfigRow(String label, BrutalistUi.Palette p) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, BrutalistUi.dp(this, 6), 0, BrutalistUi.dp(this, 6));
        TextView tv = BrutalistUi.monoText(this, label, 12f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(tv);
        return row;
    }

    private void addMiniChoice(LinearLayout parent, String text, boolean active,
                               BrutalistUi.Palette p, View.OnClickListener onClick) {
        Button btn = BrutalistUi.actionButton(this, text, active, p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = BrutalistUi.dp(this, 4);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(onClick);
        parent.addView(btn);
    }

    private void addConfigToggleRow(String label, String btnText, boolean active,
                                    BrutalistUi.Palette p, View.OnClickListener onClick) {
        LinearLayout row = makeConfigRow(label, p);
        Button btn = BrutalistUi.actionButton(this, btnText, active, p);
        btn.setOnClickListener(onClick);
        row.addView(btn);
        modalSheet.addView(row);
    }

    private void openContentUri(Uri uri, String mime) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, mime);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast("No app installed for " + mime);
        }
    }

    private void shareContentUri(Uri uri, String mime) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(mime);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "Share"));
        } catch (ActivityNotFoundException e) {
            toast("Cannot share file");
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}

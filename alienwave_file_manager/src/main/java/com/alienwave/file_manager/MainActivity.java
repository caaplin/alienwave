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
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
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
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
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
    private String mediaViewMode = MVIEW_GRID;
    private int mediaFilter = MediaIndexHelper.FILTER_ALL;
    private int mediaSortMode = MediaIndexHelper.SORT_NEWEST;
    private String activeAlbum = "ALL MEDIA";
    private boolean mediaLoadedOnce = false;
    private boolean mediaDirty = true;
    private boolean monoViewer = false;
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
    private LinearLayout appBar;
    private TextView appTitleView;
    private TextView appSubView;
    private TextView passiveTagView;
    private LinearLayout modeBar;
    private Button modeFilesBtn;
    private Button modeMediaBtn;
    private LinearLayout pathBar;
    private Button upBtn;
    private TextView pathTextView;
    private Button viewToggleBtn;
    private EditText searchInput;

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

    private LinearLayout viewerOverlay;
    private LinearLayout viewerTopBar;
    private Button viewerCloseBtn;
    private TextView viewerTitleView;
    private Button viewerToneBtn;
    private FrameLayout viewerCanvas;
    private ImageView viewerImageView;
    private VideoView viewerVideoView;
    private TextView viewerMetaView;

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
                    mediaViewMode = MVIEW_GRID;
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
        viewMode = prefs.getString(KEY_VIEW_MODE, VIEW_ICON);
        showHidden = prefs.getBoolean(KEY_SHOW_HIDDEN, false);
        sortMode = prefs.getInt(KEY_SORT_BY, FileOpsHelper.SORT_NAME);
        appMode = prefs.getString(KEY_APP_MODE, APP_MODE_FILES);
        mediaViewMode = prefs.getString(KEY_MEDIA_VIEW, MVIEW_GRID);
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

        appBar = new LinearLayout(this);
        appBar.setOrientation(LinearLayout.HORIZONTAL);
        appBar.setGravity(Gravity.CENTER_VERTICAL);
        appBar.setPadding(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 11),
                BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 11));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleLp.rightMargin = BrutalistUi.dp(this, 8);
        titleCol.setLayoutParams(titleLp);

        appTitleView = new TextView(this);
        appTitleView.setText("FILES");
        appTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        appTitleView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

        appSubView = new TextView(this);
        appSubView.setText("0 ITEMS");
        appSubView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        appSubView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        appSubView.setSingleLine(true);
        appSubView.setEllipsize(TextUtils.TruncateAt.END);

        titleCol.addView(appTitleView);
        titleCol.addView(appSubView);
        appBar.addView(titleCol);

        passiveTagView = new TextView(this);
        passiveTagView.setText("API " + Build.VERSION.SDK_INT);
        passiveTagView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        passiveTagView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        passiveTagView.setPadding(BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3),
                BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3));
        appBar.addView(passiveTagView);
        mainColumn.addView(appBar);

        modeBar = new LinearLayout(this);
        modeBar.setOrientation(LinearLayout.HORIZONTAL);
        modeFilesBtn = new Button(this);
        modeFilesBtn.setText("FILES");
        modeFilesBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        modeFilesBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        modeFilesBtn.setStateListAnimator(null);
        modeFilesBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        modeFilesBtn.setPadding(0, BrutalistUi.dp(this, 8), 0, BrutalistUi.dp(this, 8));
        modeFilesBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchAppMode(APP_MODE_FILES);
            }
        });
        modeMediaBtn = new Button(this);
        modeMediaBtn.setText("MEDIA");
        modeMediaBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        modeMediaBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        modeMediaBtn.setStateListAnimator(null);
        modeMediaBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        modeMediaBtn.setPadding(0, BrutalistUi.dp(this, 8), 0, BrutalistUi.dp(this, 8));
        modeMediaBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchAppMode(APP_MODE_MEDIA);
            }
        });
        modeBar.addView(modeFilesBtn);
        modeBar.addView(modeMediaBtn);
        mainColumn.addView(modeBar);

        pathBar = new LinearLayout(this);
        pathBar.setOrientation(LinearLayout.HORIZONTAL);
        pathBar.setGravity(Gravity.CENTER_VERTICAL);

        upBtn = new Button(this);
        upBtn.setText("UP");
        upBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        upBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        upBtn.setPadding(BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8));
        upBtn.setMinWidth(BrutalistUi.dp(this, 48));
        upBtn.setMinimumWidth(BrutalistUi.dp(this, 48));
        upBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                navigateUp();
            }
        });
        pathBar.addView(upBtn);

        pathTextView = new TextView(this);
        pathTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        pathTextView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        pathTextView.setSingleLine(true);
        pathTextView.setEllipsize(TextUtils.TruncateAt.START);
        pathTextView.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 10), 0);
        pathTextView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        pathBar.addView(pathTextView);

        viewToggleBtn = new Button(this);
        viewToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        viewToggleBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        viewToggleBtn.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 8));
        viewToggleBtn.setMinWidth(BrutalistUi.dp(this, 56));
        viewToggleBtn.setMinimumWidth(BrutalistUi.dp(this, 56));
        viewToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleViewMode();
            }
        });
        pathBar.addView(viewToggleBtn);
        mainColumn.addView(pathBar);

        searchInput = new EditText(this);
        searchInput.setHint("FILTER CURRENT FOLDER");
        searchInput.setSingleLine(true);
        searchInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        searchInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        searchInput.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 9),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 9));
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
        mainColumn.addView(searchInput);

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
        int bottomPad = BrutalistUi.dp(this, 140);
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
        mediaGridView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 86));
        mediaGridView.setClipToPadding(false);
        mediaGridView.setAdapter(mediaAdapter);
        mediaGridView.setVisibility(View.GONE);
        contentFrame.addView(mediaGridView);

        albumGridView = new GridView(this);
        albumGridView.setNumColumns(2);
        albumGridView.setHorizontalSpacing(gap);
        albumGridView.setVerticalSpacing(gap);
        albumGridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        albumGridView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 86));
        albumGridView.setClipToPadding(false);
        albumGridView.setAdapter(albumAdapter);
        albumGridView.setVisibility(View.GONE);
        contentFrame.addView(albumGridView);

        mediaListView = new ListView(this);
        mediaListView.setDivider(null);
        mediaListView.setDividerHeight(gap);
        mediaListView.setPadding(pad, pad, pad, BrutalistUi.dp(this, 86));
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
        rootFrame.addView(mainColumn);

        buildViewerOverlay();
        rootFrame.addView(viewerOverlay);

        fabStack = new LinearLayout(this);
        fabStack.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        stackLp.gravity = Gravity.BOTTOM | Gravity.END;
        stackLp.rightMargin = BrutalistUi.dp(this, 14);
        stackLp.bottomMargin = BrutalistUi.dp(this, 14);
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
        appBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        appTitleView.setTextColor(p.fg);
        appSubView.setTextColor(p.fg);
        passiveTagView.setTextColor(p.fg);
        passiveTagView.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        passiveTagView.setText(inverted ? "B/W" : "API " + Build.VERSION.SDK_INT);

        pathBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        upBtn.setTextColor(p.invFg);
        upBtn.setBackgroundColor(p.invBg);
        pathTextView.setTextColor(p.fg);
        viewToggleBtn.setTextColor(p.fg);
        viewToggleBtn.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        searchInput.setTextColor(p.fg);
        searchInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        searchInput.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        emptyTextView.setTextColor(p.fg);
        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        plusFab.setTextColor(p.invFg);
        plusFab.setBackground(BrutalistUi.box(p.invBg, p.fg, BrutalistUi.dp(this, 3)));

        boolean isMedia = APP_MODE_MEDIA.equals(appMode);
        modeBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        modeFilesBtn.setTextColor(isMedia ? p.fg : p.invFg);
        modeFilesBtn.setBackground(BrutalistUi.box(isMedia ? p.bg : p.invBg, p.fg, BrutalistUi.dp(this, 1)));
        modeMediaBtn.setTextColor(isMedia ? p.invFg : p.fg);
        modeMediaBtn.setBackground(BrutalistUi.box(isMedia ? p.invBg : p.bg, p.fg, BrutalistUi.dp(this, 1)));

        viewerOverlay.setBackgroundColor(p.bg);
        viewerTopBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        viewerCloseBtn.setTextColor(p.invFg);
        viewerCloseBtn.setBackgroundColor(p.invBg);
        viewerTitleView.setTextColor(p.fg);
        viewerToneBtn.setTextColor(p.fg);
        viewerToneBtn.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        viewerCanvas.setBackgroundColor(p.invBg);
        viewerMetaView.setTextColor(p.fg);
        viewerMetaView.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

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
        boolean isFiles = APP_MODE_FILES.equals(appMode);
        if (fabStack != null) {
            fabStack.setVisibility(modalOpen ? View.GONE : View.VISIBLE);
        }
        if (dollarFab != null) {
            dollarFab.setVisibility(modalOpen ? View.GONE : View.VISIBLE);
        }
        if (plusFab != null) {
            plusFab.setVisibility((!modalOpen && !viewing && isFiles) ? View.VISIBLE : View.GONE);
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

    private void toggleViewMode() {
        if (APP_MODE_MEDIA.equals(appMode)) {
            mediaViewMode = MVIEW_LIST.equals(mediaViewMode) ? MVIEW_GRID : MVIEW_LIST;
            prefs.edit().putString(KEY_MEDIA_VIEW, mediaViewMode).apply();
            applyMediaFilterAsync();
            return;
        }
        viewMode = VIEW_ICON.equals(viewMode) ? VIEW_LIST : VIEW_ICON;
        prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
        updateAdapterAndVisibility();
    }

    private void navigateUp() {
        if (APP_MODE_MEDIA.equals(appMode)) {
            mediaViewMode = MVIEW_ALBUMS.equals(mediaViewMode) ? MVIEW_GRID : MVIEW_ALBUMS;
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
        viewerOverlay = new LinearLayout(this);
        viewerOverlay.setOrientation(LinearLayout.VERTICAL);
        viewerOverlay.setVisibility(View.GONE);
        viewerOverlay.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        viewerTopBar = new LinearLayout(this);
        viewerTopBar.setOrientation(LinearLayout.HORIZONTAL);
        viewerTopBar.setGravity(Gravity.CENTER_VERTICAL);

        viewerCloseBtn = new Button(this);
        viewerCloseBtn.setText("BACK");
        viewerCloseBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        viewerCloseBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        viewerCloseBtn.setStateListAnimator(null);
        viewerCloseBtn.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 9),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 9));
        viewerCloseBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                closeViewer();
            }
        });
        viewerTopBar.addView(viewerCloseBtn);

        viewerTitleView = new TextView(this);
        viewerTitleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        viewerTitleView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        viewerTitleView.setSingleLine(true);
        viewerTitleView.setEllipsize(TextUtils.TruncateAt.END);
        viewerTitleView.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 10), 0);
        viewerTitleView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        viewerTopBar.addView(viewerTitleView);

        viewerToneBtn = new Button(this);
        viewerToneBtn.setText("COLOR");
        viewerToneBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        viewerToneBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        viewerToneBtn.setStateListAnimator(null);
        viewerToneBtn.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 9),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 9));
        viewerToneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                monoViewer = !monoViewer;
                applyViewerTone();
            }
        });
        viewerTopBar.addView(viewerToneBtn);
        viewerOverlay.addView(viewerTopBar);

        viewerCanvas = new FrameLayout(this);
        viewerCanvas.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        viewerImageView = new ImageView(this);
        viewerImageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
        viewerImageView.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        viewerCanvas.addView(viewerImageView);

        viewerVideoView = new VideoView(this);
        FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
        vLp.gravity = Gravity.CENTER;
        viewerVideoView.setLayoutParams(vLp);
        viewerVideoView.setVisibility(View.GONE);
        viewerVideoView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (viewerVideoView.isPlaying()) {
                    viewerVideoView.pause();
                } else {
                    viewerVideoView.start();
                }
            }
        });
        viewerCanvas.addView(viewerVideoView);
        viewerOverlay.addView(viewerCanvas);

        viewerMetaView = new TextView(this);
        viewerMetaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        viewerMetaView.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL);
        viewerMetaView.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 76), BrutalistUi.dp(this, 10));
        viewerOverlay.addView(viewerMetaView);
    }

    private void openFileInViewer(File file) {
        Uri uri = FileShareProvider.uriForFile(file);
        String mime = FileOpsHelper.guessMimeType(file.getName());
        boolean isVid = MediaIndexHelper.isVideoFileName(file.getName());
        String album = file.getParentFile() != null ? file.getParentFile().getName() : "Files";
        MediaIndexHelper.MediaItem item = new MediaIndexHelper.MediaItem(
                file.getAbsolutePath().hashCode(), uri, file.getName(), album, isVid,
                file.length(), 0, 0, file.lastModified() / 1000L, 0L, mime);
        openViewer(item, file);
    }

    private void openViewer(MediaIndexHelper.MediaItem item, File directFile) {
        activeViewerItem = item;
        activeViewerFile = directFile;
        viewerTitleView.setText(item.name);
        String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new Date(item.dateAddedSec * 1000L));
        String dims = (item.width > 0 && item.height > 0) ? (item.width + "x" + item.height + " · ") : "";
        String dur = (item.isVideo && item.durationMs > 0) ? (" · " + MediaIndexHelper.formatDuration(item.durationMs)) : "";
        viewerMetaView.setText(item.album + " · " + dims + MediaIndexHelper.formatBytes(item.sizeBytes)
                + " · " + dateStr + dur);

        if (item.isVideo) {
            viewerToneBtn.setVisibility(View.GONE);
            viewerImageView.setVisibility(View.GONE);
            viewerVideoView.setVisibility(View.VISIBLE);
            viewerVideoView.setVideoURI(item.contentUri);
            viewerVideoView.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override
                public void onPrepared(MediaPlayer mp) {
                    mp.setLooping(true);
                    viewerVideoView.start();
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
            viewerToneBtn.setVisibility(View.VISIBLE);
            viewerVideoView.stopPlayback();
            viewerVideoView.setVisibility(View.GONE);
            viewerImageView.setVisibility(View.VISIBLE);
            applyViewerTone();
            thumbLoader.loadFullImage(this, item.contentUri, viewerImageView);
        }
        viewerOverlay.setVisibility(View.VISIBLE);
        syncFabs();
    }

    private void applyViewerTone() {
        viewerToneBtn.setText(monoViewer ? "MONO" : "COLOR");
        if (monoViewer) {
            ColorMatrix cm = new ColorMatrix();
            cm.setSaturation(0f);
            viewerImageView.setColorFilter(new ColorMatrixColorFilter(cm));
        } else {
            viewerImageView.clearColorFilter();
        }
    }

    private void closeViewer() {
        viewerVideoView.stopPlayback();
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
        TextView ht = BrutalistUi.monoText(this, "$ ACTIONS", 13f, true, p.fg);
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
                "SHOW IN FOLDER",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        File targetDir = directFile != null
                                ? directFile.getParentFile()
                                : MediaIndexHelper.resolveParentFolder(getContentResolver(), item, rootDir);
                        closeViewer();
                        if (targetDir != null && targetDir.exists()) {
                            currentDir = targetDir;
                        }
                        switchAppMode(APP_MODE_FILES);
                    }
                }, p);

        Button delBtn = BrutalistUi.actionButton(this, "DELETE", true, p);
        delBtn.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (directFile != null) {
                    openDeleteConfirmSheet(directFile);
                } else {
                    requestMediaDelete(item);
                }
            }
        });
        modalSheet.addView(delBtn);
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
        appSubView.setText("INDEXING MEDIA...");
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
        appSubView.setText("MEDIA PERMISSION REQUIRED");
        upBtn.setText("ALBUMS");
        viewToggleBtn.setText("GRID");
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
        viewToggleBtn.setText(MVIEW_LIST.equals(mediaViewMode) ? "GRID" : "LIST");
        pathTextView.setText(MVIEW_ALBUMS.equals(mediaViewMode) ? "ALBUM BUCKETS" : activeAlbum);

        String fLabel = mediaFilter == MediaIndexHelper.FILTER_IMG ? "IMG"
                : (mediaFilter == MediaIndexHelper.FILTER_VID ? "VID" : "ALL");

        if (MVIEW_ALBUMS.equals(mediaViewMode)) {
            appSubView.setText(displayedAlbums.size() + " ALBUMS · " + fLabel);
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
        appSubView.setText(count + (count == 1 ? " ITEM" : " ITEMS") + " · " + mediaViewMode + " · " + fLabel);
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
        viewToggleBtn.setText(VIEW_ICON.equals(viewMode) ? "LIST" : "ICON");
        renderHeaderBanners(p);

        if (safMode && safTreeUri != null) {
            pathTextView.setText("SAF: " + safTreeUri.getLastPathSegment());
            upBtn.setEnabled(true);
            loadSafAsync();
            return;
        }

        pathTextView.setText(currentDir.getAbsolutePath());
        upBtn.setEnabled(!currentDir.equals(rootDir));

        if (!hasStoragePermission()) {
            appSubView.setText("ACCESS REQUIRED");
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

        appSubView.setText("LOADING...");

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

        appSubView.setText("LOADING SAF...");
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
        String sortLabel = sortMode == FileOpsHelper.SORT_SIZE ? "SIZE"
                : (sortMode == FileOpsHelper.SORT_DATE ? "DATE" : "NAME");
        viewToggleBtn.setText(VIEW_ICON.equals(viewMode) ? "LIST" : "ICON");

        int count = safMode ? displayedSaf.size() : displayedEntries.size();
        String prefix = safMode ? count + " SAF ITEMS" : count + (count == 1 ? " ITEM" : " ITEMS");
        appSubView.setText(prefix + " · " + viewMode + " · " + sortLabel);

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

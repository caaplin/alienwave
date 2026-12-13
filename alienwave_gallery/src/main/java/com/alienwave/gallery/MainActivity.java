package com.alienwave.gallery;

import android.Manifest;
import android.app.Activity;
import android.app.PendingIntent;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Typeface;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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

import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Brutalist black-and-white Android gallery app with virtualized GridView/ListView
 * rendering, background MediaStore indexing, and LIFO thumbnail decoding.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "alienwave_gallery_prefs";
    private static final String KEY_INVERTED = "inverted";
    private static final String KEY_VIEW_MODE = "view_mode";
    private static final String KEY_MEDIA_FILTER = "media_filter";
    private static final String KEY_SORT_BY = "sort_by";

    private static final String VIEW_GRID = "GRID";
    private static final String VIEW_ALBUMS = "ALBUMS";
    private static final String VIEW_LIST = "LIST";

    private static final int REQ_MEDIA_PERMS = 2001;
    private static final int REQ_DELETE_MEDIA = 2002;

    private SharedPreferences prefs;
    private ThumbLoader thumbLoader;
    private final ExecutorService queryExecutor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final AtomicInteger queryGeneration = new AtomicInteger(0);

    private boolean inverted;
    private String viewMode;
    private int mediaFilter;
    private int sortMode;
    private String activeAlbum = "ALL MEDIA";
    private String searchQuery = "";
    private boolean suppressSearchEvents = false;
    private boolean monoViewer = false;
    private boolean mediaDirty = true;
    private boolean hasLoadedOnce = false;

    private List<MediaIndexHelper.MediaItem> allMedia = Collections.emptyList();
    private List<MediaIndexHelper.MediaItem> displayedMedia = Collections.emptyList();
    private List<MediaIndexHelper.AlbumBucket> displayedAlbums = Collections.emptyList();
    private MediaIndexHelper.MediaItem activeViewerItem = null;

    private final ContentObserver mediaObserver = new ContentObserver(mainHandler) {
        @Override
        public void onChange(boolean selfChange) {
            mediaDirty = true;
        }
    };

    private final Runnable debouncedFilterTask = new Runnable() {
        @Override
        public void run() {
            applyFilterAsync();
        }
    };

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout appBar;
    private TextView appTitleView;
    private TextView appSubView;
    private TextView passiveTagView;
    private LinearLayout navBar;
    private Button albumNavBtn;
    private TextView navLabelView;
    private Button viewToggleBtn;
    private EditText searchInput;

    private FrameLayout contentFrame;
    private LinearLayout permContainer;
    private GridView mediaGridView;
    private GridView albumGridView;
    private ListView mediaListView;
    private TextView emptyTextView;
    private MediaAdapter mediaAdapter;
    private AlbumAdapter albumAdapter;
    private int gridTileSizePx;

    private Button dollarFab;

    private LinearLayout viewerOverlay;
    private LinearLayout viewerTopBar;
    private Button viewerCloseBtn;
    private TextView viewerTitleView;
    private Button viewerToneBtn;
    private FrameLayout viewerCanvas;
    private ImageView viewerImageView;
    private VideoView viewerVideoView;
    private TextView viewerMetaView;

    private FrameLayout modalBackdrop;
    private LinearLayout modalSheet;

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
                    openViewer(item);
                }
            };

            if (VIEW_LIST.equals(viewMode)) {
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
                    h = BrutalistUi.createMediaGridTile(MainActivity.this, gridTileSizePx, palette);
                }
                BrutalistUi.bindMediaGridTile(MainActivity.this, h, gridTileSizePx, item, thumbLoader, palette, openClick);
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
                    viewMode = VIEW_GRID;
                    prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                    clearSearchQuietly();
                    applyFilterAsync();
                }
            });
            return h.root;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        thumbLoader = new ThumbLoader();

        inverted = prefs.getBoolean(KEY_INVERTED, false);
        viewMode = prefs.getString(KEY_VIEW_MODE, VIEW_GRID);
        mediaFilter = prefs.getInt(KEY_MEDIA_FILTER, MediaIndexHelper.FILTER_ALL);
        sortMode = prefs.getInt(KEY_SORT_BY, MediaIndexHelper.SORT_NEWEST);

        int gap = BrutalistUi.dp(this, 6);
        int availPx = getResources().getDisplayMetrics().widthPixels - BrutalistUi.dp(this, 20) - gap * 2;
        gridTileSizePx = Math.max(BrutalistUi.dp(this, 72), availPx / 3);

        buildSkeleton();
        applyPalette();

        getContentResolver().registerContentObserver(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);
        getContentResolver().registerContentObserver(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true, mediaObserver);

        reloadMediaIfNeeded(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        reloadMediaIfNeeded(false);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacks(debouncedFilterTask);
        getContentResolver().unregisterContentObserver(mediaObserver);
        queryExecutor.shutdownNow();
        thumbLoader.shutdown();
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
        if (!"ALL MEDIA".equals(activeAlbum) && !VIEW_ALBUMS.equals(viewMode)) {
            activeAlbum = "ALL MEDIA";
            clearSearchQuietly();
            applyFilterAsync();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        mediaDirty = true;
        reloadMediaIfNeeded(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_DELETE_MEDIA && resultCode == RESULT_OK) {
            closeViewer();
            mediaDirty = true;
            reloadMediaIfNeeded(true);
            toast("Deleted media item");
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
        appTitleView.setText("GALLERY");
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

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);

        albumNavBtn = new Button(this);
        albumNavBtn.setText("ALBUMS");
        albumNavBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        albumNavBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        albumNavBtn.setPadding(BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8));
        albumNavBtn.setMinWidth(BrutalistUi.dp(this, 64));
        albumNavBtn.setMinimumWidth(BrutalistUi.dp(this, 64));
        albumNavBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                viewMode = VIEW_ALBUMS.equals(viewMode) ? VIEW_GRID : VIEW_ALBUMS;
                prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                clearSearchQuietly();
                applyFilterAsync();
            }
        });
        navBar.addView(albumNavBtn);

        navLabelView = new TextView(this);
        navLabelView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        navLabelView.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        navLabelView.setSingleLine(true);
        navLabelView.setEllipsize(TextUtils.TruncateAt.END);
        navLabelView.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 10), 0);
        navLabelView.setLayoutParams(new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(navLabelView);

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
                viewMode = VIEW_LIST.equals(viewMode) ? VIEW_GRID : VIEW_LIST;
                prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                applyFilterAsync();
            }
        });
        navBar.addView(viewToggleBtn);
        mainColumn.addView(navBar);

        searchInput = new EditText(this);
        searchInput.setHint("FILTER ALBUM OR FILENAME");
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

        contentFrame = new FrameLayout(this);
        contentFrame.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        mediaAdapter = new MediaAdapter();
        albumAdapter = new AlbumAdapter();

        int pad = BrutalistUi.dp(this, 10);
        int bottomPad = BrutalistUi.dp(this, 86);
        int gridGap = BrutalistUi.dp(this, 6);
        int albumGap = BrutalistUi.dp(this, 8);

        mediaGridView = new GridView(this);
        mediaGridView.setNumColumns(3);
        mediaGridView.setHorizontalSpacing(gridGap);
        mediaGridView.setVerticalSpacing(gridGap);
        mediaGridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        mediaGridView.setPadding(pad, pad, pad, bottomPad);
        mediaGridView.setClipToPadding(false);
        mediaGridView.setAdapter(mediaAdapter);
        contentFrame.addView(mediaGridView);

        albumGridView = new GridView(this);
        albumGridView.setNumColumns(2);
        albumGridView.setHorizontalSpacing(albumGap);
        albumGridView.setVerticalSpacing(albumGap);
        albumGridView.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        albumGridView.setPadding(pad, pad, pad, bottomPad);
        albumGridView.setClipToPadding(false);
        albumGridView.setAdapter(albumAdapter);
        contentFrame.addView(albumGridView);

        mediaListView = new ListView(this);
        mediaListView.setDivider(null);
        mediaListView.setDividerHeight(albumGap);
        mediaListView.setPadding(pad, pad, pad, bottomPad);
        mediaListView.setClipToPadding(false);
        mediaListView.setAdapter(mediaAdapter);
        contentFrame.addView(mediaListView);

        permContainer = new LinearLayout(this);
        permContainer.setOrientation(LinearLayout.VERTICAL);
        permContainer.setPadding(pad, pad, pad, pad);
        permContainer.setVisibility(View.GONE);
        contentFrame.addView(permContainer);

        emptyTextView = BrutalistUi.monoText(this, "No matching media", 13f, true, Color.BLACK);
        emptyTextView.setGravity(Gravity.CENTER);
        emptyTextView.setVisibility(View.GONE);
        contentFrame.addView(emptyTextView);

        mainColumn.addView(contentFrame);
        rootFrame.addView(mainColumn);

        buildViewerOverlay();
        rootFrame.addView(viewerOverlay);

        dollarFab = new Button(this);
        dollarFab.setText("$");
        dollarFab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        dollarFab.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        dollarFab.setStateListAnimator(null);
        FrameLayout.LayoutParams fabLp = new FrameLayout.LayoutParams(
                BrutalistUi.dp(this, 52), BrutalistUi.dp(this, 52));
        fabLp.gravity = Gravity.BOTTOM | Gravity.END;
        fabLp.rightMargin = BrutalistUi.dp(this, 14);
        fabLp.bottomMargin = BrutalistUi.dp(this, 14);
        dollarFab.setLayoutParams(fabLp);
        dollarFab.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openDollarMenu();
            }
        });
        rootFrame.addView(dollarFab);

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

        navBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        albumNavBtn.setTextColor(p.invFg);
        albumNavBtn.setBackgroundColor(p.invBg);
        navLabelView.setTextColor(p.fg);
        viewToggleBtn.setTextColor(p.fg);
        viewToggleBtn.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        searchInput.setTextColor(p.fg);
        searchInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        searchInput.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        emptyTextView.setTextColor(p.fg);
        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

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

        mediaAdapter.updatePalette(p);
        albumAdapter.updatePalette(p);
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
        if (!hasMediaPermission()) {
            allMedia = Collections.emptyList();
            displayedMedia = Collections.emptyList();
            displayedAlbums = Collections.emptyList();
            showPermissionState();
            return;
        }
        permContainer.setVisibility(View.GONE);
        if (!force && hasLoadedOnce && !mediaDirty) {
            return;
        }

        final int gen = queryGeneration.incrementAndGet();
        appSubView.setText("INDEXING MEDIA...");

        final String album = activeAlbum;
        final int filter = mediaFilter;
        final String q = searchQuery;
        final int sort = sortMode;
        final boolean albumMode = VIEW_ALBUMS.equals(viewMode);

        queryExecutor.execute(new Runnable() {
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
                        if (gen != queryGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        allMedia = queried;
                        hasLoadedOnce = true;
                        mediaDirty = false;
                        displayedMedia = filtered;
                        displayedAlbums = buckets;
                        updateViewContainers();
                    }
                });
            }
        });
    }

    private void applyFilterAsync() {
        if (!hasMediaPermission()) {
            showPermissionState();
            return;
        }
        final int gen = queryGeneration.incrementAndGet();
        final List<MediaIndexHelper.MediaItem> source = allMedia;
        final String album = activeAlbum;
        final int filter = mediaFilter;
        final String q = searchQuery;
        final int sort = sortMode;
        final boolean albumMode = VIEW_ALBUMS.equals(viewMode);

        queryExecutor.execute(new Runnable() {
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
                        if (gen != queryGeneration.get() || isFinishing() || isDestroyed()) {
                            return;
                        }
                        displayedMedia = filtered;
                        displayedAlbums = buckets;
                        updateViewContainers();
                    }
                });
            }
        });
    }

    private void showPermissionState() {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        appSubView.setText("PERMISSION REQUIRED");
        navLabelView.setText("SCOPED MEDIA ACCESS");
        mediaGridView.setVisibility(View.GONE);
        albumGridView.setVisibility(View.GONE);
        mediaListView.setVisibility(View.GONE);
        emptyTextView.setVisibility(View.GONE);
        permContainer.setVisibility(View.VISIBLE);
        permContainer.removeAllViews();

        LinearLayout permCard = new LinearLayout(this);
        permCard.setOrientation(LinearLayout.VERTICAL);
        permCard.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        permCard.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12));
        permCard.addView(BrutalistUi.monoText(this, "MEDIA ACCESS NEEDED", 13f, true, p.fg));
        TextView msg = BrutalistUi.monoText(this,
                "Grant photo and video permission to browse MediaStore albums.", 11f, false, p.fg);
        msg.setPadding(0, BrutalistUi.dp(this, 6), 0, BrutalistUi.dp(this, 10));
        permCard.addView(msg);

        Button grant = BrutalistUi.actionButton(this, "GRANT PERMISSION", true, p);
        grant.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestMediaPermission();
            }
        });
        permCard.addView(grant);

        Button appSet = BrutalistUi.actionButton(this, "APP PERMISSIONS", false, p);
        LinearLayout.LayoutParams sLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        sLp.topMargin = BrutalistUi.dp(this, 8);
        appSet.setLayoutParams(sLp);
        appSet.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                i.setData(Uri.fromParts("package", getPackageName(), null));
                startActivity(i);
            }
        });
        permCard.addView(appSet);
        permContainer.addView(permCard);
    }

    private void updateViewContainers() {
        permContainer.setVisibility(View.GONE);
        albumNavBtn.setText(VIEW_ALBUMS.equals(viewMode) ? "MEDIA" : "ALBUMS");
        viewToggleBtn.setText(VIEW_LIST.equals(viewMode) ? "GRID" : "LIST");
        navLabelView.setText(VIEW_ALBUMS.equals(viewMode) ? "ALBUM BUCKETS" : activeAlbum);

        String filterLabel = mediaFilter == MediaIndexHelper.FILTER_IMG ? "IMG"
                : (mediaFilter == MediaIndexHelper.FILTER_VID ? "VID" : "ALL");

        if (VIEW_ALBUMS.equals(viewMode)) {
            appSubView.setText(displayedAlbums.size() + " ALBUMS · " + filterLabel);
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
        appSubView.setText(count + (count == 1 ? " ITEM" : " ITEMS") + " · " + viewMode + " · " + filterLabel);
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
        if (VIEW_LIST.equals(viewMode)) {
            mediaGridView.setVisibility(View.GONE);
            mediaListView.setVisibility(View.VISIBLE);
        } else {
            mediaListView.setVisibility(View.GONE);
            mediaGridView.setVisibility(View.VISIBLE);
        }
    }

    private void openViewer(MediaIndexHelper.MediaItem item) {
        activeViewerItem = item;
        viewerTitleView.setText(item.name);
        String dateStr = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
                .format(new Date(item.dateAddedSec * 1000L));
        String dims = (item.width > 0 && item.height > 0) ? (item.width + "x" + item.height + " · ") : "";
        String dur = item.isVideo ? (" · " + MediaIndexHelper.formatDuration(item.durationMs)) : "";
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
                    openExternalView(activeViewerItem);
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
        syncDollarFabVisibility();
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
        if (modalBackdrop.getVisibility() == View.VISIBLE) {
            hideModal();
        } else {
            syncDollarFabVisibility();
        }
    }

    private void openExternalView(MediaIndexHelper.MediaItem item) {
        if (item == null) {
            return;
        }
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(item.contentUri, item.mimeType);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            toast("No external viewer found");
        }
    }

    private void shareItem(MediaIndexHelper.MediaItem item) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(item.mimeType);
            i.putExtra(Intent.EXTRA_STREAM, item.contentUri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share"));
        } catch (ActivityNotFoundException e) {
            toast("Cannot share item");
        }
    }

    private void setAsItem(MediaIndexHelper.MediaItem item) {
        try {
            Intent i = new Intent(Intent.ACTION_ATTACH_DATA);
            i.setDataAndType(item.contentUri, item.mimeType);
            i.putExtra("mimeType", item.mimeType);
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
        sb.append("Size: ").append(MediaIndexHelper.formatBytes(item.sizeBytes)).append("\n");
        sb.append("Dims: ").append(item.width).append("x").append(item.height);

        if (!item.isVideo) {
            try (InputStream in = getContentResolver().openInputStream(item.contentUri)) {
                if (in != null) {
                    ExifInterface exif = new ExifInterface(in);
                    String model = exif.getAttribute(ExifInterface.TAG_MODEL);
                    String dt = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL);
                    String iso = exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS);
                    String fnum = exif.getAttribute(ExifInterface.TAG_F_NUMBER);
                    if (model != null) {
                        sb.append("\nCamera: ").append(model);
                    }
                    if (dt != null) {
                        sb.append("\nTaken: ").append(dt);
                    }
                    if (fnum != null || iso != null) {
                        sb.append("\nExposure: ");
                        if (fnum != null) {
                            sb.append("f/").append(fnum).append(" ");
                        }
                        if (iso != null) {
                            sb.append("ISO ").append(iso);
                        }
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

    private void requestDeleteItem(final MediaIndexHelper.MediaItem item) {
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

        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(BrutalistUi.monoText(this, "CONFIRM DELETE", 13f, true, p.fg));
        TextView msg = BrutalistUi.monoText(this, "Delete " + item.name + "?", 11.5f, false, p.fg);
        msg.setPadding(0, BrutalistUi.dp(this, 8), 0, BrutalistUi.dp(this, 12));
        modalSheet.addView(msg);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button cancel = BrutalistUi.actionButton(this, "CANCEL", false, p);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cLp.rightMargin = BrutalistUi.dp(this, 6);
        cancel.setLayoutParams(cLp);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });

        Button del = BrutalistUi.actionButton(this, "DELETE", true, p);
        del.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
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
        });
        row.addView(cancel);
        row.addView(del);
        modalSheet.addView(row);
        showModal();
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

    private void showModal() {
        modalBackdrop.setVisibility(View.VISIBLE);
        syncDollarFabVisibility();
    }

    private void hideModal() {
        modalBackdrop.setVisibility(View.GONE);
        syncDollarFabVisibility();
    }

    private void syncDollarFabVisibility() {
        boolean modalOpen = modalBackdrop != null && modalBackdrop.getVisibility() == View.VISIBLE;
        if (dollarFab != null) {
            dollarFab.setVisibility(modalOpen ? View.GONE : View.VISIBLE);
        }
    }

    private void openDollarMenu() {
        if (viewerOverlay.getVisibility() == View.VISIBLE && activeViewerItem != null) {
            openViewerActionsSheet(activeViewerItem);
        } else {
            openConfigSheet();
        }
    }

    private void openViewerActionsSheet(final MediaIndexHelper.MediaItem item) {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));
        TextView headTitle = BrutalistUi.monoText(this, "$ ACTIONS", 13f, true, p.fg);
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
        divLp.bottomMargin = BrutalistUi.dp(this, 10);
        divider.setLayoutParams(divLp);
        modalSheet.addView(divider);

        LinearLayout row1 = new LinearLayout(this);
        row1.setOrientation(LinearLayout.HORIZONTAL);
        Button shareBtn = BrutalistUi.actionButton(this, "SHARE", false, p);
        LinearLayout.LayoutParams r1Left = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        r1Left.rightMargin = BrutalistUi.dp(this, 6);
        shareBtn.setLayoutParams(r1Left);
        shareBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
                shareItem(item);
            }
        });
        row1.addView(shareBtn);

        Button altBtn = BrutalistUi.actionButton(this, item.isVideo ? "OPEN" : "SET AS", false, p);
        altBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        altBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
                if (item.isVideo) {
                    openExternalView(item);
                } else {
                    setAsItem(item);
                }
            }
        });
        row1.addView(altBtn);
        modalSheet.addView(row1);

        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams r2Lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        r2Lp.topMargin = BrutalistUi.dp(this, 8);
        row2.setLayoutParams(r2Lp);

        Button exifBtn = BrutalistUi.actionButton(this, item.isVideo ? "INFO" : "EXIF", false, p);
        LinearLayout.LayoutParams r2Left = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        r2Left.rightMargin = BrutalistUi.dp(this, 6);
        exifBtn.setLayoutParams(r2Left);
        exifBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showExifSheet(item);
            }
        });
        row2.addView(exifBtn);

        Button delBtn = BrutalistUi.actionButton(this, "DELETE", true, p);
        delBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestDeleteItem(item);
            }
        });
        row2.addView(delBtn);
        modalSheet.addView(row2);

        showModal();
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
        LinearLayout viewRow = makeConfigRow("VIEW", p);
        LinearLayout viewBtns = new LinearLayout(this);
        viewBtns.setOrientation(LinearLayout.HORIZONTAL);
        String[] views = {VIEW_GRID, VIEW_ALBUMS, VIEW_LIST};
        for (final String v : views) {
            addMiniChoice(viewBtns, v, v.equals(viewMode), p, new View.OnClickListener() {
                @Override
                public void onClick(View view) {
                    viewMode = v;
                    prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                    applyFilterAsync();
                    openConfigSheet();
                }
            });
        }
        viewRow.addView(viewBtns);
        modalSheet.addView(viewRow);

        LinearLayout mediaRow = makeConfigRow("MEDIA", p);
        LinearLayout mediaBtns = new LinearLayout(this);
        mediaBtns.setOrientation(LinearLayout.HORIZONTAL);
        String[] mLabels = {"ALL", "IMG", "VID"};
        final int[] mIds = {MediaIndexHelper.FILTER_ALL, MediaIndexHelper.FILTER_IMG, MediaIndexHelper.FILTER_VID};
        for (int i = 0; i < mLabels.length; i++) {
            final int mid = mIds[i];
            addMiniChoice(mediaBtns, mLabels[i], mediaFilter == mid, p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    mediaFilter = mid;
                    prefs.edit().putInt(KEY_MEDIA_FILTER, mediaFilter).apply();
                    applyFilterAsync();
                    openConfigSheet();
                }
            });
        }
        mediaRow.addView(mediaBtns);
        modalSheet.addView(mediaRow);

        LinearLayout sortRow = makeConfigRow("SORT", p);
        LinearLayout sortBtns = new LinearLayout(this);
        sortBtns.setOrientation(LinearLayout.HORIZONTAL);
        String[] sLabels = {"NEWEST", "SIZE", "NAME"};
        final int[] sIds = {MediaIndexHelper.SORT_NEWEST, MediaIndexHelper.SORT_SIZE, MediaIndexHelper.SORT_NAME};
        for (int i = 0; i < sLabels.length; i++) {
            final int sid = sIds[i];
            addMiniChoice(sortBtns, sLabels[i], sortMode == sid, p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sortMode = sid;
                    prefs.edit().putInt(KEY_SORT_BY, sortMode).apply();
                    applyFilterAsync();
                    openConfigSheet();
                }
            });
        }
        sortRow.addView(sortBtns);
        modalSheet.addView(sortRow);

        LinearLayout invRow = makeConfigRow("INVERT", p);
        Button invBtn = BrutalistUi.actionButton(this, inverted ? "B/W" : "W/B", inverted, p);
        invBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(KEY_INVERTED, inverted).apply();
                applyPalette();
                openConfigSheet();
            }
        });
        invRow.addView(invBtn);
        modalSheet.addView(invRow);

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

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}

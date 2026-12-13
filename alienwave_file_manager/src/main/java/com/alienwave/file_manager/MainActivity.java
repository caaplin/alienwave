package com.alienwave.file_manager;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Brutalist black-and-white Android file manager supporting Icon Grid and List
 * views, copy/move/rename/delete/create, and safe content:// sharing.
 */
public class MainActivity extends Activity {

    private static final String PREFS = "alienwave_file_manager_prefs";
    private static final String KEY_INVERTED = "inverted";
    private static final String KEY_VIEW_MODE = "view_mode";
    private static final String KEY_SHOW_HIDDEN = "show_hidden";
    private static final String KEY_SORT_BY = "sort_by";
    private static final String KEY_SAF_URI = "saf_tree_uri";

    private static final String VIEW_ICON = "ICON";
    private static final String VIEW_LIST = "LIST";
    private static final int REQ_LEGACY_PERM = 1001;
    private static final int REQ_SAF_TREE = 1002;

    private SharedPreferences prefs;
    private boolean inverted;
    private String viewMode;
    private boolean showHidden;
    private int sortMode;

    private File rootDir;
    private File currentDir;
    private String searchQuery = "";

    private File clipboardFile = null;
    private boolean clipboardMove = false;
    private Uri safTreeUri = null;
    private boolean safMode = false;

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout appBar;
    private TextView appTitleView;
    private TextView appSubView;
    private TextView passiveTagView;
    private LinearLayout pathBar;
    private Button upBtn;
    private TextView pathTextView;
    private Button viewToggleBtn;
    private EditText searchInput;
    private ScrollView scrollView;
    private LinearLayout listContainer;
    private Button dollarFab;
    private Button plusFab;
    private FrameLayout modalBackdrop;
    private LinearLayout modalSheet;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        inverted = prefs.getBoolean(KEY_INVERTED, false);
        viewMode = prefs.getString(KEY_VIEW_MODE, VIEW_ICON);
        showHidden = prefs.getBoolean(KEY_SHOW_HIDDEN, false);
        sortMode = prefs.getInt(KEY_SORT_BY, FileOpsHelper.SORT_NAME);

        String savedSaf = prefs.getString(KEY_SAF_URI, null);
        if (savedSaf != null && !savedSaf.isEmpty()) {
            safTreeUri = Uri.parse(savedSaf);
        }

        rootDir = Environment.getExternalStorageDirectory();
        currentDir = rootDir;

        buildSkeleton();
        applyPalette();
        renderContent();
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderContent();
    }

    @Override
    public void onBackPressed() {
        if (modalBackdrop.getVisibility() == View.VISIBLE) {
            modalBackdrop.setVisibility(View.GONE);
            return;
        }
        if (!safMode && currentDir != null && !currentDir.equals(rootDir)) {
            File parent = currentDir.getParentFile();
            if (parent != null && parent.getAbsolutePath().startsWith(rootDir.getAbsolutePath())) {
                currentDir = parent;
                renderContent();
                return;
            }
        }
        if (safMode) {
            safMode = false;
            renderContent();
            return;
        }
        super.onBackPressed();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        renderContent();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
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
            renderContent();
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
                searchQuery = s != null ? s.toString() : "";
                renderContent();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        mainColumn.addView(searchInput);

        scrollView = new ScrollView(this);
        scrollView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        listContainer.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 140));
        scrollView.addView(listContainer);
        mainColumn.addView(scrollView);

        rootFrame.addView(mainColumn);

        LinearLayout fabStack = new LinearLayout(this);
        fabStack.setOrientation(LinearLayout.VERTICAL);
        FrameLayout.LayoutParams stackLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        stackLp.gravity = Gravity.BOTTOM | Gravity.END;
        stackLp.rightMargin = BrutalistUi.dp(this, 14);
        stackLp.bottomMargin = BrutalistUi.dp(this, 14);
        fabStack.setLayoutParams(stackLp);

        dollarFab = new Button(this);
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
                openConfigSheet();
            }
        });
        fabStack.addView(dollarFab);

        plusFab = new Button(this);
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
                modalBackdrop.setVisibility(View.GONE);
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

        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        plusFab.setTextColor(p.invFg);
        plusFab.setBackground(BrutalistUi.box(p.invBg, p.fg, BrutalistUi.dp(this, 3)));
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

    private void toggleViewMode() {
        viewMode = VIEW_ICON.equals(viewMode) ? VIEW_LIST : VIEW_ICON;
        prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
        renderContent();
    }

    private void navigateUp() {
        if (safMode) {
            safMode = false;
            renderContent();
            return;
        }
        if (currentDir != null && !currentDir.equals(rootDir)) {
            File parent = currentDir.getParentFile();
            if (parent != null && parent.getAbsolutePath().startsWith(rootDir.getAbsolutePath())) {
                currentDir = parent;
                searchQuery = "";
                searchInput.setText("");
                renderContent();
            }
        }
    }

    private void renderContent() {
        listContainer.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);

        viewToggleBtn.setText(VIEW_ICON.equals(viewMode) ? "LIST" : "ICON");
        String sortLabel = sortMode == FileOpsHelper.SORT_SIZE ? "SIZE"
                : (sortMode == FileOpsHelper.SORT_DATE ? "DATE" : "NAME");

        if (safMode && safTreeUri != null) {
            renderSafTree(p, sortLabel);
            return;
        }

        pathTextView.setText(currentDir.getAbsolutePath());
        upBtn.setEnabled(!currentDir.equals(rootDir));

        renderStorageMeter(p);

        if (!hasStoragePermission()) {
            appSubView.setText("ACCESS REQUIRED");
            listContainer.addView(BrutalistUi.fileListRow(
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

            listContainer.addView(BrutalistUi.fileListRow(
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
                                renderContent();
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
            return;
        }

        if (clipboardFile != null && clipboardFile.exists()) {
            listContainer.addView(BrutalistUi.fileListRow(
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

        List<File> items = FileOpsHelper.listEntries(currentDir, showHidden, searchQuery, sortMode);
        appSubView.setText(items.size() + (items.size() == 1 ? " ITEM" : " ITEMS") + " · " + viewMode + " · " + sortLabel);

        if (items.isEmpty()) {
            TextView empty = BrutalistUi.monoText(this, "Empty directory", 13f, true, p.fg);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, BrutalistUi.dp(this, 36), 0, 0);
            listContainer.addView(empty);
            return;
        }

        if (VIEW_ICON.equals(viewMode)) {
            renderIconGrid(items, p);
        } else {
            renderListRows(items, p);
        }
        scrollView.scrollTo(0, 0);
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
        boxLp.bottomMargin = BrutalistUi.dp(this, 8);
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

        listContainer.addView(box);
    }

    private void renderListRows(List<File> items, BrutalistUi.Palette p) {
        for (final File f : items) {
            final boolean isDir = f.isDirectory();
            String sub;
            if (isDir) {
                String[] ch = f.list();
                int cnt = ch != null ? ch.length : 0;
                sub = cnt + (cnt == 1 ? " entry" : " entries");
            } else {
                sub = FileOpsHelper.formatBytes(f.length());
            }

            View.OnClickListener openAct = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openFileActionsSheet(f);
                }
            };
            View.OnClickListener openRow = new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (isDir) {
                        currentDir = f;
                        searchQuery = "";
                        searchInput.setText("");
                        renderContent();
                    } else {
                        openFileActionsSheet(f);
                    }
                }
            };

            listContainer.addView(BrutalistUi.fileListRow(
                    this,
                    isDir ? "DIR" : "FILE",
                    isDir,
                    f.getName(),
                    sub,
                    "ACT",
                    p,
                    openRow,
                    openAct));
        }
    }

    private void renderIconGrid(List<File> items, BrutalistUi.Palette p) {
        int cols = 3;
        int gap = BrutalistUi.dp(this, 8);
        for (int i = 0; i < items.size(); i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rowLp.bottomMargin = gap;
            row.setLayoutParams(rowLp);

            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                if (idx < items.size()) {
                    final File f = items.get(idx);
                    final boolean isDir = f.isDirectory();
                    String meta;
                    if (isDir) {
                        String[] ch = f.list();
                        int cnt = ch != null ? ch.length : 0;
                        meta = cnt + " ITEMS";
                    } else {
                        meta = FileOpsHelper.formatBytes(f.length());
                    }

                    LinearLayout tile = BrutalistUi.fileIconTile(
                            this,
                            isDir,
                            f.getName(),
                            meta,
                            p,
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    if (isDir) {
                                        currentDir = f;
                                        searchQuery = "";
                                        searchInput.setText("");
                                        renderContent();
                                    } else {
                                        openFileActionsSheet(f);
                                    }
                                }
                            },
                            new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    openFileActionsSheet(f);
                                }
                            });
                    LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                    if (c < cols - 1) {
                        tileLp.rightMargin = gap;
                    }
                    tile.setLayoutParams(tileLp);
                    row.addView(tile);
                } else {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
                    if (c < cols - 1) {
                        spLp.rightMargin = gap;
                    }
                    spacer.setLayoutParams(spLp);
                    row.addView(spacer);
                }
            }
            listContainer.addView(row);
        }
    }

    private void renderSafTree(BrutalistUi.Palette p, String sortLabel) {
        pathTextView.setText("SAF: " + safTreeUri.getLastPathSegment());
        upBtn.setEnabled(true);

        String docId = DocumentsContract.getTreeDocumentId(safTreeUri);
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(safTreeUri, docId);
        List<String[]> docs = new ArrayList<>();
        String q = searchQuery.trim().toLowerCase(Locale.US);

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
                    if (!showHidden && name.startsWith(".")) {
                        continue;
                    }
                    if (!q.isEmpty() && !name.toLowerCase(Locale.US).contains(q)) {
                        continue;
                    }
                    docs.add(new String[]{id, name, mime != null ? mime : "", String.valueOf(size)});
                }
            }
        } catch (SecurityException e) {
            safMode = false;
            toast("SAF permission expired");
            renderContent();
            return;
        }

        appSubView.setText(docs.size() + " SAF ITEMS · " + viewMode + " · " + sortLabel);
        for (final String[] d : docs) {
            final boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(d[2]);
            long size = Long.parseLong(d[3]);
            final Uri docUri = DocumentsContract.buildDocumentUriUsingTree(safTreeUri, d[0]);
            listContainer.addView(BrutalistUi.fileListRow(
                    this,
                    isDir ? "DIR" : "SAF",
                    isDir,
                    d[1],
                    isDir ? "Directory" : FileOpsHelper.formatBytes(size),
                    "OPEN",
                    p,
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (!isDir) {
                                openContentUri(docUri, d[2]);
                            } else {
                                toast("Grant All Files Access for nested tree ops");
                            }
                        }
                    },
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            if (!isDir) {
                                openContentUri(docUri, d[2]);
                            }
                        }
                    }));
        }
    }

    private void performPaste() {
        if (clipboardFile == null || !clipboardFile.exists()) {
            clipboardFile = null;
            renderContent();
            return;
        }
        File target = FileOpsHelper.buildUniqueTarget(currentDir, clipboardFile.getName());
        try {
            if (clipboardMove) {
                FileOpsHelper.moveFile(clipboardFile, target);
                toast("Moved " + target.getName());
            } else {
                FileOpsHelper.copyRecursively(clipboardFile, target);
                toast("Copied " + target.getName());
            }
            clipboardFile = null;
            clipboardMove = false;
        } catch (IOException e) {
            toast("Operation failed: " + e.getMessage());
        }
        renderContent();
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
                modalBackdrop.setVisibility(View.GONE);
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

        addActionPair(
                file.isDirectory() ? "OPEN DIR" : "VIEW",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        modalBackdrop.setVisibility(View.GONE);
                        if (file.isDirectory()) {
                            currentDir = file;
                            searchQuery = "";
                            searchInput.setText("");
                            renderContent();
                        } else {
                            openContentUri(FileShareProvider.uriForFile(file), FileOpsHelper.guessMimeType(file.getName()));
                        }
                    }
                },
                file.isDirectory() ? "RENAME" : "SHARE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (file.isDirectory()) {
                            openRenameSheet(file);
                        } else {
                            modalBackdrop.setVisibility(View.GONE);
                            shareContentUri(FileShareProvider.uriForFile(file), FileOpsHelper.guessMimeType(file.getName()));
                        }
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
                        modalBackdrop.setVisibility(View.GONE);
                        toast("Copied " + file.getName());
                        renderContent();
                    }
                },
                "CUT / MOVE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        clipboardFile = file;
                        clipboardMove = true;
                        modalBackdrop.setVisibility(View.GONE);
                        toast("Cut " + file.getName());
                        renderContent();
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

        modalBackdrop.setVisibility(View.VISIBLE);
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
                        modalBackdrop.setVisibility(View.GONE);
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
                            modalBackdrop.setVisibility(View.GONE);
                            renderContent();
                        } else {
                            toast("Rename failed");
                        }
                    }
                },
                p);
        modalBackdrop.setVisibility(View.VISIBLE);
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
                        modalBackdrop.setVisibility(View.GONE);
                    }
                },
                "DELETE",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        boolean ok = FileOpsHelper.deleteRecursively(file);
                        modalBackdrop.setVisibility(View.GONE);
                        toast(ok ? "Deleted " + file.getName() : "Delete failed");
                        renderContent();
                    }
                },
                p);
        modalBackdrop.setVisibility(View.VISIBLE);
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
        modalBackdrop.setVisibility(View.VISIBLE);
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
                modalBackdrop.setVisibility(View.GONE);
                renderContent();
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
                modalBackdrop.setVisibility(View.GONE);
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
        addMiniChoice(viewBtns, "ICON", VIEW_ICON.equals(viewMode), p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                viewMode = VIEW_ICON;
                prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                renderContent();
                openConfigSheet();
            }
        });
        addMiniChoice(viewBtns, "LIST", VIEW_LIST.equals(viewMode), p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                viewMode = VIEW_LIST;
                prefs.edit().putString(KEY_VIEW_MODE, viewMode).apply();
                renderContent();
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
                    renderContent();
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
                renderContent();
                openConfigSheet();
            }
        });

        addConfigToggleRow("INVERT", inverted ? "B/W" : "W/B", inverted, p, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(KEY_INVERTED, inverted).apply();
                applyPalette();
                renderContent();
                openConfigSheet();
            }
        });

        addConfigToggleRow("STORAGE", hasStoragePermission() ? "ALL FILES" : "SAF", hasStoragePermission(), p,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        modalBackdrop.setVisibility(View.GONE);
                        if (hasStoragePermission()) {
                            launchSafPicker();
                        } else {
                            requestStorageAccess();
                        }
                    }
                });

        modalBackdrop.setVisibility(View.VISIBLE);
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

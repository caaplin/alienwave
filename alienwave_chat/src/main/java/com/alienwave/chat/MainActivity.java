package com.alienwave.chat;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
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

import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Brutalist black-and-white Android chat client supporting HTTP/HTTPS + WS/WSS.
 */
public class MainActivity extends Activity implements ChatService.EventListener {

    private static final int REQ_NOTIF_PERM = 3001;

    private SharedPreferences prefs;
    private ChatStore store;
    private final ExecutorService ioExec = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);

    private boolean inverted;
    private String serverUrl;
    private String apiKey;
    private String myUserId;
    private String myUsername;
    private String connMode;
    private boolean notifsEnabled;
    private String connLabel = "IDLE";

    private String searchQuery = "";
    private ChatModel.Peer activePeer = null;
    private List<ChatModel.LinkReq> pendingRequests = Collections.emptyList();
    private List<ChatModel.Peer> peers = Collections.emptyList();
    private List<ChatModel.ChatMsg> threadMessages = Collections.emptyList();

    private FrameLayout rootFrame;
    private LinearLayout mainColumn;
    private LinearLayout appBar;
    private TextView appTitleView;
    private TextView appSubView;
    private TextView passiveTagView;
    private LinearLayout navBar;
    private Button navLeftBtn;
    private TextView navLabelView;
    private Button navRightBtn;
    private EditText searchInput;

    private ScrollView bodyScroll;
    private LinearLayout bodyList;
    private LinearLayout composeBar;
    private EditText composeInput;
    private Button composeSendBtn;

    private Button dollarFab;
    private FrameLayout modalBackdrop;
    private LinearLayout modalSheet;

    private TextView inAppBanner;
    private String bannerPeerId;
    private String bannerPeerName;
    private final Runnable hideBannerTask = new Runnable() {
        @Override
        public void run() {
            if (inAppBanner != null) {
                inAppBanner.setVisibility(View.GONE);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        CrashLogger.install(this);
        prefs = getSharedPreferences(ChatService.PREFS, MODE_PRIVATE);
        store = new ChatStore(this);
        NotificationHelper.ensureChannels(this);

        loadPrefs();
        buildSkeleton();
        applyPalette();
        handleOpenPeerIntent(getIntent());
        reloadFromStoreAndSync();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenPeerIntent(intent);
        ChatService.setUiState(true, activePeer != null ? activePeer.userId : null, this);
        reloadFromStoreAndSync();
    }

    @Override
    protected void onStart() {
        super.onStart();
        ChatService.setUiState(true, activePeer != null ? activePeer.userId : null, this);
        if (hasCredentials()) {
            ChatService.startIfNeeded(this);
            syncRemoteState();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        mainHandler.removeCallbacks(hideBannerTask);
        ChatService.setUiState(false, null, null);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        mainHandler.removeCallbacksAndMessages(null);
        ioExec.shutdownNow();
    }

    @Override
    public void onBackPressed() {
        if (modalBackdrop.getVisibility() == View.VISIBLE) {
            hideModal();
            return;
        }
        if (activePeer != null) {
            closeThread();
            return;
        }
        super.onBackPressed();
    }

    private boolean isUiAlive() {
        return !isFinishing() && !isDestroyed();
    }

    @Override
    public void onConnectionStateChanged(boolean online, String label) {
        if (!isUiAlive()) {
            return;
        }
        connLabel = label;
        updateHeaderChrome();
    }

    @Override
    public void onIncomingMessage(ChatModel.ChatMsg msg, String fromUsername) {
        if (!isUiAlive()) {
            return;
        }
        reloadFromStoreOnly();
        if (activePeer == null || !activePeer.userId.equals(msg.peerId)) {
            showClickableBanner(msg.peerId, fromUsername, msg.text);
        }
    }

    @Override
    public void onLinkEvent() {
        if (!isUiAlive()) {
            return;
        }
        syncRemoteState();
    }

    private void showClickableBanner(String peerId, String fromUsername, String text) {
        if (inAppBanner == null) {
            return;
        }
        bannerPeerId = peerId;
        bannerPeerName = (fromUsername == null || fromUsername.isEmpty()) ? peerId : fromUsername;
        inAppBanner.setText("@" + bannerPeerName + ": " + text + "  [OPEN]");
        inAppBanner.setVisibility(View.VISIBLE);
        mainHandler.removeCallbacks(hideBannerTask);
        mainHandler.postDelayed(hideBannerTask, 4500);
    }

    private void loadPrefs() {
        inverted = prefs.getBoolean(ChatService.KEY_INVERTED, false);
        serverUrl = prefs.getString(ChatService.KEY_SERVER_URL, "");
        apiKey = prefs.getString(ChatService.KEY_API_KEY, "");
        myUserId = prefs.getString(ChatService.KEY_USER_ID, "");
        myUsername = prefs.getString(ChatService.KEY_USERNAME, "");
        connMode = prefs.getString(ChatService.KEY_CONN_MODE, ChatService.MODE_WS);
        notifsEnabled = prefs.getBoolean(ChatService.KEY_NOTIFS, true);
    }

    private boolean hasCredentials() {
        return !serverUrl.trim().isEmpty() && !apiKey.trim().isEmpty();
    }

    private void handleOpenPeerIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        String peerId = intent.getStringExtra(NotificationHelper.EXTRA_PEER_ID);
        String peerName = intent.getStringExtra(NotificationHelper.EXTRA_PEER_USERNAME);
        if (peerId != null && !peerId.isEmpty()) {
            ChatModel.Peer found = store.findPeer(peerId);
            if (found == null) {
                String safeName = (peerName == null || peerName.isEmpty()) ? peerId : peerName;
                store.upsertPeer(peerId, safeName, true);
                found = new ChatModel.Peer(peerId, safeName, true, 0, "", 0L);
            }
            activePeer = found;
            store.clearUnread(found.userId);
            intent.removeExtra(NotificationHelper.EXTRA_PEER_ID);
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
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tLp.rightMargin = BrutalistUi.dp(this, 8);
        titleCol.setLayoutParams(tLp);

        appTitleView = BrutalistUi.monoText(this, "CHAT", 20f, true, Color.BLACK);
        appSubView = BrutalistUi.monoText(this, "NOT CONFIGURED", 11f, true, Color.BLACK);
        appSubView.setSingleLine(true);
        appSubView.setEllipsize(TextUtils.TruncateAt.END);
        titleCol.addView(appTitleView);
        titleCol.addView(appSubView);
        appBar.addView(titleCol);

        passiveTagView = BrutalistUi.monoText(this, "IDLE", 11f, true, Color.BLACK);
        passiveTagView.setPadding(BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3),
                BrutalistUi.dp(this, 7), BrutalistUi.dp(this, 3));
        appBar.addView(passiveTagView);
        mainColumn.addView(appBar);

        navBar = new LinearLayout(this);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);

        navLeftBtn = new Button(this);
        navLeftBtn.setText("PEERS");
        navLeftBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        navLeftBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        navLeftBtn.setStateListAnimator(null);
        navLeftBtn.setPadding(BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8));
        navLeftBtn.setMinWidth(BrutalistUi.dp(this, 64));
        navLeftBtn.setMinimumWidth(BrutalistUi.dp(this, 64));
        navLeftBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (activePeer != null) {
                    closeThread();
                } else {
                    syncRemoteState();
                }
            }
        });
        navBar.addView(navLeftBtn);

        navLabelView = BrutalistUi.monoText(this, "DIRECT THREADS", 11f, true, Color.BLACK);
        navLabelView.setSingleLine(true);
        navLabelView.setEllipsize(TextUtils.TruncateAt.END);
        navLabelView.setPadding(BrutalistUi.dp(this, 10), 0, BrutalistUi.dp(this, 10), 0);
        navLabelView.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        navBar.addView(navLabelView);

        navRightBtn = new Button(this);
        navRightBtn.setText("+ LINK");
        navRightBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        navRightBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        navRightBtn.setStateListAnimator(null);
        navRightBtn.setPadding(BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8),
                BrutalistUi.dp(this, 11), BrutalistUi.dp(this, 8));
        navRightBtn.setMinWidth(BrutalistUi.dp(this, 56));
        navRightBtn.setMinimumWidth(BrutalistUi.dp(this, 56));
        navRightBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (activePeer != null) {
                    openConfigSheet();
                } else {
                    openLinkSheet();
                }
            }
        });
        navBar.addView(navRightBtn);
        mainColumn.addView(navBar);

        searchInput = new EditText(this);
        searchInput.setHint("FILTER PEERS OR TARGET_ID");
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
                renderBody();
            }

            @Override
            public void afterTextChanged(Editable s) {
            }
        });
        mainColumn.addView(searchInput);

        bodyScroll = new ScrollView(this);
        bodyScroll.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        bodyScroll.setFillViewport(true);

        bodyList = new LinearLayout(this);
        bodyList.setOrientation(LinearLayout.VERTICAL);
        bodyList.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 82));
        bodyScroll.addView(bodyList);
        mainColumn.addView(bodyScroll);

        composeBar = new LinearLayout(this);
        composeBar.setOrientation(LinearLayout.HORIZONTAL);
        composeBar.setGravity(Gravity.CENTER_VERTICAL);
        composeBar.setVisibility(View.GONE);

        composeInput = new EditText(this);
        composeInput.setHint("MESSAGE TEXT...");
        composeInput.setSingleLine(true);
        composeInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        composeInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        composeInput.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 11),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 11));
        composeInput.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        composeBar.addView(composeInput);

        composeSendBtn = new Button(this);
        composeSendBtn.setText("SEND");
        composeSendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        composeSendBtn.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        composeSendBtn.setStateListAnimator(null);
        composeSendBtn.setPadding(BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 11),
                BrutalistUi.dp(this, 14), BrutalistUi.dp(this, 11));
        composeSendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendCurrentInput();
            }
        });
        composeBar.addView(composeSendBtn);
        mainColumn.addView(composeBar);

        rootFrame.addView(mainColumn);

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
                openConfigSheet();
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

        inAppBanner = BrutalistUi.monoText(this, "", 11.5f, true, Color.WHITE);
        inAppBanner.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 10));
        inAppBanner.setSingleLine(true);
        inAppBanner.setEllipsize(TextUtils.TruncateAt.END);
        inAppBanner.setVisibility(View.GONE);
        FrameLayout.LayoutParams bnLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        bnLp.gravity = Gravity.TOP;
        bnLp.leftMargin = BrutalistUi.dp(this, 8);
        bnLp.rightMargin = BrutalistUi.dp(this, 8);
        bnLp.topMargin = BrutalistUi.dp(this, 8);
        inAppBanner.setLayoutParams(bnLp);
        inAppBanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inAppBanner.setVisibility(View.GONE);
                mainHandler.removeCallbacks(hideBannerTask);
                if (bannerPeerId != null && !bannerPeerId.isEmpty()) {
                    ChatModel.Peer found = store.findPeer(bannerPeerId);
                    if (found == null) {
                        found = new ChatModel.Peer(bannerPeerId, bannerPeerName, true, 0, "", 0L);
                    }
                    openThread(found);
                }
            }
        });
        rootFrame.addView(inAppBanner);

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

        navBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        navLeftBtn.setTextColor(p.invFg);
        navLeftBtn.setBackgroundColor(p.invBg);
        navLabelView.setTextColor(p.fg);
        navRightBtn.setTextColor(p.fg);
        navRightBtn.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        searchInput.setTextColor(p.fg);
        searchInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        searchInput.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));

        composeBar.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        composeInput.setTextColor(p.fg);
        composeInput.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        composeSendBtn.setTextColor(p.invFg);
        composeSendBtn.setBackgroundColor(p.invBg);

        dollarFab.setTextColor(p.fg);
        dollarFab.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));

        if (inAppBanner != null) {
            inAppBanner.setTextColor(p.invFg);
            inAppBanner.setBackground(BrutalistUi.box(p.invBg, p.fg, BrutalistUi.dp(this, 3)));
        }

        updateHeaderChrome();
        renderBody();
    }

    private void updateHeaderChrome() {
        if (!hasCredentials()) {
            appSubView.setText("NO ACCOUNT · TAP $ OR SETUP");
            passiveTagView.setText(inverted ? "B/W" : "SETUP");
        } else {
            String uname = myUsername.isEmpty() ? "USER" : myUsername.toUpperCase(Locale.US);
            String uid = myUserId.isEmpty() ? "" : (" · " + myUserId.toUpperCase(Locale.US));
            appSubView.setText("@" + uname + uid);
            passiveTagView.setText(inverted ? "B/W" : connLabel);
        }
    }

    private void syncDollarFabVisibility() {
        boolean modalOpen = modalBackdrop != null && modalBackdrop.getVisibility() == View.VISIBLE;
        boolean inThread = activePeer != null;
        if (dollarFab != null) {
            dollarFab.setVisibility((modalOpen || inThread) ? View.GONE : View.VISIBLE);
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

    private void openThread(ChatModel.Peer peer) {
        activePeer = peer;
        store.clearUnread(peer.userId);
        ChatService.setUiState(true, peer.userId, this);
        reloadFromStoreOnly();
        syncPeerHistory(peer);
    }

    private void closeThread() {
        activePeer = null;
        ChatService.setUiState(true, null, this);
        reloadFromStoreOnly();
    }

    private void reloadFromStoreAndSync() {
        reloadFromStoreOnly();
        if (hasCredentials()) {
            syncRemoteState();
        }
    }

    private void reloadFromStoreOnly() {
        peers = store.listPeers();
        if (activePeer != null) {
            threadMessages = store.listMessages(activePeer.userId);
        }
        renderBody();
    }

    private void renderBody() {
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        bodyList.removeAllViews();
        syncDollarFabVisibility();

        if (activePeer != null) {
            navLeftBtn.setText("BACK");
            navLabelView.setText("@" + activePeer.username + " · " + activePeer.userId);
            navRightBtn.setText("$");
            searchInput.setVisibility(View.GONE);
            composeBar.setVisibility(View.VISIBLE);
            bodyList.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                    BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 12));

            if (threadMessages.isEmpty()) {
                TextView empty = BrutalistUi.monoText(this, "NO MESSAGES YET. SAY HELLO.", 11.5f, false, p.fg);
                empty.setPadding(0, BrutalistUi.dp(this, 18), 0, 0);
                bodyList.addView(empty);
            } else {
                for (ChatModel.ChatMsg m : threadMessages) {
                    String who = m.outgoing ? ("@" + (myUsername.isEmpty() ? "ME" : myUsername)) : ("@" + activePeer.username);
                    String tStr = hmFmt.format(new Date(m.tsSec * 1000L));
                    bodyList.addView(BrutalistUi.createMsgRow(this, m, who, tStr, p, new BrutalistUi.MsgCopyHandler() {
                        @Override
                        public boolean copyText(String text) {
                            return copyMessageText(text);
                        }
                    }));
                }
                bodyScroll.post(new Runnable() {
                    @Override
                    public void run() {
                        bodyScroll.fullScroll(View.FOCUS_DOWN);
                    }
                });
            }
            return;
        }

        navLeftBtn.setText("SYNC");
        navLabelView.setText("DIRECT THREADS (" + peers.size() + ")");
        navRightBtn.setText("+ LINK");
        searchInput.setVisibility(View.VISIBLE);
        composeBar.setVisibility(View.GONE);
        bodyList.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 10),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 82));

        if (!hasCredentials()) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
            card.setPadding(BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12),
                    BrutalistUi.dp(this, 12), BrutalistUi.dp(this, 12));
            card.addView(BrutalistUi.monoText(this, "CONNECT TO BACKEND", 13f, true, p.fg));
            TextView msg = BrutalistUi.monoText(this,
                    "Register a new account with MASTER_PASSWORD or paste an existing API key.", 11f, false, p.fg);
            msg.setPadding(0, BrutalistUi.dp(this, 6), 0, BrutalistUi.dp(this, 10));
            card.addView(msg);

            Button regBtn = BrutalistUi.actionButton(this, "REGISTER ACCOUNT", true, p);
            regBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openRegisterSheet();
                }
            });
            card.addView(regBtn);

            Button keyBtn = BrutalistUi.actionButton(this, "PASTE API KEY", false, p);
            LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            kLp.topMargin = BrutalistUi.dp(this, 8);
            keyBtn.setLayoutParams(kLp);
            keyBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openPasteKeySheet();
                }
            });
            card.addView(keyBtn);
            bodyList.addView(card);
            return;
        }

        List<ChatModel.LinkReq> incoming = new ArrayList<>();
        for (ChatModel.LinkReq r : pendingRequests) {
            if (!r.fromId.equals(myUserId)) {
                incoming.add(r);
            }
        }
        if (!incoming.isEmpty()) {
            TextView rh = BrutalistUi.monoText(this, "PENDING LINKS · " + incoming.size(), 10.5f, true, p.fg);
            rh.setPadding(0, 0, 0, BrutalistUi.dp(this, 6));
            bodyList.addView(rh);
            for (final ChatModel.LinkReq req : incoming) {
                bodyList.addView(BrutalistUi.createReqCard(this, req, p,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                respondToLink(req, true);
                            }
                        },
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                respondToLink(req, false);
                            }
                        }));
            }
        }

        String q = searchQuery.trim().toLowerCase(Locale.US);
        int shown = 0;
        for (final ChatModel.Peer peer : peers) {
            if (!q.isEmpty() && !peer.username.toLowerCase(Locale.US).contains(q)
                    && !peer.userId.toLowerCase(Locale.US).contains(q)) {
                continue;
            }
            if (shown == 0) {
                TextView sh = BrutalistUi.monoText(this, "LINKED PEERS", 10.5f, true, p.fg);
                sh.setPadding(0, BrutalistUi.dp(this, 2), 0, BrutalistUi.dp(this, 6));
                bodyList.addView(sh);
            }
            shown++;
            bodyList.addView(BrutalistUi.createPeerRow(this, peer, p, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openThread(peer);
                }
            }));
        }

        if (shown == 0 && incoming.isEmpty()) {
            TextView empty = BrutalistUi.monoText(this, "No linked peers. Tap + LINK to connect.", 11.5f, false, p.fg);
            empty.setPadding(0, BrutalistUi.dp(this, 18), 0, 0);
            bodyList.addView(empty);
        }
    }

    private void syncRemoteState() {
        if (!hasCredentials()) {
            return;
        }
        final String url = serverUrl;
        final String key = apiKey;
        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<ChatModel.Peer> remotePeers = ChatClient.fetchContacts(url, key);
                    store.replacePeers(remotePeers);
                    final List<ChatModel.LinkReq> remoteReqs = ChatClient.fetchPendingLinks(url, key);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) {
                                return;
                            }
                            pendingRequests = remoteReqs;
                            reloadFromStoreOnly();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) {
                                return;
                            }
                            connLabel = "ERR";
                            updateHeaderChrome();
                        }
                    });
                }
            }
        });
    }

    private void syncPeerHistory(final ChatModel.Peer peer) {
        if (!hasCredentials() || peer == null) {
            return;
        }
        final String url = serverUrl;
        final String key = apiKey;
        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ChatClient.HttpResult res = ChatClient.request(url, key, "GET",
                            "/api/messages?peer_id=" + peer.userId + "&after_seq=0&limit=100", null);
                    if (res.isOk()) {
                        JSONObject root = new JSONObject(res.body);
                        org.json.JSONArray arr = root.optJSONArray("messages");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject m = arr.getJSONObject(i);
                                long seq = m.optLong("seq");
                                String fromId = m.optString("from_id");
                                boolean out = !fromId.equals(peer.userId);
                                store.saveMessage(new ChatModel.ChatMsg(
                                        seq, peer.userId, out, m.optString("text"), m.optLong("ts")
                                ), peer.username, false);
                            }
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isUiAlive()) {
                                        return;
                                    }
                                    reloadFromStoreOnly();
                                }
                            });
                        }
                    }
                } catch (Exception ignored) {
                }
            }
        });
    }

    private void sendCurrentInput() {
        if (activePeer == null || !hasCredentials()) {
            return;
        }
        final String text = composeInput.getText().toString().trim();
        if (text.isEmpty()) {
            return;
        }
        composeInput.setText("");
        final ChatModel.Peer peer = activePeer;
        final String url = serverUrl;
        final String key = apiKey;

        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    long seq = ChatClient.sendMessage(url, key, peer.userId, text);
                    long nowSec = System.currentTimeMillis() / 1000L;
                    store.saveMessage(new ChatModel.ChatMsg(seq, peer.userId, true, text, nowSec),
                            peer.username, false);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) {
                                return;
                            }
                            reloadFromStoreOnly();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) {
                                return;
                            }
                            toast("Send failed: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void respondToLink(final ChatModel.LinkReq req, final boolean accept) {
        final String url = serverUrl;
        final String key = apiKey;
        ioExec.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    ChatClient.respondLink(url, key, req.reqId, accept);
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) {
                                return;
                            }
                            toast(accept ? ("Linked @" + req.fromUsername) : "Denied request");
                            syncRemoteState();
                        }
                    });
                } catch (final Exception e) {
                    mainHandler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!isUiAlive()) {
                                return;
                            }
                            toast("Link failed: " + e.getMessage());
                        }
                    });
                }
            }
        });
    }

    private void openLinkSheet() {
        if (!hasCredentials()) {
            openConfigSheet();
            return;
        }
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(makeSheetHeader("LINK USER", p));
        modalSheet.addView(makeSheetDivider(p));

        final EditText input = makeSheetInput("TARGET USERNAME (E.G. laptop-ai)", false, p);
        modalSheet.addView(input);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = BrutalistUi.dp(this, 10);
        row.setLayoutParams(rLp);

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

        Button send = BrutalistUi.actionButton(this, "REQUEST LINK", true, p);
        send.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        send.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String target = input.getText().toString().trim();
                if (target.isEmpty()) {
                    toast("Enter username");
                    return;
                }
                hideModal();
                ioExec.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final JSONObject res = ChatClient.requestLink(serverUrl, apiKey, target);
                            final String status = res.optString("status", "pending");
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isUiAlive()) {
                                        return;
                                    }
                                    toast("Link " + status + " for @" + target);
                                    syncRemoteState();
                                }
                            });
                        } catch (final Exception e) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isUiAlive()) {
                                        return;
                                    }
                                    toast("Link error: " + e.getMessage());
                                }
                            });
                        }
                    }
                });
            }
        });
        row.addView(cancel);
        row.addView(send);
        modalSheet.addView(row);
        showModal();
    }

    private void openConfigSheet() {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(makeSheetHeader("$ CONFIG", p));
        modalSheet.addView(makeSheetDivider(p));

        // Zero dividing lines between config rows
        LinearLayout connRow = makeConfigRow("TRANSPORT", p);
        LinearLayout connBtns = new LinearLayout(this);
        connBtns.setOrientation(LinearLayout.HORIZONTAL);
        String[] modes = {ChatService.MODE_WS, ChatService.MODE_POLL};
        for (final String m : modes) {
            Button b = BrutalistUi.actionButton(this, m, m.equals(connMode), p);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = BrutalistUi.dp(this, 4);
            b.setLayoutParams(lp);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    connMode = m;
                    prefs.edit().putString(ChatService.KEY_CONN_MODE, connMode).apply();
                    if (hasCredentials()) {
                        ChatService.reconnect(MainActivity.this);
                    }
                    openConfigSheet();
                }
            });
            connBtns.addView(b);
        }
        connRow.addView(connBtns);
        modalSheet.addView(connRow);

        LinearLayout notifRow = makeConfigRow("NOTIFS", p);
        Button notifBtn = BrutalistUi.actionButton(this, notifsEnabled ? "ON" : "MUTED", notifsEnabled, p);
        notifBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                notifsEnabled = !notifsEnabled;
                prefs.edit().putBoolean(ChatService.KEY_NOTIFS, notifsEnabled).apply();
                if (notifsEnabled && Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
                }
                openConfigSheet();
            }
        });
        notifRow.addView(notifBtn);
        modalSheet.addView(notifRow);

        LinearLayout invRow = makeConfigRow("INVERT", p);
        Button invBtn = BrutalistUi.actionButton(this, inverted ? "B/W" : "W/B", inverted, p);
        invBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                inverted = !inverted;
                prefs.edit().putBoolean(ChatService.KEY_INVERTED, inverted).apply();
                applyPalette();
                openConfigSheet();
            }
        });
        invRow.addView(invBtn);
        modalSheet.addView(invRow);

        LinearLayout acctRow = makeConfigRow("ACCOUNT", p);
        LinearLayout acctBtns = new LinearLayout(this);
        acctBtns.setOrientation(LinearLayout.HORIZONTAL);
        Button regBtn = BrutalistUi.actionButton(this, "NEW", false, p);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.leftMargin = BrutalistUi.dp(this, 4);
        regBtn.setLayoutParams(rLp);
        regBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openRegisterSheet();
            }
        });
        Button keyBtn = BrutalistUi.actionButton(this, "KEY", false, p);
        LinearLayout.LayoutParams kLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        kLp.leftMargin = BrutalistUi.dp(this, 4);
        keyBtn.setLayoutParams(kLp);
        keyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openPasteKeySheet();
            }
        });
        acctBtns.addView(regBtn);
        acctBtns.addView(keyBtn);
        acctRow.addView(acctBtns);
        modalSheet.addView(acctRow);

        LinearLayout crashRow = makeConfigRow("DIAG", p);
        Button crashBtn = BrutalistUi.actionButton(this, "LAST CRASH", false, p);
        crashBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openCrashSheet();
            }
        });
        crashRow.addView(crashBtn);
        modalSheet.addView(crashRow);

        showModal();
    }

    private void openCrashSheet() {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(makeSheetHeader("LAST CRASH LOG", p));
        modalSheet.addView(makeSheetDivider(p));

        ScrollView sv = new ScrollView(this);
        sv.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 240)));
        TextView logTv = BrutalistUi.monoText(this, CrashLogger.readLast(this), 10f, false, p.fg);
        sv.addView(logTv);
        modalSheet.addView(sv);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = BrutalistUi.dp(this, 10);
        row.setLayoutParams(rLp);

        Button clearBtn = BrutalistUi.actionButton(this, "CLEAR", false, p);
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        cLp.rightMargin = BrutalistUi.dp(this, 6);
        clearBtn.setLayoutParams(cLp);
        clearBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CrashLogger.clear(MainActivity.this);
                openCrashSheet();
            }
        });

        Button closeBtn = BrutalistUi.actionButton(this, "CLOSE", true, p);
        closeBtn.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        row.addView(clearBtn);
        row.addView(closeBtn);
        modalSheet.addView(row);
        showModal();
    }

    private void openRegisterSheet() {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(makeSheetHeader("REGISTER IN APP", p));
        modalSheet.addView(makeSheetDivider(p));

        final EditText urlIn = makeSheetInput("HTTPS://YOUR-SERVER (OR HTTP://...)", false, p);
        if (!serverUrl.isEmpty()) {
            urlIn.setText(serverUrl);
        }
        final EditText userIn = makeSheetInput("WANTED USERNAME", false, p);
        final EditText passIn = makeSheetInput("MASTER PASSWORD (.ENV)", true, p);
        modalSheet.addView(urlIn);
        modalSheet.addView(userIn);
        modalSheet.addView(passIn);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = BrutalistUi.dp(this, 10);
        row.setLayoutParams(rLp);

        Button back = BrutalistUi.actionButton(this, "BACK", false, p);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bLp.rightMargin = BrutalistUi.dp(this, 6);
        back.setLayoutParams(bLp);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openConfigSheet();
            }
        });

        Button create = BrutalistUi.actionButton(this, "CREATE & ENTER", true, p);
        create.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        create.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String url = urlIn.getText().toString().trim();
                final String u = userIn.getText().toString().trim();
                final String m = passIn.getText().toString();
                if (url.isEmpty() || u.isEmpty() || m.isEmpty()) {
                    toast("Fill URL, username, and master password");
                    return;
                }
                ioExec.execute(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            final ChatClient.AccountResult res = ChatClient.registerAccount(url, u, m);
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isUiAlive()) {
                                        return;
                                    }
                                    applyAccountAndStart(url, res.userId, res.username, res.apiKey);
                                    hideModal();
                                    toast("Registered @" + res.username);
                                }
                            });
                        } catch (final Exception e) {
                            mainHandler.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (!isUiAlive()) {
                                        return;
                                    }
                                    toast("Register failed: " + e.getMessage());
                                }
                            });
                        }
                    }
                });
            }
        });
        row.addView(back);
        row.addView(create);
        modalSheet.addView(row);
        showModal();
    }

    private void openPasteKeySheet() {
        modalSheet.removeAllViews();
        BrutalistUi.Palette p = new BrutalistUi.Palette(inverted);
        modalSheet.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 3)));
        modalSheet.addView(makeSheetHeader("USE EXISTING API KEY", p));
        modalSheet.addView(makeSheetDivider(p));

        final EditText urlIn = makeSheetInput("HTTPS://YOUR-SERVER (OR HTTP://...)", false, p);
        if (!serverUrl.isEmpty()) {
            urlIn.setText(serverUrl);
        }
        final EditText userIn = makeSheetInput("YOUR USERNAME (DISPLAY)", false, p);
        if (!myUsername.isEmpty()) {
            userIn.setText(myUsername);
        }
        final EditText keyIn = makeSheetInput("API_KEY (AK_...)", false, p);
        if (!apiKey.isEmpty()) {
            keyIn.setText(apiKey);
        }
        modalSheet.addView(urlIn);
        modalSheet.addView(userIn);
        modalSheet.addView(keyIn);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.topMargin = BrutalistUi.dp(this, 10);
        row.setLayoutParams(rLp);

        Button back = BrutalistUi.actionButton(this, "BACK", false, p);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        bLp.rightMargin = BrutalistUi.dp(this, 6);
        back.setLayoutParams(bLp);
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openConfigSheet();
            }
        });

        Button save = BrutalistUi.actionButton(this, "CONNECT", true, p);
        save.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = urlIn.getText().toString().trim();
                String uname = userIn.getText().toString().trim();
                String key = keyIn.getText().toString().trim();
                if (url.isEmpty() || key.isEmpty()) {
                    toast("Server URL and API key required");
                    return;
                }
                try {
                    ChatModel.parseEndpoint(url);
                } catch (IllegalArgumentException e) {
                    toast(e.getMessage());
                    return;
                }
                applyAccountAndStart(url, "", uname.isEmpty() ? "me" : uname, key);
                hideModal();
                toast("Connecting...");
            }
        });
        row.addView(back);
        row.addView(save);
        modalSheet.addView(row);
        showModal();
    }

    private void applyAccountAndStart(String url, String uid, String uname, String key) {
        serverUrl = url;
        myUserId = uid;
        myUsername = uname;
        apiKey = key;
        activePeer = null;
        store.clearAll();
        prefs.edit()
                .putString(ChatService.KEY_SERVER_URL, serverUrl)
                .putString(ChatService.KEY_USER_ID, myUserId)
                .putString(ChatService.KEY_USERNAME, myUsername)
                .putString(ChatService.KEY_API_KEY, apiKey)
                .apply();
        if (notifsEnabled && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
        }
        updateHeaderChrome();
        reloadFromStoreOnly();
        ChatService.reconnect(this);
        syncRemoteState();
    }

    private LinearLayout makeSheetHeader(String title, BrutalistUi.Palette p) {
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.setPadding(0, 0, 0, BrutalistUi.dp(this, 8));
        TextView tv = BrutalistUi.monoText(this, title, 13f, true, p.fg);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        Button close = BrutalistUi.actionButton(this, "X", false, p);
        close.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                hideModal();
            }
        });
        head.addView(tv);
        head.addView(close);
        return head;
    }

    private View makeSheetDivider(BrutalistUi.Palette p) {
        View div = new View(this);
        div.setBackgroundColor(p.fg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, BrutalistUi.dp(this, 3));
        lp.bottomMargin = BrutalistUi.dp(this, 6);
        div.setLayoutParams(lp);
        return div;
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

    private EditText makeSheetInput(String hint, boolean password, BrutalistUi.Palette p) {
        EditText et = new EditText(this);
        et.setHint(hint);
        et.setSingleLine(true);
        if (password) {
            et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        }
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        et.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        et.setTextColor(p.fg);
        et.setHintTextColor(Color.argb(145, Color.red(p.fg), Color.green(p.fg), Color.blue(p.fg)));
        et.setBackground(BrutalistUi.box(p.bg, p.fg, BrutalistUi.dp(this, 2)));
        et.setPadding(BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 9),
                BrutalistUi.dp(this, 10), BrutalistUi.dp(this, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = BrutalistUi.dp(this, 6);
        et.setLayoutParams(lp);
        return et;
    }

    private boolean copyMessageText(String text) {
        if (text == null || text.isEmpty()) {
            toast("Nothing to copy");
            return false;
        }
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) {
                toast("Copy failed");
                return false;
            }
            cm.setPrimaryClip(ClipData.newPlainText("chat_message", text));
            toast("COPIED");
            return true;
        } catch (Exception e) {
            toast("Copy failed");
            return false;
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}

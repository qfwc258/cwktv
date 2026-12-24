package org.jmwpower.duojuktv;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.audiofx.Equalizer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.content.pm.ActivityInfo;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.LinearInterpolator;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import com.fongmi.vodplus.module.ModulePage;
import com.fongmi.vodplus.module.PageHost;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class KtvPage implements ModulePage {
    private PageHost host;
    private Context ctx;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private LinearLayout mainBox;
    private FrameLayout contentWrap;
    private LinearLayout homeLayout, homeCardsRow, centerCol, shellLayout, leftCol, rightCol;
    private FrameLayout homePlayerHost, homeQueueBox, shellPlayerHost;
    private FrameLayout homePlayerSlot, shellPlayerSlot;
    private LinearLayout homeQueueList;
    private LinearLayout homeQueuePager;
    private TextView homeQueuePageInfo, homeQueuePrev, homeQueueNext;
    private int homeQueuePage = 0;
    private TextView homeTipText;
    private String homeQueueSig = "";
    private LinearLayout keyboardArea, kbGrid;
    private EditText searchInput;
    private boolean suppressSearchWatcher;
    private LinearLayout navBar, categoryList, listBox, pagerRow;
    private ScrollView listScroll;
    private int scrollViewKey = -1, scrollPageKey = -1;
    private String scrollQueryKey = "";
    private int pendingListScrollY = -1;
    private HorizontalScrollView subCategoryScroll;
    private TextView breadcrumbHome, breadcrumbCurrent, btnBack, pageInfo, btnPrev, btnNext, tipText;
    private FrameLayout videoBox, videoDock;
    private TextureView texture;
    private LinearLayout topBar;
    private FrameLayout bottomBar;
    private LinearLayout bottomVolGroup;
    private View searchPill;
    private TextView orderPill, queueBadge, vocalPill, pausePill, statusDot, statusText;
    private VolRingView bottomVolRing;
    private KtvIcons.IconView bottomVolIcon;
    private Bitmap logoBitmap;
    private boolean logoLoaded;
    private Bitmap singerGemBitmap;
    private boolean singerGemLoaded;
    private final List<MovingGradient> movingGradients = new ArrayList<>();
    private ValueAnimator cardGradientAnim;
    private static final Map<String, Bitmap> avatarCache = new HashMap<>();
    private static final ExecutorService avatarPool = Executors.newFixedThreadPool(3);
    private KtvIcons.IconView fsVocalIcon, fsPauseIcon, fsMuteIcon;
    private FrameLayout fsLayer, fsChromeLayer;
    private LinearLayout fsHeader, fsControlsRow, fsProgressRow;
    private TextView fsSongInfo, fsVocalText, fsPauseText, fsMuteText, fsTime, fsMarquee, tuneMuteBtn, tuneVolLabel;
    private LinearLayout fsPauseItem;
    private View lastFocusBeforeFs;
    private String fsMarqueeKey = "";
    private TextView dbDlStatus;
    private boolean dbDownloading;
    private String dbDlMessage = "";
    private SeekBar fsSeekBar;
    private boolean fsChromeVisible;
    private Runnable fsHideTask;
    private Runnable ticker;
    private boolean fullscreen;
    private Overlay overlay;
    private View overlayReturnFocus;
    private View overlayLastFocus;
    private boolean exoFallbackTried;
    private boolean systemFallbackTried;

    private int view = 0;
    private String query = "";
    private String lang = "全部";
    private String searchLang = "全部";
    private String singerGroup = "全部歌手";
    private int page = 0;
    private int wordCount = 3;
    private int guessOffset;
    private String currentCat = "";
    private String currentType = "";
    private final java.util.Deque<int[]> backStack = new java.util.ArrayDeque<>();
    private String savedQuery = "", savedCat = "", savedLang = "全部", savedType = "";
    private final ExecutorService listPool = Executors.newSingleThreadExecutor();
    private int listSeq;
    private boolean destroyed;

    private KtvPlayer player;
    private Equalizer equalizer;
    private static KtvPage activePage;
    private static final java.util.ArrayList<KtvPage> pages = new java.util.ArrayList<>();
    private static void haltOtherPages(KtvPage keep) {
        java.util.ArrayList<KtvPage> copy;
        synchronized (pages) { copy = new java.util.ArrayList<>(pages); }
        for (KtvPage p : copy) if (p != keep) p.killPlayback();
    }
    private boolean startingPlayback;
    private int prepareToken = -1;
    private android.media.AudioManager audioManager;
    private android.media.AudioFocusRequest audioFocusRequest;
    private boolean hasAudioFocus;
    private boolean resumeAfterFocusGain;
    private boolean audioIssueLogged;
    private long lastAudioHealAt;
    private int silentAudioChecks;
    private boolean streamVolumeHealed;
    private int[] currentAudioPlan;
    private int audioTier;
    private int audioTriedMask;
    private boolean audioGivenUp;
    private boolean audioFallbackStarted;
    private int audioSelectRetries;
    private final LinkedHashMap<String, int[]> audioPlanCache = new LinkedHashMap<String, int[]>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, int[]> eldest) { return size() > 24; }
    };
    private Surface videoSurface;
    private boolean prepared;
    private boolean startWhenPrepared;
    private int pendingSeekMs = -1;
    private int audioDelayMs;
    private Runnable autoFsTask;
    private LinearLayout songIntroView;
    private Runnable introHideTask;
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable pendingSearch;
    private int playToken;
    private int failStreak;
    private boolean pageActive = true;
    private boolean resumeOnVisible;
    private int restoreSeekMs;
    private String restoreSongKey = "";
    private long lastStateSaveAt;
    private String lastFailure = "";
    private String currentUrl = "";
    private long lastCompletionAt;
    private long lastCommandAt;
    private Runnable listener;
    private String browseDir = "/storage/emulated/0/Download";
    private boolean immSaved, immActive, origFlagFullscreen, origActionBarShowing, origSupportBarShowing;
    private int origSystemUi, origBarsBehavior = -1, origCutoutMode;
    private int prevOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    private Object supportActionBar;
    private ViewTreeObserver.OnGlobalLayoutListener immGuard;
    private ViewTreeObserver.OnPreDrawListener videoDockSync;
    private long immGuardAt;
    private final List<View> hiddenHostViews = new ArrayList<>();
    private final List<Integer> hiddenHostVis = new ArrayList<>();

    private static final int C_WHITE = 0xFFFFFFFF;
    private static final int C_DIM = 0xFFC1C1C1;
    private static final int C_TEAL = 0xFF27CCA4;
    private static final int C_RED = 0xFFFD3359;
    private static final int C_GOLD = 0xFFFFD56A;
    private static final int C_ITEM = 0x1AF1F1F1;

    private float uiScale = 1f;
    private int dp(int v) { return (int) (v * uiScale * ctx.getResources().getDisplayMetrics().density + 0.5f); }

    private boolean isTvLike() {
        try {
            int mode = ctx.getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_TYPE_MASK;
            if (mode == android.content.res.Configuration.UI_MODE_TYPE_TELEVISION) return true;
        } catch (Throwable ignored) {}
        try {
            android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            float hDp = dm.heightPixels / dm.density;
            float wDp = dm.widthPixels / dm.density;
            // 不少电视盒子把 uiMode 报成普通，大屏低密度同样按电视处理
            return hDp >= 700f && wDp >= 1100f && dm.density <= 1.6f;
        } catch (Throwable ignored) {}
        return false;
    }

    public String title() { return ""; }

    public View createView(PageHost host, Bundle state) {
        this.host = host;
        ctx = host.context();
        android.util.DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        float hDp = dm.heightPixels / dm.density;
        float wDp = dm.widthPixels / dm.density;
        if (isTvLike()) {
            // 电视/大屏盒子：按 960x540dp 基准等比放大，1080p 电视上 UI 不再缩成一团
            uiScale = Math.max(1f, Math.min(2.2f, Math.min(hDp / 540f, wDp / 960f)));
        } else {
            uiScale = Math.max(0.74f, Math.min(1f, Math.min(hDp / 470f, wDp / 920f)));
        }
        pageActive = true;
        resumeOnVisible = false;
        startingPlayback = false;
        startWhenPrepared = false;
        prepared = false;
        pendingSeekMs = -1;
        if (activePage != null && activePage != this) activePage.killPlayback();
        if (player != null) releasePlayer();
        activePage = this;
        Activity act = activityOf(ctx);
        if (act != null) {
            prevOrientation = act.getRequestedOrientation();
            try { act.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE); } catch (Exception ignored) {}
        }
        Core.volume = Core.prefs().getInt("volume", 80);
        Core.muted = Core.prefs().getBoolean("muted", false);
        Core.vocalOriginal = Core.prefs().getBoolean("vocalOriginal", true);
        Core.tone = Core.prefs().getInt("tone", 0);
        audioDelayMs = Core.prefs().getInt("audioDelayMs", 0);
        if (Core.prefs().getBoolean("clearDownloadsOnBoot", false)) Core.clearPrefetchCache();
        synchronized (pages) { if (!pages.contains(this)) pages.add(this); }
        haltOtherPages(this);
        boolean restored = Core.restorePlaybackState();
        long resumePos = restored ? Core.consumeResumePos() : Core.savedPosForCurrent();
        restoreSeekMs = (int) Math.max(0L, Math.min(Integer.MAX_VALUE - 1000L, resumePos));
        restoreSongKey = Core.current == null ? "" : Core.current.number + "|" + Core.current.name;
        Core.startServer();
        root = new FrameLayout(ctx) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent ev) {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    noteUserActivity();
                    if (fullscreen && fsChromeVisible && overlay == null) rescheduleFsHide();
                }
                return super.dispatchTouchEvent(ev);
            }
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) {
                    noteUserActivity();
                    if (handleRemoteKey(event)) return true;
                }
                boolean handled = super.dispatchKeyEvent(event);
                if (overlay != null) guardOverlayFocus(event);
                return handled;
            }
        };
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
            new int[]{0xFF260943, 0xFF10031F, 0xFF080110});
        root.setBackground(bg);
        mainBox = new LinearLayout(ctx);
        mainBox.setOrientation(LinearLayout.VERTICAL);
        root.addView(mainBox, new FrameLayout.LayoutParams(-1, -1));
        buildTopBar();
        contentWrap = new FrameLayout(ctx);
        mainBox.addView(contentWrap, new LinearLayout.LayoutParams(-1, 0, 1f));
        buildHome();
        buildShell();
        buildVideo();
        buildBottomBar();
        buildFullscreen();
        renderContent();
        videoDockSync = () -> { layoutPlayerHosts(); layoutVideoDock(); positionBottomVolume(); return true; };
        root.getViewTreeObserver().addOnPreDrawListener(videoDockSync);

        listener = () -> ui.post(() -> {
            if (!pageActive) {
                lastCommandAt = Core.commandAt;
                return;
            }
            if (Core.commandAt != lastCommandAt) {
                lastCommandAt = Core.commandAt;
                handleCommand(Core.command);
            }
            switchToQueuedIfPublic();
            refreshNow();
            if (view == 6 && overlay == null) renderContent();
        });
        Core.listeners.add(listener);
        ticker = new Runnable() {
            public void run() {
                updateProgress();
                ui.postDelayed(this, 500);
            }
        };
        ui.post(ticker);
        root.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            public void onViewAttachedToWindow(View v) { applyImmersive(); }
            public void onViewDetachedFromWindow(View v) {}
        });
        root.post(this::applyImmersive);
        ui.postDelayed(this::applyImmersive, 300);
        ui.postDelayed(this::applyImmersive, 900);
        if (Core.publicBroadcast && !Core.queue.isEmpty()) playNext();
        else if (Core.current != null) playSong(Core.current);
        else if (!Core.queue.isEmpty() || Core.hasDb()) playNext();
        if (!Core.hasDb()) toast("曲库未就绪：到「设置」点「选择曲库文件」选择歌曲库 db");
        new Thread(Core::enforceStorageReserve, "ktv-cache-clean").start();
        return root;
    }

    /** 遥控器 / 媒体键统一入口：全屏时把焦点锁进播放控制层，隐藏控制条时按键先唤出。 */
    private boolean handleRemoteKey(KeyEvent event) {
        int k = event.getKeyCode();
        if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_HEADSETHOOK
                || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
            handleCommand("pause");
            return true;
        }
        if (k == KeyEvent.KEYCODE_MEDIA_NEXT) { handleCommand("next"); return true; }
        if (k == KeyEvent.KEYCODE_MEDIA_PREVIOUS) { handleCommand("replay"); return true; }
        if (k == KeyEvent.KEYCODE_MEDIA_REWIND) { handleCommand("seekBack"); return true; }
        if (k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD) { handleCommand("seekFwd"); return true; }
        if (k == KeyEvent.KEYCODE_MEDIA_STOP) {
            if (player != null && prepared && isPlayingSafe()) {
                try { player.pause(); } catch (Exception ignored) {}
                Core.playing = false;
                refreshNow();
            }
            return true;
        }
        if (!fullscreen) return false;
        if (k == KeyEvent.KEYCODE_BACK) return false;
        if (k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_MUTE) return false;
        boolean nav = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
            || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
            || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER
            || k == KeyEvent.KEYCODE_NUMPAD_ENTER || k == KeyEvent.KEYCODE_MENU;
        if (!nav) return false;
        if (overlay != null) return false;
        if (!fsChromeVisible) {
            setFsChromeVisible(true);
            return true;
        }
        View f = root == null ? null : root.findFocus();
        if (f == null || fsChromeLayer == null || !isAncestorOf(fsChromeLayer, f)) {
            focusFullscreenControls();
            return true;
        }
        // 正在操作控制条：重置自动隐藏倒计时
        rescheduleFsHide();
        return false;
    }

    private void focusFullscreenControls() {
        if (fsChromeLayer == null) return;
        View cur = root == null ? null : root.findFocus();
        if (cur != null && isAncestorOf(fsChromeLayer, cur)) return;
        View target = fsPauseItem != null ? fsPauseItem : firstFocusable(fsControlsRow);
        if (target != null) target.requestFocus();
    }

    private Activity activityOf(Context c) {
        Context x = c;
        while (x instanceof ContextWrapper) {
            if (x instanceof Activity) return (Activity) x;
            x = ((ContextWrapper) x).getBaseContext();
        }
        if (x instanceof Activity) return (Activity) x;
        if (root != null && root.getContext() instanceof Activity) return (Activity) root.getContext();
        return null;
    }

    public void onVisible() {
        if (destroyed) return;
        applyImmersive();
        haltOtherPages(this);
        activePage = this;
        boolean wasHidden = !pageActive;
        pageActive = true;
        startCardGradients();
        if (switchToQueuedIfPublic()) {
            resumeOnVisible = false;
        } else if (wasHidden && resumeOnVisible) {
            resumeOnVisible = false;
            resumePlayback();
        }
    }

    public void onHidden() {
        boolean wasPlaying = isPlayingSafe() || startingPlayback;
        long pos = positionSafe();
        pageActive = false;
        if (activePage == this) activePage = null;
        pauseCardGradients();
        if (wasPlaying) {
            resumeOnVisible = true;
            if (Core.current != null && pos > 0) {
                restoreSeekMs = (int) Math.min(Integer.MAX_VALUE - 1000L, pos);
                restoreSongKey = Core.current.number + "|" + Core.current.name;
            }
        } else {
            resumeOnVisible = false;
        }
        if (wasPlaying) {
            playToken++;
            prepareToken = -1;
            startingPlayback = false;
            startWhenPrepared = false;
            pendingSeekMs = -1;
            releasePlayer();
        }
        abandonAudioFocus();
        cancelAutoFullscreen();
        hideEndingMarquee();
        if (fsHideTask != null) ui.removeCallbacks(fsHideTask);
        Core.rememberPosition(pos);
        Core.persistPlaybackState();
        restoreImmersive();
    }

    private void resumePlayback() {
        if (destroyed || startingPlayback) return;
        Core.Song s = Core.current;
        if (s == null) {
            if (!Core.queue.isEmpty() || Core.hasDb()) playNext();
            return;
        }
        if (player == null || !prepared) {
            playSong(s);
            return;
        }
        if (!isPlayingSafe()) {
            requestAudioFocus();
            try { player.start(); } catch (Exception ignored) {}
        }
        Core.playing = isPlayingSafe();
        refreshNow();
    }

    private void killPlayback() {
        pageActive = false;
        resumeOnVisible = false;
        startingPlayback = false;
        startWhenPrepared = false;
        pendingSeekMs = -1;
        playToken++;
        prepareToken = -1;
        if (activePage == this) activePage = null;
        if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
        if (fsHideTask != null) ui.removeCallbacks(fsHideTask);
        if (autoFsTask != null) ui.removeCallbacks(autoFsTask);
        if (introHideTask != null) ui.removeCallbacks(introHideTask);
        releasePlayer();
    }

    private void requestAudioFocus() {
        if (ctx == null) return;
        try {
            if (audioManager == null) audioManager = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null || hasAudioFocus) return;
            if (audioFocusRequest == null) {
                android.media.AudioAttributes attrs = new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build();
                audioFocusRequest = new android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(this::onAudioFocusChange)
                    .build();
            }
            int r = audioManager.requestAudioFocus(audioFocusRequest);
            hasAudioFocus = r == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            if (hasAudioFocus) resumeAfterFocusGain = false;
        } catch (Throwable ignored) {}
    }

    private void abandonAudioFocus() {
        resumeAfterFocusGain = false;
        if (audioManager == null || !hasAudioFocus) { hasAudioFocus = false; return; }
        try {
            if (audioFocusRequest != null) audioManager.abandonAudioFocusRequest(audioFocusRequest);
        } catch (Throwable ignored) {}
        hasAudioFocus = false;
    }

    private void onAudioFocusChange(int change) {
        if (destroyed || !pageActive || activePage != this) return;
        if (change == android.media.AudioManager.AUDIOFOCUS_GAIN) {
            applyVolume();
            if (hasAudioFocus && resumeAfterFocusGain && pageActive && prepared && player != null) {
                try { player.start(); } catch (Exception ignored) {}
            }
            resumeAfterFocusGain = false;
            Core.playing = isPlayingSafe();
            refreshNow();
            return;
        }
        if (change == android.media.AudioManager.AUDIOFOCUS_LOSS
            || change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            boolean wasPlaying = isPlayingSafe();
            if (wasPlaying) {
                try { player.pause(); } catch (Exception ignored) {}
            }
            if (change == android.media.AudioManager.AUDIOFOCUS_LOSS) {
                abandonAudioFocus();
            } else {
                resumeAfterFocusGain = wasPlaying && pageActive;
            }
            Core.playing = false;
            refreshNow();
        } else if (change == android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            try { if (player != null) player.setVolume(0.2f, 0.2f); } catch (Exception ignored) {}
        }
    }

    public void destroy() {
        destroyed = true;
        synchronized (pages) { pages.remove(this); }
        listSeq++;
        listPool.shutdownNow();
        pageActive = false;
        if (activePage == this) activePage = null;
        stopCardGradients();
        Core.rememberPosition(positionSafe());
        Core.persistPlaybackState();
        restoreImmersive();
        if (root != null && videoDockSync != null) { try { root.getViewTreeObserver().removeOnPreDrawListener(videoDockSync); } catch (Exception ignored) {} }
        if (listener != null) Core.listeners.remove(listener);
        if (ticker != null) ui.removeCallbacks(ticker);
        if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
        if (fsHideTask != null) ui.removeCallbacks(fsHideTask);
        if (autoFsTask != null) ui.removeCallbacks(autoFsTask);
        if (introHideTask != null) ui.removeCallbacks(introHideTask);
        if (songIntroView != null && root != null) root.removeView(songIntroView);
        if (equalizer != null) { try { equalizer.release(); } catch (Exception ignored) {} equalizer = null; }
        releasePlayer();
        Activity act = activityOf(ctx);
        if (act != null) try { act.setRequestedOrientation(prevOrientation); } catch (Exception ignored) {}
    }

    public boolean onBack() {
        if (fullscreen) { setFullscreen(false); return true; }
        if (overlay != null) { closeOverlay(); return true; }
        if (!backStack.isEmpty()) {
            int[] prev = backStack.pollLast();
            view = prev[0]; page = prev[1];
            query = savedQuery; currentCat = savedCat; lang = savedLang; currentType = savedType;
            if (searchInput != null && !query.equals(searchInput.getText().toString())) setInputText(query);
            renderContent();
            return true;
        }
        if (view != 0) { goHome(); return true; }
        restoreImmersive();
        return false;
    }

    private void go(int target) {
        if (overlay != null) closeOverlay();
        if (target == 14) { showGuessOverlay(); return; }
        if (target == view) { renderContent(); return; }
        backStack.addLast(new int[]{view, page});
        savedQuery = query; savedCat = currentCat; savedLang = lang; savedType = currentType;
        view = target; page = 0;
        if (searchInput != null && !query.equals(searchInput.getText().toString())) setInputText(query);
        renderContent();
    }

    private void goHome() {
        if (overlay != null) closeOverlay();
        backStack.clear();
        view = 0; page = 0; currentType = "";
        renderContent();
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    private GradientDrawable round(int color, int radius, int strokeW, int strokeColor) {
        GradientDrawable g = round(color, radius);
        if (strokeW > 0) g.setStroke(dp(strokeW), strokeColor);
        return g;
    }

    private GradientDrawable lr(int a, int b, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{a, b});
        g.setCornerRadius(dp(radius));
        return g;
    }

    private GradientDrawable tl(int a, int b, int radius) {
        GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{a, b});
        g.setCornerRadius(dp(radius));
        return g;
    }

    private GradientDrawable focusFill(int radius) {
        GradientDrawable g = lr(0xFFD02772, 0xFFEE9C38, radius);
        g.setStroke(dp(1), 0xCCFFFFFF);
        return g;
    }

    private TextView tv(String s, int size, int color, boolean bold) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, size * uiScale);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setIncludeFontPadding(false);
        return t;
    }

    private void focusStyle(final View v, final Drawable normal, final GradientDrawable focused, final int normalText, final int focusText) {
        v.setFocusable(true);
        v.setBackground(normal);
        if (v instanceof TextView && normalText != 0) ((TextView) v).setTextColor(normalText);
        v.setOnFocusChangeListener((view, f) -> {
            view.setBackground(f ? focused : normal);
            if (view instanceof TextView && focusText != 0) ((TextView) view).setTextColor(f ? focusText : normalText);
            view.animate().scaleX(f ? 1.035f : 1f).scaleY(f ? 1.035f : 1f).setDuration(90).start();
        });
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) view.animate().scaleX(0.96f).scaleY(0.96f).setDuration(70).start();
            else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                view.animate().scaleX(view.isFocused() ? 1.035f : 1f).scaleY(view.isFocused() ? 1.035f : 1f).setDuration(90).start();
            return false;
        });
    }

    private GradientDrawable movingGradient(int a, int b, int radius, float offset) {
        GradientDrawable g = tl(a, b, radius);
        MovingGradient mg = new MovingGradient(g, a, b, offset);
        movingGradients.add(mg);
        mg.apply(0f);
        return g;
    }

    private void startCardGradients() {
        if (movingGradients.isEmpty()) return;
        if (cardGradientAnim == null) {
            cardGradientAnim = ValueAnimator.ofFloat(0f, 1f);
            cardGradientAnim.setDuration(9000L);
            cardGradientAnim.setRepeatCount(ValueAnimator.INFINITE);
            cardGradientAnim.setRepeatMode(ValueAnimator.RESTART);
            cardGradientAnim.setInterpolator(new LinearInterpolator());
            cardGradientAnim.addUpdateListener(anim -> {
                float t = (Float) anim.getAnimatedValue();
                for (MovingGradient m : movingGradients) m.apply(t);
            });
        }
        if (!cardGradientAnim.isStarted()) cardGradientAnim.start();
        else if (cardGradientAnim.isPaused()) cardGradientAnim.resume();
    }

    private void pauseCardGradients() {
        if (cardGradientAnim != null && cardGradientAnim.isStarted() && !cardGradientAnim.isPaused()) cardGradientAnim.pause();
    }

    private void stopCardGradients() {
        if (cardGradientAnim != null) { cardGradientAnim.cancel(); cardGradientAnim = null; }
        movingGradients.clear();
    }

    private static final class MovingGradient {
        final GradientDrawable drawable;
        final int a, b;
        final float offset;

        MovingGradient(GradientDrawable drawable, int a, int b, float offset) {
            this.drawable = drawable;
            this.a = a;
            this.b = b;
            this.offset = offset;
        }

        void apply(float t) {
            double ang = (t + offset) * Math.PI * 2;
            float s1 = (float) Math.sin(ang);
            float c1 = (float) Math.cos(ang);
            float s2 = (float) Math.sin(ang * 2 + 1.1);
            float c2 = (float) Math.cos(ang * 2 + 1.1);
            int ca = shiftHue(a, s1 * 26f, 1f + s1 * 0.12f);
            int cb = shiftHue(b, -s1 * 22f + c1 * 14f, 1f + c1 * 0.12f);
            int mid = shiftHue(blend(ca, cb, 0.5f + s2 * 0.18f), c2 * 20f, 1f + s2 * 0.10f);
            drawable.setColors(new int[]{ca, mid, cb});
        }

        private static int shiftHue(int color, float dh, float vFactor) {
            float[] hsv = new float[3];
            Color.colorToHSV(color, hsv);
            hsv[0] = (hsv[0] + dh + 360f) % 360f;
            hsv[1] = Math.max(0f, Math.min(1f, hsv[1]));
            hsv[2] = Math.max(0f, Math.min(1f, hsv[2] * vFactor));
            return Color.HSVToColor(Color.alpha(color), hsv);
        }

        private static int blend(int x, int y, float f) {
            float t = Math.max(0f, Math.min(1f, f));
            int ar = Color.alpha(x), ag = Color.red(x), ab = Color.blue(x), ax = Color.green(x);
            int br = Color.alpha(y), bg = Color.red(y), bb = Color.blue(y), bx = Color.green(y);
            return Color.argb(
                Math.round(ar + (br - ar) * t),
                Math.round(ag + (bg - ag) * t),
                Math.round(ax + (bx - ax) * t),
                Math.round(ab + (bb - ab) * t));
        }
    }

    private KtvIcons.IconView iconView(String key, int color, int sizeDp) {
        return new KtvIcons.IconView(ctx, key, color, dp(sizeDp));
    }

    private void setLeadingIcon(TextView v, String key) {
        setLeadingIcon(v, key, C_WHITE, 15);
    }

    private void setLeadingIcon(TextView v, String key, int color, int sizeDp) {
        v.setCompoundDrawablesWithIntrinsicBounds(KtvIcons.drawable(key, color, dp(sizeDp)), null, null, null);
        v.setCompoundDrawablePadding(dp(5));
    }

    private FrameLayout iconButton(String key, int wDp, int hDp, int iconDp, String tag, Runnable r) {
        FrameLayout f = new FrameLayout(ctx);
        f.setTag(tag);
        focusStyle(f, round(0x22FFFFFF, 14, 1, 0x33FFFFFF), focusFill(14), 0, 0);
        f.addView(iconView(key, C_WHITE, iconDp), new FrameLayout.LayoutParams(dp(iconDp), dp(iconDp), Gravity.CENTER));
        f.setOnClickListener(v -> r.run());
        return f;
    }

    private TextView pill(String icon, String s, Runnable r) {
        TextView b = tv(s, 12, C_WHITE, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), 0, dp(12), 0);
        if (icon != null) setLeadingIcon(b, icon);
        b.setTag(s);
        focusStyle(b, round(0x36FFFFFF, 16, 1, 0x18FFFFFF), focusFill(16), C_WHITE, C_WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private TextView pill(String s, Runnable r) {
        return pill(null, s, r);
    }

    private TextView glassPill(String icon, String s, Runnable r) {
        TextView b = tv(s, 14, C_WHITE, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), 0, dp(16), 0);
        if (icon != null) setLeadingIcon(b, icon, C_WHITE, 17);
        b.setTag(s);
        focusStyle(b, round(0x22FFFFFF, 20, 1, 0x55FFFFFF), focusFill(20), C_WHITE, C_WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private TextView chip(String s, boolean active, Runnable r) {
        TextView b = tv(s, 13, C_WHITE, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setTag(s);
        GradientDrawable normal = active ? round(0x5527CCA4, 14, 1, 0xFF27CCA4) : round(0x22FFFFFF, 14, 1, 0x33FFFFFF);
        focusStyle(b, normal, focusFill(14), C_WHITE, C_WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private LinearLayout.LayoutParams lpw(int w, int h, int marginStart) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, dp(h));
        lp.setMargins(dp(marginStart), 0, 0, 0);
        return lp;
    }

    private void addRow(LinearLayout parent, int topMargin, View... views) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (View v : views) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
            lp.setMargins(0, 0, dp(8), 0);
            row.addView(v, lp);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.setMargins(0, dp(topMargin), 0, 0);
        parent.addView(row, rlp);
    }

    private Bitmap logoBitmap() {
        if (logoLoaded) return logoBitmap;
        logoLoaded = true;
        try {
            File dir = Core.env == null ? null : Core.env.assetsDirectory();
            if (dir != null) {
                File[] fs = {new File(dir, "ktv-logo.png"), new File(dir, "assets/ktv-logo.png")};
                for (File f : fs) {
                    if (!f.isFile()) continue;
                    logoBitmap = BitmapFactory.decodeFile(f.getAbsolutePath());
                    if (logoBitmap != null) return logoBitmap;
                }
            }
            File archive = Core.env == null ? null : Core.env.archive();
            if (archive != null && archive.isFile()) {
                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(archive)) {
                    java.util.zip.ZipEntry e = zf.getEntry("assets/ktv-logo.png");
                    if (e == null) e = zf.getEntry("ktv-logo.png");
                    if (e != null) try (java.io.InputStream in = zf.getInputStream(e)) {
                        logoBitmap = BitmapFactory.decodeStream(in);
                    }
                }
            }
        } catch (Throwable ignored) {}
        return logoBitmap;
    }

    private Bitmap singerPhoto() {
        if (singerGemLoaded) return singerGemBitmap;
        singerGemLoaded = true;
        try {
            byte[] data = readAsset("singer-gem.png");
            if (data == null || data.length == 0) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            int sample = 1;
            while (maxDim > 0 && maxDim / sample > 720) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            singerGemBitmap = BitmapFactory.decodeByteArray(data, 0, data.length, opt);
        } catch (Throwable ignored) {}
        return singerGemBitmap;
    }

    private byte[] readAsset(String rel) {
        try {
            File dir = Core.env == null ? null : Core.env.assetsDirectory();
            if (dir != null) {
                File[] fs = {new File(dir, rel), new File(dir, "assets/" + rel)};
                for (File f : fs) {
                    if (!f.isFile()) continue;
                    try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        return bos.toByteArray();
                    }
                }
            }
            File archive = Core.env == null ? null : Core.env.archive();
            if (archive != null && archive.isFile()) {
                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(archive)) {
                    java.util.zip.ZipEntry e = zf.getEntry("assets/" + rel);
                    if (e == null) e = zf.getEntry(rel);
                    if (e != null) try (java.io.InputStream in = zf.getInputStream(e)) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        return bos.toByteArray();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static Bitmap decodeAvatarBytes(byte[] data) {
        if (data == null || data.length == 0) return null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(data, 0, data.length, bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(data, 0, data.length, opt);
        } catch (Throwable e) { return null; }
    }

    private static Bitmap decodeAvatarFile(File f) {
        try {
            if (f == null || !f.isFile() || f.length() <= 0) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / sample > 256 || bounds.outHeight / sample > 256) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opt);
        } catch (Throwable e) { return null; }
    }

    private Bitmap decodeAvatar(String src) {
        try {
            if (src.startsWith("http://") || src.startsWith("https://")) {
                File dir = new File(ctx.getCacheDir(), "singer_avatars");
                if (!dir.isDirectory()) dir.mkdirs();
                File cache = new File(dir, Integer.toHexString(src.hashCode()) + ".img");
                Bitmap cached = decodeAvatarFile(cache);
                if (cached != null) return cached;
                java.net.HttpURLConnection conn = (java.net.HttpURLConnection) new java.net.URL(src).openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(8000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "duojuktv");
                try {
                    if (conn.getResponseCode() / 100 != 2) return null;
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    try (java.io.InputStream in = conn.getInputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0 && bos.size() < 4 * 1024 * 1024) bos.write(buf, 0, n);
                    }
                    byte[] data = bos.toByteArray();
                    if (data.length == 0) return null;
                    try (java.io.FileOutputStream fo = new java.io.FileOutputStream(cache)) { fo.write(data); }
                    return decodeAvatarBytes(data);
                } finally {
                    conn.disconnect();
                }
            }
            String p = src.startsWith("file://") ? src.substring(7) : src;
            if (p.startsWith("/")) return decodeAvatarFile(new File(p));
        } catch (Throwable ignored) {}
        return null;
    }

    private void bindSingerAvatar(final String name, FrameLayout box) {
        final ImageView iv = new ImageView(ctx);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        Bitmap logo = logoBitmap();
        if (logo != null) iv.setImageBitmap(logo);
        final String src = Core.singerImage(name);
        if (src == null || src.isEmpty()) return;
        iv.setTag("avatar:" + src);
        Bitmap cached;
        synchronized (avatarCache) { cached = avatarCache.get(src); }
        if (cached != null) { iv.setImageBitmap(cached); return; }
        avatarPool.execute(() -> {
            Bitmap bm;
            synchronized (avatarCache) { bm = avatarCache.get(src); }
            if (bm == null) {
                bm = decodeAvatar(src);
                if (bm != null) synchronized (avatarCache) { avatarCache.put(src, bm); }
            }
            final Bitmap ready = bm;
            if (ready == null) return;
            ui.post(() -> {
                if (("avatar:" + src).equals(iv.getTag())) {
                    iv.setImageBitmap(ready);
                    iv.setBackgroundColor(0xFF2A1247);
                }
            });
        });
    }

    private View logoView(int sizeDp, int radiusDp) {
        FrameLayout box = new FrameLayout(ctx);
        box.setBackground(round(0x1AFFFFFF, radiusDp, 1, 0x55FFFFFF));
        box.setClipToOutline(true);
        Bitmap bm = logoBitmap();
        if (bm != null) {
            ImageView iv = new ImageView(ctx);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            iv.setImageBitmap(bm);
            box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        } else {
            box.setBackground(tl(0xFFFFF2AA, 0xFFFFBA44, radiusDp));
            box.addView(iconView("LOGO", 0xFF6A2383, Math.max(16, sizeDp - 12)), new FrameLayout.LayoutParams(dp(sizeDp - 12), dp(sizeDp - 12), Gravity.CENTER));
        }
        return box;
    }

    private void buildTopBar() {
        topBar = new LinearLayout(ctx);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(22), 0, dp(14), 0);
        GradientDrawable tbg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x180F0628, 0x000F0628});
        topBar.setBackground(tbg);
        topBar.addView(logoView(36, 11), new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView brand = tv("多聚K歌", 20, C_WHITE, true);
        brand.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC));
        brand.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -1);
        blp.setMargins(dp(8), 0, 0, 0);
        topBar.addView(brand, blp);
        TextView slogan = tv("嗨，有空多聚聚", 10, 0xCCFFFFFF, false);
        slogan.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -1);
        slp.setMargins(dp(24), dp(2), 0, 0);
        topBar.addView(slogan, slp);
        FrameLayout search = new FrameLayout(ctx);
        search.setTag("搜索");
        search.setFocusable(true);
        search.setOnClickListener(v -> { query = ""; go(1); });
        final GradientDrawable searchNormal = round(0x36FFFFFF, 16, 1, 0x18FFFFFF);
        final GradientDrawable searchFocus = focusFill(16);
        StateListDrawable searchBg = new StateListDrawable();
        searchBg.addState(new int[]{android.R.attr.state_focused}, searchFocus);
        searchBg.addState(new int[]{}, searchNormal);
        search.setBackground(searchBg);
        search.setOnFocusChangeListener((v, f) -> {
            v.setBackground(f ? searchFocus : searchNormal);
            v.animate().scaleX(f ? 1.035f : 1f).scaleY(f ? 1.035f : 1f).setDuration(90).start();
        });
        KtvIcons.IconView searchIcon = iconView("SEARCH", C_WHITE, 15);
        FrameLayout.LayoutParams silp = new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.START | Gravity.CENTER_VERTICAL);
        silp.setMargins(dp(15), 0, 0, 0);
        search.addView(searchIcon, silp);
        TextView searchText = tv("搜  索", 12, C_WHITE, false);
        searchText.setGravity(Gravity.CENTER);
        searchText.setLetterSpacing(0.25f);
        search.addView(searchText, new FrameLayout.LayoutParams(-1, -1));
        searchPill = search;
        View spacer = new View(ctx);
        topBar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        topBar.addView(search, lpw(dp(148), 32, 0));

        LinearLayout order = new LinearLayout(ctx);
        order.setOrientation(LinearLayout.HORIZONTAL);
        order.setGravity(Gravity.CENTER_VERTICAL);
        order.setPadding(dp(12), 0, dp(8), 0);
        order.setTag("已点");
        focusStyle(order, round(0xFFFD3359, 16, 1, 0xFFFF7080), focusFill(16), 0, 0);
        order.addView(iconView("MIC", C_WHITE, 15), new LinearLayout.LayoutParams(dp(15), dp(18)));
        TextView orderLabel = tv("已点", 12, C_WHITE, false);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, -2);
        olp.setMargins(dp(5), 0, 0, 0);
        order.addView(orderLabel, olp);
        queueBadge = tv("0", 11, C_RED, true);
        queueBadge.setGravity(Gravity.CENTER);
        queueBadge.setBackground(round(C_WHITE, 999, 1, 0xFFFF7080));
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(dp(20), dp(20));
        qlp.setMargins(dp(5), 0, 0, 0);
        order.addView(queueBadge, qlp);
        order.setOnClickListener(v -> go(6));
        topBar.addView(order, lpw(-2, 32, 8));

        vocalPill = pill("ORIGIN", "原唱", () -> handleCommand("vocal"));
        topBar.addView(vocalPill, lpw(-2, 32, 6));
        topBar.addView(pill("NEXT", "切歌", () -> handleCommand("next")), lpw(-2, 32, 6));
        pausePill = pill("PLAY", "播放", () -> handleCommand("pause"));
        topBar.addView(pausePill, lpw(-2, 32, 6));
        topBar.addView(pill("REPLAY", "重唱", () -> handleCommand("replay")), lpw(-2, 32, 6));
        statusDot = tv("●", 11, C_TEAL, false);
        statusDot.setGravity(Gravity.CENTER);
        statusDot.setPadding(dp(8), 0, dp(2), 0);
        topBar.addView(statusDot, new LinearLayout.LayoutParams(-2, -1));
        mainBox.addView(topBar, new LinearLayout.LayoutParams(-1, dp(52)));
    }

    private void buildBottomBar() {
        bottomBar = new FrameLayout(ctx);
        bottomBar.setPadding(dp(18), 0, dp(18), 0);
        GradientDrawable bbg = new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0x500F0628, 0x000F0628});
        bottomBar.setBackground(bbg);
        bottomVolGroup = new LinearLayout(ctx);
        bottomVolGroup.setOrientation(LinearLayout.HORIZONTAL);
        bottomVolGroup.setGravity(Gravity.CENTER_VERTICAL);
        bottomVolGroup.addView(bottomVolButton("MINUS", "volDown", () -> adjustVolume(-10)), bottomVolLp());
        FrameLayout muteBtn = new FrameLayout(ctx);
        muteBtn.setTag("volMute");
        focusStyle(muteBtn, round(0x00000000, 999), focusFill(999), 0, 0);
        bottomVolRing = new VolRingView(ctx);
        muteBtn.addView(bottomVolRing, new FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER));
        bottomVolIcon = iconView("MUTE", C_WHITE, 22);
        muteBtn.addView(bottomVolIcon, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
        muteBtn.setOnClickListener(v -> handleCommand("mute"));
        bottomVolGroup.addView(muteBtn, bottomVolLp());
        bottomVolGroup.addView(bottomVolButton("PLUS", "volUp", () -> adjustVolume(10)), bottomVolLp());
        bottomBar.addView(bottomVolGroup, new FrameLayout.LayoutParams(-2, -1, Gravity.START | Gravity.CENTER_VERTICAL));
        LinearLayout rightRow = new LinearLayout(ctx);
        rightRow.setOrientation(LinearLayout.HORIZONTAL);
        rightRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView miniQr = new ImageView(ctx);
        miniQr.setImageBitmap(Core.qrBitmap("http://" + Core.lanIp() + ":" + Core.PORT + "/", 160));
        miniQr.setScaleType(ImageView.ScaleType.FIT_XY);
        miniQr.setBackground(round(C_WHITE, 5));
        miniQr.setPadding(dp(2), dp(2), dp(2), dp(2));
        miniQr.setTag("miniQr");
        miniQr.setOnClickListener(v -> showQrOverlay());
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(dp(34), dp(34));
        qrlp.setMargins(0, 0, dp(7), 0);
        rightRow.addView(miniQr, qrlp);
        TextView mobile = glassPill("QR", "扫码点歌", () -> showQrOverlay());
        rightRow.addView(mobile, lpw(-2, 38, 0));
        rightRow.addView(glassPill("SETTINGS", "设置", () -> go(7)), lpw(-2, 38, 8));
        rightRow.addView(glassPill("EXIT", "退出", () -> confirmOverlay("退出多聚K歌？", () -> {
            restoreImmersive();
            Activity act = activityOf(ctx);
            if (act != null) act.onBackPressed();
        })), lpw(-2, 38, 8));
        bottomBar.addView(rightRow, new FrameLayout.LayoutParams(-2, -1, Gravity.END | Gravity.CENTER_VERTICAL));
        mainBox.addView(bottomBar, new LinearLayout.LayoutParams(-1, dp(50)));
        bottomBar.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> positionBottomVolume());
    }

    private void positionBottomVolume() {
        if (bottomBar == null || bottomVolGroup == null || homeCardsRow == null || homeCardsRow.getChildCount() < 3) return;
        if (bottomBar.getVisibility() != View.VISIBLE || bottomBar.getWidth() <= 0 || bottomVolGroup.getWidth() <= 0) return;
        View first = homeCardsRow.getChildAt(0);
        View last = homeCardsRow.getChildAt(homeCardsRow.getChildCount() - 1);
        if (first.getWidth() <= 0 || last.getWidth() <= 0) return;
        int[] a = new int[2], b = new int[2], c = new int[2];
        first.getLocationInWindow(a);
        last.getLocationInWindow(b);
        bottomBar.getLocationInWindow(c);
        float center = (a[0] + b[0] + last.getWidth()) / 2f;
        int margin = Math.round(center - bottomVolGroup.getWidth() / 2f - c[0] - bottomBar.getPaddingLeft());
        int max = Math.max(0, bottomBar.getWidth() - bottomBar.getPaddingLeft() - bottomBar.getPaddingRight() - bottomVolGroup.getWidth());
        margin = Math.max(0, Math.min(max, margin));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) bottomVolGroup.getLayoutParams();
        if (lp.leftMargin != margin) { lp.leftMargin = margin; bottomVolGroup.setLayoutParams(lp); }
    }

    private LinearLayout.LayoutParams bottomVolLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
        lp.setMargins(dp(7), 0, dp(7), 0);
        return lp;
    }

    private FrameLayout bottomVolButton(String icon, String tag, Runnable r) {
        FrameLayout f = new FrameLayout(ctx);
        f.setTag(tag);
        focusStyle(f, round(0x00000000, 999, 1, 0xD9FFFFFF), focusFill(999), 0, 0);
        f.addView(iconView(icon, C_WHITE, 15), new FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER));
        f.setOnClickListener(v -> r.run());
        return f;
    }

    private FrameLayout homeRowAct(String icon, int color, String tag, Runnable r) {
        FrameLayout f = new FrameLayout(ctx);
        f.setTag(tag);
        focusStyle(f, round(0x22FFFFFF, 8, 1, 0x2EFFFFFF), focusFill(8), 0, 0);
        f.addView(iconView(icon, color, 14), new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
        f.setOnClickListener(v -> r.run());
        return f;
    }

    private LinearLayout.LayoutParams homeRowActLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(26), dp(26));
        lp.setMargins(dp(3), 0, 0, 0);
        return lp;
    }

    private void renderHomeQueue() {
        if (homeQueueList == null) return;
        List<Core.Song> items = new ArrayList<>();
        Core.Song cur;
        synchronized (Core.class) {
            cur = Core.current;
            if (cur != null) items.add(cur);
            items.addAll(Core.queue);
        }
        String sigStr = homeQueuePage + "|";
        for (int i = 0; i < items.size(); i++) {
            Core.Song s = items.get(i);
            sigStr += s.number + "|" + s.name + "|" + (i == 0 && cur != null ? '1' : '0') + (Core.isFav(s) ? "F" : "-") + ";";
        }
        if (homeQueueSig != null && sigStr.equals(homeQueueSig)) return;
        homeQueueSig = sigStr;
        Object keep = null;
        View f = root == null ? null : root.findFocus();
        if (f != null && f.getTag() instanceof String && ((String) f.getTag()).startsWith("homeq:")) keep = f.getTag();
        homeQueueList.removeAllViews();
        if (homeQueuePager != null) homeQueuePager.setVisibility(View.GONE);
        if (items.isEmpty()) {
            LinearLayout emptyBox = new LinearLayout(ctx);
            emptyBox.setOrientation(LinearLayout.VERTICAL);
            emptyBox.setGravity(Gravity.CENTER_HORIZONTAL);
            emptyBox.setPadding(0, dp(130), 0, 0);
            emptyBox.addView(iconView("ORDER", 0x66FFFFFF, 44), new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView e1 = tv("暂无已点歌曲", 14, 0xCCFFFFFF, true);
            e1.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams e1lp = new LinearLayout.LayoutParams(-2, -2);
            e1lp.setMargins(0, dp(12), 0, 0);
            emptyBox.addView(e1, e1lp);
            TextView e2 = tv("点歌后会显示在这里", 11, 0x99FFFFFF, false);
            e2.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams e2lp = new LinearLayout.LayoutParams(-2, -2);
            e2lp.setMargins(0, dp(6), 0, 0);
            emptyBox.addView(e2, e2lp);
            homeQueueList.addView(emptyBox, new LinearLayout.LayoutParams(-1, -2));
            return;
        }
        int total = items.size();
        int pageSize = total <= 8 ? 8 : 7;
        int pages = (total + pageSize - 1) / pageSize;
        if (homeQueuePage >= pages) homeQueuePage = pages - 1;
        if (homeQueuePage < 0) homeQueuePage = 0;
        int start = homeQueuePage * pageSize;
        int end = Math.min(total, start + pageSize);
        for (int i = start; i < end; i++) {
            final Core.Song s = items.get(i);
            boolean playing = i == 0 && cur != null;
            final int idx = i;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(46));
            row.setPadding(dp(8), dp(4), dp(8), dp(4));
            row.setTag("homeq:" + i);
            focusStyle(row, round(0x1AFFFFFF, 8), focusFill(8), 0, 0);
            row.setOnClickListener(v -> go(6));
            if (playing) {
                row.addView(iconView("PLAYING", C_GOLD, 15), new LinearLayout.LayoutParams(dp(26), dp(20)));
            } else {
                TextView num = tv(String.valueOf(cur != null ? idx : idx + 1), 13, 0xB3FFFFFF, true);
                num.setGravity(Gravity.CENTER);
                row.addView(num, new LinearLayout.LayoutParams(dp(26), dp(20)));
            }
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams txlp = new LinearLayout.LayoutParams(0, -2, 1f);
            txlp.setMargins(dp(6), 0, 0, 0);
            row.addView(texts, txlp);
            TextView name = tv(s.name, 14, playing ? C_GOLD : C_WHITE, true);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(name, new LinearLayout.LayoutParams(-1, -2));
            TextView singer = tv(s.singer == null ? "" : s.singer, 11, 0xB3FFFFFF, false);
            singer.setSingleLine(true);
            singer.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams sglp = new LinearLayout.LayoutParams(-1, -2);
            sglp.setMargins(0, dp(2), 0, 0);
            texts.addView(singer, sglp);
            final int qidx = cur != null ? idx - 1 : idx;
            final boolean fav = Core.isFav(s);
            row.addView(homeRowAct(fav ? "FAV_ON" : "FAV", fav ? 0xFFFF7BAE : 0xD9FFFFFF, "homeq:fav:" + i, () -> {
                Core.toggleFav(s);
                toast(Core.isFav(s) ? "已收藏：" + s.name : "已取消收藏：" + s.name);
                refreshNow();
            }), homeRowActLp());
            if (!playing) {
                row.addView(homeRowAct("TOP", 0xE6FFFFFF, "homeq:top:" + i, () -> {
                    if (qidx <= 0) { toast("已是下一首：" + s.name); return; }
                    moveQueueToNext(qidx);
                    toast("已置顶为下一首：" + s.name);
                }), homeRowActLp());
                row.addView(homeRowAct("DELETE", 0xFFFF9AAA, "homeq:del:" + i, () -> {
                    removeQueueAt(qidx);
                    toast("已删除：" + s.name);
                }), homeRowActLp());
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
            rlp.setMargins(0, 0, 0, dp(2));
            homeQueueList.addView(row, rlp);
        }
        if (homeQueuePager != null) {
            if (pages > 1) {
                homeQueuePager.setVisibility(View.VISIBLE);
                homeQueuePageInfo.setText("第 " + (homeQueuePage + 1) + " 页 / 共 " + pages + " 页");
            } else {
                homeQueuePager.setVisibility(View.GONE);
            }
        }
        if (keep != null) {
            View v = findByTag(homeQueueList, keep);
            if (v != null && v.isShown()) v.requestFocus();
        }
    }

    private LinearLayout makeCard(boolean tall, String icon, String title, String sub, int a, int b, Runnable r, String tag) {
        LinearLayout c = new LinearLayout(ctx);
        c.setOrientation(tall ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        c.setGravity(tall ? (Gravity.START | Gravity.TOP) : Gravity.CENTER_VERTICAL);
        c.setPadding(dp(11), dp(7), dp(10), dp(7));
        c.setTag(tag);
        focusStyle(c, tl(a, b, 10), focusFill(10), 0, 0);
        c.setOnClickListener(v -> r.run());
        KtvIcons.IconView ic = icon == null ? null : iconView(icon, 0xE6FFFFFF, tall ? 22 : 21);
        TextView t = tv(title, tall ? 15 : 14, C_WHITE, true);
        t.setSingleLine(true);
        if (tall) {
            if (ic != null) c.addView(ic, new LinearLayout.LayoutParams(dp(22), dp(22)));
            View sp = new View(ctx);
            c.addView(sp, new LinearLayout.LayoutParams(1, 0, 1f));
            c.addView(t, new LinearLayout.LayoutParams(-1, -2));
            TextView s = tv(sub, 10, 0xD9FFFFFF, false);
            s.setSingleLine(true);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, -2);
            slp.setMargins(0, dp(2), 0, 0);
            c.addView(s, slp);
        } else {
            c.addView(ic, new LinearLayout.LayoutParams(dp(21), dp(21)));
            LinearLayout texts = new LinearLayout(ctx);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.setMargins(dp(6), 0, 0, 0);
            c.addView(texts, tlp);
            texts.addView(t);
            TextView s = tv(sub, 10, 0xD9FFFFFF, false);
            s.setSingleLine(true);
            texts.addView(s);
        }
        return c;
    }

    private void buildHome() {
        homeLayout = new LinearLayout(ctx);
        homeLayout.setOrientation(LinearLayout.HORIZONTAL);
        homeLayout.setPadding(dp(16), dp(4), dp(16), dp(6));
        contentWrap.addView(homeLayout, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout left = new LinearLayout(ctx);
        left.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, -1, 0.47f);
        llp.setMargins(0, 0, dp(10), 0);
        homeLayout.addView(left, llp);
        homeTipText = tv("当前：未播放    下一首：无", 12, 0xFFE0E0FF, false);
        homeTipText.setSingleLine(true);
        homeTipText.setGravity(Gravity.CENTER_VERTICAL);
        homeTipText.setPadding(dp(8), 0, dp(8), 0);
        homeTipText.setEllipsize(android.text.TextUtils.TruncateAt.END);
        left.addView(homeTipText, new LinearLayout.LayoutParams(-1, dp(27)));
        homePlayerSlot = new FrameLayout(ctx);
        LinearLayout.LayoutParams hpl = new LinearLayout.LayoutParams(-1, 0, 1f);
        hpl.setMargins(0, dp(6), 0, 0);
        left.addView(homePlayerSlot, hpl);
        homePlayerHost = new FrameLayout(ctx);
        homePlayerSlot.addView(homePlayerHost, new FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        homeCardsRow = new LinearLayout(ctx);
        homeCardsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams hcr = new LinearLayout.LayoutParams(-1, dp(56));
        hcr.setMargins(0, dp(8), 0, 0);
        left.addView(homeCardsRow, hcr);
        addHomeRowCard("常唱", "SYNC", 0xFF25E08C, 0xFF0E9C7A, 8, 0);
        addHomeRowCard("收藏", "FAV", 0xFFB06CFF, 0xFF6A48FF, 5, 1);
        addHomeRowCard("分类", "GRID", 0xFF4DB8FF, 0xFF3E6BFF, 3, 2);

        centerCol = new LinearLayout(ctx);
        centerCol.setOrientation(LinearLayout.VERTICAL);
        centerCol.setClipChildren(false);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 0.21f);
        clp.setMargins(0, 0, dp(10), 0);
        homeLayout.addView(centerCol, clp);
        addTallCard("RANK", "排行榜", "按热度点唱", 0xFF4A7BFF, 0xFF6A3DFF, 0.10f, 1f, () -> go(2), "card:排行榜");
        addTallCard("SONG", "歌名", "首字母点歌", 0xFF3D7BFF, 0xFFCB5BAE, 0.42f, 1f, () -> { query = ""; if (searchInput != null) setInputText(""); go(1); }, "card:歌名");
        addTallCard("SINGER", "歌星", "按歌手点歌", 0xFFFFF6F9, 0xFFF6BFD4, 0.74f, 2f, () -> go(4), "card:歌星");

        homeQueueBox = new FrameLayout(ctx);
        homeQueueBox.setTag("homeq");
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(0, -1, 0.32f);
        homeLayout.addView(homeQueueBox, plp);
        LinearLayout qhead = new LinearLayout(ctx);
        qhead.setOrientation(LinearLayout.HORIZONTAL);
        qhead.setGravity(Gravity.CENTER_VERTICAL);
        qhead.setPadding(dp(12), 0, dp(12), 0);
        qhead.addView(iconView("MIC", 0xF2FFFFFF, 17), new LinearLayout.LayoutParams(dp(17), dp(20)));
        TextView qtitle = tv("已点歌曲", 16, C_WHITE, true);
        LinearLayout.LayoutParams qtlp = new LinearLayout.LayoutParams(0, -2, 1f);
        qtlp.setMargins(dp(7), 0, 0, 0);
        qhead.addView(qtitle, qtlp);
        TextView hist = tv("历史 ›", 11, 0xB3FFFFFF, false);
        hist.setGravity(Gravity.CENTER);
        hist.setPadding(dp(8), 0, dp(6), 0);
        hist.setTag("homehist");
        focusStyle(hist, round(0x00000000, 12), round(0x33FFFFFF, 12, 1, 0x55FFFFFF), 0xB3FFFFFF, C_WHITE);
        hist.setOnClickListener(v -> go(8));
        qhead.addView(hist, new LinearLayout.LayoutParams(-2, dp(26)));
        homeQueueBox.addView(qhead, new FrameLayout.LayoutParams(-1, dp(40), Gravity.TOP));
        ScrollView qscroll = new ScrollView(ctx);
        qscroll.setVerticalScrollBarEnabled(false);
        qscroll.setFillViewport(true);
        FrameLayout.LayoutParams qslp = new FrameLayout.LayoutParams(-1, -1);
        qslp.setMargins(0, dp(40), 0, 0);
        homeQueueBox.addView(qscroll, qslp);
        homeQueueList = new LinearLayout(ctx);
        homeQueueList.setOrientation(LinearLayout.VERTICAL);
        homeQueueList.setPadding(dp(8), dp(2), dp(8), dp(10));
        qscroll.addView(homeQueueList, new ScrollView.LayoutParams(-1, -2));
        homeQueuePager = new LinearLayout(ctx);
        homeQueuePager.setOrientation(LinearLayout.HORIZONTAL);
        homeQueuePager.setGravity(Gravity.CENTER_VERTICAL);
        homeQueuePager.setPadding(dp(8), 0, dp(8), 0);
        homeQueuePager.setVisibility(View.GONE);
        homeQueuePrev = homePagerButton("‹ 上一页", () -> {
            if (homeQueuePage <= 0) toast("已经是第一页");
            else { homeQueuePage--; renderHomeQueue(); }
        });
        homeQueuePager.addView(homeQueuePrev, new LinearLayout.LayoutParams(-2, dp(24)));
        homeQueuePageInfo = tv("", 11, 0xCCE0E0FF, false);
        homeQueuePageInfo.setGravity(Gravity.CENTER);
        homeQueuePageInfo.setSingleLine(true);
        homeQueuePager.addView(homeQueuePageInfo, new LinearLayout.LayoutParams(0, -2, 1f));
        homeQueueNext = homePagerButton("下一页 ›", () -> {
            int total = homeQueueCount();
            int pages = total <= 8 ? 1 : (total + 6) / 7;
            if (homeQueuePage >= pages - 1) toast("已经是最后一页");
            else { homeQueuePage++; renderHomeQueue(); }
        });
        homeQueuePager.addView(homeQueueNext, new LinearLayout.LayoutParams(-2, dp(24)));
        homeQueueBox.addView(homeQueuePager, new FrameLayout.LayoutParams(-1, dp(28), Gravity.BOTTOM));
        focusStyle(homeQueueBox, movingGradient(0xFF6A2EC2, 0xFF2A0E55, 12, 0.55f), focusFill(12), 0, 0);
        homeQueueBox.setOnClickListener(v -> go(6));
        renderHomeQueue();
        startCardGradients();
    }

    private int homeQueueCount() {
        synchronized (Core.class) { return Core.queue.size() + (Core.current != null ? 1 : 0); }
    }

    private TextView homePagerButton(String label, Runnable r) {
        TextView b = tv(label, 11, 0xD9FFFFFF, false);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setTag(label);
        focusStyle(b, round(0x1FFFFFFF, 10), focusFill(10), 0xD9FFFFFF, C_WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private void addHomeRowCard(String title, String icon, int a, int b, int target, int index) {
        FrameLayout card = new FrameLayout(ctx);
        card.setTag("card:" + title);
        focusStyle(card, movingGradient(a, b, 12, index * 0.27f), focusFill(12), 0, 0);
        card.setOnClickListener(v -> go(target));
        TextView t = tv(title, 15, C_WHITE, true);
        t.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        tlp.setMargins(dp(10), dp(8), 0, 0);
        card.addView(t, tlp);
        KtvIcons.IconView ic = iconView(icon, 0xF2FFFFFF, 36);
        FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(36), dp(36), Gravity.END | Gravity.CENTER_VERTICAL);
        ilp.setMargins(0, 0, dp(10), 0);
        card.addView(ic, ilp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1f);
        lp.setMargins(index == 0 ? 0 : dp(4), 0, index == 2 ? 0 : dp(4), 0);
        homeCardsRow.addView(card, lp);
    }

    private void addTallCard(String icon, String title, String sub, int a, int b, float offset, float weight, Runnable r, String tag) {
        FrameLayout c = new FrameLayout(ctx);
        c.setTag(tag);
        focusStyle(c, movingGradient(a, b, 12, offset), focusFill(12), 0, 0);
        c.setOnClickListener(v -> r.run());
        Bitmap photo = "SINGER".equals(icon) ? singerPhoto() : null;
        if (photo != null) {
            c.setClipChildren(false);
            c.addView(new CardDecorView(ctx), new FrameLayout.LayoutParams(-1, -1));
            ImageView iv = new ImageView(ctx);
            iv.setScaleType(ImageView.ScaleType.MATRIX);
            iv.setImageBitmap(photo);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(-1, -1, Gravity.TOP);
            ilp.topMargin = -dp(38);
            c.addView(iv, ilp);
            iv.addOnLayoutChangeListener((v, l, t, rr, bb, ol, ot, or, ob) -> applyPhotoMatrix((ImageView) v));
            TextView t = tv(title, 19, C_WHITE, true);
            t.setShadowLayer(dp(3), 0, dp(1), 0x99000000);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
            tlp.setMargins(0, 0, dp(12), dp(8));
            c.addView(t, tlp);
        } else {
            TextView t = tv(title, 16, C_WHITE, true);
            t.setShadowLayer(dp(3), 0, dp(1), 0x66000000);
            FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            tlp.setMargins(dp(12), dp(9), 0, 0);
            c.addView(t, tlp);
            TextView s = tv(sub, 10, 0xE6FFFFFF, false);
            s.setSingleLine(true);
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
            slp.setMargins(dp(12), dp(29), 0, 0);
            c.addView(s, slp);
            KtvIcons.IconView ic = iconView(icon, 0xF2FFFFFF, 42);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM | Gravity.END);
            ilp.setMargins(0, 0, dp(10), dp(6));
            c.addView(ic, ilp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, weight);
        lp.setMargins(0, 0, 0, dp(6));
        centerCol.addView(c, lp);
    }

    private final class CardDecorView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final Path shape = new Path();
        private final RectF rect = new RectF();

        CardDecorView(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            float rad = dp(12);
            clip.reset();
            rect.set(0, 0, w, h);
            clip.addRoundRect(rect, rad, rad, Path.Direction.CW);
            int save = canvas.save();
            canvas.clipPath(clip);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x99FFFFFF);
            shape.reset();
            shape.moveTo(-w * 0.05f, h * 0.05f);
            shape.lineTo(w * 0.42f, -h * 0.02f);
            shape.lineTo(w * 0.30f, h * 0.34f);
            shape.lineTo(w * 0.02f, h * 0.42f);
            shape.close();
            canvas.drawPath(shape, paint);
            paint.setColor(0x40F48FB4);
            shape.reset();
            shape.moveTo(-w * 0.08f, h * 0.55f);
            shape.lineTo(w * 0.46f, h * 0.30f);
            shape.lineTo(w * 0.62f, h * 0.72f);
            shape.lineTo(-w * 0.08f, h * 0.88f);
            shape.close();
            canvas.drawPath(shape, paint);
            paint.setColor(0x33E879AB);
            shape.reset();
            shape.moveTo(w * 0.60f, h * 0.06f);
            shape.lineTo(w * 1.08f, -h * 0.02f);
            shape.lineTo(w * 1.08f, h * 0.42f);
            shape.lineTo(w * 0.78f, h * 0.30f);
            shape.close();
            canvas.drawPath(shape, paint);
            paint.setColor(0x4DFFC2D6);
            shape.reset();
            shape.moveTo(w * 0.55f, h * 0.95f);
            shape.lineTo(w * 1.05f, h * 0.72f);
            shape.lineTo(w * 1.05f, h * 1.04f);
            shape.lineTo(w * 0.72f, h * 1.04f);
            shape.close();
            canvas.drawPath(shape, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(0x66E27AA6);
            for (int i = 0; i < 3; i++) {
                float y0 = h * 0.06f + i * dp(8);
                shape.reset();
                shape.moveTo(w * 0.74f, y0);
                shape.cubicTo(w * 0.80f, y0 - dp(6), w * 0.86f, y0 + dp(8), w * 0.92f, y0 + dp(1));
                shape.cubicTo(w * 0.96f, y0 - dp(3), w * 1.0f, y0 + dp(3), w * 1.06f, y0 - dp(1));
                canvas.drawPath(shape, paint);
            }
            canvas.restoreToCount(save);
        }
    }

    private void applyPhotoMatrix(ImageView iv) {
        android.graphics.drawable.Drawable d = iv.getDrawable();
        int vw = iv.getWidth(), vh = iv.getHeight();
        if (d == null || vw <= 0 || vh <= 0) return;
        int iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight();
        if (iw <= 0 || ih <= 0) return;
        float sc = (float) vh / ih;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(sc, sc);
        m.postTranslate((vw - iw * sc) / 2f, 0f);
        iv.setImageMatrix(m);
    }

    private void buildShell() {
        shellLayout = new LinearLayout(ctx);
        shellLayout.setOrientation(LinearLayout.HORIZONTAL);
        shellLayout.setPadding(dp(16), dp(4), dp(16), dp(4));
        shellLayout.setVisibility(View.GONE);
        contentWrap.addView(shellLayout, new FrameLayout.LayoutParams(-1, -1));

        leftCol = new LinearLayout(ctx);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, -1, 0.42f);
        llp.setMargins(0, 0, dp(10), 0);
        shellLayout.addView(leftCol, llp);

        tipText = tv("当前: 未播放    下首: 无", 12, 0xFFE0E0FF, false);
        tipText.setSingleLine(true);
        tipText.setGravity(Gravity.CENTER_VERTICAL);
        tipText.setPadding(dp(8), 0, dp(8), 0);
        tipText.setBackground(round(0x221A0A4D, 6, 1, 0x3327CCA4));
        leftCol.addView(tipText, new LinearLayout.LayoutParams(-1, dp(27)));

        shellPlayerSlot = new FrameLayout(ctx);
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(-1, 0, 1.05f);
        shlp.setMargins(0, dp(6), 0, dp(6));
        leftCol.addView(shellPlayerSlot, shlp);
        shellPlayerHost = new FrameLayout(ctx);
        shellPlayerSlot.addView(shellPlayerHost, new FrameLayout.LayoutParams(-1, -1, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        keyboardArea = new LinearLayout(ctx);
        keyboardArea.setOrientation(LinearLayout.VERTICAL);
        keyboardArea.setBackground(round(0x88150826, 6, 1, 0x3327CCA4));
        keyboardArea.setPadding(dp(8), dp(6), dp(8), dp(6));
        leftCol.addView(keyboardArea, new LinearLayout.LayoutParams(-1, 0, 1f));
        buildKeyboardArea();

        rightCol = new LinearLayout(ctx);
        rightCol.setOrientation(LinearLayout.VERTICAL);
        shellLayout.addView(rightCol, new LinearLayout.LayoutParams(0, -1, 0.58f));

        navBar = new LinearLayout(ctx);
        navBar.setOrientation(LinearLayout.HORIZONTAL);
        navBar.setGravity(Gravity.CENTER_VERTICAL);
        navBar.setPadding(dp(10), 0, dp(4), 0);
        navBar.setBackground(round(0x221A0A4D, 6, 1, 0x3327CCA4));
        breadcrumbHome = tv("主页", 14, C_TEAL, false);
        setLeadingIcon(breadcrumbHome, "BACK", C_TEAL, 13);
        breadcrumbHome.setGravity(Gravity.CENTER_VERTICAL);
        breadcrumbHome.setTag("nav:home");
        breadcrumbHome.setPadding(dp(2), 0, dp(2), 0);
        focusStyle(breadcrumbHome, round(0x00000000, 4), focusFill(4), C_TEAL, C_WHITE);
        breadcrumbHome.setOnClickListener(v -> goHome());
        navBar.addView(breadcrumbHome, new LinearLayout.LayoutParams(-2, -1));
        breadcrumbCurrent = tv("", 14, C_WHITE, true);
        breadcrumbCurrent.setSingleLine(true);
        breadcrumbCurrent.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams bclp = new LinearLayout.LayoutParams(0, -1, 1f);
        bclp.setMargins(dp(4), 0, dp(6), 0);
        navBar.addView(breadcrumbCurrent, bclp);
        btnBack = tv("返回", 12, C_WHITE, false);
        setLeadingIcon(btnBack, "BACK", C_WHITE, 13);
        btnBack.setGravity(Gravity.CENTER);
        btnBack.setPadding(dp(12), 0, dp(12), 0);
        btnBack.setTag("nav:back");
        focusStyle(btnBack, round(0x22FFFFFF, 16, 1, 0x33FFFFFF), focusFill(16), C_WHITE, C_WHITE);
        btnBack.setOnClickListener(v -> onBack());
        LinearLayout.LayoutParams bklp = new LinearLayout.LayoutParams(-2, dp(26));
        bklp.setMargins(dp(6), 0, dp(2), 0);
        navBar.addView(btnBack, bklp);
        rightCol.addView(navBar, new LinearLayout.LayoutParams(-1, dp(34)));

        subCategoryScroll = new HorizontalScrollView(ctx);
        subCategoryScroll.setHorizontalScrollBarEnabled(false);
        subCategoryScroll.setVisibility(View.GONE);
        categoryList = new LinearLayout(ctx);
        categoryList.setOrientation(LinearLayout.HORIZONTAL);
        categoryList.setGravity(Gravity.CENTER_VERTICAL);
        categoryList.setPadding(dp(2), 0, dp(2), 0);
        subCategoryScroll.addView(categoryList, new HorizontalScrollView.LayoutParams(-2, -1));
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(-1, dp(30));
        sclp.setMargins(0, dp(7), 0, 0);
        rightCol.addView(subCategoryScroll, sclp);

        listScroll = new ScrollView(ctx);
        listScroll.setFillViewport(true);
        listScroll.setVerticalScrollBarEnabled(true);
        listScroll.setScrollBarStyle(View.SCROLLBARS_INSIDE_OVERLAY);
        listScroll.setScrollbarFadingEnabled(true);
        listScroll.setScrollBarFadeDuration(1200);
        listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(2), dp(2), dp(2), dp(6));
        listScroll.addView(listBox, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        scrollLp.setMargins(0, dp(6), 0, 0);
        rightCol.addView(listScroll, scrollLp);

        pagerRow = new LinearLayout(ctx);
        pagerRow.setOrientation(LinearLayout.HORIZONTAL);
        pagerRow.setGravity(Gravity.CENTER_VERTICAL);
        pagerRow.setPadding(dp(8), 0, dp(4), 0);
        pagerRow.setBackground(round(0x221A0A4D, 6, 1, 0x3327CCA4));
        pageInfo = tv("第 1 / 1 页", 12, 0xFFE0E0FF, false);
        pageInfo.setGravity(Gravity.CENTER);
        pagerRow.addView(pageInfo, new LinearLayout.LayoutParams(0, -1, 1f));
        btnPrev = tv("上一页", 12, C_WHITE, false);
        btnPrev.setGravity(Gravity.CENTER);
        btnPrev.setBackground(round(0x22FFFFFF, 16, 1, 0x33FFFFFF));
        btnPrev.setTag("pager:prev");
        btnPrev.setOnClickListener(v -> prevPage());
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(dp(74), dp(24));
        plp.setMargins(0, 0, dp(6), 0);
        pagerRow.addView(btnPrev, plp);
        btnNext = tv("下一页", 12, C_WHITE, false);
        btnNext.setGravity(Gravity.CENTER);
        btnNext.setBackground(round(0x22FFFFFF, 16, 1, 0x33FFFFFF));
        btnNext.setTag("pager:next");
        btnNext.setOnClickListener(v -> nextPage());
        pagerRow.addView(btnNext, new LinearLayout.LayoutParams(dp(74), dp(24)));
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(-1, dp(30));
        prlp.setMargins(0, dp(5), 0, 0);
        rightCol.addView(pagerRow, prlp);
        pagerRow.setVisibility(View.GONE);
    }

    private void buildKeyboardArea() {
        LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        searchInput = new EditText(ctx);
        searchInput.setHint("搜索  输入歌名/首字母");
        searchInput.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 13 * uiScale);
        searchInput.setTextColor(C_WHITE);
        searchInput.setHintTextColor(0x80FFFFFF);
        searchInput.setBackground(round(0x333D1B7A, 17, 1, 0x3327CCA4));
        searchInput.setPadding(dp(14), 0, dp(10), 0);
        searchInput.setSingleLine(true);
        searchInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchInput.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {
                if (suppressSearchWatcher) return;
                String v = s.toString();
                if (v.equals(query)) return;
                query = v;
                page = 0;
                if (view == 0) return;
                if (view != 1 && view != 4 && !v.isEmpty()) { view = 1; page = 0; renderContent(); return; }
                if (pendingSearch != null) searchHandler.removeCallbacks(pendingSearch);
                pendingSearch = () -> refreshListOnly();
                searchHandler.postDelayed(pendingSearch, 350);
            }
        });
        inputRow.addView(searchInput, new LinearLayout.LayoutParams(0, -1, 1f));
        FrameLayout bs = new FrameLayout(ctx);
        bs.setTag("kb:backspace");
        focusStyle(bs, round(0x00000000, 6), focusFill(6), 0, 0);
        bs.addView(iconView("BACKSPACE", C_WHITE, 20), new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER));
        bs.setOnClickListener(v -> backspace());
        inputRow.addView(bs, new LinearLayout.LayoutParams(dp(36), -1));
        FrameLayout clr = new FrameLayout(ctx);
        clr.setTag("kb:clear");
        focusStyle(clr, round(0x00000000, 6), focusFill(6), 0, 0);
        clr.addView(iconView("CLEAR", C_WHITE, 18), new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        clr.setOnClickListener(v -> { setInputText(""); query = ""; page = 0; refreshListOnly(); });
        inputRow.addView(clr, new LinearLayout.LayoutParams(dp(32), -1));
        LinearLayout.LayoutParams irlp = new LinearLayout.LayoutParams(-1, dp(32));
        irlp.setMargins(dp(2), 0, dp(2), dp(8));
        keyboardArea.addView(inputRow, irlp);

        LinearLayout kbBody = new LinearLayout(ctx);
        kbBody.setOrientation(LinearLayout.HORIZONTAL);
        keyboardArea.addView(kbBody, new LinearLayout.LayoutParams(-1, 0, 1f));

        kbGrid = new LinearLayout(ctx);
        kbGrid.setOrientation(LinearLayout.VERTICAL);
        kbBody.addView(kbGrid, new LinearLayout.LayoutParams(0, -1, 1f));
        renderKeyboardGrid();
    }

    private void renderKeyboardGrid() {
        if (kbGrid == null) return;
        kbGrid.removeAllViews();
        String[][] rows = {
            {"A", "B", "C", "D", "E", "F", "G"},
            {"H", "I", "J", "K", "L", "M", "N"},
            {"O", "P", "Q", "R", "S", "T", "U"},
            {"", "V", "W", "X", "Y", "Z", ""}
        };
        for (String[] rowKeys : rows) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER);
            for (final String k : rowKeys) {
                if (k.isEmpty()) {
                    row.addView(new View(ctx), new LinearLayout.LayoutParams(0, -1, 1f));
                    continue;
                }
                final TextView key = tv(k, 14, 0xFFF1F1F1, false);
                key.setGravity(Gravity.CENTER);
                key.setTag("kb:key:" + k);
                key.setFocusable(true);
                key.setBackground(round(0x00000000, 4));
                key.setOnClickListener(v -> appendToSearch(k));
                key.setOnFocusChangeListener((v, f) -> {
                    v.setBackground(f ? focusFill(4) : round(0x00000000, 4));
                    ((TextView) v).setTextColor(f ? C_WHITE : 0xFFF1F1F1);
                });
                key.setOnTouchListener((v, e) -> {
                    if (e.getAction() == MotionEvent.ACTION_DOWN) v.setBackground(round(0xFF27CCA4, 4, 1, 0xFF1A8C70));
                    else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL)
                        v.setBackground(v.isFocused() ? focusFill(4) : round(0x00000000, 4));
                    return false;
                });
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, -1, 1f);
                klp.setMargins(dp(1), dp(1), dp(1), dp(1));
                row.addView(key, klp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, 0, 1f);
            rlp.setMargins(0, dp(1), 0, dp(1));
            kbGrid.addView(row, rlp);
        }
    }

    private void appendToSearch(String k) {
        if (searchInput == null) return;
        searchInput.setText(searchInput.getText().toString() + k);
        searchInput.setSelection(searchInput.getText().length());
    }

    private void backspace() {
        if (searchInput == null) return;
        String s = searchInput.getText().toString();
        if (!s.isEmpty()) {
            searchInput.setText(s.substring(0, s.length() - 1));
            searchInput.setSelection(searchInput.getText().length());
        }
    }

    private void setInputText(String v) {
        if (searchInput == null) return;
        suppressSearchWatcher = true;
        searchInput.setText(v);
        searchInput.setSelection(searchInput.getText().length());
        suppressSearchWatcher = false;
    }

    private void buildVideo() {
        videoBox = new FrameLayout(ctx);
        videoBox.setTag("player");
        videoBox.setBackground(round(0xFF0D0521, 6, 1, 0x33B070FF));
        videoBox.setFocusable(true);
        StateListDrawable fg = new StateListDrawable();
        fg.addState(new int[]{android.R.attr.state_focused}, round(0x00000000, 6, 2, 0xFFFF9830));
        fg.addState(new int[]{}, round(0x00000000, 6, 0, 0x00000000));
        videoBox.setForeground(fg);
        texture = new TextureView(ctx);
        texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { attachSurface(st); applyVideoMatrix(); }
            public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { applyVideoMatrix(); }
            public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { releaseVideoSurface(); return true; }
            public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        videoBox.addView(texture, new FrameLayout.LayoutParams(-1, -1));
        videoBox.setOnClickListener(v -> {
            if (fullscreen) setFsChromeVisible(!fsChromeVisible);
            else setFullscreen(true);
        });
        videoBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> applyVideoMatrix());
        videoDock = new FrameLayout(ctx);
        videoDock.setClipChildren(true);
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(0, 0);
        dlp.gravity = Gravity.TOP | Gravity.START;
        root.addView(videoDock, dlp);
        videoDock.addView(videoBox, new FrameLayout.LayoutParams(-1, -1));
    }

    private void layoutPlayerHosts() {
        fitPlayerSlot(homePlayerSlot, homePlayerHost);
        fitPlayerSlot(shellPlayerSlot, shellPlayerHost);
    }

    private void fitPlayerSlot(FrameLayout slot, FrameLayout host) {
        if (slot == null || host == null) return;
        int sw = slot.getWidth(), sh = slot.getHeight();
        if (sw <= 0 || sh <= 0) return;
        int w = sw;
        int h = Math.round(sw * 9f / 16f);
        if (h > sh) { h = sh; w = Math.round(sh * 16f / 9f); }
        if (w > sw) w = sw;
        ViewGroup.LayoutParams cur = host.getLayoutParams();
        if (cur instanceof FrameLayout.LayoutParams) {
            FrameLayout.LayoutParams flp = (FrameLayout.LayoutParams) cur;
            if (flp.width == w && flp.height == h && flp.gravity == (Gravity.TOP | Gravity.CENTER_HORIZONTAL)) return;
        }
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        host.setLayoutParams(lp);
    }

    private void applyVideoMatrix() {
        if (texture == null) return;
        int tw = texture.getWidth(), th = texture.getHeight();
        int vw = 0, vh = 0;
        try {
            if (player != null && prepared) { vw = player.getVideoWidth(); vh = player.getVideoHeight(); }
        } catch (Exception ignored) {}
        if (tw <= 0 || th <= 0 || vw <= 0 || vh <= 0) {
            try { texture.setTransform(null); } catch (Exception ignored) {}
            return;
        }
        float scale = Math.min(tw / (float) vw, th / (float) vh);
        float dw = vw * scale, dh = vh * scale;
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(dw / tw, dh / th, tw / 2f, th / 2f);
        try { texture.setTransform(m); } catch (Exception ignored) {}
    }

    private void layoutVideoDock() {
        if (root == null || videoDock == null) return;
        if (fullscreen) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) videoDock.getLayoutParams();
            if (lp.width != -1 || lp.height != -1 || lp.leftMargin != 0 || lp.topMargin != 0 || lp.gravity != (Gravity.TOP | Gravity.START)) {
                FrameLayout.LayoutParams n = new FrameLayout.LayoutParams(-1, -1);
                n.gravity = Gravity.TOP | Gravity.START;
                videoDock.setLayoutParams(n);
                if (root.getWidth() > 0 && root.getHeight() > 0) videoDock.layout(0, 0, root.getWidth(), root.getHeight());
            }
            return;
        }
        View target = view == 0 ? homePlayerHost : shellPlayerHost;
        if (target == null || !target.isShown() || root.getWidth() <= 0 || target.getWidth() <= 0) return;
        int[] rr = new int[2];
        int[] tt = new int[2];
        root.getLocationOnScreen(rr);
        target.getLocationOnScreen(tt);
        int left = tt[0] - rr[0];
        int top = tt[1] - rr[1];
        int w = target.getWidth();
        int h = target.getHeight();
        if (w <= 0 || h <= 0) return;
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) videoDock.getLayoutParams();
        if (lp.width == w && lp.height == h && lp.leftMargin == left && lp.topMargin == top && lp.gravity == (Gravity.TOP | Gravity.START)) return;
        FrameLayout.LayoutParams n = new FrameLayout.LayoutParams(w, h);
        n.gravity = Gravity.TOP | Gravity.START;
        n.setMargins(left, top, 0, 0);
        videoDock.setLayoutParams(n);
        videoDock.layout(left, top, left + w, top + h);
    }

    private void attachSurface(SurfaceTexture st) {
        if (st == null) return;
        releaseVideoSurface();
        try {
            videoSurface = new Surface(st);
            if (player != null) player.setSurface(videoSurface);
        } catch (Exception ignored) {}
    }

    private void releaseVideoSurface() {
        if (player != null) { try { player.setSurface(null); } catch (Exception ignored) {} }
        if (videoSurface != null) { try { videoSurface.release(); } catch (Exception ignored) {} videoSurface = null; }
    }

    private void buildFullscreen() {
        fsLayer = new FrameLayout(ctx);
        fsLayer.setBackgroundColor(Color.BLACK);
        fsLayer.setVisibility(View.GONE);
        root.addView(fsLayer, 1, new FrameLayout.LayoutParams(-1, -1));
        fsChromeLayer = new FrameLayout(ctx);
        fsChromeLayer.setVisibility(View.GONE);
        root.addView(fsChromeLayer, new FrameLayout.LayoutParams(-1, -1));

        fsHeader = new LinearLayout(ctx);
        fsHeader.setOrientation(LinearLayout.HORIZONTAL);
        fsHeader.setGravity(Gravity.CENTER_VERTICAL);
        fsHeader.setPadding(dp(14), 0, dp(14), 0);
        fsHeader.setBackground(round(0x99000000, 0));
        fsHeader.addView(logoView(32, 10), new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView fbrand = tv("多聚K歌", 15, C_WHITE, true);
        fbrand.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC));
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(-2, -1);
        fblp.setMargins(dp(7), 0, 0, 0);
        fbrand.setGravity(Gravity.CENTER_VERTICAL);
        fsHeader.addView(fbrand, fblp);
        TextView fslogan = tv("嗨，有空多聚聚", 9, 0xCCFFFFFF, false);
        fslogan.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fslp2 = new LinearLayout.LayoutParams(-2, -1);
        fslp2.setMargins(dp(24), dp(2), 0, 0);
        fsHeader.addView(fslogan, fslp2);
        fsSongInfo = tv("", 13, C_WHITE, false);
        fsSongInfo.setSingleLine(true);
        fsSongInfo.setEllipsize(android.text.TextUtils.TruncateAt.END);
        fsSongInfo.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fslp = new LinearLayout.LayoutParams(0, -1, 1f);
        fslp.setMargins(dp(10), 0, dp(102), 0);
        fsHeader.addView(fsSongInfo, fslp);
        fsChromeLayer.addView(fsHeader, new FrameLayout.LayoutParams(-1, dp(44), Gravity.TOP));

        fsMarquee = tv("", 14, C_WHITE, true);
        fsMarquee.setSingleLine(true);
        fsMarquee.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        fsMarquee.setMarqueeRepeatLimit(-1);
        fsMarquee.setSelected(true);
        fsMarquee.setGravity(Gravity.CENTER_VERTICAL);
        fsMarquee.setPadding(dp(16), 0, dp(16), 0);
        fsMarquee.setBackground(round(0xD91A0B2E, 18, 1, C_TEAL));
        fsMarquee.setVisibility(View.GONE);
        FrameLayout.LayoutParams fmmlp = new FrameLayout.LayoutParams(dp(440), dp(34), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fmmlp.setMargins(0, dp(122), 0, 0);
        fsChromeLayer.addView(fsMarquee, fmmlp);

        fsControlsRow = new LinearLayout(ctx);
        fsControlsRow.setOrientation(LinearLayout.HORIZONTAL);
        fsControlsRow.setGravity(Gravity.CENTER);
        fsControlsRow.setBackground(round(0x87000000, 14));
        fsControlsRow.setPadding(dp(6), dp(4), dp(6), dp(4));
        fsControlsRow.addView(fsCtrl("BACK", "返回点歌", () -> { setFullscreen(false); goHome(); }), fsCtrlLp());
        fsControlsRow.addView(fsCtrl("MIC", "已点", () -> { setFullscreen(false); goHome(); }), fsCtrlLp());
        LinearLayout vocalItem = fsCtrl("ORIGIN", "原唱", () -> handleCommand("vocal"));
        fsVocalIcon = (KtvIcons.IconView) vocalItem.getChildAt(0);
        fsVocalText = (TextView) vocalItem.getChildAt(1);
        fsControlsRow.addView(vocalItem, fsCtrlLp());
        fsControlsRow.addView(fsCtrl("NEXT", "切歌", () -> handleCommand("next")), fsCtrlLp());
        LinearLayout pauseItem = fsCtrl("PAUSE", "暂停", () -> handleCommand("pause"));
        fsPauseIcon = (KtvIcons.IconView) pauseItem.getChildAt(0);
        fsPauseText = (TextView) pauseItem.getChildAt(1);
        fsPauseItem = pauseItem;
        fsControlsRow.addView(pauseItem, fsCtrlLp());
        fsControlsRow.addView(fsCtrl("REPLAY", "重唱", () -> handleCommand("replay")), fsCtrlLp());
        LinearLayout muteItem = fsCtrl("MUTE", "静音", () -> handleCommand("mute"));
        fsMuteIcon = (KtvIcons.IconView) muteItem.getChildAt(0);
        fsMuteText = (TextView) muteItem.getChildAt(1);
        fsControlsRow.addView(muteItem, fsCtrlLp());
        FrameLayout.LayoutParams fclp = new FrameLayout.LayoutParams(-2, dp(64), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        fclp.setMargins(0, dp(50), 0, 0);
        fsChromeLayer.addView(fsControlsRow, fclp);

        fsProgressRow = new LinearLayout(ctx);
        fsProgressRow.setOrientation(LinearLayout.HORIZONTAL);
        fsProgressRow.setGravity(Gravity.CENTER_VERTICAL);
        fsProgressRow.setPadding(dp(16), 0, dp(16), 0);
        fsProgressRow.setAddStatesFromChildren(true);
        StateListDrawable prBg = new StateListDrawable();
        prBg.addState(new int[]{android.R.attr.state_focused}, round(0xCC1A0B2E, 0, 2, C_GOLD));
        prBg.addState(new int[]{}, round(0x9B000000, 0));
        fsProgressRow.setBackground(prBg);
        fsSeekBar = new SeekBar(ctx);
        fsSeekBar.setMax(1000);
        fsSeekBar.setFocusable(true);
        fsSeekBar.setOnFocusChangeListener((v, f) -> v.animate().scaleY(f ? 1.25f : 1f).setDuration(90).start());
        fsSeekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int pr, boolean fromUser) {
                if (fromUser && player != null && prepared) {
                    long d = durationSafe();
                    if (d > 0) {
                        long target = d * pr / 1000;
                        try { player.seekTo((int) target); } catch (Exception ignored) {}
                        if (fsTime != null) fsTime.setText(fmtTime(target) + " / " + fmtTime(d));
                    }
                }
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        fsProgressRow.addView(fsSeekBar, new LinearLayout.LayoutParams(0, dp(42), 1f));
        fsTime = tv("00:00 / 00:00", 13, C_WHITE, false);
        fsTime.setGravity(Gravity.CENTER);
        fsProgressRow.addView(fsTime, new LinearLayout.LayoutParams(dp(120), -1));
        fsChromeLayer.addView(fsProgressRow, new FrameLayout.LayoutParams(-1, dp(50), Gravity.BOTTOM));

        fsLayer.setOnClickListener(v -> setFsChromeVisible(!fsChromeVisible));
        fsChromeVisible = false;
    }

    private LinearLayout.LayoutParams fsCtrlLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(64), dp(56));
        lp.setMargins(dp(2), 0, dp(2), 0);
        return lp;
    }

    private LinearLayout fsCtrl(String icon, String label, Runnable r) {
        LinearLayout item = new LinearLayout(ctx);
        item.setOrientation(LinearLayout.VERTICAL);
        item.setGravity(Gravity.CENTER);
        item.setTag("fs:" + label);
        focusStyle(item, round(0x00000000, 10), focusFill(10), 0, 0);
        item.addView(iconView(icon, 0xF2FFFFFF, 25), new LinearLayout.LayoutParams(-1, dp(28)));
        TextView cap = tv(label, 11, C_WHITE, false);
        cap.setGravity(Gravity.CENTER);
        item.addView(cap, new LinearLayout.LayoutParams(-1, dp(20)));
        item.setOnClickListener(v -> {
            r.run();
            if (fullscreen) setFsChromeVisible(true);
        });
        return item;
    }

    private void rescheduleFsHide() {
        if (!fullscreen || !fsChromeVisible) return;
        if (fsHideTask != null) { ui.removeCallbacks(fsHideTask); fsHideTask = null; }
        final int hideMs = Core.prefs().getInt("fsHideMs", 4500);
        if (hideMs <= 0) return;
        fsHideTask = () -> {
            if (!fullscreen) return;
            if (fsSeekBar != null && fsSeekBar.isPressed()) { ui.postDelayed(fsHideTask, 1200); return; }
            setFsChromeVisible(false);
        };
        ui.postDelayed(fsHideTask, hideMs);
    }

    private void setFsChromeVisible(boolean visible) {
        fsChromeVisible = visible;
        int v = visible ? View.VISIBLE : View.GONE;
        if (fsHeader != null) fsHeader.setVisibility(v);
        if (fsControlsRow != null) fsControlsRow.setVisibility(v);
        if (fsProgressRow != null) fsProgressRow.setVisibility(v);
        if (fsHideTask != null) { ui.removeCallbacks(fsHideTask); fsHideTask = null; }
        if (visible && fullscreen) {
            focusFullscreenControls();
            rescheduleFsHide();
        } else if (!visible) {
            View f = root == null ? null : root.findFocus();
            if (f != null && fsChromeLayer != null && isAncestorOf(fsChromeLayer, f)) f.clearFocus();
        }
    }

    private void setFullscreen(boolean on) {
        if (fullscreen == on) return;
        fullscreen = on;
        applyImmersive();
        if (on) {
            cancelAutoFullscreen();
            lastFocusBeforeFs = root == null ? null : root.findFocus();
            // 锁住底层页面焦点，遥控方向键只在播放控制层里走
            if (mainBox != null) mainBox.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
            if (videoBox != null) videoBox.setFocusable(false);
            fsLayer.setVisibility(View.VISIBLE);
            if (fsChromeLayer != null) fsChromeLayer.setVisibility(View.VISIBLE);
            layoutVideoDock();
            refreshNow();
            setFsChromeVisible(true);
            ui.post(this::focusFullscreenControls);
        } else {
            hideEndingMarquee();
            if (fsHideTask != null) { ui.removeCallbacks(fsHideTask); fsHideTask = null; }
            if (fsChromeLayer != null) fsChromeLayer.setVisibility(View.GONE);
            fsLayer.setVisibility(View.GONE);
            if (mainBox != null) mainBox.setDescendantFocusability(ViewGroup.FOCUS_BEFORE_DESCENDANTS);
            if (videoBox != null) videoBox.setFocusable(true);
            layoutVideoDock();
            refreshNow();
            View restore = lastFocusBeforeFs;
            lastFocusBeforeFs = null;
            if (restore != null && restore.isShown() && restore.isFocusable()) {
                restore.requestFocus();
            } else if (root != null && !root.isInTouchMode()) {
                View f = firstFocusable(contentWrap != null && view == 0 ? homeLayout : shellLayout);
                if (f != null) f.requestFocus();
            }
            scheduleAutoFullscreen();
        }
        refreshNow();
    }

    private void prevPage() {
        if (page > 0) { page--; renderContent(); } else toast("已经是第一页");
    }

    private void nextPage() {
        if (hasNextPage) { page++; renderContent(); } else toast("已经是最后一页");
    }

    private boolean hasNextPage;

    private void updatePager(long totalCount) {
        int pages = (int) Math.max(1L, (totalCount + 39) / 40);
        if (page >= pages) page = pages - 1;
        boolean hasNext = page + 1 < pages;
        hasNextPage = hasNext;
        pagerRow.setVisibility(View.VISIBLE);
        pageInfo.setText("第 " + (page + 1) + " / " + pages + " 页");
        btnPrev.setAlpha(page > 0 ? 1f : 0.4f);
        btnNext.setAlpha(hasNext ? 1f : 0.4f);
        if (page > 0) focusStyle(btnPrev, round(0x22FFFFFF, 16, 1, 0x33FFFFFF), focusFill(16), C_WHITE, C_WHITE);
        if (hasNext) focusStyle(btnNext, round(0x22FFFFFF, 16, 1, 0x33FFFFFF), focusFill(16), C_WHITE, C_WHITE);
    }

    private void setChips(String[] labels, boolean[] active, Runnable[] actions) {
        categoryList.removeAllViews();
        subCategoryScroll.setVisibility(View.VISIBLE);
        for (int i = 0; i < labels.length; i++) {
            TextView c = chip(labels[i], i < active.length && active[i], actions[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(26));
            lp.setMargins(dp(2), 0, dp(6), 0);
            categoryList.addView(c, lp);
        }
    }

    private void addChipView(String label, Runnable r) {
        TextView c = chip(label, false, r);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(26));
        lp.setMargins(dp(2), 0, dp(6), 0);
        categoryList.addView(c, lp);
    }

    private void showChipBar() {
        subCategoryScroll.setVisibility(View.VISIBLE);
    }

    private void addEmpty(String msg, String actionLabel, Runnable action) {
        TextView t = tv(msg, 14, C_DIM, false);
        t.setPadding(dp(10), dp(18), dp(10), dp(6));
        t.setGravity(Gravity.CENTER);
        listBox.addView(t, new LinearLayout.LayoutParams(-1, -2));
        if (actionLabel != null && action != null) {
            LinearLayout row = new LinearLayout(ctx);
            row.setGravity(Gravity.CENTER);
            TextView b = chip(actionLabel, false, action);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(32));
            lp.setMargins(0, dp(6), 0, dp(6));
            row.addView(b, lp);
            listBox.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private void restorePendingListScroll() {
        final int y = pendingListScrollY;
        pendingListScrollY = -1;
        if (y <= 0 || listScroll == null) return;
        listScroll.post(() -> { if (listScroll != null) listScroll.scrollTo(0, y); });
    }

    private void renderContent() {
        if (contentWrap == null) return;
        View focused = root == null ? null : root.findFocus();
        Object keepTag = focused == null ? null : focused.getTag();
        boolean keepFocus = focused != null && focused.isShown();
        boolean home = view == 0;
        boolean samePage = !home && view == scrollViewKey && page == scrollPageKey && query.equals(scrollQueryKey);
        pendingListScrollY = samePage && listScroll != null ? listScroll.getScrollY() : -1;
        homeLayout.setVisibility(home ? View.VISIBLE : View.GONE);
        shellLayout.setVisibility(home ? View.GONE : View.VISIBLE);
        bottomBar.setVisibility(home ? View.VISIBLE : View.GONE);
        searchPill.setVisibility(home ? View.VISIBLE : View.GONE);
        if (!fullscreen) layoutVideoDock();
        if (home) {
            renderHomeQueue();
        } else {
            renderShellPage();
        }
        if (view != 1 && view != 4) restorePendingListScroll();
        refreshNow();
        restoreFocus(keepTag, keepFocus);
    }

    private void restoreFocus(Object tag, boolean keepFocus) {
        // 弹窗开着的时候列表重绘：别把焦点抢回背景页，保证弹窗里的控件一直能操作
        if (overlay != null) {
            View cf = root == null ? null : root.findFocus();
            if (cf == null || cf == overlay.view || !isAncestorOf(overlay.view, cf)) focusOverlayInside(false);
            return;
        }
        if (keepFocus) return;
        if (tag != null) {
            View v = findByTag(view == 0 ? homeLayout : shellLayout, tag);
            if (v != null && v.isShown()) { v.requestFocus(); return; }
        }
        if (root != null && root.findFocus() != null) return;
        // 手机触摸模式不主动聚焦第一项，避免列表重新渲染后跳回顶部。
        if (root != null && root.isInTouchMode()) return;
        View f = firstFocusable(view == 0 ? homeLayout : listBox);
        if (f == null) f = firstFocusable(shellLayout);
        if (f != null) f.requestFocus();
    }

    private void renderShellPage() {
        listSeq++;
        if (listScroll != null && (view != scrollViewKey || page != scrollPageKey || !query.equals(scrollQueryKey))) {
            listScroll.scrollTo(0, 0);
        }
        scrollViewKey = view; scrollPageKey = page; scrollQueryKey = query;
        if (searchInput != null) searchInput.setHint(view == 4 ? "搜索  歌手名/首字母" : "搜索  歌名/首字母");
        categoryList.removeAllViews();
        subCategoryScroll.setVisibility(View.GONE);
        listBox.removeAllViews();
        pagerRow.setVisibility(View.GONE);
        hasNextPage = false;
        boolean needKeyboard = view == 1 || view == 4;
        keyboardArea.setVisibility(needKeyboard ? View.VISIBLE : View.GONE);
        if (view == 1) renderSearchPage();
        else if (view == 2) renderRankPage();
        else if (view == 3) renderCategoriesPage();
        else if (view == 4) renderSingersPage();
        else if (view == 5) renderFavoritesPage();
        else if (view == 6) renderQueuePage();
        else if (view == 7) renderSettingsPage();
        else if (view == 8) renderFrequentPage();
        else if (view == 9) renderCategorySongsPage();
        else if (view == 10) renderBrowserPage();
        else if (view == 11) renderScanPage();
        else if (view == 13) renderHistoryPage();
        else if (view == 15) renderLangsPage();
        else if (view == 16) renderWordCountsPage();
    }

    private void setCrumb(String text) {
        breadcrumbCurrent.setText("  / " + text);
    }

    private void refreshListOnly() {
        if (listBox == null) return;
        pendingListScrollY = -1;
        if (listScroll != null && page == 0) listScroll.scrollTo(0, 0);
        listBox.removeAllViews();
        if (view == 1) fillSearchList();
        else if (view == 4) fillSingerList();
        else renderContent();
    }

    private void renderSearchPage() {
        setCrumb("歌名" + (query.isEmpty() ? "" : "：" + query));
        String[] langs = {"全部", "国语", "粤语", "闽南语", "英语", "日语", "韩语", "其他"};
        boolean[] act = new boolean[langs.length];
        Runnable[] runs = new Runnable[langs.length];
        for (int i = 0; i < langs.length; i++) {
            final String l = langs[i];
            act[i] = l.equals(searchLang);
            runs[i] = () -> { searchLang = l; page = 0; renderContent(); };
        }
        setChips(langs, act, runs);
        fillSearchList();
    }

    private void fillSearchList() {
        final int seq = ++listSeq;
        final String q = query, l = searchLang;
        final int pg = page;
        listBox.removeAllViews();
        if (pg == 0) {
            TextView loading = tv(q.trim().isEmpty() ? "加载中…" : "搜索中…", 14, C_DIM, false);
            loading.setPadding(dp(10), dp(18), dp(10), dp(6));
            loading.setGravity(Gravity.CENTER);
            listBox.addView(loading, new LinearLayout.LayoutParams(-1, -2));
        }
        if (destroyed) return;
        try {
            listPool.execute(() -> {
                final List<Core.Song> songs = Core.search(q, l, 40, pg * 40);
                final long total = Core.countSearch(q, l);
                ui.post(() -> {
                    if (destroyed || seq != listSeq || !pageActive) return;
                    if (view != 1 || !q.equals(query) || !l.equals(searchLang) || pg != page) return;
                    listBox.removeAllViews();
                    if (songs.isEmpty()) addEmpty("无结果，换首歌名/首字母试试", null, null);
                    else fillCatalog(songs);
                    updatePager(total);
                    restorePendingListScroll();
                });
            });
        } catch (Exception ignored) {}
    }

    private void renderRankPage() {
        setCrumb(lang == null || lang.isEmpty() || "全部".equals(lang) ? "排行榜" : "排行榜 / " + lang);
        String[] langs = {"全部", "国语", "粤语", "闽南语", "英语", "日语", "韩语", "其他"};
        boolean[] act = new boolean[langs.length];
        Runnable[] runs = new Runnable[langs.length];
        for (int i = 0; i < langs.length; i++) {
            final String l = langs[i];
            act[i] = l.equals(lang);
            runs[i] = () -> { lang = l; page = 0; renderContent(); };
        }
        setChips(langs, act, runs);
        List<Core.Song> songs = Core.byLang(lang, 40, page * 40);
        if (songs.isEmpty()) addEmpty("该语种暂无歌曲", null, null);
        int base = page * 40;
        for (int i = 0; i < songs.size(); i++) listBox.addView(songRankRow(songs.get(i), base + i + 1));
        updatePager(Core.countLang(lang));
    }

    private void renderCategoriesPage() {
        setCrumb("分类");
        keyboardArea.setVisibility(View.GONE);
        List<String> cats = Core.categories();
        if (cats.isEmpty()) { addEmpty("曲库没有分类数据", "去设置选择曲库", () -> go(7)); return; }
        Map<String, Long> counts = Core.categoryCounts();
        int[][] colors = {{0xFF6A2EC2, 0xFF2A0E55}, {0xFF3B7CFF, 0xFF0F2D80}, {0xFFFF8C42, 0xFFC03A0E}, {0xFFFF80C0, 0xFF7B3FCC}};
        for (int r = 0; r < cats.size(); r += 4) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 4 && r + c < cats.size(); c++) {
                final String cat = cats.get(r + c);
                long cnt = counts.getOrDefault(cat, 0L);
                int idx = r + c;
                LinearLayout tile = makeCard(true, null, cat, cnt > 0 ? cnt + " 首" : "", colors[idx % 4][0], colors[idx % 4][1],
                    () -> { currentCat = cat; currentType = ""; go(9); }, "cat:" + cat);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                row.addView(tile, lp);
            }
            listBox.addView(row, new LinearLayout.LayoutParams(-1, dp(84)));
        }
    }

    private void renderCategorySongsPage() {
        keyboardArea.setVisibility(View.GONE);
        List<String> subTypes = Core.types(currentCat);
        if (!subTypes.isEmpty() && (currentType == null || currentType.isEmpty())) {
            setCrumb("分类 / " + currentCat);
            Map<String, Long> counts = Core.typeCounts(currentCat);
            int[][] colors = {{0xFF6A2EC2, 0xFF2A0E55}, {0xFF3B7CFF, 0xFF0F2D80}, {0xFFFF8C42, 0xFFC03A0E}, {0xFFFF80C0, 0xFF7B3FCC}};
            for (int r = 0; r < subTypes.size(); r += 4) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int c = 0; c < 4 && r + c < subTypes.size(); c++) {
                    final String t = subTypes.get(r + c);
                    long cnt = counts.getOrDefault(t, 0L);
                    int idx = r + c;
                    LinearLayout tile = makeCard(true, null, t, cnt > 0 ? cnt + " 首" : "", colors[idx % 4][0], colors[idx % 4][1],
                        () -> {
                            backStack.addLast(new int[]{view, page});
                            savedQuery = query; savedCat = currentCat; savedLang = lang; savedType = currentType;
                            currentType = t; page = 0; renderContent();
                        }, "type:" + t);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1f);
                    lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                    row.addView(tile, lp);
                }
                listBox.addView(row, new LinearLayout.LayoutParams(-1, dp(84)));
            }
            return;
        }
        boolean hasType = currentType != null && !currentType.isEmpty();
        setCrumb("分类 / " + currentCat + (hasType ? " / " + currentType : ""));
        List<Core.Song> songs = hasType ? Core.byType(currentCat, currentType, 40, page * 40)
            : Core.byCategory(currentCat, 40, page * 40);
        if (songs.isEmpty()) addEmpty("该分类无数据", null, null);
        else fillCatalog(songs);
        updatePager(hasType ? Core.countType(currentCat, currentType) : Core.countCategory(currentCat));
    }

    private void renderSingersPage() {
        setCrumb("歌星");
        List<String> groups = Core.singerGroups();
        String[] labels = new String[groups.size()];
        boolean[] act = new boolean[labels.length];
        Runnable[] runs = new Runnable[labels.length];
        for (int i = 0; i < groups.size(); i++) {
            final String g = groups.get(i);
            labels[i] = g;
            act[i] = g.equals(singerGroup);
            runs[i] = () -> { singerGroup = g; page = 0; renderContent(); };
        }
        setChips(labels, act, runs);
        fillSingerList();
    }

    private void fillSingerList() {
        if (listBox == null) return;
        final int seq = ++listSeq;
        final String q = query, g = singerGroup;
        final int pg = page;
        listBox.removeAllViews();
        if (pg == 0) {
            TextView loading = tv(q.trim().isEmpty() ? "加载中…" : "搜索中…", 14, C_DIM, false);
            loading.setPadding(dp(10), dp(18), dp(10), dp(6));
            loading.setGravity(Gravity.CENTER);
            listBox.addView(loading, new LinearLayout.LayoutParams(-1, -2));
        }
        if (destroyed) return;
        try {
            listPool.execute(() -> {
                final Core.SingerPage res = Core.singerPage(q, g, 40, pg * 40);
                ui.post(() -> {
                    if (destroyed || seq != listSeq || !pageActive) return;
                    if (view != 4 || !q.equals(query) || !g.equals(singerGroup) || pg != page) return;
                    listBox.removeAllViews();
                    List<String> singers = res.names;
                    if (singers.isEmpty()) addEmpty("无歌手数据，换个首字母试试", null, null);
                    for (int r = 0; r < singers.size(); r += 4) {
                        LinearLayout row = new LinearLayout(ctx);
                        row.setOrientation(LinearLayout.HORIZONTAL);
                        for (int c = 0; c < 4; c++) {
                            if (r + c < singers.size()) {
                                final String name = singers.get(r + c);
                                LinearLayout cell = singerCell(name);
                                row.addView(cell, cellLp(1f));
                            } else {
                                row.addView(new View(ctx), cellLp(1f));
                            }
                        }
                        listBox.addView(row, new LinearLayout.LayoutParams(-1, dp(84)));
                    }
                    updatePager(res.total);
                    restorePendingListScroll();
                });
            });
        } catch (Exception ignored) {}
    }

    private LinearLayout.LayoutParams cellLp(float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), weight);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        return lp;
    }

    private LinearLayout singerCell(final String name) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.VERTICAL);
        cell.setGravity(Gravity.CENTER);
        cell.setPadding(dp(4), dp(6), dp(4), dp(6));
        cell.setTag("singer:" + name);
        focusStyle(cell, round(C_ITEM, 8), focusFill(8), 0, 0);
        FrameLayout avatar = new FrameLayout(ctx);
        avatar.setBackground(lr(0xFF7B1E6E, 0xFF3D2688, 999));
        avatar.setClipToOutline(true);
        avatar.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View v, Outline outline) { outline.setOval(0, 0, v.getWidth(), v.getHeight()); }
        });
        bindSingerAvatar(name, avatar);
        cell.addView(avatar, new LinearLayout.LayoutParams(dp(42), dp(42)));
        TextView nm = tv(name, 12, C_WHITE, false);
        nm.setGravity(Gravity.CENTER);
        nm.setSingleLine(true);
        nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(-1, -2);
        nlp.setMargins(0, dp(5), 0, 0);
        cell.addView(nm, nlp);
        cell.setOnClickListener(v -> {
            if (overlay != null) closeOverlay();
            backStack.addLast(new int[]{view, page});
            savedQuery = "";
            savedCat = currentCat;
            savedLang = lang;
            savedType = currentType;
            view = 1;
            page = 0;
            query = name;
            if (searchInput != null) setInputText("");
            renderContent();
        });
        return cell;
    }

    private void renderFavoritesPage() {
        setCrumb("收藏");
        keyboardArea.setVisibility(View.GONE);
        showChipBar();
        addChipView("全部点歌", () -> enqueueAll(Core.favSongs(), "收藏里没有可播放且未点的歌曲"));
        addChipView("清空收藏", () -> confirmOverlay("清空全部收藏？", () -> { Core.clearFavs(); renderContent(); }));
        List<Core.Song> songs = Core.favSongs();
        if (songs.isEmpty()) addEmpty("暂无收藏，长按歌曲或点「收藏」添加", null, null);
        else fillCatalog(songs);
    }

    private void renderFrequentPage() {
        setCrumb("常唱");
        keyboardArea.setVisibility(View.GONE);
        showChipBar();
        addChipView("全部点歌", () -> enqueueAll(Core.frequent(), "常唱里没有可播放且未点的歌曲"));
        addChipView("清空常唱", () -> confirmOverlay("清空常唱记录？", () -> { Core.clearFreq(); renderContent(); }));
        List<Core.Song> songs = Core.frequent();
        if (songs.isEmpty()) addEmpty("暂无常唱，点歌后自动记录", null, null);
        else fillCatalog(songs);
    }

    private void renderHistoryPage() {
        setCrumb("已唱");
        keyboardArea.setVisibility(View.GONE);
        showChipBar();
        addChipView("清空已唱", () -> confirmOverlay("清空已唱记录？", () -> { Core.clearHistory(); renderContent(); }));
        List<Core.Song> h = Core.history();
        if (h.isEmpty()) addEmpty("暂无已唱，唱过的歌会出现在这里", null, null);
        else for (int i = 0; i < h.size(); i++) listBox.addView(songHistoryRow(h.get(i), i));
    }

    private void renderQueuePage() {
        setCrumb("已点");
        keyboardArea.setVisibility(View.GONE);
        showChipBar();
        addChipView("切歌", () -> handleCommand("next"));
        addChipView("清空队列", () -> confirmOverlay("清空已点队列？", () -> {
            synchronized (Core.class) { Core.queue.clear(); }
            Core.persistPlaybackState();
            Core.notifyChange();
            renderContent();
        }));
        String cur = Core.current == null ? "未播放" : Core.current.name + " - " + Core.current.singer;
        TextView head = tv("正在播放：" + cur, 14, C_GOLD, true);
        head.setPadding(dp(8), dp(4), dp(8), dp(8));
        head.setSingleLine(true);
        head.setEllipsize(android.text.TextUtils.TruncateAt.END);
        listBox.addView(head, new LinearLayout.LayoutParams(-1, -2));
        synchronized (Core.class) {
            if (Core.queue.isEmpty()) {
                addEmpty("队列空，去点歌", "去歌名点歌", () -> go(1));
            } else {
                for (int i = 0; i < Core.queue.size(); i++) {
                    final int idx = i;
                    listBox.addView(songQueueRow(Core.queue.get(i), idx, false));
                }
            }
        }
    }

    private void renderLangsPage() {
        setCrumb("语种");
        keyboardArea.setVisibility(View.GONE);
        Map<String, Long> counts = Core.langCounts();
        if (counts.isEmpty()) { addEmpty("曲库没有语种数据", "去设置选择曲库", () -> go(7)); return; }
        List<String> langs = new ArrayList<>(counts.keySet());
        int[][] colors = {{0xFF6A2EC2, 0xFF2A0E55}, {0xFF3B7CFF, 0xFF0F2D80}, {0xFFFF8C42, 0xFFC03A0E}, {0xFFFF80C0, 0xFF7B3FCC}};
        for (int r = 0; r < langs.size(); r += 4) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 4 && r + c < langs.size(); c++) {
                final String l = langs.get(r + c);
                long cnt = counts.get(l);
                int idx = r + c;
                LinearLayout tile = makeCard(true, "LANG", l, cnt + " 首", colors[idx % 4][0], colors[idx % 4][1],
                    () -> { lang = l; page = 0; go(2); }, "lang:" + l);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(78), 1f);
                lp.setMargins(dp(3), dp(3), dp(3), dp(3));
                row.addView(tile, lp);
            }
            listBox.addView(row, new LinearLayout.LayoutParams(-1, dp(84)));
        }
    }

    private void renderWordCountsPage() {
        setCrumb("字数点歌");
        String[] labels = new String[10];
        boolean[] act = new boolean[10];
        Runnable[] runs = new Runnable[10];
        for (int i = 0; i < 10; i++) {
            final int n = i + 1;
            labels[i] = n >= 10 ? "10字以上" : n + "字";
            act[i] = wordCount == n;
            runs[i] = () -> { wordCount = n; page = 0; renderContent(); };
        }
        setChips(labels, act, runs);
        List<Core.Song> songs = Core.byWordCount(wordCount, 40, page * 40);
        if (songs.isEmpty()) addEmpty("该字数暂无歌曲", null, null);
        else fillCatalog(songs);
        updatePager(Core.countWordCount(wordCount));
    }

    private LinearLayout.LayoutParams weightLp(float weight, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(h), weight);
        lp.setMargins(dp(l), dp(t), dp(r), dp(b));
        return lp;
    }

    private void fillCatalog(List<Core.Song> songs) {
        for (int r = 0; r < songs.size(); r += 2) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                if (r + c < songs.size()) {
                    row.addView(songGridCell(songs.get(r + c)), weightLp(1f, 52, 3, 0, 3, 0));
                } else {
                    row.addView(new View(ctx), new LinearLayout.LayoutParams(0, dp(52), 1f));
                }
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, dp(52));
            rlp.setMargins(0, dp(2), 0, dp(3));
            listBox.addView(row, rlp);
        }
    }

    private TextView miniAct(String icon, String label, String tag, int tint, int bg, int stroke, Runnable r) {
        TextView b = tv(label, 11, tint, false);
        b.setGravity(Gravity.CENTER);
        if (icon != null) {
            b.setCompoundDrawablesWithIntrinsicBounds(KtvIcons.drawable(icon, tint, dp(13)), null, null, null);
            b.setCompoundDrawablePadding(dp(3));
        }
        b.setPadding(dp(8), 0, dp(8), 0);
        b.setTag(tag);
        focusStyle(b, round(bg, 999, 1, stroke), focusFill(999), tint, C_WHITE);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private TextView favButton(final Core.Song s, final String suffix) {
        final boolean fav = Core.isFav(s);
        final int tint = fav ? 0xFFFF7BAE : 0xF2FFFFFF;
        final int bg = fav ? 0x26FF6B9A : 0x14FFFFFF;
        final int stroke = fav ? 0x99FF6B9A : 0x66FFFFFF;
        return miniAct("FAV_ON", fav ? "已收藏" : "收藏",
            "fav:" + s.number + ":" + s.name + ":" + suffix, tint, bg, stroke, () -> {
                Core.toggleFav(s);
                toast(Core.isFav(s) ? "已收藏：" + s.name : "已取消收藏：" + s.name);
                renderContent();
            });
    }

    private TextView pointButton(final Core.Song s, final String suffix) {
        if (Core.inQueue(s)) {
            return miniAct("MIC", "已点", "pt:" + s.number + ":" + s.name + ":" + suffix,
                0xFF8F8A9E, 0x12FFFFFF, 0x33FFFFFF, () -> toast("已在已点列表中：" + s.name));
        }
        return miniAct("MIC", "点歌", "pt:" + s.number + ":" + s.name + ":" + suffix,
            0xF2FFFFFF, 0x14FFFFFF, 0x66FFFFFF, () -> point(s, false));
    }

    private View songGridCell(final Core.Song s) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(10), dp(4), dp(6), dp(4));
        cell.setTag("song:" + s.number + ":" + s.name);
        focusStyle(cell, round(C_ITEM, 5), focusFill(5), 0, 0);
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
        cell.addView(texts, tlp);
        TextView t = tv(s.name, 15, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t, new LinearLayout.LayoutParams(-1, -2));
        TextView sg = tv(s.singer + (s.lang.isEmpty() ? "" : " · " + s.lang), 12, C_DIM, false);
        sg.setSingleLine(true);
        sg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sg, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, dp(28));
        flp.setMargins(dp(4), 0, 0, 0);
        cell.addView(favButton(s, "grid"), flp);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-2, dp(28));
        ptlp.setMargins(dp(4), 0, 0, 0);
        cell.addView(pointButton(s, "grid"), ptlp);
        cell.setOnClickListener(v -> point(s, false));
        cell.setOnLongClickListener(v -> { showSongActions(s); return true; });
        return cell;
    }

    private View songRankRow(final Core.Song s, int rank) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(4), dp(8), dp(4));
        row.setTag("rank:" + s.number + ":" + s.name);
        focusStyle(row, round(C_ITEM, 5), focusFill(5), 0, 0);
        if (rank <= 3) {
            int[] bg = {0xFFFFD56A, 0xFFD9D9E6, 0xFFE39A5B};
            int[] tc = {0xFF431440, 0xFF333344, 0xFF3D1F0A};
            TextView badge = tv(String.valueOf(rank), 13, tc[rank - 1], true);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(round(bg[rank - 1], 999));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(26), dp(26));
            blp.setMargins(dp(8), 0, dp(10), 0);
            row.addView(badge, blp);
        } else {
            TextView n = tv(String.valueOf(rank), 15, C_WHITE, false);
            n.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(dp(44), -1);
            row.addView(n, nlp);
        }
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView t = tv(s.name, 15, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView sg = tv(s.singer + (s.lang.isEmpty() ? "" : " · " + s.lang), 12, C_DIM, false);
        sg.setSingleLine(true);
        sg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sg);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, dp(28));
        flp.setMargins(dp(4), 0, 0, 0);
        row.addView(favButton(s, "rank"), flp);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-2, dp(28));
        ptlp.setMargins(dp(4), 0, 0, 0);
        row.addView(pointButton(s, "rank"), ptlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.setMargins(0, dp(2), 0, dp(3));
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> point(s, false));
        row.setOnLongClickListener(v -> { showSongActions(s); return true; });
        return row;
    }

    private View songQueueRow(final Core.Song s, final int idx, boolean current) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(3), dp(4), dp(3));
        row.setTag("queue:" + s.number + ":" + s.name);
        GradientDrawable normal = current ? round(0x33FD3359, 5, 1, 0x80FD3359) : round(C_ITEM, 5);
        focusStyle(row, normal, focusFill(5), 0, 0);
        if (current) {
            row.addView(iconView("PLAYING", C_GOLD, 20), new LinearLayout.LayoutParams(dp(38), dp(48)));
        } else {
            TextView num = tv(String.valueOf(idx + 1), 15, C_WHITE, true);
            num.setGravity(Gravity.CENTER);
            row.addView(num, new LinearLayout.LayoutParams(dp(38), dp(48)));
        }
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView t = tv(s.name, 15, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView sg = tv(s.singer + (current ? " · 正在播放" : ""), 12, current ? C_GOLD : C_DIM, false);
        sg.setSingleLine(true);
        sg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sg);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, dp(28));
        flp.setMargins(dp(4), 0, 0, 0);
        row.addView(favButton(s, "q" + idx), flp);
        if (!current) {
            TextView top = miniAct("TOP", "顶歌", "queue:top:" + idx, 0xF2FFFFFF, 0x14FFFFFF, 0x66FFFFFF, () -> moveQueueToNext(idx));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-2, dp(28));
            tlp.setMargins(dp(4), 0, 0, 0);
            row.addView(top, tlp);
            TextView del = miniAct("DELETE", "删除", "queue:del:" + idx, 0xFFFFC2CC, 0x33FD3359, 0x80FD3359, () -> removeQueueAt(idx));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-2, dp(28));
            dlp.setMargins(dp(4), 0, 0, 0);
            row.addView(del, dlp);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(54));
        lp.setMargins(0, dp(2), 0, dp(3));
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> {
            if (current) { toast("正在播放：" + s.name); return; }
            moveQueueToNext(idx);
            toast(idx == 0 ? "已是下一首：" + s.name : "已移到下一首：" + s.name);
        });
        row.setOnLongClickListener(v -> {
            if (current) { toast("正在播放的歌曲不能删除"); return true; }
            removeQueueAt(idx);
            toast("已删除：" + s.name);
            return true;
        });
        return row;
    }

    private View songHistoryRow(final Core.Song s, int idx) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(6), dp(3), dp(6), dp(3));
        row.setTag("sang:" + s.number + ":" + s.name);
        focusStyle(row, round(C_ITEM, 5), focusFill(5), 0, 0);
        TextView num = tv(String.valueOf(idx + 1), 14, C_WHITE, false);
        num.setGravity(Gravity.CENTER);
        row.addView(num, new LinearLayout.LayoutParams(dp(38), dp(48)));
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView t = tv(s.name, 15, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView sg = tv(s.singer + (s.lang.isEmpty() ? "" : " · " + s.lang), 12, C_DIM, false);
        sg.setSingleLine(true);
        sg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sg);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, dp(28));
        flp.setMargins(dp(4), 0, 0, 0);
        row.addView(favButton(s, "hist"), flp);
        LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(-2, dp(28));
        ptlp.setMargins(dp(4), 0, 0, 0);
        row.addView(pointButton(s, "hist"), ptlp);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
        lp.setMargins(0, dp(2), 0, dp(3));
        row.setLayoutParams(lp);
        row.setOnClickListener(v -> point(s, false));
        row.setOnLongClickListener(v -> { showSongActions(s); return true; });
        return row;
    }

    private void moveQueueToNext(int idx) {
        synchronized (Core.class) {
            if (idx > 0 && idx < Core.queue.size()) Core.queue.add(0, Core.queue.remove(idx));
        }
        Core.persistPlaybackState();
        Core.notifyChange();
        renderContent();
    }

    private void removeQueueAt(int idx) {
        synchronized (Core.class) {
            if (idx >= 0 && idx < Core.queue.size()) Core.queue.remove(idx);
        }
        Core.persistPlaybackState();
        Core.notifyChange();
        renderContent();
    }

    private void point(final Core.Song s, boolean top) {
        if (!top && Core.inQueue(s)) { toast("已在已点列表中：" + s.name); return; }
        if (!Core.canPlay(s)) {
            String msg = "点不了「" + s.name + "」：曲库只有歌目且编号不是数字，内置解析无法匹配；可放 MV 文件或改用带直链的曲库";
            lastFailure = msg;
            setStatus(msg);
            toast(msg);
            refreshNow();
            return;
        }
        failStreak = 0;
        boolean wasIdle = Core.current == null;
        boolean wasPublic = Core.publicBroadcast;
        Core.enqueue(s, top);
        toast((top ? "已顶歌：" : "已点歌：") + s.name + "（队列第 " + (Core.queue.size() + (Core.current == null ? 0 : 1)) + " 首）");
        if (wasIdle || wasPublic) playNext();
        refreshNow();
        if (view != 0 && overlay == null) renderContent();
    }

    private void enqueueAll(List<Core.Song> songs, String emptyMsg) {
        boolean wasIdle = Core.current == null;
        boolean wasPublic = Core.publicBroadcast;
        int n = 0;
        for (Core.Song s : songs) if (Core.canPlay(s) && !Core.inQueue(s)) { Core.enqueue(s, false); n++; }
        toast(n > 0 ? "已点 " + n + " 首" : emptyMsg);
        if ((wasIdle || wasPublic) && !Core.queue.isEmpty()) playNext();
        refreshNow();
        if (view != 0 && overlay == null) renderContent();
    }

    private void renderSettingsPage() {
        setCrumb("设置");
        fillSettings(listBox);
    }

    private void fillSettings(final LinearLayout list) {
        final SharedPreferences sp = Core.prefs();
        list.addView(tv("曲库：" + (Core.hasDb() ? Core.openDb() + "（表 " + Core.currentTable() + "，" + Core.songCount() + " 首）" : "未就绪"), 13, C_DIM, false), wrapLp(4));
        list.addView(tv("直链字段：" + (Core.urlFields().isEmpty() ? "未识别到（播放走内置解析）" : String.join(" / ", Core.urlFields()) + "，有值直接播放，其余走内置解析"), 12, C_DIM, false), wrapLp(2));
        long withUrl = Core.countWithUrl();
        boolean playable = withUrl > 0 || Core.hasResolver();
        TextView check = tv("可播放检查：带直链的歌曲 " + withUrl + " 首，其余按歌曲编号走内置在线解析", 13, playable ? 0xFF8FE388 : 0xFFFFB03C, true);
        check.setLineSpacing(0, 1.15f);
        list.addView(check, wrapLp(4));
        TextView desc = tv("曲库 db：可点「选择曲库文件」在内置文件浏览中选择 .db/.sqlite，或点「下载曲库」从官方源下载最新曲库（约 110MB，支持断点续传）并替换当前库。", 12, C_DIM, false);
        desc.setLineSpacing(0, 1.15f);
        list.addView(desc, wrapLp(4));
        addRow(list, 4, chip("选择曲库文件", false, () -> go(10)), chip(dbDownloading ? "曲库下载中…" : "下载曲库", false, this::confirmDownloadDb), chip("重新扫描曲库", false, () -> {
            setStatus("扫描曲库中…");
            new Thread(() -> {
                String p = Core.rescanDb();
                ui.post(() -> {
                    if (!p.isEmpty()) { setStatus("曲库就绪：" + p + "（" + Core.songCount() + " 首）"); toast("已扫描到曲库：" + Core.songCount() + " 首"); }
                    else { setStatus("没扫描到可识别的 song.db"); toast("没找到可识别的 song.db"); }
                    renderContent();
                });
            }).start();
        }), chip("重置曲库", false, () -> confirmOverlay("重置曲库并断开当前 db？\n不会删除磁盘上的 db 文件。", () -> {
            Core.resetDb();
            setStatus("已重置曲库，请重新选择 db");
            toast("已重置曲库");
            renderContent();
        })));
        dbDlStatus = tv(dbDlMessage, 12, C_GOLD, false);
        dbDlStatus.setSingleLine(true);
        dbDlStatus.setEllipsize(android.text.TextUtils.TruncateAt.END);
        dbDlStatus.setVisibility(dbDlMessage.isEmpty() ? View.GONE : View.VISIBLE);
        list.addView(dbDlStatus, wrapLp(4));

        addSectionTitle(list, "缓存管理");
        list.addView(tv("预下载缓存：" + Core.prefetchCacheSummary() + "（上限 " + Core.maxPrefetch() + " 首）", 12, C_DIM, false), wrapLp(2));
        TextView pdesc = tv("预下载已点歌曲：点歌/顶歌后自动解析并把 MV 缓存到插件目录，轮到时优先播缓存文件；已唱记录只保留最近 1 首。", 12, C_DIM, false);
        pdesc.setLineSpacing(0, 1.15f);
        list.addView(pdesc, wrapLp(4));
        addRow(list, 4, chip(Core.prefetchEnabled() ? "预下载已点：开" : "预下载已点：关", Core.prefetchEnabled(), () -> {
            boolean next = !Core.prefetchEnabled();
            Core.setPrefetch(next);
            toast(next ? "已开启预下载已点歌曲" : "已关闭预下载");
            renderContent();
        }), chip("清除缓存", false, () -> { Core.clearPrefetchCache(); toast("已清除预下载缓存"); renderContent(); }), chip("清理旧缓存", false, () -> {
            int n = Core.enforceStorageReserve();
            toast(n > 0 ? "已清理 " + n + " 首旧缓存" : "剩余空间充足或没有可清理的缓存");
            renderContent();
        }));
        int cacheMax = Core.maxPrefetch();
        int cacheIdx = cacheMax >= 32 ? 3 : cacheMax >= 16 ? 2 : cacheMax >= 8 ? 1 : 0;
        addOptionRow(list, "缓存上限", new String[]{"4首", "8首", "16首", "32首"}, cacheIdx, idx -> {
            int[] vals = {4, 8, 16, 32};
            Core.setMaxPrefetch(vals[idx]);
            Core.prefetchQueue();
            toast("缓存上限：" + vals[idx] + " 首");
            renderContent();
        });
        addOptionRow(list, "自动删歌", new String[]{"开", "关"}, sp.getBoolean("autoDeleteCache", true) ? 0 : 1, idx -> {
            sp.edit().putBoolean("autoDeleteCache", idx == 0).apply();
            toast(idx == 0 ? "剩余空间低于 1GB 自动删最久未用缓存" : "已关闭自动删歌");
            if (idx == 0) new Thread(() -> { int n = Core.enforceStorageReserve(); if (n > 0) ui.post(() -> toast("已清理 " + n + " 首旧缓存")); }, "ktv-cache-clean").start();
            renderContent();
        });
        TextView autoDesc = tv("自动删歌：剩余存储低于 1GB 时自动删除最久未用的缓存歌曲（当前播放与已点队列受保护）。", 12, C_DIM, false);
        autoDesc.setLineSpacing(0, 1.15f);
        list.addView(autoDesc, wrapLp(2));

        addSectionTitle(list, "播放与显示");
        addOptionRow(list, "开机清空下载", new String[]{"开", "关"}, sp.getBoolean("clearDownloadsOnBoot", false) ? 0 : 1, idx -> {
            sp.edit().putBoolean("clearDownloadsOnBoot", idx == 0).apply();
            toast(idx == 0 ? "下次启动清空已下载缓存" : "已关闭开机清空下载");
            renderContent();
        });
        final String[] autoLabels = {"30秒", "45秒", "1分钟", "2分钟", "关闭"};
        final int[] autoSecs = {30, 45, 60, 120, 0};
        int autoSec = sp.getInt("autoFullscreenSec", 30);
        int autoIdx = 4;
        for (int i = 0; i < autoSecs.length; i++) if (autoSecs[i] == autoSec) { autoIdx = i; break; }
        addOptionRow(list, "自动全屏", autoLabels, autoIdx, idx -> {
            sp.edit().putInt("autoFullscreenSec", autoSecs[idx]).apply();
            toast("自动全屏：" + autoLabels[idx]);
            if (autoSecs[idx] > 0) scheduleAutoFullscreen(); else cancelAutoFullscreen();
            renderContent();
        });
        addOptionRow(list, "片头字幕", new String[]{"开", "关"}, sp.getBoolean("songIntroSubtitle", true) ? 0 : 1, idx -> {
            sp.edit().putBoolean("songIntroSubtitle", idx == 0).apply();
            toast(idx == 0 ? "已开启歌曲片头字幕" : "已关闭歌曲片头字幕");
            renderContent();
        });
        final String[] hideLabels = {"2秒", "3秒", "4.5秒", "6秒", "常显"};
        final int[] hideVals = {2000, 3000, 4500, 6000, 0};
        int hideMs = sp.getInt("fsHideMs", 4500);
        int hideIdx = 2;
        for (int i = 0; i < hideVals.length; i++) if (hideVals[i] == hideMs) { hideIdx = i; break; }
        addOptionRow(list, "控制条隐藏", hideLabels, hideIdx, idx -> {
            sp.edit().putInt("fsHideMs", hideVals[idx]).apply();
            toast("全屏控制条自动隐藏：" + hideLabels[idx]);
            if (fullscreen) setFsChromeVisible(true);
            renderContent();
        });

        addSectionTitle(list, "音画同步");
        final TextView syncLabel = tv(syncDelayText(audioDelayMs), 12, C_DIM, false);
        list.addView(syncLabel, wrapLp(2));
        TextView syncDesc = tv("当前使用内置 IJK/FFmpeg 播放内核（原生库不可用时自动回退系统播放器），音画同步由播放器自动处理，此前的偏移设置仅保留记录。", 12, C_DIM, false);
        list.addView(syncDesc, wrapLp(2));

        addSectionTitle(list, "原伴唱与音量");
        addOptionRow(list, "原伴唱默认", new String[]{"原唱", "伴唱"}, sp.getBoolean("orderedSongOriginal", true) ? 0 : 1, idx -> {
            sp.edit().putBoolean("orderedSongOriginal", idx == 0).apply();
            Core.vocalOriginal = idx == 0;
            applyVocal();
            persistAudio();
            toast("原伴唱默认：" + (Core.vocalOriginal ? "原唱" : "伴唱"));
            renderContent();
        });
        addOptionRow(list, "切歌原伴唱", new String[]{"跟随上首", "固定默认"}, sp.getInt("orderedVocalMode", 0), idx -> {
            sp.edit().putInt("orderedVocalMode", idx).apply();
            toast(idx == 0 ? "切歌保留当前原/伴唱" : "切歌按原伴唱默认");
            renderContent();
        });
        addOptionRow(list, "切歌音量", new String[]{"跟随上首", "恢复默认80%"}, sp.getInt("orderedVolumeMode", 0), idx -> {
            sp.edit().putInt("orderedVolumeMode", idx).apply();
            toast(idx == 0 ? "切歌保留当前音量" : "切歌恢复音量 80%");
            renderContent();
        });

        String url = "http://" + Core.lanIp() + ":" + Core.PORT + "/";
        TextView qrt = tv("扫码点歌控制台：" + url + "（手机与本机同一局域网）", 12, C_GOLD, false);
        list.addView(qrt, wrapLp(10));
        addRow(list, 4, chip("清空收藏", false, () -> confirmOverlay("清空全部收藏？", () -> { Core.clearFavs(); toast("已清空收藏"); renderContent(); })), chip("清空常唱", false, () -> confirmOverlay("清空常唱记录？", () -> { Core.clearFreq(); toast("已清空常唱"); renderContent(); })), chip("清空已唱", false, () -> confirmOverlay("清空已唱记录？", () -> { Core.clearHistory(); toast("已清空已唱"); renderContent(); })), chip("调音", false, this::showTuningOverlay));
        addRow(list, 4, chip("返回", false, () -> onBack()));
    }

    private void confirmDownloadDb() {
        if (dbDownloading) { toast("曲库正在下载中，请稍候"); return; }
        confirmOverlay((Core.hasDb() ? "重新下载会替换当前曲库。\n" : "") + "从官方接口下载最新曲库？\n约 110MB，支持断点续传。", this::startDbDownload);
    }

    private void updateDbDlStatus(String msg) {
        dbDlMessage = msg == null ? "" : msg;
        if (dbDlStatus != null) {
            dbDlStatus.setText(dbDlMessage);
            dbDlStatus.setVisibility(dbDlMessage.isEmpty() ? View.GONE : View.VISIBLE);
        }
    }

    private void startDbDownload() {
        if (dbDownloading) return;
        dbDownloading = true;
        updateDbDlStatus("检查在线曲库版本…");
        setStatus(dbDlMessage);
        renderContent();
        new Thread(() -> {
            try {
                String[] meta = Core.fetchOfficialDbMeta();
                final String ver = meta[0];
                final String url = meta[1];
                ui.post(() -> {
                    updateDbDlStatus("发现在线曲库 v" + ver + "，开始下载…");
                    setStatus("下载曲库 v" + ver + "…");
                });
                final long[] lastUi = {0};
                String r = Core.downloadDb(url, pr -> {
                    long now = System.currentTimeMillis();
                    if (now - lastUi[0] < 300) return;
                    lastUi[0] = now;
                    ui.post(() -> { updateDbDlStatus(pr); setStatus(pr); });
                });
                ui.post(() -> {
                    dbDownloading = false;
                    updateDbDlStatus("下载完成：v" + ver + "，" + Core.songCount() + " 首");
                    setStatus("曲库就绪：" + r + "（v" + ver + "）");
                    toast("曲库下载完成 v" + ver + "：" + Core.songCount() + " 首");
                    renderContent();
                });
            } catch (Exception e) {
                String raw = e.getMessage();
                final String msg = "下载曲库失败：" + (raw == null || raw.isEmpty() ? e.toString() : raw);
                ui.post(() -> {
                    dbDownloading = false;
                    updateDbDlStatus(msg);
                    setStatus(msg);
                    toast(msg);
                    renderContent();
                });
            }
        }, "ktv-db-download").start();
    }

    private String syncDelayText(int ms) {
        if (ms == 0) return "音画同步：系统自动同步";
        return "音画同步：已记录偏移 " + (ms > 0 ? "提前 " : "延后 ") + String.format(Locale.ROOT, "%.2f", Math.abs(ms) / 1000f) + " 秒（系统播放器不应用）";
    }

    private void addSectionTitle(LinearLayout list, String title) {
        TextView h = tv(title, 14, C_WHITE, true);
        h.setPadding(dp(2), dp(14), 0, dp(2));
        list.addView(h, new LinearLayout.LayoutParams(-1, -2));
    }

    private void addOptionRow(LinearLayout list, String label, String[] options, int selected, java.util.function.IntConsumer pick) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView name = tv(label, 12, C_DIM, false);
        row.addView(name, new LinearLayout.LayoutParams(dp(86), dp(30)));
        for (int i = 0; i < options.length; i++) {
            final int idx = i;
            TextView c = chip(options[i], i == selected, () -> pick.accept(idx));
            c.setTag(label + ":" + options[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(30));
            lp.setMargins(0, 0, dp(5), 0);
            row.addView(c, lp);
        }
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-1, -2);
        rlp.setMargins(0, dp(5), 0, 0);
        list.addView(row, rlp);
    }

    private LinearLayout.LayoutParams wrapLp(int top) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(top), 0, 0);
        return lp;
    }

    private void renderBrowserPage() {
        setCrumb("设置 / 选择曲库");
        keyboardArea.setVisibility(View.GONE);
        File dir = new File(browseDir);
        if (!dir.isDirectory()) dir = new File("/storage/emulated/0");
        browseDir = dir.getAbsolutePath();
        listBox.addView(tv("选择曲库 db", 15, C_WHITE, true), wrapLp(0));
        listBox.addView(tv(browseDir, 12, C_DIM, false), wrapLp(2));
        showChipBar();
        String[] roots = {"/storage/emulated/0/Download", "/storage/emulated/0/Documents", "/storage/emulated/0", "/sdcard"};
        addChipView("Download", () -> { browseDir = roots[0]; renderContent(); });
        addChipView("Documents", () -> { browseDir = roots[1]; renderContent(); });
        addChipView("内部存储", () -> { browseDir = roots[2]; renderContent(); });
        addChipView("/sdcard", () -> { browseDir = roots[3]; renderContent(); });
        if (dir.getParentFile() != null) {
            final String parent = dir.getParentFile().getAbsolutePath();
            addChipView("上一级", () -> { browseDir = parent; renderContent(); });
        }
        addChipView("返回设置", () -> onBack());
        File[] files = null;
        try { files = dir.listFiles(); } catch (Exception ignored) {}
        if (files == null || files.length == 0) {
            addEmpty("此目录为空或无权限读取，请把 db 放到 Download 后从这里选择。", null, null);
            return;
        }
        Arrays.sort(files, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
        int shown = 0;
        for (final File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) {
                if (n.startsWith(".")) continue;
                final String path = f.getAbsolutePath();
                listBox.addView(fileRow("FILE", f.getName(), path, () -> { browseDir = path; renderContent(); }, null, null));
                shown++;
            } else if (n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")) {
                final String path = f.getAbsolutePath();
                long cnt = Core.validateDb(f);
                String sub = sizeText(f) + (cnt > 0 ? " · 歌曲库 " + cnt + " 首" : " · 未识别到歌曲表") + " · " + path;
                listBox.addView(fileRow("SONG", f.getName(), sub, () -> useDbUi(path), null, () -> useDbUi(path)));
                shown++;
            }
        }
        if (shown == 0) addEmpty("此目录没有文件夹或 .db/.sqlite 文件", null, null);
    }

    private void renderScanPage() {
        setCrumb("设置 / 扫描曲库");
        keyboardArea.setVisibility(View.GONE);
        listBox.addView(tv("扫描曲库 db", 15, C_WHITE, true), wrapLp(0));
        listBox.addView(tv("扫描 Download / Documents / ktv / 内部存储等常见位置（浅层），只列能识别歌曲表的 db。", 12, C_DIM, false), wrapLp(2));
        final LinearLayout result = new LinearLayout(ctx);
        result.setOrientation(LinearLayout.VERTICAL);
        TextView scanning = tv("扫描中…", 13, C_DIM, false);
        scanning.setPadding(dp(8), dp(14), dp(8), dp(8));
        result.addView(scanning);
        listBox.addView(result, wrapLp(0));
        new Thread(() -> {
            final List<File> found = Core.scanCandidates();
            ui.post(() -> {
                if (view != 11) return;
                result.removeAllViews();
                if (found.isEmpty()) {
                    TextView none = tv("没扫到可识别的歌曲库 db。把 db 放到 Download，或用「选择曲库文件」手动选。", 13, C_DIM, false);
                    none.setPadding(dp(8), dp(14), dp(8), dp(8));
                    result.addView(none);
                }
                for (final File f : found) {
                    final String path = f.getAbsolutePath();
                    long cnt = Core.validateDb(f);
                    result.addView(fileRow("SONG", f.getName(), sizeText(f) + " · " + (cnt > 0 ? cnt + " 首" : "未识别") + " · " + path,
                        () -> useDbUi(path), null, () -> useDbUi(path)));
                }
            });
        }).start();
    }

    private View fileRow(String icon, String title, String sub, final Runnable open, final Runnable importIt, final Runnable useIt) {
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(6), dp(6), dp(6));
        row.setTag("file:" + title);
        focusStyle(row, round(C_ITEM, 5), focusFill(5), 0, 0);
        KtvIcons.IconView fi = iconView(icon, C_TEAL, 19);
        LinearLayout.LayoutParams filp = new LinearLayout.LayoutParams(dp(19), dp(22));
        filp.setMargins(0, 0, dp(8), 0);
        row.addView(fi, filp);
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView t = tv(title, 14, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        TextView s = tv(sub, 11, C_DIM, false);
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(s);
        if (importIt != null) {
            TextView ib = chip("导入", false, importIt);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(-2, dp(26));
            ilp.setMargins(dp(6), 0, dp(4), 0);
            row.addView(ib, ilp);
        }
        if (useIt != null) {
            TextView ub = chip("使用", false, useIt);
            LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-2, dp(26));
            ulp.setMargins(dp(2), 0, dp(2), 0);
            row.addView(ub, ulp);
        }
        if (open != null) row.setOnClickListener(v -> open.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(0, dp(2), 0, dp(3));
        row.setLayoutParams(lp);
        return row;
    }

    private void useDbUi(String path) {
        if (path.isEmpty()) { toast("先浏览选择 db 文件"); return; }
        setStatus("打开曲库中…");
        new Thread(() -> {
            try {
                String r = Core.useDbPath(path);
                ui.post(() -> { setStatus("曲库就绪：" + r); toast("曲库就绪"); view = 7; renderContent(); });
            } catch (Exception e) { ui.post(() -> { setStatus("打开失败：" + e.getMessage()); toast(e.getMessage()); }); }
        }).start();
    }

    private String sizeText(File f) {
        long n = f.length();
        return n >= 1048576 ? (n / 1048576) + "MB" : Math.max(1, n / 1024) + "KB";
    }

    /** 手机（非 TV）用真实 dp，TV 沿用按 uiScale 等比放大。 */
    private int fpix(int dpVal) {
        return isTvLike() ? dp(dpVal) : (int) (dpVal * ctx.getResources().getDisplayMetrics().density + 0.5f);
    }

    /** 弹窗专用字号：手机上按标准 sp，TV 延续 uiScale 放大（tv() 内部会再乘 uiScale，这里先折算掉）。 */
    private TextView otv(String s, float spSize, int color, boolean bold) {
        float k = isTvLike() ? uiScale : 1f;
        int sz = Math.max(1, Math.round(spSize * k / Math.max(0.1f, uiScale)));
        return tv(s, sz, color, bold);
    }

    /** 弹窗里所有可聚焦控件（不含遮罩本身）。 */
    private List<View> overlayFocusables() {
        List<View> out = new ArrayList<>();
        if (overlay == null) return out;
        View rv = overlay.view;
        if (rv instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) rv;
            for (int i = 0; i < g.getChildCount(); i++) collectOverlayFocusable(g.getChildAt(i), out);
        }
        return out;
    }

    private void collectOverlayFocusable(View v, List<View> out) {
        if (v == null || v.getVisibility() != View.VISIBLE) return;
        if (v.isFocusable() && v.isEnabled()) out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectOverlayFocusable(g.getChildAt(i), out);
        }
    }

    private boolean focusOverlayView(View v) {
        if (v == null) return false;
        try {
            // 有些电视盒子/手机处在 touch mode：普通 focusable 拿不到焦点，这里放开触摸模式聚焦
            if (!v.isFocusableInTouchMode()) v.setFocusableInTouchMode(true);
        } catch (Throwable ignored) {}
        boolean ok = false;
        try { ok = v.requestFocus(); } catch (Throwable ignored) {}
        if (!ok) {
            try { ok = v.requestFocusFromTouch(); } catch (Throwable ignored) {}
        }
        if (ok) overlayLastFocus = v;
        return ok;
    }

    /** 弹窗焦点丢了或被背景抢走：拉回最近聚焦的控件，没记录就按方向取第一/最后一个。 */
    private boolean focusOverlayInside(boolean fromEnd) {
        if (overlay == null) return false;
        if (overlayLastFocus != null && overlayLastFocus.isShown() && overlayLastFocus.isFocusable()
                && isAncestorOf(overlay.view, overlayLastFocus)) {
            if (focusOverlayView(overlayLastFocus)) return true;
        }
        List<View> fs = overlayFocusables();
        if (fs.isEmpty()) return false;
        View t = fromEnd ? fs.get(fs.size() - 1) : fs.get(0);
        return focusOverlayView(t);
    }

    private void guardOverlayFocus(KeyEvent event) {
        if (overlay == null || root == null) return;
        View f = root.findFocus();
        if (f != null && f != overlay.view && isAncestorOf(overlay.view, f)) {
            overlayLastFocus = f;
            return;
        }
        if (event == null || event.getAction() != KeyEvent.ACTION_DOWN) return;
        int k = event.getKeyCode();
        boolean dir = k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN
            || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
        if (!dir) return;
        focusOverlayInside(k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_LEFT);
    }

    private void showOverlay(View content, float widthFrac, float heightFrac) {
        View prevFocus;
        if (overlay != null) {
            // 同一弹窗内部刷新（换一批、调音面板重绘）：仍还回最初那个控件
            prevFocus = overlayReturnFocus;
        } else {
            prevFocus = root == null ? null : root.findFocus();
        }
        closeOverlay();
        overlayReturnFocus = prevFocus;
        FrameLayout dim = new FrameLayout(ctx);
        dim.setBackgroundColor(0xCC0D0A1A);
        dim.setFocusable(true);
        // 遮罩自己只在没有可聚焦子控件时才接焦点，别抢弹窗按钮的焦点
        dim.setDescendantFocusability(ViewGroup.FOCUS_AFTER_DESCENDANTS);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        int rw = root.getWidth() > 0 ? root.getWidth() : ctx.getResources().getDisplayMetrics().widthPixels;
        int rh = root.getHeight() > 0 ? root.getHeight() : ctx.getResources().getDisplayMetrics().heightPixels;
        if (widthFrac > 0) lp.width = (int) (rw * widthFrac);
        if (heightFrac > 0) lp.height = (int) (rh * heightFrac);
        dim.addView(content, lp);
        dim.setOnClickListener(v -> closeOverlay());
        content.setOnClickListener(v -> {});
        root.addView(dim, new FrameLayout.LayoutParams(-1, -1));
        dim.bringToFront();
        overlay = new Overlay(dim);
        overlayLastFocus = null;
        List<View> fs = overlayFocusables();
        if (!fs.isEmpty()) focusOverlayView(fs.get(0));
        // 布局完成后再补一次：刚 addView 时子控件可能还没完成测量，TV 上请求焦点会落空
        dim.post(() -> {
            if (overlay == null || overlay.view != dim) return;
            View cur = root == null ? null : root.findFocus();
            if (cur == null || cur == dim || !isAncestorOf(dim, cur)) focusOverlayInside(false);
        });
    }

    private void showOverlay(View content) {
        showOverlay(content, 0f, 0f);
    }

    private void closeOverlay() {
        boolean had = overlay != null;
        if (overlay != null && overlay.view.getParent() != null) ((ViewGroup) overlay.view.getParent()).removeView(overlay.view);
        overlay = null;
        overlayLastFocus = null;
        tuneMuteBtn = null;
        tuneVolLabel = null;
        if (had) {
            View back = overlayReturnFocus;
            overlayReturnFocus = null;
            if (back != null && back.isAttachedToWindow() && back.isShown() && back.isFocusable()) {
                try {
                    if (!back.isFocusableInTouchMode() && root != null && root.isInTouchMode()) back.setFocusableInTouchMode(true);
                } catch (Throwable ignored) {}
                boolean ok = false;
                try { ok = back.requestFocus(); } catch (Throwable ignored) {}
                if (!ok) {
                    try { back.requestFocusFromTouch(); } catch (Throwable ignored) {}
                }
            }
        }
    }

    private static final class Overlay {
        final View view;
        Overlay(View v) { view = v; }
    }

    private LinearLayout panel() {
        LinearLayout p = new LinearLayout(ctx);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setBackground(round(0xEE1A0A3D, 12, 1, 0x55B070FF));
        p.setPadding(dp(22), dp(18), dp(22), dp(18));
        return p;
    }

    private void confirmOverlay(String msg, final Runnable yes) {
        final boolean tv = isTvLike();
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setBackground(round(0xEE1A0A3D, 12, 1, 0x55B070FF));
        panel.setPadding(fpix(tv ? 28 : 18), fpix(tv ? 20 : 16), fpix(tv ? 28 : 18), fpix(tv ? 20 : 16));
        TextView m = otv(msg, tv ? 17f : 15.5f, C_WHITE, true);
        m.setGravity(Gravity.CENTER);
        m.setLineSpacing(0, 1.15f);
        int rw = root != null && root.getWidth() > 0 ? root.getWidth() : ctx.getResources().getDisplayMetrics().widthPixels;
        int maxW = tv
            ? Math.max(dp(220), Math.min(dp(600), (int) (rw * 0.62f)))
            : Math.max(fpix(200), Math.min(fpix(420), (int) (rw * 0.86f)));
        m.setMaxWidth(maxW);
        panel.addView(m, new LinearLayout.LayoutParams(-2, -2));
        // 窄屏（手机竖屏 / 小屏）按钮竖排，宽屏横排
        final boolean narrow = rw < fpix(360);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(narrow ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        TextView ok = pill("确定", () -> { closeOverlay(); yes.run(); });
        TextView cancel = pill("取消", this::closeOverlay);
        int padH = fpix(tv ? 24 : 18);
        ok.setPadding(padH, 0, padH, 0);
        cancel.setPadding(padH, 0, padH, 0);
        ok.setMinWidth(fpix(tv ? 108 : 124));
        cancel.setMinWidth(fpix(tv ? 108 : 124));
        if (!tv) {
            // 手机触摸尺寸：标准字号 + 更厚的按钮
            ok.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
            cancel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f);
        }
        int btnH = fpix(tv ? 36 : 44);
        int gap = fpix(tv ? 6 : 10);
        int topGap = fpix(tv ? 16 : 14);
        int btnW = narrow ? Math.max(fpix(200), maxW) : -2;
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(btnW, btnH);
        olp.setMargins(gap, topGap, gap, 0);
        row.addView(ok, olp);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(btnW, btnH);
        clp.setMargins(gap, narrow ? fpix(8) : topGap, gap, 0);
        row.addView(cancel, clp);
        panel.addView(row, new LinearLayout.LayoutParams(-2, -2));
        showOverlay(panel);
    }

    private void showQrOverlay() {
        final String url = "http://" + Core.lanIp() + ":" + Core.PORT + "/";
        LinearLayout panel = panel();
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(dp(24), dp(18), dp(24), dp(18));
        TextView qrTitle = tv("手机扫码点歌", 20, C_WHITE, true);
        setLeadingIcon(qrTitle, "QR", C_TEAL, 19);
        panel.addView(qrTitle);
        TextView hint = tv("手机与电视连接同一局域网，扫码即用", 12, 0xFFC9B8FF, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-2, -2);
        hlp.setMargins(0, dp(6), 0, dp(12));
        panel.addView(hint, hlp);
        ImageView qr = new ImageView(ctx);
        qr.setImageBitmap(Core.qrBitmap(url, 420));
        qr.setBackground(round(C_WHITE, 8));
        qr.setPadding(dp(8), dp(8), dp(8), dp(8));
        panel.addView(qr, new LinearLayout.LayoutParams(dp(190), dp(190)));
        TextView u = tv(url, 13, C_GOLD, false);
        LinearLayout.LayoutParams ulp = new LinearLayout.LayoutParams(-2, -2);
        ulp.setMargins(0, dp(10), 0, dp(12));
        panel.addView(u, ulp);
        TextView close = pill("关闭", this::closeOverlay);
        panel.addView(close, new LinearLayout.LayoutParams(dp(110), dp(34)));
        showOverlay(panel);
    }

    private void showSongActions(final Core.Song s) {
        LinearLayout panel = panel();
        panel.setGravity(Gravity.CENTER);
        TextView title = tv(s.name, 21, C_WHITE, true);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        panel.addView(title, new LinearLayout.LayoutParams(dp(420), -2));
        TextView sub = tv(s.singer + (s.lang.isEmpty() ? "" : " · " + s.lang), 13, C_DIM, false);
        sub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, -2);
        slp.setMargins(0, dp(6), 0, dp(14));
        panel.addView(sub, slp);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        boolean fav = Core.isFav(s);
        TextView bPoint = pill("SONG", "点歌", () -> { closeOverlay(); point(s, false); });
        TextView bTop = pill("TOP", "顶歌", () -> { closeOverlay(); point(s, true); });
        TextView bFav = pill(fav ? "FAV_ON" : "FAV", fav ? "已收藏" : "收藏", () -> { Core.toggleFav(s); closeOverlay(); renderContent(); });
        TextView bClose = pill("CLEAR", "关闭", this::closeOverlay);
        for (TextView b : new TextView[]{bPoint, bTop, bFav, bClose}) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(36));
            lp.setMargins(dp(5), 0, dp(5), 0);
            row.addView(b, lp);
        }
        panel.addView(row);
        showOverlay(panel);
    }

    private List<Core.Song> guessList() {
        LinkedHashMap<String, Core.Song> pick = new LinkedHashMap<>();
        for (Core.Song s : Core.history()) pick.put(s.number + s.name, s);
        for (Core.Song s : Core.favSongs()) pick.put(s.number + s.name, s);
        for (Core.Song s : Core.frequent()) pick.put(s.number + s.name, s);
        for (Core.Song s : Core.hot(30, guessOffset)) pick.put(s.number + s.name, s);
        List<Core.Song> out = new ArrayList<>(pick.values());
        return out.size() > 10 ? out.subList(0, 10) : out;
    }

    private void showGuessOverlay() {
        final List<Core.Song> songs = new ArrayList<>(guessList());
        LinearLayout panel = panel();
        panel.setPadding(dp(18), dp(14), dp(18), dp(14));
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = tv("猜你想唱", 21, C_GOLD, true);
        setLeadingIcon(title, "HEART", 0xFFFF9EC4, 20);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView refresh = pill("CHECK", "换一批", () -> { guessOffset += 10; showGuessOverlay(); });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(-2, dp(30));
        rlp.setMargins(dp(4), 0, dp(8), 0);
        header.addView(refresh, rlp);
        header.addView(iconButton("CLEAR", 40, 30, 18, null, this::closeOverlay), new LinearLayout.LayoutParams(dp(40), dp(30)));
        panel.addView(header);
        TextView hint = tv("根据已唱 / 收藏 / 常唱 / 热歌推荐，点歌即加入队列", 12, C_DIM, false);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(-1, -2);
        hlp.setMargins(dp(4), dp(6), 0, dp(8));
        panel.addView(hint, hlp);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout grid = new LinearLayout(ctx);
        grid.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(grid, new ScrollView.LayoutParams(-1, -2));
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        if (songs.isEmpty()) {
            TextView empty = tv("暂无推荐，先选择曲库点几首", 14, C_DIM, false);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(28), 0, dp(28));
            grid.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        }
        for (int r = 0; r < songs.size(); r += 2) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                if (r + c < songs.size()) {
                    row.addView(guessCell(songs.get(r + c), r + c), weightLp(1f, 52, 3, 3, 3, 3));
                } else {
                    row.addView(new View(ctx), new LinearLayout.LayoutParams(0, dp(52), 1f));
                }
            }
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(-1, dp(58));
            grid.addView(row, glp);
        }
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-1, dp(40));
        flp.setMargins(0, dp(12), 0, 0);
        panel.addView(footer, flp);
        TextView count = tv("共 " + songs.size() + " 首推荐", 12, C_DIM, false);
        footer.addView(count, new LinearLayout.LayoutParams(0, -1, 1f));
        TextView all = pill("一键点歌(" + songs.size() + "首)", () -> {
            enqueueAll(songs, "推荐里没有可播放且未点的歌曲");
            closeOverlay();
        });
        all.setPadding(dp(20), 0, dp(20), 0);
        footer.addView(all, new LinearLayout.LayoutParams(-2, dp(36)));
        showOverlay(panel, 0.74f, 0.82f);
    }

    private View guessCell(final Core.Song s, int index) {
        LinearLayout cell = new LinearLayout(ctx);
        cell.setOrientation(LinearLayout.HORIZONTAL);
        cell.setGravity(Gravity.CENTER_VERTICAL);
        cell.setPadding(dp(10), dp(4), dp(8), dp(4));
        cell.setTag("guess:" + s.number + ":" + s.name);
        focusStyle(cell, round(C_ITEM, 5), focusFill(5), 0, 0);
        LinearLayout texts = new LinearLayout(ctx);
        texts.setOrientation(LinearLayout.VERTICAL);
        cell.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView t = tv(s.name, 14, C_WHITE, false);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(t);
        int cnt = 0;
        for (Core.Song h : Core.history()) if (h.number.equals(s.number) && h.name.equals(s.name)) cnt++;
        String tagLabel = cnt > 0 ? "唱过" + cnt + "次" : (index == 0 ? "飙升TOP1" : (index < 3 ? "热门TOP" + (index + 1) : "人气热歌"));
        TextView sg = tv(s.singer, 11, C_DIM, false);
        sg.setSingleLine(true);
        sg.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(sg);
        TextView label = tv(tagLabel, 10, cnt > 0 ? C_DIM : C_RED, false);
        label.setPadding(dp(4), 0, 0, 0);
        label.setSingleLine(true);
        label.setGravity(Gravity.CENTER_VERTICAL);
        cell.addView(label, new LinearLayout.LayoutParams(-2, -1));
        cell.setOnClickListener(v -> point(s, false));
        return cell;
    }

    private void showTuningOverlay() {
        final LinearLayout panel = panel();
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView tuneTitle = tv("调音", 20, C_WHITE, true);
        setLeadingIcon(tuneTitle, "TUNE", C_GOLD, 19);
        header.addView(tuneTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView done = pill("完成", this::closeOverlay);
        header.addView(done, new LinearLayout.LayoutParams(dp(70), dp(30)));
        panel.addView(header);
        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(2), dp(8), dp(2), dp(4));
        scroll.addView(list, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, 0, 1f);
        slp.setMargins(0, dp(6), 0, 0);
        panel.addView(scroll, slp);

        tuneVolLabel = tv("音量 " + Core.volume + "%" + (Core.muted ? "（已静音）" : ""), 15, C_WHITE, true);
        list.addView(tuneVolLabel, wrapLp(2));
        SeekBar vol = new SeekBar(ctx);
        vol.setMax(100);
        vol.setProgress(Core.volume);
        vol.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int pr, boolean fromUser) {
                if (!fromUser) return;
                Core.volume = pr; Core.muted = false;
                applyVolume();
                if (tuneVolLabel != null) tuneVolLabel.setText("音量 " + pr + "%");
                persistAudio();
                refreshNow();
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        list.addView(vol, new LinearLayout.LayoutParams(-1, dp(38)));
        tuneMuteBtn = pill(Core.muted ? "取消静音" : "静音", () -> {
            handleCommand("mute");
            if (tuneMuteBtn != null) tuneMuteBtn.setText(Core.muted ? "取消静音" : "静音");
            if (tuneVolLabel != null) tuneVolLabel.setText("音量 " + Core.volume + "%" + (Core.muted ? "（已静音）" : ""));
        });
        addRow(list, 2, tuneMuteBtn, pill("音量-", () -> {
            adjustVolume(-10);
            if (tuneVolLabel != null) tuneVolLabel.setText("音量 " + Core.volume + "%");
            if (tuneMuteBtn != null) tuneMuteBtn.setText(Core.muted ? "取消静音" : "静音");
            vol.setProgress(Core.volume);
        }), pill("音量+", () -> {
            adjustVolume(10);
            if (tuneVolLabel != null) tuneVolLabel.setText("音量 " + Core.volume + "%");
            if (tuneMuteBtn != null) tuneMuteBtn.setText(Core.muted ? "取消静音" : "静音");
            vol.setProgress(Core.volume);
        }), pill(Core.vocalOriginal ? "切伴唱" : "切原唱", () -> { handleCommand("vocal"); ui.post(this::showTuningOverlay); }));

        TextView toneLabel = tv("升降调 " + (Core.tone > 0 ? "+" : "") + Core.tone + "（半音，变调不变速）", 15, C_WHITE, true);
        list.addView(toneLabel, wrapLp(12));
        addRow(list, 4, pill("降调", () -> { handleCommand("toneDown"); ui.post(this::showTuningOverlay); }),
            pill("原调", () -> { Core.tone = 0; applyTone(); persistAudio(); refreshNow(); ui.post(this::showTuningOverlay); }),
            pill("升调", () -> { handleCommand("toneUp"); ui.post(this::showTuningOverlay); }),
            pill("快退10秒", () -> handleCommand("seekBack")), pill("快进10秒", () -> handleCommand("seekFwd")));

        list.addView(tv("均衡器", 15, C_WHITE, true), wrapLp(12));
        buildEq(list);
        showOverlay(panel, 0.56f, 0.88f);
    }

    private void persistAudio() {
        Core.prefs().edit().putInt("volume", Core.volume).putBoolean("muted", Core.muted)
            .putBoolean("vocalOriginal", Core.vocalOriginal).putInt("tone", Core.tone).apply();
    }

    private void applyTone() {
        if (player == null || !prepared) return;
        player.setTone(Core.tone);
    }

    private void ensureEqualizer() throws Exception {
        if (equalizer != null) return;
        if (player == null) throw new Exception("开始播放后可用");
        int session = 0;
        try { session = player.getAudioSessionId(); } catch (Exception ignored) {}
        if (session == 0) throw new Exception("开始播放后可用");
        Equalizer eq = new Equalizer(0, session);
        short bands = eq.getNumberOfBands();
        short[] range = eq.getBandLevelRange();
        for (short b = 0; b < bands; b++) {
            int saved = Core.prefs().getInt("eq_" + b, Integer.MIN_VALUE);
            if (saved != Integer.MIN_VALUE) {
                int level = Math.max(range[0], Math.min(range[1], saved));
                try { eq.setBandLevel(b, (short) level); } catch (Exception ignored) {}
            }
        }
        eq.setEnabled(Core.prefs().getBoolean("eqEnabled", false));
        equalizer = eq;
    }

    private void buildEq(final LinearLayout list) {
        try {
            ensureEqualizer();
            equalizer.setEnabled(Core.prefs().getBoolean("eqEnabled", false));
            final short bands = equalizer.getNumberOfBands();
            final short[] range = equalizer.getBandLevelRange();
            final TextView toggle = pill(equalizer.getEnabled() ? "均衡器：开启" : "均衡器：关闭", () -> {});
            toggle.setOnClickListener(v -> {
                boolean on = !equalizer.getEnabled();
                equalizer.setEnabled(on);
                Core.prefs().edit().putBoolean("eqEnabled", on).apply();
                toggle.setText(on ? "均衡器：开启" : "均衡器：关闭");
                toast(on ? "均衡器已开启" : "均衡器已关闭");
            });
            String[] presets = {"平坦", "流行", "摇滚", "人声"};
            final int[][] gains = {{0, 0, 0, 0, 0}, {4, 2, 0, 2, 4}, {5, 3, -1, 3, 5}, {-2, 1, 4, 3, 0}};
            TextView[] presetBtns = new TextView[presets.length];
            for (int pi = 0; pi < presets.length; pi++) {
                final int idx = pi;
                presetBtns[pi] = pill(presets[pi], () -> {
                    for (short b = 0; b < bands; b++) {
                        int g = gains[idx][Math.min(b, 4)] * 100;
                        g = Math.max(range[0], Math.min(range[1], g));
                        try { equalizer.setBandLevel(b, (short) g); } catch (Exception ignored) {}
                        Core.prefs().edit().putInt("eq_" + b, g).apply();
                    }
                    if (!equalizer.getEnabled()) { equalizer.setEnabled(true); Core.prefs().edit().putBoolean("eqEnabled", true).apply(); }
                    ui.post(this::showTuningOverlay);
                });
            }
            addRow(list, 4, toggle, presetBtns[0], presetBtns[1], presetBtns[2], presetBtns[3]);
            for (short b = 0; b < bands; b++) {
                final short band = b;
                int freq = equalizer.getCenterFreq(b) / 1000;
                int saved = Core.prefs().getInt("eq_" + b, Integer.MIN_VALUE);
                if (saved != Integer.MIN_VALUE) try { equalizer.setBandLevel(b, (short) saved); } catch (Exception ignored) {}
                final String freqLabel = freq >= 1000 ? (freq / 1000) + "kHz" : freq + "Hz";
                final TextView label = tv(freqLabel + "  " + (equalizer.getBandLevel(b) / 100) + "dB", 12, C_DIM, false);
                list.addView(label, wrapLp(6));
                SeekBar sb = new SeekBar(ctx);
                sb.setMax(range[1] - range[0]);
                sb.setProgress(equalizer.getBandLevel(b) - range[0]);
                sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    public void onProgressChanged(SeekBar s2, int pr, boolean fromUser) {
                        if (!fromUser) return;
                        short level = (short) (pr + range[0]);
                        try { equalizer.setBandLevel(band, level); } catch (Exception ignored) {}
                        Core.prefs().edit().putInt("eq_" + band, level).apply();
                        label.setText(freqLabel + "  " + (level / 100) + "dB");
                    }
                    public void onStartTrackingTouch(SeekBar s2) {}
                    public void onStopTrackingTouch(SeekBar s2) {}
                });
                list.addView(sb, new LinearLayout.LayoutParams(-1, dp(34)));
            }
        } catch (Exception e) {
            list.addView(tv("均衡器：" + e.getMessage(), 12, 0xFFFFB03C, false), wrapLp(6));
        }
    }

    private void setStatus(String s) {
        Core.status = s;
        if (statusText != null) statusText.setText(s);
    }

    private void refreshNow() {
        String curName = Core.current == null ? "未播放" : Core.current.name + " - " + Core.current.singer;
        String nextName;
        int qsize;
        synchronized (Core.class) {
            qsize = Core.queue.size();
            nextName = Core.queue.isEmpty() ? "" : Core.queue.get(0).name;
        }
        if (homeTipText != null) homeTipText.setText("当前：" + curName + "    下一首：" + (nextName.isEmpty() ? "无" : nextName));
        renderHomeQueue();
        if (tipText != null) tipText.setText("当前: " + curName + "    下首: " + (nextName.isEmpty() ? "无" : nextName));
        if (fsSongInfo != null) fsSongInfo.setText("当前: " + curName + "    下首: " + (nextName.isEmpty() ? "无" : nextName));
        if (queueBadge != null) {
            queueBadge.setText(String.valueOf(qsize));
            queueBadge.setVisibility(qsize > 0 ? View.VISIBLE : View.GONE);
        }
        boolean isPlaying = isPlayingSafe();
        if (pausePill != null) { pausePill.setText(isPlaying ? "暂停" : "播放"); setLeadingIcon(pausePill, isPlaying ? "PAUSE" : "PLAY"); }
        if (fsPauseText != null) fsPauseText.setText(isPlaying ? "暂停" : "播放");
        if (fsPauseIcon != null) fsPauseIcon.setIcon(isPlaying ? "PAUSE" : "PLAY", 0xF2FFFFFF);
        if (vocalPill != null) { vocalPill.setText(Core.vocalOriginal ? "原唱" : "伴唱"); setLeadingIcon(vocalPill, Core.vocalOriginal ? "ORIGIN" : "ACCOMP"); }
        if (fsVocalText != null) fsVocalText.setText(Core.vocalOriginal ? "原唱" : "伴唱");
        if (fsVocalIcon != null) fsVocalIcon.setIcon(Core.vocalOriginal ? "ORIGIN" : "ACCOMP", 0xF2FFFFFF);
        if (statusText != null) statusText.setText(Core.status + "｜" + (Core.vocalOriginal ? "原唱" : "伴唱") + "｜音量" + Core.volume + (Core.muted ? "｜已静音" : ""));
        if (bottomVolRing != null) bottomVolRing.setState(Core.volume, Core.muted);
        if (bottomVolIcon != null) bottomVolIcon.setIcon("MUTE", C_WHITE);
        if (fsMuteText != null) fsMuteText.setText(Core.muted ? "已静音" : "静音");
        if (fsMuteIcon != null) fsMuteIcon.setIcon("MUTE", Core.muted ? C_RED : 0xF2FFFFFF);
        if (statusDot != null) statusDot.setTextColor(Core.hasDb() ? C_TEAL : 0xFFFFB03C);
        if (tuneMuteBtn != null) tuneMuteBtn.setText(Core.muted ? "取消静音" : "静音");
        if (tuneVolLabel != null) tuneVolLabel.setText("音量 " + Core.volume + "%" + (Core.muted ? "（已静音）" : ""));
    }

    private String fmtTime(long ms) {
        if (ms < 0) ms = 0;
        long sec = ms / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60, sec % 60);
    }

    private void updateEndingMarquee(long p, long d) {
        if (fsMarquee == null) return;
        if (!fullscreen || player == null || !prepared || d <= 0 || p <= 0) { hideEndingMarquee(); return; }
        long remain = d - p;
        if (remain > 10000L || remain < 0) { hideEndingMarquee(); return; }
        String curName = Core.current == null ? "" : Core.current.name;
        String nextName;
        synchronized (Core.class) { nextName = Core.queue.isEmpty() ? "" : Core.queue.get(0).name; }
        if (curName.isEmpty() || nextName.isEmpty()) { hideEndingMarquee(); return; }
        String key = curName + "|" + nextName;
        if (key.equals(fsMarqueeKey) && fsMarquee.getVisibility() == View.VISIBLE) return;
        fsMarqueeKey = key;
        String text = "当前《" + curName + "》即将演唱完毕，下一首《" + nextName + "》";
        fsMarquee.setText(text);
        int maxW = root != null && root.getWidth() > 0 ? Math.min(dp(640), root.getWidth() - dp(360)) : dp(460);
        if (maxW < dp(200)) maxW = dp(200);
        float tw = fsMarquee.getPaint().measureText(text);
        int w = (int) Math.min(maxW, Math.max(dp(160), tw - dp(28)));
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) fsMarquee.getLayoutParams();
        if (lp.width != w) { lp.width = w; fsMarquee.setLayoutParams(lp); }
        fsMarquee.setVisibility(View.VISIBLE);
        fsMarquee.setSelected(false);
        fsMarquee.post(() -> { if (fsMarquee != null && fsMarquee.getVisibility() == View.VISIBLE) fsMarquee.setSelected(true); });
    }

    private void hideEndingMarquee() {
        if (fsMarquee == null) return;
        if (fsMarqueeKey.isEmpty() && fsMarquee.getVisibility() != View.VISIBLE) return;
        fsMarqueeKey = "";
        fsMarquee.setSelected(false);
        fsMarquee.setVisibility(View.GONE);
    }

    private void updateProgress() {
        if (!pageActive) return;
        if (switchToQueuedIfPublic()) return;
        if (healAudioIfNeeded()) return;
        if (player != null) {
            long d = durationSafe();
            long p = positionSafe();
            Core.rememberPosition(p);
            if (p > 0 && System.currentTimeMillis() - lastStateSaveAt > 4000) {
                lastStateSaveAt = System.currentTimeMillis();
                Core.persistPlaybackState();
            }
            int pr = d > 0 ? (int) (p * 1000 / d) : 0;
            if (fsSeekBar != null && !fsSeekBar.isPressed()) fsSeekBar.setProgress(pr);
            if (fsTime != null) fsTime.setText(fmtTime(p) + " / " + fmtTime(d));
            updateEndingMarquee(p, d);
            boolean playing = isPlayingSafe();
            Core.playing = playing;
            if (pausePill != null) { pausePill.setText(playing ? "暂停" : "播放"); setLeadingIcon(pausePill, playing ? "PAUSE" : "PLAY"); }
            if (fsPauseText != null) fsPauseText.setText(playing ? "暂停" : "播放");
            if (fsPauseIcon != null) fsPauseIcon.setIcon(playing ? "PAUSE" : "PLAY", 0xF2FFFFFF);
        }
    }

    private void toast(String s) { ToastShim.show(ctx, s); }

    private static final class ToastShim {
        static void show(Context c, String s) { android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_LONG).show(); }
    }

    private boolean ensurePlayer() {
        if (player != null) return true;
        KtvPlayer p = KtvPlayer.create();
        player = p;
        KtvLog.d("ensurePlayer backend=" + p.backendName());
        configurePlayer(p);
        if (videoSurface != null) { try { p.setSurface(videoSurface); } catch (Exception ignored) {} }
        bindPlayerListeners(p);
        applyVolume();
        return true;
    }

    private void bindPlayerListeners(final KtvPlayer mp) {
        mp.setListener(new KtvPlayer.Listener() {
            public void onPrepared() {
                if (mp != player || prepareToken != playToken) return;
                onPlayerPrepared(mp);
            }
            public void onVideoSizeChanged(int w, int h) {
                if (mp != player) return;
                applyVideoMatrix();
            }
            public void onCompletion() {
                if (mp != player || prepareToken != playToken) return;
                onPlayerCompleted(mp);
            }
            public void onError(int what, int extra) {
                if (mp != player || prepareToken != playToken) return;
                prepared = false;
                Core.playing = false;
                handlePlayerError("播放失败（" + what + "/" + extra + "）");
            }
            public void onAudioSidecarError(String reason) {
                if (mp != player) return;
                KtvLog.d("sidecar error song=" + (Core.current == null ? "" : Core.current.name) + " " + reason);
                ui.post(() -> { if (mp == player && pageActive && activePage == KtvPage.this) recoverAudioSidecar(reason); });
            }
        });
    }

    private void onPlayerCompleted(KtvPlayer mp) {
        long now = System.currentTimeMillis();
        if (now - lastCompletionAt < 800) return;
        lastCompletionAt = now;
        prepared = false;
        Core.playing = false;
        playNext();
    }

    private void configurePlayer(KtvPlayer mp) {
        mp.configure(ctx);
    }

    private void onPlayerPrepared(KtvPlayer mp) {
        if (destroyed || !pageActive || activePage != this) return;
        prepared = true;
        try {
            KtvLog.d("prepared backend=" + mp.backendName() + " tracks=" + mp.audioTrackCount()
                + " codec=" + mp.audioCodecInfo() + " song=" + (Core.current == null ? "" : Core.current.name));
        } catch (Throwable ignored) {}
        startingPlayback = false;
        failStreak = 0;
        lastFailure = "";
        applyVolume();
        if (pendingSeekMs >= 0) {
            int seek = pendingSeekMs;
            pendingSeekMs = -1;
            try {
                long dur = mp.getDuration();
                if (dur > 0 && seek > dur - 1500) seek = 0;
                if (seek > 0) mp.seekTo(seek);
            } catch (Exception ignored) {}
        }
        applyVocal();
        if (startWhenPrepared) {
            if (pageActive && activePage == this) {
                requestAudioFocus();
                try { mp.start(); } catch (Exception ignored) {}
            } else {
                resumeOnVisible = true;
            }
        }
        startWhenPrepared = false;
        applyVideoMatrix();
        applyTone();
        if (equalizer != null) {
            try { equalizer.release(); } catch (Exception ignored) {}
            equalizer = null;
        }
        try { ensureEqualizer(); } catch (Exception ignored) {}
        boolean playing = isPlayingSafe();
        Core.playing = playing;
        setStatus((Core.publicBroadcast ? "公播中：" : "播放中：") + (Core.current == null ? "" : Core.current.name));
        if (playing && pageActive) {
            showSongIntro(Core.current);
            scheduleAutoFullscreen();
        }
        refreshNow();
    }

    private void handlePlayerError(String reason) {
        int token = playToken;
        // IJK 播不了 → 换 Exo 内核再试一次；还不行 → 系统播放器再试一次；都失败才切下一首
        if (fallbackBackend(reason, true)) return;
        try { if (player != null) player.reset(); } catch (Exception ignored) {}
        prepared = false;
        startingPlayback = false;
        startWhenPrepared = false;
        failAndNext(reason, token);
    }

    /** 播放内核兜底：IJK → Exo（宿主/APK 里有 Exo 时）→ 系统 MediaPlayer。返回 true 表示已换内核重试。 */
    private boolean fallbackBackend(String why, boolean allowSystem) {
        if (destroyed || !pageActive || activePage != this || player == null) return false;
        long pos = 0;
        try { pos = player.getCurrentPosition(); } catch (Throwable ignored) {}
        if (player.isIjk() && !exoFallbackTried) {
            exoFallbackTried = true;
            KtvPlayer np = KtvPlayer.createExo(ctx);
            KtvLog.d("backend fallback exo why=" + why + " ok=" + (np != null));
            if (np != null) {
                switchPlayer(np, pos, "IJK 播放失败，已换 Exo 内核重试");
                return true;
            }
        }
        if (allowSystem && !systemFallbackTried && !player.isMpBackend()) {
            systemFallbackTried = true;
            KtvLog.d("backend fallback system why=" + why);
            try {
                switchPlayer(KtvPlayer.create(true), pos, "已换系统播放器内核重试");
                return true;
            } catch (Throwable t) {
                KtvLog.d("backend fallback system fail " + t);
            }
        }
        return false;
    }

    /** 换播放内核后，把当前歌曲、画面和进度原样接上继续播。 */
    private void switchPlayer(KtvPlayer np, long resumePos, String msg) {
        final int token = playToken;
        try { if (player != null) { player.pause(); player.release(); } } catch (Throwable ignored) {}
        player = np;
        KtvLog.d("switch backend=" + np.backendName() + " resume=" + resumePos + " song="
            + (Core.current == null ? "" : Core.current.name));
        configurePlayer(np);
        bindPlayerListeners(np);
        if (videoSurface == null && texture != null && texture.isAvailable()) attachSurface(texture.getSurfaceTexture());
        if (videoSurface != null) { try { np.setSurface(videoSurface); } catch (Throwable ignored) {} }
        // 新内核重新开始：把音频侧车状态清一遍
        audioTier = 0;
        audioTriedMask = 0;
        audioGivenUp = false;
        audioFallbackStarted = false;
        audioIssueLogged = false;
        audioSelectRetries = 0;
        prepared = false;
        startingPlayback = true;
        startWhenPrepared = true;
        pendingSeekMs = resumePos > 1200 ? (int) Math.min(Integer.MAX_VALUE - 1000L, resumePos) : -1;
        prepareToken = token;
        applyVolume();
        try {
            String source = currentUrl == null ? "" : currentUrl;
            if (source.startsWith("file://")) {
                String path = Uri.parse(source).getPath();
                source = path != null ? path : source.substring(7);
            }
            np.setDataSource(source);
            np.prepareAsync();
        } catch (Throwable e) {
            KtvLog.d("switch backend prepare fail " + e);
            handlePlayerError("切换播放内核失败：" + e.getMessage());
            return;
        }
        setStatus(msg + "：" + (Core.current == null ? "" : Core.current.name));
        refreshNow();
    }

    private void applyVolume() {
        if (player == null) return;
        float v = Core.muted ? 0f : Core.volume / 100f;
        player.setVolume(v, v);
    }

    private boolean isPlayingSafe() {
        return player != null && prepared && player.isPlaying();
    }

    private long positionSafe() {
        return player != null && prepared ? player.getCurrentPosition() : 0L;
    }

    private long durationSafe() {
        return player != null && prepared ? player.getDuration() : 0L;
    }

    private void releasePlayer() {
        startWhenPrepared = false;
        startingPlayback = false;
        prepareToken = -1;
        prepared = false;
        abandonAudioFocus();
        releaseVideoSurface();
        if (equalizer != null) {
            try { equalizer.release(); } catch (Exception ignored) {}
            equalizer = null;
        }
        if (player != null) {
            player.release();
            player = null;
        }
        Core.playing = false;
    }

    private void playNext() {
        String avoid = Core.current == null ? "" : Core.current.number + "|" + Core.current.name;
        Core.Song s = Core.nextSong();
        boolean pub = false;
        if (s == null) {
            s = Core.nextPublicSong(avoid);
            pub = s != null;
        }
        if (s == null) {
            playToken++;
            prepareToken = -1;
            startingPlayback = false;
            abandonAudioFocus();
            Core.current = null; Core.playing = false; Core.publicBroadcast = false; currentUrl = "";
            Core.rememberPosition(0);
            Core.persistPlaybackState();
            prepared = false;
            startWhenPrepared = false;
            if (player != null) { try { player.reset(); } catch (Exception ignored) {} }
            if (fsSeekBar != null) fsSeekBar.setProgress(0);
            setStatus(lastFailure.isEmpty() ? "队列空，未点歌" : "未播放：" + lastFailure);
            refreshNow();
            return;
        }
        Core.publicBroadcast = pub;
        if (pub) {
            Core.current = s;
            Core.rememberPosition(0);
            Core.persistPlaybackState();
            Core.notifyChange();
        }
        playSong(s);
    }

    /** 公播时只要队列里有点歌，就立即切到用户点的歌。 */
    private boolean switchToQueuedIfPublic() {
        if (!Core.publicBroadcast) return false;
        synchronized (Core.class) {
            if (Core.queue.isEmpty()) return false;
        }
        failStreak = 0;
        playNext();
        return true;
    }

    private void failAndNext(String reason, int token) {
        lastFailure = reason;
        failStreak++;
        boolean hasNext = Core.publicBroadcast;
        synchronized (Core.class) { hasNext = hasNext || !Core.queue.isEmpty(); }
        if (failStreak >= 3) {
            boolean pub = Core.publicBroadcast;
            startingPlayback = false;
            prepareToken = -1;
            abandonAudioFocus();
            Core.current = null; Core.playing = false; Core.publicBroadcast = false;
            Core.persistPlaybackState();
            setStatus("连续 " + failStreak + " 首失败，已停下" + (pub ? "公播" : "并保留队列") + "：" + reason);
            toast("连续失败已停下：" + reason);
            refreshNow();
            return;
        }
        setStatus(reason + (hasNext ? "，自动切下一首" : ""));
        toast(reason);
        ui.postDelayed(() -> { if (token == playToken) { if (!pageActive) resumeOnVisible = true; else playNext(); } }, 1500);
        refreshNow();
    }

    private void applyNewSongPolicies() {
        if (Core.prefs().getInt("orderedVolumeMode", 0) == 1) {
            Core.volume = 80;
            Core.muted = false;
        }
        if (Core.prefs().getInt("orderedVocalMode", 0) == 1) {
            Core.vocalOriginal = Core.prefs().getBoolean("orderedSongOriginal", true);
        }
        persistAudio();
        applyVolume();
    }

    private void scheduleAutoFullscreen() {
        cancelAutoFullscreen();
        if (fullscreen || root == null || !pageActive) return;
        int sec = Core.prefs().getInt("autoFullscreenSec", 30);
        if (sec <= 0) return;
        if (Core.current == null || player == null || !isPlayingSafe()) return;
        autoFsTask = () -> {
            autoFsTask = null;
            if (!pageActive || fullscreen || root == null || Core.current == null || player == null) return;
            if (!isPlayingSafe()) return;
            setFullscreen(true);
        };
        ui.postDelayed(autoFsTask, sec * 1000L);
    }

    private void cancelAutoFullscreen() {
        if (autoFsTask != null) ui.removeCallbacks(autoFsTask);
        autoFsTask = null;
    }

    private void noteUserActivity() {
        if (root != null && !fullscreen) scheduleAutoFullscreen();
    }

    private void showSongIntro(final Core.Song s) {
        if (s == null || root == null) return;
        if (!Core.prefs().getBoolean("songIntroSubtitle", true)) return;
        if (introHideTask != null) ui.removeCallbacks(introHideTask);
        if (songIntroView != null) root.removeView(songIntroView);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(14), dp(8), dp(28), dp(9));
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{0xE68F35D8, 0xE6EA2FA4, 0x39EA2FA4});
        bg.setCornerRadius(dp(7));
        box.setBackground(bg);
        box.setAlpha(0f);
        TextView title = tv(s.name, 18, C_WHITE, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        box.addView(title);
        TextView singer = tv(s.singer == null ? "" : s.singer, 12, 0xF2FFFFFF, false);
        singer.setSingleLine(true);
        box.addView(singer);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
        lp.setMargins(dp(16), 0, dp(16), dp(64));
        int w = root.getWidth() > 0 ? root.getWidth() : dp(960);
        lp.width = Math.min(dp(340), Math.max(dp(180), w - dp(120)));
        root.addView(box, lp);
        songIntroView = box;
        box.animate().alpha(1f).setDuration(180).start();
        introHideTask = () -> {
            if (songIntroView == null) return;
            final LinearLayout v = songIntroView;
            v.animate().alpha(0f).setDuration(280).withEndAction(() -> {
                if (songIntroView == v) {
                    if (root != null) root.removeView(v);
                    songIntroView = null;
                }
            }).start();
        };
        ui.postDelayed(introHideTask, 3800L);
    }

    private void playSong(final Core.Song s) {
        if (s == null) return;
        final int token = ++playToken;
        startingPlayback = true;
        startWhenPrepared = false;
        pendingSeekMs = -1;
        silentAudioChecks = 0;
        lastAudioHealAt = 0;
        audioIssueLogged = false;
        audioSelectRetries = 0;
        audioTier = 0;
        audioTriedMask = 0;
        audioGivenUp = false;
        audioFallbackStarted = false;
        exoFallbackTried = false;
        systemFallbackTried = false;
        currentAudioPlan = null;
        if (player != null) { try { player.pause(); } catch (Exception ignored) {} }
        prepared = false;
        Core.playing = false;
        hideEndingMarquee();
        Core.current = s;
        Core.rememberPosition(0);
        Core.persistPlaybackState();
        if (!Core.publicBroadcast) Core.addHistory(s);
        applyNewSongPolicies();
        setStatus((Core.publicBroadcast ? "公播解析中：" : "解析中：") + s.name);
        refreshNow();
        new Thread(() -> {
            try {
                final String u = Core.resolveUrl(s);
                ui.post(() -> {
                    if (token != playToken || destroyed) return;
                    if (!pageActive || activePage != this) {
                        startingPlayback = false;
                        resumeOnVisible = true;
                        return;
                    }
                    try {
                        currentUrl = u;
                        if (!ensurePlayer()) return;
                        requestAudioFocus();
                        prepared = false;
                        boolean isRestoreSong = restoreSeekMs > 0 && s != null && restoreSongKey.equals(s.number + "|" + s.name);
                        pendingSeekMs = isRestoreSong ? restoreSeekMs : -1;
                        restoreSeekMs = 0;
                        startWhenPrepared = true;
                        lastCompletionAt = 0;
                        try { player.reset(); } catch (Throwable ignored) {}
                        configurePlayer(player);
                        bindPlayerListeners(player);
                        if (videoSurface == null && texture != null && texture.isAvailable()) attachSurface(texture.getSurfaceTexture());
                        if (videoSurface != null) { try { player.setSurface(videoSurface); } catch (Throwable ignored) {} }
                        String source = u;
                        if (u.startsWith("file://")) {
                            String path = Uri.parse(u).getPath();
                            source = path != null ? path : u.substring(7);
                        }
                        player.setDataSource(source);
                        applyVolume();
                        prepareToken = token;
                        player.prepareAsync();
                        setStatus("加载中：" + s.name);
                    } catch (Throwable e) {
                        startingPlayback = false;
                        handlePlayerError("播放器启动失败：" + e.getMessage());
                    }
                });
                // 音轨探测放到后台，不挡画面起播；结果回来后再决定要不要挂音频侧车
                final int[] plan = probeAudioPlan(u);
                KtvLog.d("probe key=" + s.number + "|" + s.name + " plan=" + Arrays.toString(plan));
                if (plan != null) {
                    ui.post(() -> {
                        if (token != playToken || destroyed) return;
                        onAudioPlanReady(plan);
                    });
                }
            } catch (Exception e) {
                ui.post(() -> {
                    if (token != playToken) return;
                    startingPlayback = false;
                    failAndNext("解析失败：" + e.getMessage(), token);
                });
            }
        }).start();
    }

    /** 逐条音轨识别编码：0=主播放器自己解，1=MPEG 软解侧车，2=系统解码器侧车。 */
    private int[] probeAudioPlan(String url) {
        if (url == null || url.isEmpty()) return null;
        synchronized (audioPlanCache) {
            int[] cached = audioPlanCache.get(url);
            if (cached != null) return cached;
        }
        int[] plan = null;
        android.media.MediaExtractor ex = new android.media.MediaExtractor();
        try {
            if (url.startsWith("http://") || url.startsWith("https://")) {
                java.util.HashMap<String, String> headers = new java.util.HashMap<>();
                headers.put("User-Agent", "okhttp/3.8.0");
                ex.setDataSource(ctx, Uri.parse(url), headers);
            } else {
                String path = url.startsWith("file://") ? Uri.parse(url).getPath() : url;
                if (path == null || path.isEmpty()) return null;
                ex.setDataSource(path);
            }
            int count = ex.getTrackCount();
            List<Integer> audios = new ArrayList<>();
            List<String> mimes = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String mime = null;
                try {
                    android.media.MediaFormat f = ex.getTrackFormat(i);
                    mime = f == null ? null : f.getString(android.media.MediaFormat.KEY_MIME);
                } catch (Throwable ignored) {}
                String m = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
                if (m.startsWith("audio/")) { audios.add(i); mimes.add(m); }
            }
            plan = new int[audios.size()];
            for (int j = 0; j < audios.size(); j++) {
                String m = mimes.get(j);
                int layer = 0;
                try { layer = sniffMpegLayer(ex, audios.get(j)); } catch (Throwable ignored) {}
                plan[j] = decideSidecarKind(m, layer);
                KtvLog.d("audio track ord=" + j + " mime=" + m + " layer=" + layer + " sidecar=" + plan[j]);
            }
        } catch (Throwable t) {
            KtvLog.d("audio probe fail " + t);
            plan = null;
        } finally {
            try { ex.release(); } catch (Throwable ignored) {}
        }
        if (plan != null) {
            synchronized (audioPlanCache) { audioPlanCache.put(url, plan); }
        }
        return plan;
    }

    private static int decideSidecarKind(String mime, int layer) {
        String m = mime == null ? "" : mime;
        if (m.contains("mp4a") || m.contains("aac")) return KtvPlayer.SIDECAR_NONE;  // IJK 自带 AAC
        if (m.contains("flac")) return KtvPlayer.SIDECAR_NONE;                        // IJK 自带 FLAC
        if (m.contains("mpeg") || m.contains("mp3") || m.contains("mp2") || m.contains("mp1") || m.isEmpty()) {
            if (layer == 3) return KtvPlayer.SIDECAR_NONE;                            // MP3（Layer III）IJK 能解
            if (layer == 1 || layer == 2) return KtvPlayer.SIDECAR_MPEG;              // MP1/MP2 交给 JLayer
            if (m.contains("l3")) return KtvPlayer.SIDECAR_NONE;
            if (m.contains("mp2") || m.contains("mp1") || m.contains("l1") || m.contains("l2")) return KtvPlayer.SIDECAR_MPEG;
            if (m.contains("mpeg") || m.isEmpty()) return KtvPlayer.SIDECAR_MPEG;     // 分不出层时 JLayer 三层都能解
            return KtvPlayer.SIDECAR_NONE;
        }
        // 其它编码（AC3/EAC3/DTS/Opus/Vorbis/WMA/PCM…）交给系统解码器兜底
        return KtvPlayer.SIDECAR_CODEC;
    }

    /** 探测结果回来：需要侧车就挂上（主播放器已经在放画面了）。 */
    private void onAudioPlanReady(int[] plan) {
        currentAudioPlan = plan;
        if (destroyed || player == null || audioGivenUp || audioTier != 0) return;
        if (player.isExo()) return; // Exo 内核自己解音频（含硬解失败自动换软件解码器），不用侧车
        if (plan == null || plan.length == 0) return;
        int ord = currentAudioOrdinal();
        int kind = plan[Math.max(0, Math.min(ord, plan.length - 1))];
        if (kind == KtvPlayer.SIDECAR_NONE) return;
        if (prepared && mainCanDecodeAudio()) return;
        startAudioTier(kind);
    }

    private boolean mainCanDecodeAudio() {
        if (player == null) return false;
        if (!player.isIjk()) return true;
        String codec = player.audioCodecInfo();
        return codec != null && !"?".equals(codec) && !codec.trim().isEmpty();
    }

    /** 真正挂上某一种音频兜底（1=MPEG 软解，2=系统解码器）。 */
    private boolean startAudioTier(int kind) {
        if (destroyed || player == null || audioGivenUp) return false;
        if (kind != KtvPlayer.SIDECAR_MPEG && kind != KtvPlayer.SIDECAR_CODEC) return false;
        if (kind == KtvPlayer.SIDECAR_MPEG) audioTriedMask |= 1; else audioTriedMask |= 2;
        int ord = currentAudioOrdinal();
        boolean ok = player.startSidecar(ctx, ord, kind, isPlayingSafe());
        if (!ok) return false;
        audioTier = kind;
        KtvLog.d("audio tier start kind=" + kind + " ord=" + ord + " song=" + (Core.current == null ? "" : Core.current.name));
        setStatus("音轨解码中：" + (Core.current == null ? "" : Core.current.name));
        refreshNow();
        return true;
    }

    /** 从音轨起始的原始采样里找 MPEG 音频帧头，返回层号 1/2/3，找不到返回 0。 */
    private static int sniffMpegLayer(android.media.MediaExtractor ex, int track) {
        try {
            ex.selectTrack(track);
            try { ex.seekTo(0, android.media.MediaExtractor.SEEK_TO_CLOSEST_SYNC); } catch (Throwable ignored) {}
            java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(65536);
            byte[] data = new byte[4096];
            int total = 0;
            for (int n = 0; n < 16 && total < data.length; n++) {
                buf.clear();
                int size;
                try { size = ex.readSampleData(buf, 0); } catch (Throwable t) { break; }
                if (size > 0) {
                    buf.limit(size);
                    int take = Math.min(size, data.length - total);
                    buf.get(data, total, take);
                    total += take;
                }
                try { if (!ex.advance()) break; } catch (Throwable t) { break; }
            }
            try { ex.unselectTrack(track); } catch (Throwable ignored) {}
            for (int i = 0; i + 3 < total; i++) {
                int b0 = data[i] & 0xFF, b1 = data[i + 1] & 0xFF, b2 = data[i + 2] & 0xFF;
                if (b0 != 0xFF || (b1 & 0xE0) != 0xE0) continue;
                int ver = (b1 >> 3) & 3;
                int layerBits = (b1 >> 1) & 3;
                int br = (b2 >> 4) & 0xF;
                int sr = (b2 >> 2) & 3;
                if (ver == 1 || layerBits == 0 || br == 0xF || sr == 3) continue;
                int layerNum = 4 - layerBits;
                if (hasNextMpegSync(data, i + 4, total, layerBits)) return layerNum;
                return layerNum;
            }
        } catch (Throwable ignored) {}
        return 0;
    }

    private static boolean hasNextMpegSync(byte[] data, int from, int total, int layerBits) {
        int limit = Math.min(total - 3, from + 2048);
        for (int i = Math.max(0, from); i < limit; i++) {
            int b0 = data[i] & 0xFF, b1 = data[i + 1] & 0xFF, b2 = data[i + 2] & 0xFF;
            if (b0 != 0xFF || (b1 & 0xE0) != 0xE0) continue;
            int ver = (b1 >> 3) & 3;
            int lb = (b1 >> 1) & 3;
            int br = (b2 >> 4) & 0xF;
            int sr = (b2 >> 2) & 3;
            if (ver == 1 || lb != layerBits || br == 0xF || sr == 3) continue;
            return true;
        }
        return false;
    }

    private int currentAudioOrdinal() {
        int n = 0;
        try { if (player != null) n = player.audioTrackCount(); } catch (Throwable ignored) {}
        if (n <= 0 && currentAudioPlan != null) n = currentAudioPlan.length;
        return n > 0 ? Math.max(0, Math.min(Core.vocalOriginal ? 0 : 1, n - 1)) : (Core.vocalOriginal ? 0 : 1);
    }

    private void applyVocal() {
        if (player == null || !prepared) return;
        try {
            int n = player.audioTrackCount();
            // 单音轨也要显式选中，部分文件默认没有选中任何音轨，会出现有画面没声音。
            boolean ok = player.selectAudioTrack(Core.vocalOriginal);
            if (n == 1 && !ok && !player.hasSidecar() && !Core.status.contains("单音轨")) {
                setStatus(Core.status + "（单音轨）");
            }
        } catch (Exception ignored) {}
    }

    private boolean healAudioIfNeeded() {
        long now = System.currentTimeMillis();
        if (now - lastAudioHealAt < 1200) return false;
        lastAudioHealAt = now;
        if (destroyed || player == null || !prepared || Core.current == null) return false;
        if (!hasAudioFocus) requestAudioFocus();
        ensureStreamVolumeOnce();
        try {
            if (player.hasSidecar()) {
                // 侧车很久没有 PCM 输出（网络断了/解码卡死）→ 换一种方式或放弃，画面不停
                if (player.sidecarStalled()) {
                    KtvLog.d("sidecar stalled song=" + Core.current.name);
                    recoverAudioSidecar("音频输出卡住");
                }
                return false;
            }
            if (audioGivenUp) return false;
            int n = player.audioTrackCount();
            if (n > 0 && player.selectedAudioTrackIndex() < 0 && audioSelectRetries < 3) {
                // 默认没有选中任何音轨时最多补选三次；已选中就不再反复 selectTrack，
                // 反复切换音轨会重置音频解码器，反而导致没声音/爆音。
                audioSelectRetries++;
                player.selectAudioTrack(Core.vocalOriginal);
            }
            if (player.isIjk() && !audioFallbackStarted && positionSafe() > 1500) {
                boolean empty = false;
                String codec = player.audioCodecInfo();
                if (codec != null && !"?".equals(codec)) empty = codec.trim().isEmpty();
                if (empty || n == 0) {
                    audioFallbackStarted = true;
                    KtvLog.d("ijk no audio decoder song=" + Core.current.name + " codec=" + codec + " tracks=" + n);
                    startAudioFallback();
                }
            }
        } catch (Throwable ignored) {}
        return false;
    }

    /** 主播放器解不了音轨时启动兜底：先看探测结果，没有就后台扫原始流。 */
    private void startAudioFallback() {
        if (destroyed || player == null || audioGivenUp || audioTier != 0) return;
        if (currentAudioPlan != null && currentAudioPlan.length > 0) {
            int ord = currentAudioOrdinal();
            int kind = currentAudioPlan[Math.max(0, Math.min(ord, currentAudioPlan.length - 1))];
            if (kind != KtvPlayer.SIDECAR_NONE) {
                if (startAudioTier(kind)) return;
            }
        }
        final int token = playToken;
        final String url = currentUrl;
        new Thread(() -> {
            int layer = probeRawMpeg(url);
            ui.post(() -> {
                if (token != playToken || destroyed || player == null || audioGivenUp || audioTier != 0) return;
                if (!prepared) return;
                if (layer > 0) {
                    if (!startAudioTier(KtvPlayer.SIDECAR_MPEG)) recoverAudioSidecar("音频侧车启动失败");
                } else {
                    if (!startAudioTier(KtvPlayer.SIDECAR_CODEC)) recoverAudioSidecar("音频侧车启动失败");
                }
            });
        }, "ktv-audio-probe").start();
    }

    /** 直接从原始字节流里找 MPEG 音频帧（不依赖系统解封装器），返回层号 1/2/3，找不到 0。 */
    private int probeRawMpeg(String url) {
        if (url == null || url.isEmpty()) return 0;
        KtvMpegStream st = null;
        try {
            st = new KtvMpegStream(ctx, url);
            byte[] buf = new byte[8192];
            int n;
            int frames = 0;
            while (st.scannedBytes() < 1024 * 1024L && (n = st.read(buf, 0, buf.length)) > 0) {
                frames += n;
                if (st.layer() > 0 && frames > 2048) return st.layer();
            }
            return st.layer();
        } catch (Throwable t) {
            KtvLog.d("raw mpeg probe fail " + t);
            return 0;
        } finally {
            try { if (st != null) st.close(); } catch (Throwable ignored) {}
        }
    }

    /** 侧车出错/卡死后的恢复：换另一种解码方式试一次，都不行就只放画面，绝不跳歌/卡住。 */
    private void recoverAudioSidecar(String why) {
        if (destroyed || player == null || Core.current == null) return;
        if (!pageActive || activePage != this) return;
        KtvLog.d("audio sidecar recover why=" + why + " tier=" + audioTier + " tried=" + audioTriedMask
            + " mainCodec=" + (player.isIjk() ? player.audioCodecInfo() : "exo"));
        int next = 0;
        if (audioTier == KtvPlayer.SIDECAR_MPEG && (audioTriedMask & 2) == 0) next = KtvPlayer.SIDECAR_CODEC;
        else if (audioTier == KtvPlayer.SIDECAR_CODEC && (audioTriedMask & 1) == 0) next = KtvPlayer.SIDECAR_MPEG;
        else if (audioTier == 0) {
            if ((audioTriedMask & 1) == 0) next = KtvPlayer.SIDECAR_MPEG;
            else if ((audioTriedMask & 2) == 0) next = KtvPlayer.SIDECAR_CODEC;
        }
        audioTier = 0;
        if (next != 0 && startAudioTier(next)) {
            setStatus("切换音轨解码方式：" + (Core.current == null ? "" : Core.current.name));
            refreshNow();
            return;
        }
        // 软解 / 系统解码器都试过了：换 Exo 内核再试一次（Exo 自带解码器切换兜底）
        if (!exoFallbackTried && fallbackBackend(why, false)) return;
        // 兜底都试过了：放弃音频，画面继续，绝不切歌
        audioGivenUp = true;
        player.stopSidecarAndUnmute();
        if (!audioIssueLogged) {
            audioIssueLogged = true;
            String name = Core.current == null ? "" : Core.current.name;
            KtvLog.d("audio unavailable, keep video song=" + name + " why=" + why);
            toast("这首的音轨本机解不了，继续播放画面");
        }
        setStatus("音轨本机解不了（仅画面）：" + (Core.current == null ? "" : Core.current.name));
        refreshNow();
    }

    private void ensureStreamVolumeOnce() {
        if (streamVolumeHealed) return;
        try {
            if (audioManager == null) audioManager = (android.media.AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager == null) return;
            int max = audioManager.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
            if (max <= 0) return;
            int cur = audioManager.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
            if (cur == 0 && !Core.muted) {
                int target = Math.max(1, Math.round(max * 0.3f));
                audioManager.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, target, 0);
                streamVolumeHealed = true;
                toast("系统媒体音量为 0，已调高");
            }
        } catch (Throwable ignored) {}
    }

    private void adjustVolume(int delta) {
        Core.volume = Math.max(0, Math.min(100, Core.volume + delta));
        if (delta != 0) Core.muted = false;
        applyVolume();
        persistAudio();
        refreshNow();
    }

    private void handleCommand(String c) {
        if (c == null) return;
        switch (c) {
            case "pause":
                if (startingPlayback && Core.current != null) { toast("正在加载：" + Core.current.name); break; }
                if (player == null || Core.current == null || !prepared) {
                    if (!Core.queue.isEmpty() || Core.hasDb()) playNext();
                    else if (Core.current != null) playSong(Core.current);
                    else toast("还没点歌，先点一首");
                } else if (isPlayingSafe()) { player.pause(); abandonAudioFocus(); toast("已暂停"); }
                else { requestAudioFocus(); try { player.start(); } catch (Exception ignored) {} toast("播放"); }
                Core.playing = isPlayingSafe();
                break;
            case "next":
                if (Core.current == null && Core.queue.isEmpty() && !Core.hasDb()) toast("队列空，没歌可切");
                else { failStreak = 0; playNext(); }
                break;
            case "replay":
                if (player != null && Core.current != null && prepared) {
                    requestAudioFocus();
                    try { player.seekTo(0); player.start(); toast("重唱"); } catch (Exception ignored) {}
                } else if (Core.current != null) playSong(Core.current);
                else toast("还没点歌");
                break;
            case "vocal":
                Core.vocalOriginal = !Core.vocalOriginal;
                applyVocal(); persistAudio();
                toast(Core.vocalOriginal ? "原唱" : "伴唱");
                break;
            case "mute":
                Core.muted = !Core.muted;
                applyVolume();
                persistAudio();
                toast(Core.muted ? "已静音" : "取消静音");
                break;
            case "volume":
                applyVolume();
                applyVocal();
                persistAudio();
                break;
            case "toneUp":
                Core.tone = Math.min(6, Core.tone + 1); applyTone(); persistAudio();
                toast("升调 " + (Core.tone > 0 ? "+" : "") + Core.tone);
                break;
            case "toneDown":
                Core.tone = Math.max(-6, Core.tone - 1); applyTone(); persistAudio();
                toast("降调 " + Core.tone);
                break;
            case "seekBack":
                if (player != null && prepared) { try { player.seekTo((int) Math.max(0, positionSafe() - 10000)); } catch (Exception ignored) {} }
                break;
            case "seekFwd":
                if (player != null && prepared) {
                    long d = durationSafe();
                    if (d > 0) { try { player.seekTo((int) Math.min(d, positionSafe() + 10000)); } catch (Exception ignored) {} }
                }
                break;
            case "volUp": adjustVolume(10); break;
            case "volDown": adjustVolume(-10); break;
            case "fullscreen": setFullscreen(!fullscreen); break;
            default: break;
        }
        refreshNow();
    }

    private View findByTag(View v, Object tag) {
        if (v == null || tag == null) return null;
        if (tag.equals(v.getTag()) && v.isFocusable()) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = findByTag(g.getChildAt(i), tag);
                if (r != null) return r;
            }
        }
        return null;
    }

    private View firstFocusable(View v) {
        if (v == null) return null;
        if (v.isFocusable() && v.getVisibility() == View.VISIBLE) return v;
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View r = firstFocusable(g.getChildAt(i));
                if (r != null) return r;
            }
        }
        return null;
    }

    private void applyImmersive() {
        try {
            if (host != null) host.systemBars(0xFF260943, 0xFF10031F, false);
        } catch (Throwable ignored) {}
        try {
            Activity act = activityOf(ctx);
            if (act == null) return;
            Window win = act.getWindow();
            View decor = win.getDecorView();
            if (!immSaved) {
                immSaved = true;
                origSystemUi = decor.getSystemUiVisibility();
                origFlagFullscreen = (win.getAttributes().flags & WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0;
                if (Build.VERSION.SDK_INT >= 28) origCutoutMode = win.getAttributes().layoutInDisplayCutoutMode;
                android.app.ActionBar ab = act.getActionBar();
                origActionBarShowing = ab != null && ab.isShowing();
                try {
                    supportActionBar = act.getClass().getMethod("getSupportActionBar").invoke(act);
                    if (supportActionBar != null)
                        origSupportBarShowing = (Boolean) supportActionBar.getClass().getMethod("isShowing").invoke(supportActionBar);
                } catch (Throwable ignored) {}
            }
            immActive = true;
            win.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                win.setAttributes(lp);
            }
            hideSystemBars(win);
            decor.setOnApplyWindowInsetsListener((v, insets) -> {
                if (immActive && Build.VERSION.SDK_INT >= 30
                        && (insets.isVisible(WindowInsets.Type.statusBars())
                        || insets.isVisible(WindowInsets.Type.navigationBars()))) {
                    v.post(() -> { if (immActive) hideSystemBars(win); });
                }
                return insets;
            });
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
            android.app.ActionBar ab = act.getActionBar();
            if (ab != null && ab.isShowing()) ab.hide();
            if (supportActionBar != null) {
                try { supportActionBar.getClass().getMethod("hide").invoke(supportActionBar); } catch (Throwable ignored) {}
            }
            hideHostBars(decor);
            if (immGuard == null) {
                immGuard = () -> {
                    if (!immActive) return;
                    long now = System.currentTimeMillis();
                    if (now - immGuardAt < 400) return;
                    immGuardAt = now;
                    try { hideHostBars(decor); hideSystemBars(win); } catch (Throwable ignored) {}
                };
                decor.getViewTreeObserver().addOnGlobalLayoutListener(immGuard);
            }
        } catch (Throwable ignored) {}
    }

    private void hideSystemBars(Window win) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                WindowInsetsController c = win.getInsetsController();
                if (c != null) {
                    if (origBarsBehavior < 0) origBarsBehavior = c.getSystemBarsBehavior();
                    c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                    c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                }
            }
        } catch (Throwable ignored) {}
    }

    private boolean isRootOrAncestor(View v) {
        for (View x = root; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null)
            if (x == v) return true;
        return false;
    }

    private void hideHostBars(View decor) {
        if (root == null) return;
        int[] loc = new int[2];
        root.getLocationInWindow(loc);
        int rootTop = loc[1];
        List<View> found = new ArrayList<>();
        collectHostBars(decor, rootTop, found);
        collectTitleTextBars(decor, decor, found);
        for (View v : found) {
            if (hiddenHostViews.contains(v) || isRootOrAncestor(v)) continue;
            hiddenHostViews.add(v);
            hiddenHostVis.add(v.getVisibility());
            v.setVisibility(View.GONE);
        }
    }

    private void collectHostBars(View v, int rootTop, List<View> out) {
        if (v == null || v == root) return;
        String cls = v.getClass().getName();
        float density = v.getResources().getDisplayMetrics().density;
        if (v.getVisibility() == View.VISIBLE && v.getHeight() > 0 && !isRootOrAncestor(v)) {
            int[] loc = new int[2];
            v.getLocationInWindow(loc);
            int bottom = loc[1] + v.getHeight();
            boolean toolbar = cls.contains("Toolbar") || cls.contains("AppBarLayout");
            boolean topStrip = rootTop > 0 && loc[1] <= (int) (32 * density)
                    && bottom <= rootTop + 4
                    && v.getHeight() >= (int) (36 * density)
                    && v.getHeight() <= (int) (110 * density)
                    && v.getWidth() >= root.getWidth() * 0.8;
            if ((toolbar && (rootTop <= 0 || bottom <= rootTop + 4)) || topStrip) {
                View parent = v.getParent() instanceof View ? (View) v.getParent() : null;
                if ((parent == null || !out.contains(parent)) && !out.contains(v)) out.add(v);
                return;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) collectHostBars(g.getChildAt(i), rootTop, out);
        }
    }

    private boolean isAncestorOf(View anc, View v) {
        for (View x = v; x != null; x = x.getParent() instanceof View ? (View) x.getParent() : null)
            if (x == anc) return true;
        return false;
    }

    private void collectTitleTextBars(View decor, View v, List<View> out) {
        if (v == null || v == root || isAncestorOf(root, v)) return;
        if (v instanceof TextView && v.getVisibility() == View.VISIBLE) {
            CharSequence t = ((TextView) v).getText();
            if (t != null && "多聚K歌".equals(t.toString().trim())) {
                float density = decor.getResources().getDisplayMetrics().density;
                int maxH = (int) (110 * density);
                View bar = v;
                View parent = v.getParent() instanceof View ? (View) v.getParent() : null;
                while (parent != null && parent != decor && !isAncestorOf(parent, root)
                        && parent.getHeight() > 0 && parent.getHeight() <= maxH) {
                    bar = parent;
                    parent = parent.getParent() instanceof View ? (View) parent.getParent() : null;
                }
                if (bar != v && !out.contains(bar)) out.add(bar);
                return;
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child == root) continue;
                collectTitleTextBars(decor, child, out);
            }
        }
    }

    private void restoreImmersive() {
        try {
            for (int i = 0; i < hiddenHostViews.size(); i++)
                hiddenHostViews.get(i).setVisibility(hiddenHostVis.get(i));
            hiddenHostViews.clear();
            hiddenHostVis.clear();
            Activity act = activityOf(ctx);
            if (act == null || !immSaved) { immActive = false; return; }
            Window win = act.getWindow();
            immActive = false;
            if (!origFlagFullscreen) win.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (Build.VERSION.SDK_INT >= 28) {
                WindowManager.LayoutParams lp = win.getAttributes();
                lp.layoutInDisplayCutoutMode = origCutoutMode;
                win.setAttributes(lp);
            }
            if (immGuard != null) {
                try { win.getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(immGuard); } catch (Throwable ignored) {}
                immGuard = null;
            }
            win.getDecorView().setOnApplyWindowInsetsListener(null);
            if (Build.VERSION.SDK_INT >= 30) {
                try {
                    WindowInsetsController c = win.getInsetsController();
                    if (c != null) {
                        if (origBarsBehavior >= 0) c.setSystemBarsBehavior(origBarsBehavior);
                        c.show(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                    }
                } catch (Throwable ignored) {}
            }
            win.getDecorView().setSystemUiVisibility(origSystemUi);
            android.app.ActionBar ab = act.getActionBar();
            if (ab != null && origActionBarShowing && !ab.isShowing()) ab.show();
            if (supportActionBar != null && origSupportBarShowing) {
                try { supportActionBar.getClass().getMethod("show").invoke(supportActionBar); } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }

    static final class VolRingView extends View {
        private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF oval = new RectF();
        private int volume = 80;
        private boolean muted;

        VolRingView(Context c) {
            super(c);
            arc.setStyle(Paint.Style.STROKE);
            arc.setStrokeCap(Paint.Cap.ROUND);
        }

        void setState(int v, boolean m) {
            if (v == volume && m == muted) return;
            volume = v;
            muted = m;
            invalidate();
        }

        protected void onDraw(Canvas canvas) {
            float sw = Math.max(2f, getResources().getDisplayMetrics().density * 2.2f);
            arc.setStrokeWidth(sw);
            float inset = sw / 2f;
            oval.set(inset, inset, getWidth() - inset, getHeight() - inset);
            float sweep = 360f * Math.max(0, Math.min(100, volume)) / 100f;
            if (sweep <= 0f) return;
            arc.setColor(muted ? C_RED : 0xFF47C2EA);
            canvas.drawArc(oval, -90f, sweep, false, arc);
        }
    }
}

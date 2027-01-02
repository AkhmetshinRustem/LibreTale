package org.libretale.reader;

import static org.libretale.reader.AppLanguage.tr;

import android.app.Activity;
import org.libretale.reader.PlaybackEngine.Track;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.Intent;
import android.speech.RecognizerIntent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Switch;
import org.libretale.reader.Daisy.BookEntry;
import org.json.JSONArray;
import org.json.JSONObject;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import java.io.File;
import java.io.FileInputStream;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final int FONT_SCALE_MIN = 70;
    private static final int FONT_SCALE_MAX = 200;
    private static final int INTERFACE_SCALE_MIN = 75;
    private static final int INTERFACE_SCALE_MAX = 140;
    private int INK = 0xFFE4E2EA;
    private int MUTED = 0xFFCAC5D0;
    private int PAPER = 0xFF141318;
    private int CARD = 0xFF24232B;
    private int TEAL = 0xFFC7BFFF;
    private ReaderTheme palette;
    private PlaybackEngine playback;
    private final Runnable playbackChanged = this::updatePlayer;
    private float textScale = 1f;
    private float interfaceScale = 1f;
    private Button miniToggle;
    private TextView downloadDetail;
    private android.widget.ProgressBar downloadProgress;
    private Button fragmentButton;
    private boolean offlineShell;
    private boolean networkWasAvailable, offlineHome;
    private int loginAttempt;
    private String loginFailure="", displayedFailure="";
    private LinearLayout connectionNotice;
    private TextView connectionText;
    private boolean screenVisible;
    private final java.util.ArrayDeque<RadioScreen> radioPages = new java.util.ArrayDeque<>();
    private int selectedTab;
    private int shelfTab;
    private LinearLayout root, shell, tabBar, radioBar;
    private Button radioTitle, radioStop;
    private String footerStyle;
    private final Runnable radioChanged = () -> {
        updateRadioBar();
        if (!radioPages.isEmpty()) radioPages.peek().refreshPlayback();
    };
    private final ExecutorService shelfWorker = Executors.newSingleThreadExecutor();
    private java.util.concurrent.Future<?> visibleBookList;
    private android.widget.ListView returnableBookList;
    private Runnable returnFromPlayer;
    private Runnable catalogBack;
    private CatalogPage currentCatalog;
    private EditText libraryQuery;
    private String libraryQueryText = "";
    private String currentSearch = "";
    private Bundle restoreScreen;
    private String settingsPage = "";
    private String restorePlayerId;
    private int restoreListRow = -1;
    private int restoreListOffset;
    private DownloadQueue downloads;
    private final DownloadQueue.Listener downloadListener = this::finishDownload;
    private final ExecutorService reviewsWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService popularWorker = Executors.newSingleThreadExecutor();
    private final ExecutorService descriptionsWorker = Executors.newFixedThreadPool(BookDescription.Source.values().length);
    private final android.util.LruCache<String, BookDescription> descriptions = new android.util.LruCache<>(120);
    private final List<Future<?>> descriptionLoads = new ArrayList<>();
    private LogosReviews logosReviews = new LogosReviews();
    private final android.util.LruCache<String, LogosReviews.Result> reviewCache = new android.util.LruCache<>(24);
    private final android.util.LruCache<String, Long> detailsAttempts = new android.util.LruCache<>(512);
    private final java.util.Set<BookRow> bookRows = new java.util.LinkedHashSet<>();
    private final Runnable loadVisibleDetails = this::loadVisibleDetails;
    private boolean loadingDetails;
    private Runnable playerDetailsRequest;
    private String catalogAddress = "";
    private String logosLogin = "";
    private String logosPassword = "";
    private TextView speedValue;
    private Button saveBookButton;
    private Button downloadButton;
    private LinearLayout miniPlayer;
    private boolean miniControlsMounted;
    private Button miniTitle;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout page;
    private TextView status;
    private Button statusAction, reconnectAction;
    private SharedPreferences preferences;
    private Daisy library;
    private SeekBar scrubber;
    private TimingCard trackTiming;
    private TimingCard bookTiming;
    private Button playButton, timerButton;
    private boolean busy;
    private boolean seeking;
    private boolean showingPlayer;
    private EditText passwordField;
    private int generation;
    private SavedLogin savedLogin;
    private EditText voiceTarget;
    private static final int VOICE_REQUEST = 41;
    private static final int NOTIFICATION_REQUEST = 42;
    private String resumeBookId;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> {
                        if (!handleBack() && !(isTaskRoot() && moveTaskToBack(false))) finishAfterTransition();
                    });
        }
        getWindow().setDecorFitsSystemWindows(false);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        preferences = getSharedPreferences("reader", MODE_PRIVATE);
        playback = PlaybackEngine.get(this);
        if (state == null) playback.notifications.restoreVisibility();
        playback.attach(playbackChanged, reason -> { if (showingPlayer) message(reason); });
        savedLogin = new SavedLogin(preferences);
        restoreScreen = state;
        if (state != null) statsPeriod = state.getInt("statsPeriod",7);
        downloads = ((ReaderApplication) getApplication()).downloads();
        downloads.attach(downloadListener);
        networkWasAvailable = hasNetwork();
        offlineShell = preferences.contains("address") || records("downloads").length() > 0 || !networkWasAvailable;
        if (state != null && state.containsKey("radioPage")) {
            ArrayList<Bundle> savedPages = state.getParcelableArrayList("radioPage");
            if (savedPages!=null && !savedPages.isEmpty() && savedPages.get(0).getInt("mode")==RadioScreen.PLAYER) home();
            else settings();
            if (savedPages != null) {
                for (Bundle saved : savedPages) openRadioSettingsPage(saved.getInt("mode"),saved);
            }
        } else if (offlineShell) {
            if (state != null && state.getInt("tab") == 2) restoreSettings(state.getString("settings", ""));
            else shelf(1);
            if (!networkWasAvailable && state != null && recordKey("downloads").equals(state.getString("account"))) {
                JSONObject downloaded = record("downloads", state.getString("player", ""));
                if (downloaded != null) {
                    restorePlayerId = downloaded.optString("id");
                    openDownloaded(downloaded);
                }
                restoreCatalogScroll(state.getInt("scroll"));
            }
        }
        else if (savedLogin.accounts().isEmpty()) loginScreen();
        else accountsScreen();
        if (getIntent().getBooleanExtra("showRadio",false)) {
            getIntent().removeExtra("showRadio");
            openRadio(false);
        }
        if (getIntent().getBooleanExtra("showDownloads", false)) shelf(1);
        if (playback.notifications.shouldResume(getIntent())) resumeFromNotification();
        playback.refreshNotification();
        if (!playback.notifications.selection().optString("id").isEmpty()) requestNotificationPermission(false);
        try {
            String secret = savedLogin.password();
            if (!secret.isEmpty() && networkWasAvailable) connect(preferences.getString("address", ""),
                    preferences.getString("name", ""), secret, false);
        } catch (Exception error) {
            message(tr(R.string.ui_saved_sign_in_details_are_unavailable_enter_your));
            offerReconnect();
        }
        handler.postDelayed(tick, 1000);
    }

    private void screen(String title, String subtitle) {
        disposeRadioPages();
        statsRefresh = null;
        cancelDescriptionLoads();
        shelfTotals = null;
        passwordField = null;
        if (visibleBookList != null) {
            visibleBookList.cancel(true);
            visibleBookList = null;
        }
        showingPlayer = false;
        returnableBookList = null;
        returnFromPlayer = null;
        catalogBack = null;
        currentCatalog = null;
        currentSearch = "";
        if ("sync".equals(settingsPage) && !drawingSync) nearby().cancelPair();
        settingsPage = "";
        if (libraryQuery != null) libraryQueryText = libraryQuery.getText().toString();
        libraryQuery = null;
        playerDetailsRequest = null;
        connectionNotice=null;
        connectionText=null;
        displayedFailure="";
        offlineHome=false;
        miniControlsMounted = false;
        miniPlayer = null;
        miniTitle = null;
        miniToggle = null;
        downloadDetail = null;
        downloadProgress = null;
        applyPalette();
        textScale = scalePercent("font_scale", FONT_SCALE_MIN, FONT_SCALE_MAX) / 100f;
        interfaceScale = scalePercent("interface_scale", INTERFACE_SCALE_MIN, INTERFACE_SCALE_MAX) / 100f;
        if (shell == null) {
            shell = new LinearLayout(this);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setOnApplyWindowInsetsListener((view,insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(bars.left,bars.top,bars.right,bars.bottom);
                return WindowInsets.CONSUMED;
            });
            setContentView(shell);
        }
        if (root!=null) shell.removeView(root);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        if (!title.isEmpty()) root.setAccessibilityPaneTitle(title);
        shell.addView(root,0,new LinearLayout.LayoutParams(-1,0,1));
        prepareFooter();
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setOnScrollChangeListener((view, x, y, oldX, oldY) -> scheduleVisibleDetails());
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(8), dp(14), dp(8));
        scroll.addView(page);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        android.view.WindowInsetsController bars = getWindow().getInsetsController();
        if (bars != null) {
            int lightBars = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            bars.setSystemBarsAppearance(palette.light ? lightBars : 0, lightBars);
        }
        shell.requestApplyInsets();
        if (!title.isEmpty() && !title.contentEquals(getTitle()==null?"":getTitle()))
            ReaderDesign.enter(page,palette,dp(7));
        setTitle(title);
        if (!title.isEmpty()) screenHeading(title);
        if (!subtitle.isEmpty()) text(subtitle, 16, false).setTextColor(MUTED);
        status = text("", 16, false);
        styleNotice(status,R.drawable.ic_info);
        reconnectAction = null;
        statusAction = null;
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setVisibility(View.GONE);
    }

    private void screenHeading(String title) {
        TextView heading = styledText(title, 23, true);
        ReaderDesign.heading(heading,palette,dp(1));
        heading.setPadding(0, dp(4), 0, 0);
        append(heading, 10);
    }

    private void applyPalette() {
        palette = new ReaderTheme(themeIndex(), preferences.getBoolean("high_contrast", false));
        INK = palette.ink;
        MUTED = palette.muted;
        PAPER = palette.paper;
        CARD = palette.surface;
        TEAL = palette.accent;
    }

    private int themeIndex() {
        return ReaderTheme.fromStoredSelection(preferences.getInt("theme", -1));
    }

    private boolean hasNetwork() {
        android.net.ConnectivityManager connectivity = getSystemService(android.net.ConnectivityManager.class);
        if (connectivity == null) return true;
        android.net.Network network = connectivity.getActiveNetwork();
        if (network == null) return false;
        android.net.NetworkCapabilities capabilities = connectivity.getNetworkCapabilities(network);
        return capabilities != null && capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
    }

    private boolean onlineLibrary() { return library != null && hasNetwork(); }

    private AlertDialog.Builder dialog() {
        return new ReaderDialog(this,palette,interfaceScale * getResources().getDisplayMetrics().density,textScale);
    }

    private float fontSize(int base) {
        return base * textScale;
    }

    private int dp(int value) {
        return Math.round(value * interfaceScale * getResources().getDisplayMetrics().density);
    }

    private int touchSize(int value) {
        return Math.max(dp(value), Math.round(48 * getResources().getDisplayMetrics().density));
    }

    private TextView text(String content, int size, boolean heading) {
        TextView view = styledText(content, size, heading);
        append(view, heading ? 6 : 3);
        return view;
    }

    private TextView styledText(String content, int size, boolean heading) {
        TextView view = new TextView(this);
        view.setText(content);
        view.setTextSize(fontSize(size));
        view.setTextColor(INK);
        view.setIncludeFontPadding(false);
        view.setLineSpacing(0, 1);
        if (heading) {
            ReaderDesign.heading(view,palette,dp(1));
        }
        if (preferences.getBoolean("bold_text", false)) view.setTypeface(view.getTypeface(), Typeface.BOLD);
        if (heading) view.setPadding(0, dp(8), 0, 0);
        return view;
    }

    private void append(View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.bottomMargin = dp(margin);
        page.addView(view, params);
    }

    private Button action(String label, boolean primary, Runnable callback) {
        Button button = button(label, primary, callback);
        if (selectedTab == 2 && !primary) {
            button.setBackground(buttonSurface(false,10,palette.contrast ? palette.border : 0));
            button.setPaddingRelative(dp(12),dp(9),dp(12),dp(9));
            button.setCompoundDrawablePadding(dp(10));
            if (label.equals(tr(R.string.ui_back_to_appearance)))
                button.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_back,TEAL,20),null,null,null);
        }
        append(button, selectedTab == 2 ? 5 : 3);
        return button;
    }

    private Button button(String label, boolean primary, Runnable callback) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setMinimumWidth(touchSize(48));
        button.setMinWidth(touchSize(48));
        button.setBackgroundTintList(null);
        button.setLetterSpacing(0);
        button.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        button.setTextSize(fontSize(15));
        button.setIncludeFontPadding(false);
        if (preferences.getBoolean("bold_text", false)) button.setTypeface(button.getTypeface(), Typeface.BOLD);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        button.setMinHeight(touchSize(48));
        button.setPadding(dp(10), dp(5), dp(10), dp(5));
        button.setTextColor(new ColorStateList(
                new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {MUTED, primary ? palette.onAccent : INK}));
        button.setBackground(buttonSurface(primary, 14, 0));
        button.setOnClickListener(view -> callback.run());
        button.setStateListAnimator(null);
        ReaderDesign.lift(button,palette,primary?dp(3):0,primary);
        return button;
    }

    private GradientDrawable panel(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private GradientDrawable pageBackground(ReaderTheme theme, int radius) {
        GradientDrawable background = panel(theme.paper, radius);
        if (!theme.contrast) {
            background.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
            background.setColors(new int[] {theme.paperStart, theme.paper, theme.paper},
                    new float[] {0f, 0.55f, 1f});
        }
        return background;
    }

    private android.graphics.drawable.Drawable buttonSurface(boolean primary, int radius, int stroke) {
        int corner=dp(Math.max(radius,13));
        GradientDrawable enabled=primary?ReaderDesign.primary(palette,corner)
                :ReaderDesign.panel(palette,corner,dp(1),false);
        GradientDrawable disabled=panel(CARD,Math.max(radius,13));
        if (stroke!=0) enabled.setStroke(dp(palette.contrast?2:1),stroke);
        if (palette.contrast) disabled.setStroke(dp(1),palette.border);
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        states.addState(new int[] {-android.R.attr.state_enabled}, disabled);
        states.addState(new int[0], enabled);
        return ReaderDesign.interactive(palette,states,corner,dp(1));
    }

    private android.graphics.drawable.Drawable surface(int color) {
        int radius=dp(14);
        GradientDrawable fill=color==TEAL?ReaderDesign.primary(palette,radius)
                :color==CARD?ReaderDesign.panel(palette,radius,dp(1),false):panel(color,14);
        return ReaderDesign.interactive(palette,fill,radius,dp(1));
    }

    private android.graphics.drawable.Drawable quietSurface() {
        return ReaderDesign.interactive(palette,panel(0x00000000,12),dp(12),dp(1));
    }

    private android.graphics.drawable.Drawable tintedIcon(int resource, int tint, int size) {
        android.graphics.drawable.Drawable icon = getDrawable(resource).mutate();
        icon.setTint(tint);
        icon.setBounds(0, 0, dp(size), dp(size));
        return icon;
    }

    private TextView caption(String label, int size, int color) {
        TextView view = new TextView(this);
        view.setText(label);
        view.setTextSize(fontSize(size));
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        return view;
    }

    private BookRow bookRow(BookEntry book, BookFacts local, Runnable open) {
        BookRow row = new BookRow(open);
        row.bind(book, local);
        return row;
    }

    private final class BookRow extends LinearLayout {
        private BookEntry book;
        private BookFacts local;
        private String byline;
        private final TextView headline;
        private final TextView details;
        private final TextView durationValue, sizeValue;
        private final android.widget.ProgressBar meter;
        private String meterKey;
        private String spokenDetails;
        private int lastMeter=Integer.MIN_VALUE;
        private JSONObject offlineBook;

        BookRow(Runnable open) {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPaddingRelative(dp(14),dp(11),dp(14),dp(11));
            setMinimumHeight(touchSize(52));
            setBackground(surface(CARD));
            if (open != null) {
                setFocusable(true);
                setOnClickListener(view -> open.run());
            }
            LinearLayout labels = new LinearLayout(MainActivity.this);
            labels.setOrientation(VERTICAL);
            labels.setPaddingRelative(0,0,0,0);
            labels.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            headline = caption("", 16, INK);
            headline.setTypeface(Typeface.DEFAULT_BOLD);
            headline.setCompoundDrawablesRelative(null,null,tintedIcon(R.drawable.ic_catalog_next,TEAL,16),null);
            headline.setCompoundDrawablePadding(dp(8));
            headline.setGravity(Gravity.CENTER_VERTICAL|Gravity.START);
            labels.addView(headline,-1,-2);
            details = caption("", 14, MUTED);
            details.setPadding(0, dp(4), 0, 0);
            details.setLineSpacing(dp(2), 1f);
            labels.addView(details);
            durationValue = metadataValue(R.drawable.ic_meta_duration);
            sizeValue = metadataValue(R.drawable.ic_meta_bytes);
            LinearLayout values = new LinearLayout(MainActivity.this) {
                @Override protected void onMeasure(int width, int height) {
                    // Use a fixed sample so loading the values does not move the rows.
                    float needed = durationValue.getPaint().measureText("≈ 888:88:88")
                            + sizeValue.getPaint().measureText("88 888,8 МБ") + dp(64);
                    setOrientation(MeasureSpec.getSize(width) < needed ? VERTICAL : HORIZONTAL);
                    super.onMeasure(width,height);
                }
            };
            values.addView(durationValue,-2,-2);
            values.addView(sizeValue,-2,-2);
            labels.addView(values,-1,-2);
            meter=statsBar(labels);
            ReaderDesign.progress(meter,palette,dp(4));
            meter.setVisibility(GONE);
            addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        }

        private TextView metadataValue(int art) {
            TextView value=caption("",14,TEAL);
            value.setFontFeatureSettings("'tnum'");
            value.setGravity(Gravity.CENTER_VERTICAL);
            value.setCompoundDrawablesRelative(tintedIcon(art,TEAL,17),null,null,null);
            value.setCompoundDrawablePadding(dp(5));
            value.setPaddingRelative(0,dp(4),dp(10),0);
            return value;
        }

        void addShelfMenu(Runnable menu, boolean handleTouch) {
            if (handleTouch) setOnLongClickListener(view -> { menu.run(); return true; });
            setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host,
                        android.view.accessibility.AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                            android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, tr(R.string.ui_book_actions)));
                }

                @Override public boolean performAccessibilityAction(View host, int action, Bundle arguments) {
                    if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK) {
                        menu.run();
                        return true;
                    }
                    return super.performAccessibilityAction(host, action, arguments);
                }
            });
        }

        void bind(BookEntry entry, BookFacts localFacts) {
            book = entry;
            meterKey=positionKey(book.id);
            if(!book.id.isEmpty() && (book.facts.duration>0 || book.facts.bytes>0))
                rememberFacts(catalogKey(book.id),book.facts);
            offlineBook=null;
            local = localFacts;
            String title = book.title;
            int split = title.indexOf(" - ");
            String work = split > 0 ? title.substring(split + 3) : title;
            int reader = work.lastIndexOf(" (");
            String narration = reader > 0 && work.endsWith(")") ? work.substring(reader + 2, work.length() - 1) : "";
            if (!narration.isEmpty()) work = work.substring(0, reader);
            String creator = split > 0 ? title.substring(0, split) : "";
            byline = narration.isEmpty() ? creator : creator.isEmpty() ? narration : creator + " · " + narration;
            headline.setText(work);
            details.setText(byline);
            details.setVisibility(byline.isEmpty() ? View.GONE : View.VISIBLE);
            refreshDetails();
            if (isAttachedToWindow()) scheduleVisibleDetails();
        }

        BookFacts facts() {
            return local.withFallback(book.facts).withFallback(cachedFacts(book.id));
        }

        void refreshDetails() {
            BookFacts facts = facts();
            long approximate = facts.duration == 0 ? estimatedDuration(facts.bytes) : 0;
            String duration = facts.duration > 0 ? time(facts.duration)
                    : approximate > 0 ? "≈ " + time(approximate) : "—";
            String size = facts.bytes > 0 ? megabytes(facts.bytes) : "—";
            if (!duration.contentEquals(durationValue.getText())) durationValue.setText(duration);
            if (!size.contentEquals(sizeValue.getText())) sizeValue.setText(size);
            String spoken = book.title + ". "
                    + (facts.duration > 0 ? tr(R.string.ui_book_duration) + spokenTime(facts.duration)
                    : approximate > 0 ? tr(R.string.ui_approximate_book_duration) + spokenTime(approximate) : tr(R.string.ui_duration_unknown))
                    + ". " + (facts.bytes > 0 ? tr(R.string.ui_book_size) + size : tr(R.string.ui_size_unknown));
            spokenDetails=spoken;
            lastMeter=Integer.MIN_VALUE;
            updateMeter(facts.duration);
        }

        void updateMeter(long total) {
            LibraryStore store=((ReaderApplication)getApplication()).libraryStore();
            boolean live=meterKey.equals(playback.bookKey) && playback.tracks!=null
                    && playback.track>=0 && playback.track<playback.tracks.size();
            int index=live?playback.track:(int)store.getLong(meterKey+"/track",0);
            long pos=live ? playback.currentBookPosition()
                    :store.getLong(meterKey+"/position",0);
            int level=0;
            if(store.getLong(meterKey+"/meterDone",0)!=0) level=1000;
            else if(index>0 || pos>0) {
                int count=(int)store.getLong(meterKey+"/meterCount",0);
                long before=index==0?0:-1, length=0;
                if(live) {
                    count=playback.tracks.size();
                    length=playback.tracks.get(index).duration;
                    PlaybackProgress p=playback.timeline.read(playback.tracks,index,0,length,total);
                    before=p.elapsed;
                    total=p.duration;
                } else if(index==store.getLong(meterKey+"/meterIndex",-1)) {
                    before=store.getLong(meterKey+"/meterBefore",before);
                    length=store.getLong(meterKey+"/meterLength",0);
                    long known=store.getLong(meterKey+"/meterTotal",0);
                    if(known>0) total=known;
                }
                if(!live && offlineBook!=null) {
                    count=offlineBook.optInt("tracks",count);
                    JSONArray lengths=offlineBook.optJSONArray("durations");
                    if(lengths!=null && index>=0 && index<lengths.length()) {
                        length=lengths.optLong(index);
                        long sum=0;
                        for(int i=0;i<index;i++) {
                            long duration=lengths.optLong(i);
                            if(duration<=0){sum=-1;break;}
                            sum+=duration;
                        }
                        if(sum>=0) before=sum;
                    }
                }
                level=BookMeter.value(index,pos,count,before,length,total);
            }
            if(level==lastMeter)return;
            lastMeter=level;
            meter.setVisibility(level==0?GONE:VISIBLE);
            meter.setProgress(Math.abs(level));
            String percent=Math.abs(level)<10?tr(R.string.less_than_one):String.valueOf(Math.abs(level)/10);
            String spoken=spokenDetails+(level==0?"":". "+tr(level<0?R.string.meter_approx:R.string.meter_exact,percent));
            if(!spoken.equals(getContentDescription()))setContentDescription(spoken);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            bookRows.add(this);
            scheduleVisibleDetails();
        }

        @Override protected void onDetachedFromWindow() {
            bookRows.remove(this);
            super.onDetachedFromWindow();
        }

        @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
    }

    private EditText field(String label, int input, String initial) {
        EditText field = new EditText(this);
        field.setId(View.generateViewId());
        TextView caption = text(label, 16, false);
        caption.setLabelFor(field.getId());
        field.setInputType(input);
        field.setSingleLine(true);
        field.setText(initial);
        field.setTextSize(fontSize(17));
        field.setTextColor(INK);
        field.setBackgroundTintList(null);
        field.setBackground(ReaderDesign.field(palette,dp(14),dp(1)));
        field.setPaddingRelative(dp(13),dp(9),dp(13),dp(9));
        field.setMinHeight(touchSize(50));
        append(field, 14);
        return field;
    }

    private void offerReconnect() {
        if (reconnectAction != null) return;
        reconnectAction = button(tr(R.string.ui_retry_connection),true,this::reconnect);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin = dp(4);
        page.addView(reconnectAction,page.indexOfChild(status) + 1,params);
    }

    private void styleNotice(TextView notice,int art) {
        notice.setBackground(ReaderDesign.panel(palette,dp(16),dp(1),false));
        notice.setPaddingRelative(dp(13),dp(12),dp(13),dp(12));
        notice.setCompoundDrawablesRelative(tintedIcon(art,TEAL,21),null,null,null);
        notice.setCompoundDrawablePadding(dp(10));
        notice.setGravity(Gravity.CENTER_VERTICAL);
        notice.setLineSpacing(dp(2),1f);
        ReaderDesign.lift(notice,palette,dp(2),false);
    }

    private void message(String value) {
        if (reconnectAction != null) {
            page.removeView(reconnectAction);
            reconnectAction = null;
        }
        if (statusAction != null) {
            page.removeView(statusAction);
            statusAction = null;
        }
        if (connectionNotice!=null && !value.isEmpty()) connectionNotice.setVisibility(View.GONE);
        status.setVisibility(value.isEmpty() ? View.GONE : View.VISIBLE);
        status.setText(value);
    }

    private void libraryFailure(Exception error, Runnable retry) {
        libraryFailure(error,retry,false);
    }

    private void libraryFailure(Exception error, Runnable retry, boolean reconnecting) {
        int label = R.string.ui_retry;
        String detail;
        if (error == null || !hasNetwork()) {
            detail = tr(R.string.ui_no_internet_connection_you_can_listen_to_downloaded);
        } else if (error instanceof Daisy.RequestFailure) {
            Daisy.RequestFailure failure = (Daisy.RequestFailure) error;
            detail = tr(failure.messageResource);
            if (failure.messageResource == R.string.ui_the_session_expired_sign_in_again) {
                label = R.string.ui_sign_in;
                retry = this::loginScreen;
            } else if (!failure.retryable) {
                retry = null;
            }
        } else if (error instanceof java.net.SocketTimeoutException) {
            detail = tr(R.string.ui_the_library_did_not_respond_in_time);
        } else if (error instanceof java.net.UnknownHostException) {
            detail = tr(R.string.ui_the_library_address_could_not_be_found);
        } else if (error instanceof javax.net.ssl.SSLException) {
            detail = tr(R.string.ui_secure_connection_error);
            retry = null;
        } else {
            detail = error.getClass() == java.io.IOException.class ? error.getMessage() : null;
            if (detail == null || detail.isEmpty()) detail = tr(R.string.ui_could_not_load_data_check_the_address_and);
            retry = null;
        }
        if (reconnecting && preferences.contains("address") && hasNetwork()) loginFailure=detail;
        message(detail);
        if (reconnecting && label == R.string.ui_retry) retry = null;
        if (reconnecting || library != null || preferences.contains("address")) offerReconnect();
        if (retry != null) {
            statusAction = button(tr(label), false, retry);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(3);
            page.addView(statusAction, page.indexOfChild(status) + 1, params);
        }
    }

    private void accountsScreen() {
        selectedTab = 2;
        screen(tr(R.string.ui_accounts), "");
        settingsPage = "accounts";
        List<SavedLogin.Account> accounts = savedLogin.accounts();
        for (SavedLogin.Account account : accounts) {
            boolean active = savedLogin.active(account);
            Button item = action(account.label(), active, () -> {
                if (active) loginScreen(false);
                else switchAccount(account);
            });
            if (active) item.setStateDescription(tr(R.string.ui_active_account));
        }
        action(tr(R.string.ui_add_account), true, () -> loginScreen(true));
        if (preferences.contains("login_ciphertext")) {
            action(tr(R.string.ui_remove_active_account), false, () -> dialog()
                    .setTitle(tr(R.string.ui_remove_saved_sign_in))
                    .setNegativeButton(tr(R.string.ui_cancel), null)
                    .setPositiveButton(tr(R.string.ui_remove_and_sign_out), (dialog, which) -> forgetLogin())
                    .show());
        }
        if (library != null || offlineShell) {
            navigation();
        }
    }

    private void loginScreen() { loginScreen(false); }

    private void loginScreen(boolean adding) {
        boolean editing = !adding && preferences.contains("login_ciphertext");
        screen(adding ? tr(R.string.ui_add_account)
                : editing ? tr(R.string.ui_account_details) : tr(R.string.ui_sign_in_to_the_library), "");
        EditText address = field(tr(R.string.ui_library_address), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI,
                preferences.getString("address", "https://do.av3715.ru"));
        EditText name = field(tr(R.string.ui_username), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                adding ? "" : preferences.getString("name", ""));
        String savedPassword = "";
        if (editing) {
            try { savedPassword = savedLogin.password(); }
            catch (Exception ignored) { message(tr(R.string.saved_password_unavailable)); }
        }
        passwordField = field(tr(R.string.ui_password), InputType.TYPE_CLASS_TEXT | (editing
                ? InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD : InputType.TYPE_TEXT_VARIATION_PASSWORD), savedPassword);
        passwordField.setSaveEnabled(false);
        if (editing) {
            passwordField.setTransformationMethod(null);
            passwordField.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        }
        EditText password = passwordField;
        Button signIn = action(adding ? tr(R.string.ui_add_and_sign_in) : tr(R.string.ui_sign_in), true,
                () -> submitLogin(address, name, password));
        signIn.setGravity(Gravity.CENTER);
        if (adding || !savedLogin.accounts().isEmpty() || offlineShell) {
            action(tr(R.string.ui_back_to_accounts), false, this::accountsScreen);
        } else {
            languageAction(this::loginScreen);
        }
    }

    private void submitLogin(EditText address, EditText name, EditText password) {
        if (busy) return;
        String server = address.getText().toString().trim();
        String username = name.getText().toString().trim();
        String secret = password.getText().toString();
        if (server.isEmpty() || username.isEmpty() || secret.isEmpty()) {
            message(tr(R.string.ui_enter_the_address_username_and_password));
            return;
        }
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(password.getWindowToken(), 0);
        connect(server, username, secret, true, null, () -> submitLogin(address, name, password));
    }

    private void switchAccount(SavedLogin.Account account) {
        if (busy) return;
        if (!hasNetwork()) {
            try {
                savedLogin.activate(account);
                resetPlayerForAccount();
                loginAttempt++;
                library = null;
                ((ReaderApplication)getApplication()).useLibrary(null);
                loginFailure="";
                resetBookDetails();
                offlineShell = true;
                shelf(1);
            } catch (Exception ignored) {
                message(tr(R.string.ui_could_not_switch_accounts));
            }
            return;
        }
        try {
            String secret = savedLogin.password(account);
            if (secret.isEmpty()) throw new IllegalStateException();
            connect(account.address, account.name, secret, false, account);
        } catch (Exception ignored) {
            message(tr(R.string.ui_the_saved_password_is_unavailable_sign_in_again));
        }
    }

    private void connect(String server, String username, String secret, boolean save) {
        connect(server, username, secret, save, null);
    }

    private void connect(String server, String username, String secret, boolean save, SavedLogin.Account account) {
        connect(server, username, secret, save, account, null);
    }

    private void connect(String server, String username, String secret, boolean save, SavedLogin.Account account,
                         Runnable retry) {
        boolean switching = !server.equals(preferences.getString("address", ""))
                || !username.equals(preferences.getString("name", ""));
        if (busy) return;
        int attempt=++loginAttempt;
        int pageTicket=generation;
        LinearLayout owner=root;
        boolean restoring=!save && account==null && !switching;
        request(tr(R.string.ui_connecting_to_the_library), () -> {
            Daisy client = new Daisy(server);
            client.login(username, secret);
            client.enableRecovery(savedLogin,server,username);
            return client;
        }, client -> {
            if (attempt!=loginAttempt || isDestroyed()) return;
            boolean moved=pageTicket!=generation || owner!=root;
            if (moved && (!restoring || !server.equals(preferences.getString("address",""))
                    || !username.equals(preferences.getString("name","")))) return;
            try {
                if (save) savedLogin.save(server, username, secret);
                else if (account != null) savedLogin.activate(account);
            } catch (Exception ignored) {
                message(tr(R.string.ui_android_could_not_save_the_account));
                return;
            }
            if (switching) resetPlayerForAccount();
            library = client;
            ((ReaderApplication)getApplication()).useLibrary(client);
            if (playback.source!=null && recordKey("playback").equals(playback.listeningAccount))
                playback.source=client;
            loginFailure="";
            if (!moved && (reconnectAction!=null || connectionNotice!=null)) message("");
            downloads.connect(recordKey("downloads"), client);
            resetBookDetails();
            catalogAddress = server;
            if (client.isLogos()) {
                logosLogin = username;
                logosPassword = secret;
            }
            if (moved) {
                if (!busy && radioPages.isEmpty() && offlineHome) home();
                else updateConnectionNotice(hasNetwork());
                return;
            }
            if (passwordField != null) passwordField.setText("");
            passwordField = null;
            if (resumeBookId != null) resumeFromNotification();
            else if (getIntent().getBooleanExtra("showDownloads", false)) {
                getIntent().removeExtra("showDownloads");
                shelf(1);
            } else if (!radioPages.isEmpty()) restoreScreen = null;
            else if (!showingPlayer && !restoreConnectedScreen()) home();
        }, retry, restoring);
    }

    private void home() {
        if (!onlineLibrary()) {
            selectedTab = 0;
            offlineShell = true;
            screen(tr(R.string.ui_library), "");
            offlineHome=true;
            mountConnectionNotice();
            radioLink();
            action(tr(R.string.ui_open_downloaded_books), false, () -> shelf(1));
            navigation();
            return;
        }
        selectedTab = 0;
        screen(tr(R.string.ui_library), "");
        mountConnectionNotice();
        if (library.canSearch() || library.canBrowse() || library.isLogos()) searchBar();
        if (library.canBrowse() || library.isLogos()) {
            Button catalogue=homeTile(R.string.ui_catalog,R.drawable.ic_shelf_library,this::openCatalog);
            Button radio=homeTile(R.string.radio,R.drawable.ic_radio,()->openRadio(false));
            int half=(getWindowManager().getCurrentWindowMetrics().getBounds().width()-dp(38))/2;
            float required=Math.max(catalogue.getPaint().measureText(catalogue.getText().toString()),
                    radio.getPaint().measureText(radio.getText().toString()))+dp(27);
            if (half>=Math.max(dp(124),required)) {
                LinearLayout links=row();
                LinearLayout.LayoutParams left=new LinearLayout.LayoutParams(0,-1,1);
                left.setMarginEnd(dp(8));
                links.addView(catalogue,left);
                links.addView(radio,new LinearLayout.LayoutParams(0,-1,1));
                append(links,8);
            } else {
                homeLink(R.string.ui_catalog,R.drawable.ic_shelf_library,this::openCatalog);
                radioLink();
            }
        } else radioLink();
        text(tr(R.string.ui_recently_opened), 19, true);
        JSONArray recent = records("recent");
        if (recent.length() == 0) text(tr(R.string.ui_recently_opened_books_appear_here), 14, false);
        for (int i = 0; i < Math.min(3, recent.length()); i++) {
            JSONObject book = recent.optJSONObject(i);
            if (book != null) {
                String title = book.optString("title");
                append(bookRow(new BookEntry(book.optString("id"), title), BookFacts.UNKNOWN,
                        () -> openBook(title, book.optString("id"), !book.optBoolean("added", true))), 3);
            }
        }
        if (library.isLogos() || library.hasNewBooks()) {
            text(tr(R.string.ui_recently_added), 19, true);
            if (library.isLogos()) {
                LinearLayout preview = new LinearLayout(this);
                preview.setOrientation(LinearLayout.VERTICAL);
                append(preview, 5);
                catalogAction(tr(R.string.ui_all_recently_added),
                        () -> category(tr(R.string.ui_recently_added), "newbyweek", "нов", false));
                loadNewPreview(preview);
            } else {
                catalogAction(tr(R.string.ui_all_recently_added), () -> {
                    screen(tr(R.string.ui_recently_added), "");
                    showBookList("new", true, new ArrayList<>());
                });
            }
        }
        navigation();
    }

    private void catalogAction(String title, Runnable open) {
        append(catalogLink(title, open), 0);
        page.addView(catalogDivider(), new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private void radioLink() {
        homeLink(R.string.radio, R.drawable.ic_radio, () -> openRadio(false));
    }

    private Button homeTile(int title,int icon,Runnable open) {
        Button tile=button(tr(title),false,open);
        tile.setGravity(Gravity.START|Gravity.BOTTOM);
        tile.setTypeface(Typeface.DEFAULT_BOLD);
        tile.setPaddingRelative(dp(12),dp(44),dp(12),dp(12));
        tile.setTextSize(fontSize(15));
        tile.setMinHeight(touchSize(80));
        GradientDrawable fill=ReaderDesign.panel(palette,dp(18),dp(1),false);
        fill.setColors(new int[]{palette.highlight(),CARD});
        tile.setBackground(ReaderDesign.interactive(palette,fill,dp(18),dp(1)));
        android.graphics.drawable.Drawable art=tintedIcon(icon,TEAL,25);
        android.graphics.drawable.LayerDrawable foreground=new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{art,new ReaderDesign.Wave(palette,
                        getResources().getDisplayMetrics().density*interfaceScale,title==R.string.radio)});
        foreground.setLayerSize(0,dp(25),dp(25));
        foreground.setLayerInset(0,dp(12),dp(11),0,0);
        foreground.setLayerGravity(0,Gravity.START|Gravity.TOP);
        if (palette.contrast) foreground.getDrawable(1).setAlpha(0);
        tile.setForeground(foreground);
        ReaderDesign.lift(tile,palette,dp(3),false);
        return tile;
    }

    private void homeLink(int title, int icon, Runnable open) {
        Button link = catalogLink(tr(title), open);
        link.setBackground(surface(CARD));
        link.setPaddingRelative(dp(14), dp(10), dp(12), dp(10));
        link.setTypeface(Typeface.DEFAULT_BOLD);
        link.setCompoundDrawablesRelative(tintedIcon(icon, TEAL, 20),
                null, link.getCompoundDrawablesRelative()[2], null);
        append(link, 6);
    }

    private Button catalogLink(String title, Runnable open) {
        Button link = button(title, false, open);
        link.setBackground(quietSurface());
        link.setElevation(0);
        android.graphics.drawable.Drawable chevron = getDrawable(R.drawable.ic_catalog_next).mutate();
        chevron.setTint(TEAL);
        chevron.setBounds(0, 0, dp(18), dp(18));
        link.setCompoundDrawablesRelative(null, null, chevron, null);
        link.setCompoundDrawablePadding(dp(10));
        return link;
    }

    private View catalogDivider() {
        View rule = new View(this);
        rule.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        rule.setBackgroundColor(palette.border);
        return rule;
    }

    private void mountConnectionNotice() {
        connectionNotice=new LinearLayout(this);
        connectionNotice.setOrientation(LinearLayout.VERTICAL);
        connectionNotice.setPadding(dp(12),dp(8),dp(12),dp(10));
        GradientDrawable card=ReaderDesign.panel(palette,dp(17),dp(1),false);
        card.setStroke(dp(palette.contrast?2:1),palette.contrast?palette.border:TEAL);
        connectionNotice.setBackground(card);
        connectionText=statsText(connectionNotice,"",15,INK);
        connectionText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        Button retry=button(tr(R.string.ui_retry_connection),true,this::reconnect);
        retry.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_radio_refresh,palette.onAccent,20),null,null,null);
        retry.setCompoundDrawablePadding(dp(10));
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.topMargin=dp(6);
        connectionNotice.addView(retry,params);
        append(connectionNotice,10);
        updateConnectionNotice(hasNetwork());
    }

    private void updateConnectionNotice(boolean online) {
        if (connectionNotice==null)return;
        String problem=loginFailure;
        int error=library==null?0:library.connectionError();
        if (!online && selectedTab==0 && !preferences.contains("address"))problem=tr(R.string.ui_connect_to_the_internet_to_open_the_catalog);
        else if (!online)problem=tr(selectedTab==1 ? R.string.ui_no_internet_connection_you_can_listen_to_downloaded_2
                : R.string.ui_no_internet_connection_you_can_listen_to_downloaded);
        else if (error!=0)problem=tr(error);
        else if (offlineHome && problem.isEmpty())problem=tr(R.string.library_not_connected);
        if (!displayedFailure.isEmpty() && displayedFailure.contentEquals(status.getText()) && problem.isEmpty())
            message("");
        displayedFailure=problem;
        if (!problem.contentEquals(connectionText.getText()))connectionText.setText(problem);
        connectionNotice.setVisibility(problem.isEmpty() || status.getVisibility()==View.VISIBLE ? View.GONE:View.VISIBLE);
    }

    private void reconnect() {
        if (busy) return;
        if (!hasNetwork()) {
            message(tr(R.string.ui_no_internet_connection_you_can_listen_to_downloaded));
            offerReconnect();
            return;
        }
        try {
            String secret = savedLogin.password();
            if (!secret.isEmpty()) {
                connect(preferences.getString("address", ""), preferences.getString("name", ""), secret, false);
                return;
            }
        } catch (Exception ignored) { }
        loginScreen();
    }

    private LinearLayout miniPlayerFrame() {
        LinearLayout frame = row();
        frame.setPadding(dp(6), dp(4), dp(6), dp(4));
        frame.setBackground(ReaderDesign.panel(palette,dp(18),dp(1),true));
        ReaderDesign.lift(frame,palette,dp(4),true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(dp(10), dp(3), dp(10), dp(3));
        frame.setLayoutParams(params);
        return frame;
    }

    private void navigation() {
        miniPlayer = miniPlayerFrame();
        miniTitle = button("", false, this::playerScreen);
        miniTitle.setSingleLine(false);
        miniTitle.setMaxLines(2);
        miniTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        miniTitle.setTextSize(fontSize(13));
        miniTitle.setBackground(quietSurface());
        miniTitle.setCompoundDrawablePadding(dp(9));
        miniTitle.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_shelf_book,TEAL,21),null,null,null);
        miniPlayer.addView(miniTitle, new LinearLayout.LayoutParams(0, -2, 1));
        miniToggle = icon("▶", tr(R.string.ui_play), true, playback::togglePlayback);
        miniToggle.setBackground(surface(TEAL));
        miniPlayer.addView(miniToggle);
        Button close = icon("✕", tr(R.string.ui_close_player), false, this::closePlayer);
        close.setBackground(quietSurface());
        miniPlayer.addView(close);
        root.addView(miniPlayer);
        miniControlsMounted = true;
        updateMiniPlayer(playback.prepared && playback.player.isPlaying());
    }

    private void chooseTab(int index) {
        if (!radioPages.isEmpty() && index==selectedTab && isRootScreen()) {
            closeRadioPage(true);
            return;
        }
        if (!radioPages.isEmpty() || selectedTab!=index || !isRootScreen()) {
            generation++;
            busy=false;
            showRadioTab(index);
        }
    }

    private void markTab(int index) {
        for (int i=0;i<tabBar.getChildCount();i++) {
            View tab=tabBar.getChildAt(i);
            if (tab.isSelected()!=(i==index)) tab.setSelected(i==index);
        }
    }

    private void prepareFooter() {
        String style=palette.paper+":"+palette.accent+":"+palette.contrast+":"+textScale+":"+interfaceScale
                +":"+preferences.getBoolean("bold_text",false)+":"+AppLanguage.locale();
        if (!style.equals(footerStyle)) {
            footerStyle=style;
            shell.setBackground(new ReaderDesign.Backdrop(palette));
            if (radioBar!=null) shell.removeView(radioBar);
            radioBar=miniPlayerFrame();
            radioTitle=button("",false,() -> openRadio(false));
            radioTitle.setBackground(quietSurface());
            radioTitle.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_radio,TEAL,22),null,null,null);
            radioTitle.setCompoundDrawablePadding(dp(10));
            radioTitle.setSingleLine(false);
            radioTitle.setMaxLines(3);
            radioTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            radioTitle.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            radioBar.addView(radioTitle,new LinearLayout.LayoutParams(0,-2,1));
            radioStop=icon("■",tr(R.string.radio_stop),true,() -> stopService(new Intent(this,RadioService.class)));
            radioStop.setTooltipText(tr(R.string.radio_stop));
            radioBar.addView(radioStop);
            shell.addView(radioBar,1);
            if (tabBar==null) {
                tabBar=new LinearLayout(this);
                shell.addView(tabBar,-1,-2);
            }
            styleTabs(this,tabBar,palette,this::dp,textScale,this::chooseTab);
        }
        markTab(selectedTab);
        updateRadioBar();
    }

    private void updateRadioBar() {
        if (radioBar==null)return;
        boolean live=!RadioService.url.isEmpty();
        radioBar.setVisibility(live?View.VISIBLE:View.GONE);
        if (live) {
            String label=RadioService.name+"\n"+RadioService.status;
            if (!label.contentEquals(radioTitle.getText())) {
                android.text.SpannableString info=new android.text.SpannableString(label);
                int split=label.indexOf('\n');
                info.setSpan(new android.text.style.StyleSpan(Typeface.BOLD),0,split,33);
                info.setSpan(new android.text.style.ForegroundColorSpan(MUTED),split+1,label.length(),33);
                radioTitle.setText(info);
            }
        }
        if (miniControlsMounted) updateMiniPlayer(playback.prepared && playback.player.isPlaying());
    }

    private static void styleTabs(android.app.Activity host,LinearLayout bar,ReaderTheme theme,
            java.util.function.IntUnaryOperator dp,float font,java.util.function.IntConsumer select) {
        bar.setBaselineAligned(false);
        int x = dp.applyAsInt(6), y = dp.applyAsInt(3), gap = dp.applyAsInt(2);
        bar.setPadding(x,y,x,y);
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{theme.surface,theme.paper}));
        ReaderDesign.lift(bar,theme,dp.applyAsInt(4),false);
        int[] names = {R.string.ui_library,R.string.ui_my_books,R.string.ui_settings};
        int[] icons = {R.drawable.ic_shelf_library,R.drawable.ic_shelf_book,R.drawable.ic_shelf_settings};
        for (int i=0;i<names.length;i++) {
            int index = i;
            int[][] states={{android.R.attr.state_selected},{}};
            ColorStateList colors=new ColorStateList(states,new int[]{theme.accent,theme.muted});
            Button tab = i<bar.getChildCount()?(Button)bar.getChildAt(i):new Button(host);
            tab.setAllCaps(false);
            tab.setText(tr(names[i]));
            tab.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            tab.setMinWidth(0);
            tab.setMinimumWidth(0);
            tab.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
            tab.setIncludeFontPadding(false);
            tab.setTypeface(host.getSharedPreferences("reader",0).getBoolean("bold_text",false)?Typeface.DEFAULT_BOLD:Typeface.DEFAULT);
            tab.setMinHeight(Math.max(dp.applyAsInt(48),Math.round(48*host.getResources().getDisplayMetrics().density)));
            tab.setPadding(gap,dp.applyAsInt(4),gap,dp.applyAsInt(4));
            tab.setTextSize(12*font);
            tab.setLetterSpacing(0);
            tab.setTextColor(colors);
            tab.setCompoundDrawablePadding(y);
            android.graphics.drawable.Drawable icon = host.getDrawable(icons[i]).mutate();
            icon.setTintList(colors);
            icon.setBounds(0,0,dp.applyAsInt(20),dp.applyAsInt(20));
            tab.setCompoundDrawables(null,icon,null,null);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(new ColorStateList(states,new int[]{theme.highlight(),0}));
            if (theme.contrast) bg.setStroke(dp.applyAsInt(2),new ColorStateList(states,new int[]{theme.accent,0}));
            bg.setCornerRadius(dp.applyAsInt(16));
            tab.setBackgroundTintList(null);
            tab.setBackground(ReaderDesign.interactive(theme,bg,dp.applyAsInt(16),dp.applyAsInt(1)));
            tab.setStateListAnimator(null);
            tab.setElevation(0);
            tab.setOnClickListener(v -> select.accept(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0,-1,1);
            params.setMargins(gap,0,gap,0);
            if (tab.getParent()==null) bar.addView(tab,params);
            else tab.setLayoutParams(params);
        }
    }

    private void updateMiniPlayer(boolean playing) {
        if (!miniControlsMounted) return;
        boolean open = RadioService.url.isEmpty() && playback.tracks != null && !playback.tracks.isEmpty();
        int visibility = open ? View.VISIBLE : View.GONE;
        if (miniPlayer.getVisibility() != visibility) miniPlayer.setVisibility(visibility);
        if (open && !playback.bookTitle.contentEquals(miniTitle.getText())) {
            miniTitle.setText(playback.bookTitle);
            miniTitle.setContentDescription(tr(R.string.ui_open_player) + playback.bookTitle);
        }
        if (open) {
            String action = playing ? tr(R.string.ui_pause) : tr(R.string.ui_play);
            if (!action.contentEquals(miniToggle.getContentDescription())) {
                miniToggle.setContentDescription(action);
                setIcon(miniToggle, playing ? "Ⅱ" : "▶", true);
            }
            miniToggle.setEnabled(playback.prepared || playback.player == null);
        }
    }

    private void closePlayer() {
        playback.notifications.select(null);
        resetPlayerForAccount();
    }

    private void resetPlayerForAccount() {
        resumeBookId = null;
        playback.savePosition();
        playback.release();
        playback.tracks = null;
        playback.activeId = null;
        playback.sleepDeadline = 0;
        playback.mediaSession.setActive(false);
        playback.refreshNotification();
        updateMiniPlayer(false);
    }

    private boolean isRootScreen() {
        CharSequence title = getTitle();
        return tr(R.string.ui_library).contentEquals(title) || tr(R.string.ui_my_books).contentEquals(title) || tr(R.string.ui_settings).contentEquals(title);
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBaselineAligned(false);
        return row;
    }

    private Button icon(String glyph, String description, boolean primary, Runnable callback) {
        Button item = button(glyph, primary, callback);
        item.setGravity(Gravity.CENTER);
        item.setPadding(0, 0, 0, 0);
        item.setMinWidth(touchSize(48));
        item.setMinimumWidth(touchSize(48));
        item.setTextSize(fontSize(20));
        item.setContentDescription(description);
        setIcon(item, glyph, primary);
        return item;
    }

    private void setIcon(Button button, String glyph, boolean primary) {
        setIcon(button, glyph, primary, 22);
    }

    private void setIcon(Button button, String glyph, boolean primary, int size) {
        int resource;
        switch (glyph) {
            case "♙": resource = R.drawable.ic_author_books; break;
            case "⌕": resource = R.drawable.ic_search; break;
            case "♩": resource = R.drawable.ic_mic; break;
            case "▶": resource = R.drawable.ic_play; break;
            case "Ⅱ": resource = R.drawable.ic_pause; break;
            case "■": resource = R.drawable.ic_stop; break;
            case "☾": resource = R.drawable.ic_sleep; break;
            case "│◀": resource = R.drawable.ic_previous; break;
            case "▶│": resource = R.drawable.ic_next; break;
            case "↶": resource = R.drawable.ic_rewind; break;
            case "↷": resource = R.drawable.ic_forward; break;
            case "+": resource = R.drawable.ic_add; break;
            case "−": case "✓": resource = R.drawable.ic_remove; break;
            case "↓": resource = R.drawable.ic_download; break;
            case "×": resource = R.drawable.ic_delete; break;
            case "✕": resource = R.drawable.ic_shelf_close; break;
            case "‹": resource = R.drawable.ic_back; break;
            default: return;
        }
        android.graphics.drawable.Drawable icon = getDrawable(resource).mutate();
        int active = primary ? palette.onAccent : INK;
        icon.setTintList(new ColorStateList(
                new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]}, new int[] {MUTED, active}));
        icon.setBounds(0, 0, dp(size), dp(size));
        button.setText("");
        android.graphics.drawable.LayerDrawable foreground = new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[] {icon});
        foreground.setLayerSize(0, dp(size), dp(size));
        foreground.setLayerGravity(0, Gravity.CENTER);
        button.setForeground(foreground);
    }

    private void searchBar() {
        LinearLayout row = row();
        EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setTextSize(fontSize(16));
        query.setTextColor(INK);
        query.setHintTextColor(MUTED);
        query.setHint(tr(R.string.ui_book_or_author));
        libraryQuery = query;
        query.setText(libraryQueryText);
        query.setBackgroundTintList(null);
        query.setBackground(ReaderDesign.field(palette,dp(15),dp(1)));
        query.setPadding(dp(12), 0, dp(8), 0);
        query.setMinHeight(touchSize(48));
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        Runnable submit = () -> search(query.getText().toString().trim());
        query.setOnEditorActionListener((view, id, event) -> {
            if (id != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            submit.run();
            return true;
        });
        LinearLayout.LayoutParams queryParams = new LinearLayout.LayoutParams(0, -2, 1);
        queryParams.setMarginEnd(dp(6));
        row.addView(query, queryParams);
        row.addView(icon("⌕", tr(R.string.ui_search), true, submit));
        LinearLayout.LayoutParams voiceParams = new LinearLayout.LayoutParams(-2,-2);
        voiceParams.setMarginStart(dp(6));
        row.addView(icon("♩", tr(R.string.ui_voice_search), false, () -> dictate(query, submit)),voiceParams);
        append(row, 7);
    }

    private void search(String query) {
        if (query.isEmpty()) {
            message(tr(R.string.ui_enter_a_title_or_author));
            return;
        }
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(root.getWindowToken(), 0);
        Daisy client = library;
        request(tr(R.string.ui_searching_for_books), () -> searchForm(client), document -> {
            Element input = Daisy.first(document, "inputQuestion");
            if (input != null) {
                request(tr(R.string.ui_searching_for_books), () -> client.questions(input.getAttribute("id"), query),
                        results -> showSearchResponse(query, results));
            } else if (client.canSearch() && Daisy.first(document, "contentListRef") != null) {
                showSearchResponse(query, document);
            } else {
                message(tr(R.string.ui_the_server_did_not_provide_a_search_field));
            }
        });
    }

    private Document searchForm(Daisy client) throws Exception {
        if (client.isLogos() || (!client.canSearch() && client.canBrowse())) {
            Document catalog = client.questions("default", "");
            Element choice = catalogChoice(catalog, "search", "поиск");
            if (choice == null) choice = catalogChoice(catalog, "search", "search");
            if (choice != null) return choose(client, choice);
        }
        if (client.canSearch()) return client.questions("search", "");
        throw new java.io.IOException(tr(R.string.ui_this_server_did_not_provide_a_search_form));
    }

    private void openAuthorBooks() {
        if (!onlineLibrary()) {
            message(tr(R.string.author_books_online));
            return;
        }
        Daisy client = library;
        String author = playback.author.trim();
        String bookId = playback.activeId;
        Runnable previous = returnFromPlayer;
        request(tr(R.string.ui_searching_for_books), () -> {
            Document form = searchForm(client);
            Element input = Daisy.first(form, "inputQuestion");
            if (input == null && Daisy.listReference(form).isEmpty() && Daisy.first(form, "contentList") == null) {
                Element choice = catalogChoice(form, "author", "автор");
                if (choice == null) choice = catalogChoice(form, "author", "author");
                if (choice != null) {
                    form = choose(client, choice);
                    input = Daisy.first(form, "inputQuestion");
                }
            }
            for (Element field : Daisy.elements(form, "inputQuestion")) {
                String label = (field.getAttribute("id") + " " + Daisy.label(field, "")).toLowerCase(Locale.ROOT);
                if (label.contains("author") || label.contains("creator") || label.contains("автор")) {
                    input = field;
                    String fieldId = field.getAttribute("id").toLowerCase(Locale.ROOT);
                    if (fieldId.contains("author") || fieldId.contains("creator")) break;
                }
            }
            Document response = input == null ? form : client.questions(input.getAttribute("id"), author);
            if (Daisy.listReference(response).isEmpty() && Daisy.first(response, "contentList") == null) {
                throw new java.io.IOException(tr(R.string.author_books_unavailable));
            }
            return response;
        }, response -> {
            String title = tr(R.string.author_books_title, author);
            catalogScreen(title, () -> {
                if (bookId.equals(playback.activeId) && playback.tracks != null) {
                    returnFromPlayer = previous;
                    playerScreen();
                } else if (previous != null) previous.run();
                else mainTab();
            });
            String reference = Daisy.listReference(response);
            returnableBookList = reference.isEmpty()
                    ? mountBookList(true, Daisy.inlineBooks(response))
                    : showBookList(reference, true, new ArrayList<>());
            if (reference.isEmpty() && returnableBookList.getCount() == 0) message(tr(R.string.ui_no_books_found));
        });
    }

    private void showSearchResponse(String query, Document document) {
        String reference = Daisy.listReference(document);
        if (!reference.isEmpty()) {
            searchResults(reference);
        } else if (Daisy.first(document, "contentList") != null) {
            screen(tr(R.string.ui_search_2), "");
            returnableBookList = mountBookList(true, Daisy.inlineBooks(document));
            if (returnableBookList.getCount() == 0) message(tr(R.string.ui_no_books_found));
        } else {
            showMenu(document, "search", tr(R.string.ui_search_2), CatalogSection.OTHER);
        }
        currentSearch = query;
        restoreBookListViewport();
    }

    private Element catalogChoice(Document document, String id, String keyword) {
        List<Element> choices = Daisy.elements(document, "choice");
        for (Element choice : choices) {
            if (id.equals(choice.getAttribute("id"))) return choice;
        }
        for (Element choice : choices) {
            if (Daisy.label(choice, "").toLowerCase(Locale.ROOT).contains(keyword)) return choice;
        }
        return null;
    }

    private static final class CatalogPage {
        final CatalogPage parent;
        final Element question;
        final Element choice;
        final String answer;
        final Document document;
        Document serverDocument;
        long version;
        String heading;
        int parentScroll;

        CatalogPage(CatalogPage parent, Element question, Element choice, String answer, Daisy client) throws Exception {
            this.parent = parent;
            this.question = question;
            this.choice = choice;
            this.answer = answer;
            restoreOnServer(client);
            document = serverDocument;
        }

        void restoreOnServer(Daisy client) throws Exception {
            if (serverDocument != null && version == client.questionsVersion()) return;
            if (parent == null) {
                serverDocument = client.questions("default", "");
            } else {
                parent.restoreOnServer(client);
                Element current = matchingElement(parent.serverDocument, question);
                String value = choice == null ? answer : matchingElement(current, choice).getAttribute("id");
                serverDocument = client.questions(current.getAttribute("id"), value);
            }
            version = client.questionsVersion();
        }

        private static Element matchingElement(org.w3c.dom.Node scope, Element original) throws java.io.IOException {
            String id = original.getAttribute("id");
            String label = Daisy.label(original, "");
            Element match = null;
            boolean ambiguous = false;
            for (Element item : Daisy.elements(scope, original.getLocalName())) {
                if (!id.isEmpty() && id.equals(item.getAttribute("id"))) return item;
                if (!label.isEmpty() && label.equals(Daisy.label(item, ""))) {
                    ambiguous = match != null;
                    match = item;
                }
            }
            if (match != null && !ambiguous) return match;
            throw new java.io.IOException(tr(R.string.ui_could_not_load_the_list_from_the_server));
        }
    }

    private void openCatalog() {
        Daisy client = library;
        int position = ((ScrollView) root.getChildAt(0)).getScrollY();
        Runnable back = () -> {
            home();
            restoreCatalogScroll(position);
        };
        request(tr(R.string.ui_loading_section), () -> new CatalogPage(null, null, null, "", client),
                node -> showCatalog(node, tr(R.string.ui_catalog), back, 0));
    }

    private void openCatalogChoice(CatalogPage parent, Element question, Element choice, String answer,
                                   String heading, Runnable back) {
        Daisy client = library;
        int parentScroll = ((ScrollView) root.getChildAt(0)).getScrollY();
        request(tr(R.string.ui_loading_section), () -> new CatalogPage(parent, question, choice, answer, client),
                node -> {
                    node.parentScroll = parentScroll;
                    showCatalog(node, heading, back, 0);
                });
    }

    private void restoreCatalogScroll(int position) {
        if (position == 0) return;
        ScrollView scroll = (ScrollView) root.getChildAt(0);
        scroll.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                int oldLeft, int oldTop, int oldRight, int oldBottom) {
                scroll.removeOnLayoutChangeListener(this);
                scroll.scrollTo(0, position);
            }
        });
    }

    private void catalogScreen(String heading, Runnable back) {
        screen(heading, "");
        catalogBack = back;
    }

    private void goBackInCatalog() {
        if (catalogBack == null) return;
        generation++;
        busy = false;
        catalogBack.run();
    }

    private void showCatalog(CatalogPage node, String heading, Runnable back, int position) {
        catalogScreen(heading, back);
        currentCatalog = node;
        node.heading = heading;
        String listId = Daisy.listReference(node.document);
        if (!listId.isEmpty()) {
            returnableBookList = showBookList(listId, true, new ArrayList<>());
            restoreBookListViewport();
            return;
        }
        if (Daisy.first(node.document, "contentList") != null) {
            returnableBookList = mountBookList(true, Daisy.inlineBooks(node.document));
            if (returnableBookList.getCount() == 0) message(tr(R.string.ui_no_books_found));
            restoreBookListViewport();
            return;
        }

        Element questions = Daisy.first(node.document, "questions");
        List<Element> choices = Daisy.elements(questions, "multipleChoiceQuestion");
        List<Element> inputs = Daisy.elements(questions, "inputQuestion");
        ScrollView scroll = (ScrollView) root.getChildAt(0);
        java.util.function.Supplier<Runnable> restore = () -> {
            int currentPosition = scroll.getScrollY();
            return () -> showCatalog(node, heading, back, currentPosition);
        };
        for (Element question : choices) {
            List<Element> entries = Daisy.elements(question, "choice");
            if (entries.isEmpty()) continue;
            String label = Daisy.label(question, "");
            if (!label.isEmpty() && !label.equals(heading)
                    && !label.equalsIgnoreCase("Выберите пункт меню")
                    && !label.equalsIgnoreCase("Choose a menu item")) {
                text(label, 17, true);
            }
            LinearLayout group = new LinearLayout(this);
            group.setOrientation(LinearLayout.VERTICAL);
            group.setBackground(ReaderDesign.panel(palette,dp(17),dp(1),false));
            group.setClipToOutline(true);
            for (Element choice : entries) {
                if (group.getChildCount() > 0) {
                    LinearLayout.LayoutParams divider = new LinearLayout.LayoutParams(-1, dp(1));
                    divider.setMarginStart(dp(14));
                    divider.setMarginEnd(dp(14));
                    group.addView(catalogDivider(), divider);
                }
                String title = Daisy.label(choice, tr(R.string.ui_open_section));
                Button link = catalogLink(title, () -> openCatalogChoice(node, question, choice, "", title, restore.get()));
                link.setPaddingRelative(dp(14), dp(6), dp(12), dp(6));
                group.addView(link, new LinearLayout.LayoutParams(-1, -2));
            }
            append(group, 10);
        }
        for (Element input : inputs) {
            EditText answer = field(Daisy.label(input, tr(R.string.ui_search_query)), InputType.TYPE_CLASS_TEXT, "");
            Runnable submit = () -> {
                String value = answer.getText().toString().trim();
                if (value.isEmpty()) message(tr(R.string.ui_enter_a_search_query));
                else openCatalogChoice(node, input, null, value, heading, restore.get());
            };
            action(tr(R.string.ui_search), true, submit);
            answer.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
            answer.setOnEditorActionListener((view, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
                submit.run();
                return true;
            });
        }
        if (choices.isEmpty() && inputs.isEmpty()) {
            message(Daisy.label(questions, tr(R.string.ui_there_are_no_entries_in_this_section_yet)));
        }
        if (node.parent == null) {
            TextView note = caption(tr(R.string.catalog_structure_note), 12, MUTED);
            note.setPaddingRelative(dp(2), 0, dp(2), 0);
            append(note, 0);
        }
        navigation();
        restoreCatalogScroll(position);
    }

    private Document choose(Daisy client, Element choice) throws Exception {
        Element question = (Element) choice.getParentNode().getParentNode();
        return client.questions(question.getAttribute("id"), choice.getAttribute("id"));
    }

    private void category(String title, String id, String keyword, boolean inFunds) {
        Daisy client = library;
        request(tr(R.string.ui_opening_section), () -> {
            Document root = client.questions("default", "");
            Element choice = catalogChoice(root, id, keyword);
            if (choice == null && inFunds) {
                Element funds = catalogChoice(root, "funds", "фонд");
                if (funds != null) choice = catalogChoice(choose(client, funds), id, keyword);
            }
            return choice == null ? null : choose(client, choice);
        }, document -> {
            if (document != null) {
                CatalogSection section = "alphabetical".equals(id) ? CatalogSection.ALPHABETICAL
                        : "genres".equals(id) ? CatalogSection.GENRES : CatalogSection.OTHER;
                showMenu(document, id, title, section);
            } else if ("newbyweek".equals(id) && client.hasNewBooks()) {
                list("new", 0, title, true);
            } else {
                message(tr(R.string.ui_the_server_did_not_provide_the_section) + title + "».");
            }
        });
    }

    private void popular() {
        if (!library.isLogos()) {
            category(tr(R.string.ui_popular), "popular", "популяр", true);
            return;
        }
        generation++;
        busy = false;
        screen(tr(R.string.ui_popular), tr(R.string.ui_official_all_time_download_ranking));
        final String cacheKey = "logos_popular_report";
        PopularRanking cached = PopularRanking.restore(preferences.getString(cacheKey, ""));
        ArrayList<BookEntry> displayed = new ArrayList<>(cached.books);
        if (displayed.isEmpty()) {
            try {
                displayed = PopularRanking.readSnapshot(getAssets().open("popular-ranking.txt"));
            } catch (java.io.IOException ignored) { }
        }
        android.widget.ListView list = mountBookList(true, displayed);
        BookAdapter adapter = (BookAdapter) list.getAdapter();
        list.setOnItemClickListener((parent, view, position, itemId) -> {
            BookEntry book = adapter.getItem(position);
            if (book != null) openPopularBook(book);
        });
        if (cached.fresh()) return;
        message(displayed.isEmpty() ? tr(R.string.ui_loading_the_ranking) : tr(R.string.ui_showing_the_saved_ranking_checking_for_updates));
        LinearLayout current = root;
        visibleBookList = popularWorker.submit(() -> {
            PopularRanking result;
            try { result = PopularRanking.load(); }
            catch (InterruptedException stopped) { return; }
            catch (Exception ignored) { result = PopularRanking.restore(""); }
            PopularRanking ready = result;
            handler.post(() -> {
                if (root != current || isDestroyed()) return;
                if (!ready.books.isEmpty()) {
                    preferences.edit().putString(cacheKey, ready.encode()).apply();
                    adapter.setNotifyOnChange(false);
                    adapter.clear();
                    adapter.addAll(ready.books);
                    adapter.notifyDataSetChanged();
                    message("");
                } else {
                    message(adapter.isEmpty() ? tr(R.string.ui_could_not_load_the_ranking)
                            : tr(R.string.ui_could_not_update_the_ranking_showing_the_saved));
                    offerReconnect();
                    action(tr(R.string.ui_retry), false, this::popular);
                }
            });
        });
    }

    private void openPopularBook(BookEntry book) {
        Daisy client = library;
        String prefixed = "b" + book.id;
        if (record("downloads", prefixed) != null || record("downloads", book.id) != null) {
            String savedId = record("downloads", prefixed) != null ? prefixed : book.id;
            openBook(new BookEntry(savedId, book.title, book.facts), true);
            return;
        }
        request(tr(R.string.ui_opening_book), () -> {
            for (String id : new String[]{prefixed, book.id}) {
                try {
                    Document metadata = client.metadata(id);
                    if (Daisy.first(metadata, "contentMetadata") != null || Daisy.first(metadata, "metadata") != null) return id;
                } catch (Daisy.RequestFailure error) {
                    if (error.messageResource != R.string.library_resource_missing
                            && error.messageResource != R.string.library_request_rejected) throw error;
                } catch (java.net.SocketTimeoutException | java.net.UnknownHostException
                         | javax.net.ssl.SSLException error) {
                    throw error;
                } catch (java.io.IOException ignored) { }
            }
            throw new java.io.IOException(tr(R.string.ui_this_book_is_unavailable_in_the_app_catalog));
        }, id -> openBook(new BookEntry(id, book.title, book.facts), true));
    }

    private void loadNewPreview(LinearLayout preview) {
        Daisy client = library;
        int ticket = generation;
        worker.execute(() -> {
            try {
                Document root = client.questions("default", "");
                Element choice = catalogChoice(root, "newbyweek", "нов");
                if (choice == null) {
                    return;
                }
                Document next = choose(client, choice);
                if (Daisy.first(next, "contentListRef") == null) {
                    Element firstPeriod = Daisy.first(next, "choice");
                    if (firstPeriod != null) next = choose(client, firstPeriod);
                }
                String id = Daisy.value(Daisy.first(next, "contentListRef"));
                if (id.isEmpty()) {
                    return;
                }
                List<Element> found = Daisy.elements(client.list(id, 0), "contentItem");
                handler.post(() -> {
                    if (ticket != generation || !preview.isAttachedToWindow()) return;
                    for (int i = 0; i < Math.min(3, found.size()); i++) {
                        BookEntry book = BookEntry.from(found.get(i));
                        preview.addView(bookRow(book, BookFacts.UNKNOWN, () -> openBook(book, true)));
                    }
                });
            } catch (Exception error) {
                handler.post(() -> {
                    if (library==client && ticket==generation && preview.isAttachedToWindow())
                        updateConnectionNotice(hasNetwork());
                });
            }
        });
    }

    private void openRadio(boolean manage) {
        if (manage) openRadioSettingsPage(RadioScreen.SETTINGS,null);
        else {
            if (!radioPages.isEmpty() && radioPages.peek().mode==RadioScreen.PLAYER) return;
            closeRadioPage(true);
            openRadioSettingsPage(RadioScreen.PLAYER,null);
        }
    }

    // Only the content above the player and tab bar changes. Keep the previous
    // view attached so Back restores its scroll position and existing controls.
    void openRadioSettingsPage(int mode,Bundle state) {
        RadioScreen previous = radioPages.peek();
        if (previous == null ? mode != RadioScreen.SETTINGS && mode != RadioScreen.PLAYER
                : previous.mode == RadioScreen.CHECK || mode == RadioScreen.SETTINGS || previous.mode == mode) return;
        RadioScreen next = new RadioScreen(this,mode,state,previous);
        if (previous != null) previous.stop();
        View content = previous == null ? root : previous.content();
        content.setVisibility(View.GONE);
        radioPages.push(next);
        shell.addView(next.content(),1,new LinearLayout.LayoutParams(-1,0,1));
        markTab(mode==RadioScreen.PLAYER ? 0 : 2);
        if (screenVisible) next.start();
    }

    private void closeRadioPage(boolean allPages) {
        RadioScreen current = radioPages.peek();
        if (current == null) return;
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(current.content().getWindowToken(),0);
        do {
            RadioScreen removed = radioPages.pop();
            removed.dispose();
            shell.removeView(removed.content());
        } while (allPages && !radioPages.isEmpty());
        RadioScreen previous = radioPages.peek();
        if (previous == null) {
            root.setVisibility(View.VISIBLE);
            markTab(selectedTab);
            if (offlineHome && onlineLibrary()) home();
            else updateConnectionNotice(hasNetwork());
        } else {
            previous.content().setVisibility(View.VISIBLE);
            if (current.mode == RadioScreen.STATIONS) previous.syncCatalog(current);
            if (screenVisible) previous.start();
        }
    }

    private void disposeRadioPages() {
        while (!radioPages.isEmpty()) {
            RadioScreen old=radioPages.pop();
            old.dispose();
            shell.removeView(old.content());
        }
    }

    private void settingsGroup(int title) {
        TextView group=text(tr(title),16,true);
        ReaderDesign.heading(group,palette,dp(1));
        group.setPaddingRelative(dp(4),dp(10),0,dp(2));
    }

    private void settingsEntry(int title,int icon,Runnable open) {
        Button link = action(tr(title),false,open);
        link.setTextSize(fontSize(16));
        link.setCompoundDrawablesRelative(tintedIcon(icon,TEAL,20),null,
                tintedIcon(R.drawable.ic_catalog_next,TEAL,18),null);
    }

    private boolean updatingApp, syncing;

    private void checkUpdates() {
        if (updatingApp) return;
        LinearLayout owner = root;
        updatingApp = true;
        message(tr(R.string.checking_version));
        worker.execute(() -> {
            try {
                AppUpdate release = AppUpdate.latest();
                boolean next = release.newer(BuildConfig.VERSION_NAME);
                handler.post(() -> {
                    updatingApp = false;
                    if (isDestroyed() || root != owner) return;
                    message("");
                    AlertDialog.Builder popup = dialog().setTitle("LibreTale " + release.version)
                            .setMessage(next ? release.notes : tr(R.string.up_to_date))
                            .setNegativeButton(tr(R.string.ui_close),null);
                    if (next) popup.setPositiveButton(tr(R.string.apk_download,storageSize(release.length)),
                            (d,i) -> downloadUpdate(release));
                    popup.show();
                });
            } catch (Exception error) {
                handler.post(() -> {
                    updatingApp = false;
                    if (owner == root && !isDestroyed()) message(tr(R.string.update_failed));
                });
            }
        });
    }

    private void downloadUpdate(AppUpdate release) {
        if (updatingApp) return;
        updatingApp = true;
        LinearLayout owner = root;
        message(tr(R.string.ui_downloading));
        worker.execute(() -> {
            int result;
            android.net.Uri downloaded=null;
            try {
                downloaded=release.download(getApplicationContext(),percent -> handler.post(() -> {
                    if (root==owner && !isDestroyed()) message(tr(R.string.apk_progress,percent));
                }));
                result = R.string.apk_ready;
            } catch (SecurityException error) { result = R.string.apk_invalid; }
            catch (Exception error) { result = R.string.update_failed; }
            int label = result;
            android.net.Uri saved=downloaded;
            handler.post(() -> {
                updatingApp = false;
                if (saved!=null) {
                    preferences.edit().putInt("update_from",BuildConfig.VERSION_CODE).putString("update_uri",saved.toString())
                            .putString("update_version",release.version)
                            .putBoolean("prompt_install",true).apply();
                    if (!isDestroyed() && root==owner) message("");
                    offerInstall();
                    return;
                }
                if (root == owner && !isDestroyed()) message(tr(label));
                else ReaderDesign.notice(MainActivity.this,palette,tr(label));
            });
        });
    }

    private static final int INSTALL_SOURCE=83;

    private void offerInstall() {
        if (preferences.getInt("update_from",BuildConfig.VERSION_CODE)!=BuildConfig.VERSION_CODE) {
            preferences.edit().remove("update_uri").remove("update_version").remove("update_from").remove("prompt_install").apply();
            return;
        }
        if (!screenVisible || isFinishing() || isDestroyed() || !preferences.getBoolean("prompt_install",false)) return;
        preferences.edit().remove("prompt_install").apply();
        String version=preferences.getString("update_version","");
        if (version.isEmpty() || BuildConfig.VERSION_NAME.equals(version))return;
        dialog().setTitle("LibreTale "+version).setMessage(tr(R.string.apk_ready))
                .setPositiveButton(tr(R.string.apk_install),(d,i)->installUpdate(true))
                .setNegativeButton(tr(R.string.apk_later),null).show();
    }

    private void installUpdate(boolean requestAccess) {
        try {
            android.net.Uri uri=android.net.Uri.parse(preferences.getString("update_uri",""));
            if (!"content".equals(uri.getScheme()) || !"media".equals(uri.getAuthority()))
                throw new IllegalStateException();
            if (!getPackageManager().canRequestPackageInstalls()) {
                if (requestAccess) {
                    startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:"+getPackageName())),INSTALL_SOURCE);
                } else {
                    dialog().setTitle(tr(R.string.apk_install)).setMessage(tr(R.string.apk_no_access))
                            .setPositiveButton(tr(R.string.ui_close),null).show();
                }
                return;
            }
            Intent installer=new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri,"application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(installer);
        } catch (RuntimeException unavailable) {
            preferences.edit().remove("update_uri").remove("update_version").remove("update_from").apply();
            dialog().setTitle(tr(R.string.apk_install)).setMessage(tr(R.string.apk_install_failed))
                    .setPositiveButton(tr(R.string.ui_close),null).show();
        }
    }

    private NearbySync nearby() { return ((ReaderApplication)getApplication()).sync(); }
    private TextView nearbyStatus;
    private AlertDialog pairPrompt;
    private boolean drawingSync;
    private final NearbySync.Ui syncUi=new NearbySync.Ui() {
        public void status(int label) {
            if (label==R.string.near_done && !radioPages.isEmpty()) radioPages.peek().syncFavorites();
            if (!"sync".equals(settingsPage) || isDestroyed() || nearbyStatus==null) return;
            if (label==R.string.near_paired || label==R.string.near_cancelled ||
                    label==R.string.near_timeout || label==R.string.near_done || label==R.string.near_error) {
                if (!nearby().pairing() && pairPrompt!=null)pairPrompt.dismiss();
                if (label!=R.string.near_done || nearbyTimes.isEmpty())syncSettings();
                else refreshPeerTimes();
            }
            nearbyStatus.setText(tr(label));
        }
        public void confirm(String code,java.util.concurrent.CompletableFuture<Boolean> answer) {
            if (!"sync".equals(settingsPage) || isDestroyed() || !screenVisible) {answer.complete(false);return;}
            pairPrompt=dialog().setTitle(tr(R.string.near_compare))
                    .setMessage(tr(R.string.near_code,code))
                    .setPositiveButton(tr(R.string.near_match),(d,i)->answer.complete(true))
                    .setNegativeButton(tr(R.string.ui_cancel),(d,i)->answer.complete(false))
                    .setOnCancelListener(d -> answer.complete(false)).show();
        }
    };
    private final java.util.Map<String,TextView> nearbyTimes=new java.util.HashMap<>();
    private void refreshPeerTimes() {
        for (String id:nearbyTimes.keySet()) {
            long t=nearby().devices.getLong(id,0);
            nearbyTimes.get(id).setText(t==0?tr(R.string.near_pending):tr(R.string.sync_last,
                    java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,java.text.DateFormat.SHORT,
                            AppLanguage.locale()).format(new java.util.Date(t))));
        }
    }
    private void syncSettings() {
        drawingSync=true;
        screen(tr(R.string.sync_devices),"");
        drawingSync=false;
        settingsPage = "sync";
        NearbySync local=nearby();
        nearbyTimes.clear();
        settingSwitch(tr(R.string.near_auto),NearbySync.ENABLED,false,() -> {
            local.configure();
            syncSettings();
        });
        LinearLayout info=statsCard(R.string.near_eco,R.drawable.ic_radio_refresh);
        nearbyStatus=statsText(info,tr(!local.enabled()?R.string.near_off:local.status!=0?local.status:
                local.peers().isEmpty()?R.string.near_empty:R.string.near_idle),16,TEAL);
        nearbyStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        statsText(info,tr(R.string.near_help),14,MUTED);
        if (local.enabled()) {
            if (local.pairing()) {
                action(tr(R.string.ui_cancel),false,()->{local.cancelPair();syncSettings();});
            } else {
                action(tr(R.string.near_add),true,()->{local.pair();syncSettings();});
                if (!local.peers().isEmpty())action(tr(R.string.near_now),false,local::now);
            }
        }
        if (!local.peers().isEmpty()) {
            LinearLayout list=statsCard(R.string.near_devices,R.drawable.ic_radio_recent);
            for (String id:local.peers()) {
                String model=local.devices.getString("name/"+id,"");
                String suffix=id.substring(0,8).toUpperCase(java.util.Locale.ROOT);
                String title=model.isEmpty()?tr(R.string.near_device,suffix):getString(R.string.stream_description,model,suffix);
                TextView entry=statsText(list,title,16,INK);
                nearbyTimes.put(id,statsText(list,"",14,MUTED));
                entry.setMinHeight(touchSize(48));
                entry.setCompoundDrawablePadding(dp(8));
                entry.setCompoundDrawablesRelative(null,null,tintedIcon(R.drawable.ic_catalog_next,TEAL,18),null);
                entry.setTextColor(TEAL);
                entry.setFocusable(true);
                entry.setGravity(android.view.Gravity.CENTER_VERTICAL);
                entry.setContentDescription(title+". "+tr(R.string.near_remove));
                entry.setOnClickListener(v -> dialog().setTitle(title).setMessage(tr(R.string.near_forget))
                        .setPositiveButton(tr(R.string.near_remove),(d,i)->{local.forget(id);syncSettings();})
                        .setNegativeButton(tr(R.string.ui_cancel),null).show());
            }
            refreshPeerTimes();
            statsText(list,tr(R.string.near_hint),13,MUTED);
        }
        LinearLayout card = statsCard(R.string.near_file,R.drawable.ic_download);
        statsText(card,tr(R.string.sync_help),15,INK);
        statsText(card,tr(R.string.sync_privacy),14,MUTED);
        action(tr(R.string.sync_open),false,() -> syncPicker(false));
        action(tr(R.string.sync_create),false,() -> syncPicker(true));
        long last = preferences.getLong("last_sync",0);
        if (last > 0) text(tr(R.string.sync_last,java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT,java.text.DateFormat.SHORT,AppLanguage.locale()).format(new java.util.Date(last))),14,false).setTextColor(MUTED);
        navigation();
    }

    private void syncPicker(boolean create) {
        if (syncing) return;
        if (playback.tracks!=null) {
            dialog().setTitle(tr(R.string.sync_devices)).setMessage(tr(R.string.sync_stop))
                    .setPositiveButton(tr(R.string.ui_close_player),(d,i) -> { closePlayer(); syncPicker(create); })
                    .setNegativeButton(tr(R.string.ui_cancel),null).show();
            return;
        }
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if (create) intent.putExtra(Intent.EXTRA_TITLE,"LibreTale-sync.json");
        try { startActivityForResult(intent,create ? ReaderSync.CREATE : ReaderSync.OPEN); }
        catch (android.content.ActivityNotFoundException error) { message(tr(R.string.sync_failed)); }
    }

    private void mergeDocument(android.net.Uri uri,boolean create) {
        if (syncing || playback.tracks!=null) { message(tr(R.string.sync_failed)); return; }
        try {
            ReaderSync job = new ReaderSync(((ReaderApplication)getApplication()).libraryStore(),preferences);
            String account = recordKey("playback");
            syncing = true;
            message(tr(R.string.sync_busy));
            worker.execute(() -> {
                try {
                    job.merge(getContentResolver(),uri,create);
                    handler.post(() -> {
                        syncing = false;
                        if (isDestroyed() || !account.equals(recordKey("playback")) || playback.tracks!=null) return;
                        job.apply();
                        preferences.edit().putLong("last_sync",System.currentTimeMillis()).apply();
                        if ("sync".equals(settingsPage)) {
                            syncSettings();
                            message(tr(R.string.sync_done,job.books(),job.stations()));
                        }
                    });
                } catch (Exception failure) {
                    handler.post(() -> {
                        syncing = false;
                        if (!isDestroyed() && "sync".equals(settingsPage)) message(tr(R.string.sync_failed));
                    });
                }
            });
        } catch (Exception failure) { message(tr(R.string.sync_failed)); }
    }

    private static long folderSize(File folder) {
        File[] files = folder.listFiles();
        long total=0;
        if (files!=null) for (File file:files) if(file.isFile()) total+=file.length();
        return total;
    }

    private void storageSettings() {
        screen(tr(R.string.storage_manager),"");
        settingsPage = "storage";
        LinearLayout card = statsCard(R.string.storage_used,R.drawable.ic_download);
        TextView saved=statsLine(card,tr(R.string.stats_books),"…");
        TextView audio=statsLine(card,tr(R.string.audio_cache),"…");
        TextView available=statsLine(card,tr(R.string.free_space),"…");
        File cache = new File(getCacheDir(),"playback");
        shelfWorker.execute(() -> {
            long bytes=0;
            File[] folders=getFilesDir().listFiles((parent,name) -> name.startsWith("audio-"));
            if (folders!=null) for(File folder:folders) {
                String key="downloadFacts/"+folder.getName().substring(6)+"/";
                long stamp=folder.lastModified();
                long savedSize=preferences.getLong(key+"diskBytes",-1);
                if(stamp>0 && stamp==preferences.getLong(key+"diskStamp",-1) && savedSize>=0) {
                    bytes+=savedSize;
                } else {
                    long measured=folderSize(folder);
                    bytes+=measured;
                    // Cache completed folders only. In-progress files can grow without a directory change.
                    if(stamp>0 && stamp==folder.lastModified() && stamp==preferences.getLong(key+"stamp",-1))
                        preferences.edit().putLong(key+"diskBytes",measured).putLong(key+"diskStamp",stamp).apply();
                }
            }
            String downloaded=storageSize(bytes), temp=storageSize(folderSize(cache)),
                    free=storageSize(getFilesDir().getUsableSpace());
            handler.post(() -> {
                saved.setText(downloaded);
                audio.setText(temp);
                available.setText(free);
            });
        });
        action(tr(R.string.clean_cache),false,() -> dialog().setTitle(tr(R.string.clean_cache))
                .setMessage(tr(R.string.clean_info)).setNegativeButton(tr(R.string.ui_cancel),null)
                .setPositiveButton(tr(R.string.clean_cache),(d,i) -> {
                    File keep = playback.playingFile;
                    shelfWorker.execute(() -> {
                        File[] files=cache.listFiles((folder,name)->name.endsWith(".audio"));
                        if (files!=null) for (File file:files) if (!file.equals(keep)) file.delete();
                        handler.post(() -> {
                            if (!isDestroyed() && "storage".equals(settingsPage)) storageSettings();
                        });
                    });
                }).show());
        action(tr(R.string.ui_open_downloaded_books),false,() -> shelf(1));
        settingSwitch(tr(R.string.auto_delete),"auto_delete_finished",false,() -> {});
        text(tr(R.string.auto_delete_info),14,false).setTextColor(MUTED);
        navigation();
    }

    // Move the existing controls as a group, preserving their listeners and reading order.
    private void groupSettings(int first) {
        LinearLayout group=new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(ReaderDesign.panel(palette,dp(18),dp(1),false));
        group.setPadding(dp(3),dp(3),dp(3),dp(3));
        ReaderDesign.lift(group,palette,dp(2),false);
        while (page.getChildCount()>first) {
            View item=page.getChildAt(first);
            page.removeViewAt(first);
            if (group.getChildCount()>0) {
                View divider=catalogDivider();
                LinearLayout.LayoutParams rule=new LinearLayout.LayoutParams(-1,Math.max(1,dp(1)));
                rule.setMarginStart(dp(42));
                rule.setMarginEnd(dp(12));
                group.addView(divider,rule);
            }
            if (item instanceof Button && ((Button)item).getCompoundDrawablesRelative()[2]!=null)
                item.setBackground(quietSurface());
            group.addView(item,-1,-2);
        }
        append(group,5);
    }

    private void settings() {
        selectedTab = 2;
        screen(tr(R.string.ui_settings), "");
        settingsGroup(R.string.settings_listening);
        int first=page.getChildCount();
        settingsEntry(R.string.ui_accounts,R.drawable.ic_account,this::accountsScreen);
        settingsEntry(R.string.ui_playback,R.drawable.ic_play,this::playbackSettings);
        settingsEntry(R.string.radio,R.drawable.ic_radio,() -> openRadio(true));
        groupSettings(first);
        settingsGroup(R.string.settings_app);
        first=page.getChildCount();
        settingsEntry(R.string.ui_appearance,R.drawable.ic_appearance,this::appearanceSettings);
        languageAction(this::settings);
        settingsEntry(R.string.storage_manager,R.drawable.ic_download,this::storageSettings);
        settingsEntry(R.string.sync_devices,R.drawable.ic_radio_refresh,this::syncSettings);
        groupSettings(first);
        settingsGroup(R.string.settings_info);
        first=page.getChildCount();
        settingsEntry(R.string.check_update,R.drawable.ic_download,this::checkUpdates);
        if (preferences.getInt("update_from",-1)==BuildConfig.VERSION_CODE && preferences.contains("update_uri")) {
            Button install=action(tr(R.string.apk_install)+" LibreTale "+preferences.getString("update_version",""),true,
                    () -> installUpdate(true));
            install.setCompoundDrawablePadding(dp(10));
            install.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_download,palette.onAccent,20),null,null,null);
        }
        settingsEntry(R.string.ui_statistics,R.drawable.ic_statistics,this::statistics);
        settingsEntry(R.string.ui_license_and_book_rights,R.drawable.ic_shelf_book,this::licenses);
        settingsEntry(R.string.about_app,R.drawable.ic_info,this::about);
        groupSettings(first);
        settingsFooter();
        navigation();
    }

    private void settingsFooter() {
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setGravity(Gravity.CENTER_HORIZONTAL);
        footer.setPadding(dp(8),dp(18),dp(8),dp(10));
        footer.setScreenReaderFocusable(true);

        LinearLayout ornament = row();
        for (int i = 0; i < 2; i++) {
            View rule = new View(this);
            rule.setBackgroundColor(palette.border);
            ornament.addView(rule,dp(44),Math.max(1,dp(1)));
            if (i == 0) {
                ImageView mark = new ImageView(this);
                mark.setImageDrawable(tintedIcon(R.drawable.ic_notification_reading,TEAL,24));
                mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                ornament.addView(mark,dp(48),dp(24));
            }
        }
        footer.addView(ornament,-2,-2);
        TextView name = styledText(tr(R.string.app_name) + " · " + appVersion(),15,false);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setGravity(Gravity.CENTER);
        name.setPadding(0,dp(6),0,dp(4));
        footer.addView(name,-1,-2);
        int year = java.time.Year.now().getValue();
        String years = year > 2026 ? "2026–" + year : "2026";
        TextView copyright = styledText(tr(R.string.about_copyright,years),14,false);
        copyright.setTextColor(INK);
        copyright.setContentDescription("© " + copyright.getText());
        int tint = android.graphics.Color.luminance(palette.paper) < 0.179f
                ? android.graphics.Color.WHITE : android.graphics.Color.BLACK;
        android.graphics.drawable.Drawable mark = tintedIcon(R.drawable.ic_copyright,tint,16);
        int side = Math.max(dp(16),Math.round(copyright.getTextSize()));
        mark.setBounds(0,0,side,side);
        copyright.setCompoundDrawableTintList(ColorStateList.valueOf(tint));
        copyright.setCompoundDrawablePadding(dp(4));
        copyright.setCompoundDrawablesRelative(mark,null,null,null);
        copyright.setGravity(Gravity.CENTER);
        footer.addView(copyright,-2,-2);
        append(footer,0);
    }

    private TextView article(LinearLayout card,String content) {
        TextView description=statsText(card,content,16,INK);
        description.setLineSpacing(dp(2),1.04f);
        return description;
    }

    private void articleLink(LinearLayout card,int label,int icon,Runnable action) {
        Button link=button(tr(label),false,action);
        link.setGravity(Gravity.START|Gravity.CENTER_VERTICAL);
        link.setCompoundDrawablePadding(dp(10));
        link.setCompoundDrawablesRelative(tintedIcon(icon,TEAL,20),null,
                tintedIcon(R.drawable.ic_catalog_next,TEAL,16),null);
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.topMargin=dp(7);
        card.addView(link,params);
    }

    private String distributionTerms() {
        return tr(R.string.ui_libretale_is_an_open_source_app_distributed_under)
                + tr(R.string.ui_gnu_general_public_license_version_3_gplv3_the);
    }

    private void about() {
        screen(tr(R.string.about_app), "");
        LinearLayout hero=statsCard(R.string.app_name,R.drawable.ic_notification_reading);
        hero.setBackground(ReaderDesign.panel(palette,dp(21),dp(1),true));
        ReaderDesign.lift(hero,palette,dp(4),true);
        TextView brand=(TextView)hero.getChildAt(0);
        brand.setText(tr(R.string.about_build,tr(R.string.app_name),appVersion()));
        brand.setTextSize(fontSize(21));
        article(hero,tr(R.string.about_description));
        articleLink(hero,R.string.check_update,R.drawable.ic_download,this::checkUpdates);
        LinearLayout links=statsCard(R.string.ui_libretale_license,R.drawable.ic_info);
        article(links,distributionTerms());
        articleLink(links,R.string.project_source,R.drawable.ic_shelf_library,
                () -> openDescriptionSource("https://github.com/AkhmetshinRustem/LibreTale"));
        articleLink(links,R.string.about_github,R.drawable.ic_author_books,
                () -> openDescriptionSource("https://github.com/AkhmetshinRustem?tab=repositories"));
        settingsFooter();
        navigation();
    }

    private void languageAction(Runnable redraw) {
        String[] codes = {"", "ru", "en"};
        String[] labels = {tr(R.string.language_system), tr(R.string.language_russian), tr(R.string.language_english)};
        String value = preferences.getString(AppLanguage.PREFERENCE, "");
        int selected = "ru".equals(value) ? 1 : "en".equals(value) ? 2 : 0;
        Button language = action(tr(R.string.app_language) + " · " + labels[selected], false, () -> dialog()
                .setTitle(tr(R.string.app_language))
                .setSingleChoiceItems(labels, selected, (popup, choice) -> {
                    popup.dismiss();
                    if (selected == choice) return;
                    preferences.edit().putString(AppLanguage.PREFERENCE, codes[choice]).apply();
                    playback.notifications.invalidate();
                    playback.refreshNotification();
                    redraw.run();
                })
                .setNegativeButton(tr(R.string.ui_cancel), null)
                .show());
        if (selectedTab == 2) language.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_radio_languages,TEAL,20),
                null,tintedIcon(R.drawable.ic_catalog_next,TEAL,18),null);
    }

    private void licenses() {
        screen(tr(R.string.ui_license_and_book_rights), "");
        LinearLayout app=statsCard(R.string.ui_libretale_license,R.drawable.ic_notification_reading);
        article(app,distributionTerms());
        articleLink(app,R.string.ui_read_gplv3,R.drawable.ic_meta_bytes,
                () -> licenseText(tr(R.string.ui_gplv3_license),"GPL-3.0.txt"));
        LinearLayout books=statsCard(R.string.ui_book_rights,R.drawable.ic_shelf_book);
        article(books,tr(R.string.ui_libretale_plays_audiobooks_available_through_the_connected_library)
                + tr(R.string.ui_applies_to_the_app_the_terms_of_use)
                + tr(R.string.ui_are_set_by_their_rights_holders_and_the)
                + tr(R.string.ui_for_offline_listening_does_not_grant_the_right));
        LinearLayout decoder=statsCard(R.string.ui_third_party_credits,R.drawable.ic_info);
        article(decoder,tr(R.string.ui_alexander_linkov_kvark128_created_the_lkf_project_libretale)
                + tr(R.string.ui_the_decoder_from_lkf_v0_1_0_to)
                + tr(R.string.ui_the_decoder_is_distributed_under_the_mit_license));
        articleLink(decoder,R.string.ui_read_the_lkf_decoder_mit_license,R.drawable.ic_meta_bytes,
                () -> licenseText(tr(R.string.ui_lkf_decoder_mit_license),"LKF-LICENSE.txt"));
        articleLink(decoder,R.string.ui_open_the_lkf_project,R.drawable.ic_radio_globe,
                () -> openDescriptionSource("https://github.com/kvark128/lkf"));
        LinearLayout directory=statsCard(R.string.radio_credit,R.drawable.ic_radio);
        Button browser=button("Radio Browser",false,() -> openDescriptionSource("https://www.radio-browser.info/"));
        browser.setCompoundDrawablesRelative(tintedIcon(R.drawable.ic_radio_globe,TEAL,20),null,
                tintedIcon(R.drawable.ic_catalog_next,TEAL,16),null);
        directory.addView(browser,-1,-2);
        navigation();
    }

    private void licenseParagraph(String value) {
        boolean heading=value.length()<115 && !value.contains("\n")
                && (value.matches("[0-9]+\\. .*") || value.equals(value.toUpperCase(java.util.Locale.ROOT))
                    || value.equals("Preamble") || value.equals("MIT License"));
        TextView line=text(value,heading?17:15,heading);
        line.setLineSpacing(dp(2),1.05f);
        line.setPaddingRelative(dp(6),dp(7),dp(6),dp(4));
        if(heading)line.setBackground(ReaderDesign.panel(palette,dp(10),dp(1),false));
    }

    private void licenseText(String title, String asset) {
        screen(title, "");
        action(tr(R.string.ui_back_to_license_and_book_rights), false, this::licenses);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(getAssets().open(asset), StandardCharsets.UTF_8))) {
            StringBuilder paragraph = new StringBuilder();
            for (String line; (line = reader.readLine()) != null; ) {
                if (!line.trim().isEmpty()) {
                    if (paragraph.length() > 0) paragraph.append('\n');
                    paragraph.append(line);
                } else if (paragraph.length() > 0) {
                    licenseParagraph(paragraph.toString().trim());
                    paragraph.setLength(0);
                }
            }
            if (paragraph.length() > 0) licenseParagraph(paragraph.toString().trim());
        } catch (IOException error) {
            text(tr(R.string.ui_could_not_open_the_license_text), 16, false);
        }
        navigation();
    }

    private void playbackSettings() {
        screen(tr(R.string.ui_playback), "");
        settingsPage = "playback";
        action(tr(R.string.ui_default_speed) + speedLabel(preferences.getFloat("default_speed", 1)), false,
                () -> chooseSpeed(tr(R.string.ui_default_speed_2), preferences.getFloat("default_speed", 1), value -> {
                    preferences.edit().putFloat("default_speed", value).apply();
                    playbackSettings();
                }));
        settingSwitch(tr(R.string.audio_level),"level_audio",false,playback::audioOptionsChanged);
        settingSwitch(tr(R.string.skip_quiet),"skip_quiet",false,playback::audioOptionsChanged);
        text(tr(R.string.audio_help),14,false).setTextColor(MUTED);
        settingSwitch(tr(R.string.smart_rewind), "smart_rewind", true, () -> {});
        settingSwitch(tr(R.string.ui_pause_during_calls), "pause_on_call", true, () -> {});
        settingSwitch(tr(R.string.ui_background_playback), "background", true, () -> {
            if (!preferences.getBoolean("background", true)) playback.disableBackground();
            else if (playback.prepared && playback.player.isPlaying()) playback.showPlaybackNotification();
        });
        settingSwitch(tr(R.string.ui_book_notification), PlaybackNotifications.PREFERENCE, true, () -> {
            if (preferences.getBoolean(PlaybackNotifications.PREFERENCE, true)) {
                playback.notifications.restoreVisibility();
                requestNotificationPermission(true);
            }
            playback.refreshNotification();
        });
        settingSwitch(tr(R.string.ui_automatically_open_the_next_track), "auto_next", true, () -> {});
        settingSwitch(tr(R.string.ui_play_when_a_book_is_opened), "auto_play", true, () -> {});
        settingSwitch(tr(R.string.ui_keep_the_player_screen_on), "keep_player_awake", false, () -> {});
        settingsGroup(R.string.settings_controls);
        int back = preferences.getInt("jump_back", 15);
        int forward = preferences.getInt("jump_forward", 30);
        action(tr(R.string.ui_skip_back) + back + tr(R.string.ui_sec), false, () -> jumpSetting("jump_back", back));
        action(tr(R.string.ui_skip_forward) + forward + tr(R.string.ui_sec), false, () -> jumpSetting("jump_forward", forward));
        action(playback.sleepDeadline == 0 ? tr(R.string.ui_sleep_timer) : tr(R.string.ui_sleep_timer_on), false, this::sleepTimer);
        navigation();
    }

    private void appearanceSettings() {
        screen(tr(R.string.ui_appearance), "");
        settingsPage = "appearance";
        action(tr(R.string.ui_app_icon) + LauncherIcon.current(this).label(), false, this::launcherIconSettings);
        int theme = themeIndex();
        action(tr(R.string.ui_theme) + ReaderTheme.name(theme), false, () -> chooseTheme(theme));
        settingSwitch(tr(R.string.ui_high_contrast), "high_contrast", false, this::appearanceSettings);
        scaleSetting(tr(R.string.ui_font_size), "font_scale", FONT_SCALE_MIN, FONT_SCALE_MAX);
        scaleSetting(tr(R.string.ui_interface_scale), "interface_scale", INTERFACE_SCALE_MIN, INTERFACE_SCALE_MAX);
        action(tr(R.string.ui_reset_font_size_and_scale), false, () -> {
            preferences.edit().remove("font_scale").remove("interface_scale").apply();
            appearanceSettings();
        });
        settingSwitch(tr(R.string.soft_motion),"soft_motion",true,() -> {});
        settingSwitch(tr(R.string.ui_bold_text), "bold_text", false, this::appearanceSettings);
        settingSwitch(tr(R.string.ui_show_logos_ratings_and_reviews), "logos_reviews", true, () -> {});
        text(tr(R.string.ui_reviews_are_loaded_from_the_logos_website_using), 13, false).setTextColor(MUTED);
        navigation();
    }

    private void chooseTheme(int selected) {
        int[] order = ReaderTheme.displayOrder();
        String[] names = new String[order.length];
        int checked = 0;
        for (int i = 0; i < order.length; i++) {
            names[i] = ReaderTheme.name(order[i]);
            if (order[i] == selected) checked = i;
        }
        android.widget.ArrayAdapter<String> options = new android.widget.ArrayAdapter<String>(
                this, android.R.layout.simple_list_item_single_choice, names) {
            @Override public View getView(int position, View reusable, android.view.ViewGroup parent) {
                android.widget.CheckedTextView item = (android.widget.CheckedTextView) super.getView(position, reusable, parent);
                ReaderTheme preview = new ReaderTheme(order[position], palette.contrast);
                GradientDrawable swatch = pageBackground(preview, 6);
                swatch.setStroke(Math.max(1, dp(2)), preview.accent);
                swatch.setBounds(0, 0, dp(34), dp(28));
                item.setTextColor(INK);
                item.setCheckMarkTintList(ColorStateList.valueOf(TEAL));
                item.setCompoundDrawablesRelative(swatch, null, null, null);
                item.setCompoundDrawablePadding(dp(10));
                item.setTextSize(fontSize(15));
                item.setMinimumHeight(touchSize(50));
                return item;
            }
        };
        dialog().setTitle(tr(R.string.ui_color_theme))
                .setSingleChoiceItems(options, checked, (popup, choice) -> {
                    preferences.edit().putInt("theme", ReaderTheme.toStoredSelection(order[choice])).apply();
                    popup.dismiss();
                    appearanceSettings();
                }).setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private void launcherIconSettings() {
        screen(tr(R.string.ui_app_icon_2), "");
        LauncherIcon current = LauncherIcon.current(this);
        android.widget.RadioGroup choices = new android.widget.RadioGroup(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        for (LauncherIcon icon : LauncherIcon.values()) {
            android.widget.RadioButton option = new android.widget.RadioButton(this);
            option.setId(View.generateViewId());
            option.setTag(icon);
            option.setText(icon.label());
            option.setTextSize(fontSize(16));
            option.setTextColor(INK);
            option.setButtonTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, new int[0]}, new int[]{TEAL, MUTED}));
            option.setMinHeight(touchSize(56));
            android.graphics.drawable.Drawable preview = getDrawable(icon.image).mutate();
            preview.setBounds(0, 0, dp(44), dp(44));
            option.setCompoundDrawablesRelative(preview, null, null, null);
            option.setCompoundDrawablePadding(dp(12));
            choices.addView(option, new android.widget.RadioGroup.LayoutParams(-1, -2));
            if (icon == current) choices.check(option.getId());
        }
        append(choices, 8);
        action(tr(R.string.ui_apply_icon), true, () -> {
            View checked = choices.findViewById(choices.getCheckedRadioButtonId());
            if (checked == null) return;
            LauncherIcon selected = (LauncherIcon) checked.getTag();
            try {
                if (selected != current) {
                    selected.apply(this);
                    playback.notifications.invalidate();
                    playback.refreshNotification();
                }
                appearanceSettings();
            } catch (IllegalArgumentException | SecurityException error) {
                message(tr(R.string.ui_could_not_change_the_app_icon));
            }
        });
        action(tr(R.string.ui_back_to_appearance), false, this::appearanceSettings);
        navigation();
    }

    private int scalePercent(String key, int minimum, int maximum) {
        int percent = Math.round(preferences.getFloat(key, 1f) * 20) * 5;
        return Math.min(maximum, Math.max(minimum, percent));
    }

    private void scaleSetting(String title, String key, int minimum, int maximum) {
        int current = scalePercent(key, minimum, maximum);
        String[] sizes = new String[(maximum - minimum) / 5 + 1];
        for (int i = 0; i < sizes.length; i++) sizes[i] = (minimum + i * 5) + "%";
        action(title + " · " + current + "%", false, () -> dialog().setTitle(title)
                .setSingleChoiceItems(sizes, (current - minimum) / 5, (popup, choice) -> {
                    preferences.edit().putFloat(key, (minimum + choice * 5) / 100f).apply();
                    popup.dismiss();
                    appearanceSettings();
                }).setNegativeButton(tr(R.string.ui_close), null).show());
    }

    private String appVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (android.content.pm.PackageManager.NameNotFoundException error) { return ""; }
    }

    private void jumpSetting(String key, int current) {
        int[] seconds = {5, 10, 15, 20, 30, 45, 60};
        String[] labels = new String[seconds.length];
        int selected = -1;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = seconds[i] + tr(R.string.ui_sec);
            if (seconds[i] == current) selected = i;
        }
        dialog().setTitle(tr(R.string.ui_skip_interval)).setSingleChoiceItems(labels, selected, (popup, choice) -> {
            preferences.edit().putInt(key, seconds[choice]).apply();
            popup.dismiss();
            playbackSettings();
        }).setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private void sleepTimer() {
        int[] minutes = {0, 10, 15, 30, 45, 60, 90};
        String[] labels = {tr(R.string.ui_off), tr(R.string.ui_10_minutes), tr(R.string.ui_15_minutes), tr(R.string.ui_30_minutes), tr(R.string.ui_45_minutes), tr(R.string.ui_60_minutes), tr(R.string.ui_90_minutes)};
        dialog().setTitle(tr(R.string.ui_sleep_timer)).setItems(labels, (popup, choice) -> {
            playback.sleepDeadline = choice == 0 ? 0 : android.os.SystemClock.elapsedRealtime() + minutes[choice] * 60000L;
            playback.applyVolume();
            if (showingPlayer) message(choice == 0 ? tr(R.string.ui_sleep_timer_turned_off) : tr(R.string.ui_pause_in) + labels[choice] + ".");
            else playbackSettings();
        }).show();
    }

    private void settingSwitch(String title, String key, boolean fallback, Runnable changed) {
        Switch control = new Switch(this);
        control.setText(title);
        control.setSingleLine(false);
        control.setTextColor(INK);
        control.setTextSize(fontSize(15));
        control.setBackground(buttonSurface(false,10,palette.contrast ? palette.border : 0));
        control.setPaddingRelative(dp(12),dp(8),dp(12),dp(8));
        control.setSwitchPadding(dp(12));
        if (preferences.getBoolean("bold_text",false)) control.setTypeface(Typeface.DEFAULT_BOLD);
        int[][] states = {{android.R.attr.state_checked},{}};
        control.setThumbTintList(new ColorStateList(states,new int[]{TEAL,MUTED}));
        control.setTrackTintList(new ColorStateList(states,new int[]{ReaderTheme.mix(palette.surface,TEAL,40),palette.border}));
        control.setMinHeight(touchSize(48));
        control.setChecked(preferences.getBoolean(key, fallback));
        control.setOnCheckedChangeListener((view, checked) -> {
            preferences.edit().putBoolean(key, checked).apply();
            changed.run();
        });
        append(control, 6);
    }

    private void calendarReport(boolean annual, java.time.LocalDate month) {
        MediaUsage.flush();
        ListeningHistory.Snapshot books = playback.listeningStatistics(recordKey("playback"));
        MediaUsage.Snapshot usage = new MediaUsage.Snapshot(((ReaderApplication)getApplication()).libraryStore().metrics(),books.today);
        java.time.LocalDate start = annual ? month.withDayOfYear(1) : month.withDayOfMonth(1);
        java.time.LocalDate next = annual ? start.plusYears(1) : start.plusMonths(1);
        java.time.LocalDate end = next.isAfter(books.today) ? books.today : next.minusDays(1);
        int days = (int)(end.toEpochDay()-start.toEpochDay()+1);
        long bookTime=0, radioTime=0, peak=0;
        int active=0;
        java.time.LocalDate best=start;
        long[] buckets = new long[annual?12:days];
        for(java.time.LocalDate date=start; !date.isAfter(end); date=date.plusDays(1)) {
            long b=books.forDay(date), r=usage.sum(MediaUsage.TIME,date,1);
            bookTime+=b;
            radioTime+=r;
            if(b+r>0) active++;
            if(b+r>peak) { peak=b+r; best=date; }
            buckets[annual ? date.getMonthValue()-1 : date.getDayOfMonth()-1]+=b+r;
        }
        String title = start.format(java.time.format.DateTimeFormatter.ofPattern(annual ? "uuuu" : "LLLL uuuu",AppLanguage.locale()));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18),dp(6),dp(18),dp(10));
        LinearLayout period=row();
        Button earlier=button(tr(R.string.stats_earlier),false,() -> {});
        Button later=button(tr(R.string.stats_later),false,() -> {});
        earlier.setGravity(Gravity.CENTER);
        later.setGravity(Gravity.CENTER);
        later.setEnabled(!next.isAfter(books.today));
        period.addView(earlier,new LinearLayout.LayoutParams(0,-2,1));
        period.addView(later,new LinearLayout.LayoutParams(0,-2,1));
        body.addView(period,-1,-2);
        statsText(body,shortTime(bookTime+radioTime),24,TEAL);
        statsLine(body,tr(R.string.stats_books),shortTime(bookTime));
        statsLine(body,tr(R.string.radio),shortTime(radioTime));
        statsLine(body,tr(R.string.active_count),active+" / "+days);
        statsLine(body,tr(R.string.stats_daily),shortTime((bookTime+radioTime)/Math.max(1,days)));
        if(peak>0) {
            statsLine(body,tr(R.string.ui_daily_record)+best.format(java.time.format.DateTimeFormatter.ofPattern("d MMM",AppLanguage.locale())),shortTime(peak));
            long max=1;
            for(long v:buckets)max=Math.max(max,v);
            for(int i=0;i<buckets.length;i++){
                if(buckets[i]==0)continue;
                java.time.LocalDate date=annual?start.plusMonths(i):start.plusDays(i);
                statsLine(body,date.format(java.time.format.DateTimeFormatter.ofPattern(annual?"LLLL":"EEE, d MMM",AppLanguage.locale())),shortTime(buckets[i]));
                statsBar(body).setProgress(Math.max(1,(int)(1000d*buckets[i]/max)));
            }
        } else statsText(body,tr(R.string.no_period),14,MUTED);
        ScrollView scroll=new ScrollView(this);
        scroll.addView(body);
        AlertDialog window=dialog().setTitle(title).setView(scroll).setNegativeButton(tr(R.string.ui_close),null).show();
        earlier.setOnClickListener(v->{window.dismiss(); calendarReport(annual,start.minusDays(1));});
        later.setOnClickListener(v->{window.dismiss(); calendarReport(annual,next);});
    }

    private int statsPeriod = 7;
    private Runnable statsRefresh;
    private long nextStatsRefresh;

    private LinearLayout statsCard(int title,int art) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14),dp(13),dp(14),dp(14));
        card.setBackground(ReaderDesign.panel(palette,dp(18),dp(1),false));
        ReaderDesign.lift(card,palette,dp(2),false);
        TextView header = styledText(tr(title),17,true);
        ReaderDesign.heading(header,palette,dp(1));
        header.setPadding(0,0,0,dp(7));
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setCompoundDrawablePadding(dp(9));
        header.setCompoundDrawablesRelative(tintedIcon(art,TEAL,21),null,null,null);
        card.addView(header,-1,-2);
        append(card,10);
        return card;
    }

    private TextView statsText(LinearLayout parent,String value,int size,int color) {
        TextView text = styledText(value,size,false);
        text.setTextColor(color);
        text.setPadding(0,dp(4),0,dp(3));
        parent.addView(text,-1,-2);
        return text;
    }

    private TextView statsLine(LinearLayout parent,String title,String value) {
        // Re-evaluate when the value arrives, or the window or font size changes.
        LinearLayout line = metricRow();
        line.setPadding(0,dp(6),0,dp(6));
        TextView name = styledText(title,15,false);
        name.setTextColor(MUTED);
        name.setPaddingRelative(0,0,dp(8),0);
        line.addView(name,new LinearLayout.LayoutParams(0,-2,1));
        TextView number = styledText(value,15,false);
        number.setGravity(Gravity.END);
        number.setTypeface(Typeface.DEFAULT_BOLD);
        number.setFontFeatureSettings("'tnum'");
        line.addView(number,-2,-2);
        line.setScreenReaderFocusable(true);
        parent.addView(line,-1,-2);
        return number;
    }

    private LinearLayout metricRow() {
        LinearLayout line = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec,int heightSpec) {
                int width=View.MeasureSpec.getSize(widthSpec);
                TextView titleView=(TextView)getChildAt(0), amount=(TextView)getChildAt(1);
                float left=android.text.Layout.getDesiredWidth(titleView.getText(),titleView.getPaint());
                float right=android.text.Layout.getDesiredWidth(amount.getText(),amount.getPaint());
                boolean stack=width>0 && left+right+dp(12)>width;
                if (stack != (getOrientation()==VERTICAL)) {
                    setOrientation(stack?VERTICAL:HORIZONTAL);
                    LinearLayout.LayoutParams lp=(LinearLayout.LayoutParams)titleView.getLayoutParams();
                    lp.width=stack?-1:0;
                    lp.weight=stack?0:1;
                    titleView.setPaddingRelative(0,0,stack?0:dp(8),stack?dp(3):0);
                    amount.setGravity(stack?Gravity.START:Gravity.END);
                }
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        line.setBaselineAligned(false);
        line.setGravity(Gravity.CENTER_VERTICAL);
        return line;
    }

    private String shortTime(long duration) {
        long seconds = duration / 1000;
        if (seconds < 60) return tr(R.string.stats_seconds,seconds);
        long minutes = seconds / 60;
        return minutes < 60 ? tr(R.string.stats_minutes,minutes)
                : tr(R.string.stats_hours,minutes / 60,minutes % 60);
    }

    private android.widget.ProgressBar statsBar(LinearLayout parent) {
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        ReaderDesign.progress(bar,palette,dp(6));
        bar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        parent.addView(bar,-1,dp(9));
        return bar;
    }

    private void statistics() {
        screen(tr(R.string.ui_statistics), "");
        settingsPage = "statistics";
        MediaUsage.flush();
        ListeningHistory.Snapshot stats = playback.listeningStatistics(recordKey("playback"));
        LibraryStore store = ((ReaderApplication)getApplication()).libraryStore();
        MediaUsage.Snapshot usage = new MediaUsage.Snapshot(store.metrics(),stats.today);
        int[] periods = {1,7,30,0};
        int[] labels = {R.string.ui_today,R.string.stats_seven,R.string.stats_month,R.string.ui_all_time};
        int[] descriptions = {R.string.ui_today,R.string.ui_last_7_days_including_today,
                R.string.ui_last_30_days_including_today,R.string.ui_all_time};
        Button[] tabs = new Button[periods.length];
        LinearLayout selector = row();
        selector.setBaselineAligned(false);
        selector.setBackground(ReaderDesign.panel(palette,dp(17),dp(1),false));
        selector.setPadding(dp(3),dp(3),dp(3),dp(3));
        boolean narrow = getResources().getConfiguration().screenWidthDp < 350 * textScale *
                getResources().getConfiguration().fontScale;
        if (narrow) selector.setOrientation(LinearLayout.VERTICAL);
        append(selector,10);
        LinearLayout line = selector;
        for (int i=0;i<periods.length;i++) {
            int days = periods[i];
            if (narrow && i%2==0) {
                line = row();
                line.setBaselineAligned(false);
                selector.addView(line,-1,-2);
            }
            Button tab = button(tr(labels[i]),false,() -> {
                statsPeriod = days;
                if (statsRefresh != null) statsRefresh.run();
            });
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(fontSize(14));
            tab.setPadding(dp(2),dp(4),dp(2),dp(4));
            tab.setContentDescription(tr(descriptions[i]));
            line.addView(tab,new LinearLayout.LayoutParams(0,-1,1));
            tabs[i] = tab;
        }
        LinearLayout overview = statsCard(R.string.ui_listening_on_this_device,R.drawable.ic_notification_reading);
        GradientDrawable lead=ReaderDesign.panel(palette,dp(19),dp(1),false);
        lead.setColors(new int[]{palette.highlight(),CARD});
        overview.setBackground(lead);
        TextView total = statsText(overview,"",29,TEAL);
        total.setTypeface(Typeface.DEFAULT_BOLD);
        TextView comparison = statsText(overview,"",14,MUTED);
        TextView books = statsLine(overview,tr(R.string.stats_books),"");
        TextView radio = statsLine(overview,tr(R.string.radio),"");
        TextView averageDay = statsLine(overview,tr(R.string.stats_daily),"");
        statsText(overview,tr(R.string.ui_includes_listening_time_from_all_accounts),13,MUTED);

        LinearLayout traffic = statsCard(R.string.stats_data,R.drawable.ic_download);
        TextView bytes = statsText(traffic,"",24,TEAL);
        bytes.setTypeface(Typeface.DEFAULT_BOLD);
        android.widget.ProgressBar share = statsBar(traffic);
        TextView bookBytes = statsLine(traffic,tr(R.string.stats_book_data),"");
        bookBytes.setTextColor(TEAL);
        TextView radioBytes = statsLine(traffic,tr(R.string.stats_radio_data),"");
        TextView wifi=statsLine(traffic,"Wi-Fi","");
        TextView mobile=statsLine(traffic,tr(R.string.cell_data),"");
        TextView other=statsLine(traffic,tr(R.string.other_data),"");
        String since = usage.since.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy",AppLanguage.locale()));
        statsText(traffic,tr(R.string.stats_since,since),13,MUTED);
        Button details = button(tr(R.string.stats_explain),false,() -> dialog()
                .setTitle(tr(R.string.stats_explain)).setMessage(tr(R.string.stats_method))
                .setPositiveButton(tr(R.string.ui_close),null).show());
        details.setTextColor(TEAL);
        details.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        details.setPadding(0,dp(4),0,dp(4));
        details.setBackground(quietSurface());
        traffic.addView(details,-1,-2);

        Runnable refresh = () -> {
            nextStatsRefresh = android.os.SystemClock.elapsedRealtime() + 15000;
            MediaUsage.flush();
            ListeningHistory.Snapshot current = playback.listeningStatistics(recordKey("playback"));
            MediaUsage.Snapshot now = new MediaUsage.Snapshot(store.metrics(),current.today);
            int days = statsPeriod;
            for (int i=0;i<periods.length;i++) {
                boolean active = periods[i] == days;
                if (tabs[i].isSelected() == active && tabs[i].getTag() != null) continue;
                tabs[i].setTag(Boolean.TRUE);
                tabs[i].setSelected(active);
                tabs[i].setTextColor(active ? palette.onAccent : INK);
                tabs[i].setBackground(active?surface(TEAL):quietSurface());
            }
            long bookTime = days == 0 ? current.total : current.lastDays(days);
            long radioTime = now.sum(MediaUsage.TIME,current.today,days);
            long sum = bookTime + radioTime;
            total.setText(shortTime(sum));
            total.setContentDescription(tr(R.string.ui_total_listening_time) + spokenTime(sum));
            books.setText(shortTime(bookTime));
            radio.setText(shortTime(radioTime));
            averageDay.setText(days == 0 ? "" : shortTime(sum/days));
            ((View)averageDay.getParent()).setVisibility(days > 1 ? View.VISIBLE : View.GONE);
            long previous = days == 0 ? 0 : current.lastDays(days*2)-bookTime
                    + now.sum(MediaUsage.TIME,current.today.minusDays(days),days);
            String change = "";
            if (days > 0 && previous > 0) {
                change = tr(R.string.stats_previous,shortTime(previous),
                        java.text.NumberFormat.getPercentInstance(AppLanguage.locale()).format((sum-previous)/(double)previous));
            } else if (days == 0 && current.total > current.days.values().stream().mapToLong(Long::longValue).sum())
                change = tr(R.string.ui_the_total_includes_older_activity_saved_only_as);
            comparison.setText(change);
            comparison.setVisibility(change.isEmpty() ? View.GONE : View.VISIBLE);
            long b = now.sum(MediaUsage.BOOK,current.today,days);
            long r = now.sum(MediaUsage.BYTES,current.today,days);
            boolean supported = MediaUsage.received() >= 0;
            bytes.setText(supported ? tr(R.string.stats_approx,storageSize(b+r)) : storageSize(b));
            share.setVisibility(b+r > 0 && supported ? View.VISIBLE : View.GONE);
            share.setProgress((int)Math.round(1000.0*b/Math.max(1,b+r)));
            String size = storageSize(b);
            if (supported && b+r > 0) {
                String percent = java.text.NumberFormat.getPercentInstance(AppLanguage.locale()).format(b/(double)(b+r));
                size = tr(R.string.stats_share,size,percent);
            }
            bookBytes.setText(size);
            long w=now.sum(MediaUsage.WIFI,current.today,days)+now.sum(MediaUsage.RADIO_WIFI,current.today,days);
            long m=now.sum(MediaUsage.CELL,current.today,days)+now.sum(MediaUsage.RADIO_CELL,current.today,days);
            wifi.setText(storageSize(w));
            mobile.setText(storageSize(m));
            long unassigned=Math.max(0,b+r-w-m);
            other.setText(storageSize(unassigned));
            ((View)other.getParent()).setVisibility(unassigned>0 ? View.VISIBLE : View.GONE);
            radioBytes.setText(supported ? tr(R.string.stats_approx,storageSize(r)) : tr(R.string.stats_unknown));
        };
        statsRefresh = refresh;
        refresh.run();

        action(tr(R.string.month_report),false,() -> calendarReport(false,java.time.LocalDate.now()));
        action(tr(R.string.year_report),false,() -> calendarReport(true,java.time.LocalDate.now()));
        LinearLayout week = statsCard(R.string.ui_daily_listening_time,R.drawable.ic_statistics);
        statsText(week,tr(R.string.stats_week_books),14,MUTED);
        if (stats.activeDays(7) == 0 && usage.sum(MediaUsage.TIME,stats.today,7) == 0)
            statsText(week,tr(R.string.ui_no_listening_activity_in_the_last_7_days),15,MUTED);
        else showListeningWeek(week,stats,usage);

        LinearLayout habits = statsCard(R.string.ui_listening_habits,R.drawable.ic_radio_recent);
        statsLine(habits,tr(R.string.ui_days_listened_in_the_last_30_days),
                stats.activeDays(30) + tr(R.string.ui_out_of_30));
        statsLine(habits,tr(R.string.ui_current_streak),listeningDays(stats.streak)+tr(R.string.ui_in_a_row));
        statsLine(habits,tr(R.string.ui_longest_streak),listeningDays(stats.bestStreak));
        if (stats.busiestDay != null) {
            java.time.format.DateTimeFormatter date = java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy",AppLanguage.locale());
            statsLine(habits,tr(R.string.ui_daily_record)+stats.busiestDay.format(date),shortTime(stats.forDay(stats.busiestDay)));
        }
        statsText(habits,tr(R.string.ui_listening_today_or_yesterday_keeps_the_streak_active),13,MUTED);
        settingsGroup(R.string.ui_all_time);
        listeningRanking(R.string.ui_books_by_listening_time,R.drawable.ic_shelf_book,stats.books,
                R.string.ui_no_listening_time_has_been_recorded_for_individual);
        listeningRanking(R.string.stats_favorite_stations,R.drawable.ic_radio,usage.stations,R.string.stats_no_radio);
        settingsGroup(R.string.ui_current_account);
        LinearLayout shelf = statsCard(R.string.ui_books_in_this_account,R.drawable.ic_shelf_library);
        JSONArray saved = records("downloads");
        java.util.Set<String> added = bookIds(records("added"));
        java.util.Set<String> removed = bookIds(records("removed"));
        TextView addedCount = statsText(shelf,tr(R.string.ui_added_on_this_device)+added.size(),15,INK);
        statsText(shelf,tr(R.string.ui_saved_for_offline_listening)+saved.length(),15,INK);
        TextView storage = statsText(shelf,tr(R.string.ui_downloaded_books_calculating_size),15,TEAL);
        loadShelfStatistics(saved,added,removed,addedCount,storage);
        statsText(shelf,tr(R.string.ui_books_in_opening_history)+records("recent").length(),15,INK);
        if (stats.averageSpeed > 0) {
            java.text.NumberFormat format = java.text.NumberFormat.getNumberInstance(AppLanguage.locale());
            format.setMaximumFractionDigits(2);
            String speed = format.format(stats.averageSpeed);
            TextView average = statsLine(shelf,tr(R.string.ui_average_playback_speed),speed + "×");
            average.setContentDescription(tr(R.string.ui_average_playback_speed_2)+speed+tr(R.string.ui_of_normal_speed));
            statsText(shelf,tr(R.string.ui_weighted_by_the_time_you_listened_at_each),13,MUTED);
        } else statsText(shelf,tr(R.string.ui_no_playback_speed_data_yet),14,MUTED);
        listeningRanking(R.string.ui_authors_by_listening_time,R.drawable.ic_account,stats.authors,
                R.string.ui_no_listening_data_for_books_with_a_listed);
        listeningRanking(R.string.ui_narrators_by_listening_time,R.drawable.ic_mic,stats.narrators,
                R.string.ui_no_listening_data_for_books_with_a_listed_2);
        navigation();
    }

    private void loadShelfStatistics(JSONArray saved, java.util.Set<String> added, java.util.Set<String> removed,
                                     TextView addedCount, TextView storage) {
        Daisy client = onlineLibrary() ? library : null;
        LinearLayout current = root;
        visibleBookList = shelfWorker.submit(() -> {
            long bytes = 0;
            for (int i = 0; i < saved.length(); i++) {
                if (Thread.currentThread().isInterrupted()) return;
                JSONObject book = saved.optJSONObject(i);
                if (book != null) {
                    String cache="downloadFacts/"+book.optString("directory")+"/";
                    File dir=new File(getFilesDir(),"audio-"+book.optString("directory"));
                    long stamp=dir.lastModified();
                    long stored=preferences.getLong(cache+"bytes",0);
                    if(stamp>0 && stored>0 && preferences.getLong(cache+"stamp",-1)==stamp)bytes+=stored;
                    else {
                        DownloadFiles files=downloadedFiles(book);
                        bytes+=files.bytes;
                        if(files.complete && stamp>0 && stamp==dir.lastModified())
                            preferences.edit().putLong(cache+"stamp",stamp).putLong(cache+"bytes",files.bytes).apply();
                    }
                }
            }
            String size = storageSize(bytes);
            handler.post(() -> {
                if (root == current && !isDestroyed()) storage.setText(tr(R.string.statistics_download_size, size));
            });
            if (client == null || Thread.currentThread().isInterrupted()) return;
            try {
                for (BookEntry book : client.allBooks("issued")) {
                    if (!removed.contains(book.id)) added.add(book.id);
                }
                int count = added.size();
                handler.post(() -> {
                    if (root == current && !isDestroyed()) {
                        addedCount.setText(tr(R.string.statistics_added_count, count));
                    }
                });
            } catch (Exception ignored) {
                // Keep the count explicitly labelled as local if the library cannot be reached.
            }
        });
    }

    private void listeningRanking(int title,int art,List<ListeningHistory.RankedItem> items,int empty) {
        LinearLayout card = statsCard(title,art);
        if (items.isEmpty()) statsText(card,tr(empty),14,MUTED);
        for (int i=0;i<Math.min(5,items.size());i++) {
            ListeningHistory.RankedItem item = items.get(i);
            TextView value = statsLine(card,(i+1) + ". " + item.label,shortTime(item.millis));
            value.setContentDescription(spokenTime(item.millis));
            if (i == 0) value.setTextColor(TEAL);
            statsBar(card).setProgress(Math.max(1,(int)(1000.0*item.millis/items.get(0).millis)));
        }
    }

    private String listeningDays(int days) {
        return android.icu.text.MeasureFormat.getInstance(AppLanguage.locale(), android.icu.text.MeasureFormat.FormatWidth.WIDE)
                .formatMeasures(new android.icu.util.Measure(days, android.icu.util.MeasureUnit.DAY));
    }

    private void showListeningWeek(LinearLayout card,ListeningHistory.Snapshot stats,MediaUsage.Snapshot usage) {
        long peak = 1;
        long[] times = new long[7];
        for (int i=0;i<7;i++) {
            java.time.LocalDate date = stats.today.minusDays(i);
            times[i] = stats.forDay(date) + usage.sum(MediaUsage.TIME,date,1);
            peak = Math.max(peak,times[i]);
        }
        Locale locale = AppLanguage.locale();
        java.time.format.DateTimeFormatter day = java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM",locale);
        java.time.format.DateTimeFormatter full = java.time.format.DateTimeFormatter.ofPattern("EEEE, d MMMM",locale);
        for (int i=6;i>=0;i--) {
            java.time.LocalDate date = stats.today.minusDays(i);
            LinearLayout line = row();
            line.setBaselineAligned(false);
            line.setPadding(0,dp(6),0,dp(6));
            TextView label = styledText(i == 0 ? tr(R.string.ui_today) : date.format(day),14,false);
            label.setTextColor(i == 0 ? TEAL : MUTED);
            line.addView(label,new LinearLayout.LayoutParams(0,-2,1.1f));
            LinearLayout track = new LinearLayout(this);
            track.setGravity(Gravity.CENTER_VERTICAL);
            track.setPaddingRelative(dp(6),0,dp(6),0);
            line.addView(track,new LinearLayout.LayoutParams(0,-2,1.6f));
            statsBar(track).setProgress(times[i]==0 ? 0 : Math.max(1,(int)(1000.0*times[i]/peak)));
            TextView value = styledText(shortTime(times[i]),14,false);
            value.setGravity(Gravity.END);
            if (i==0) value.setTypeface(Typeface.DEFAULT_BOLD);
            line.addView(value,new LinearLayout.LayoutParams(0,-2,1));
            line.setContentDescription((i==0 ? tr(R.string.ui_today_2) : "") + date.format(full) + ". " + spokenTime(times[i]));
            line.setScreenReaderFocusable(true);
            card.addView(line,-1,-2);
        }
    }

    private void forgetLogin() {
        String shelf = recordKey("downloads");
        loginAttempt++;
        ((ReaderApplication)getApplication()).useLibrary(null);
        savedLogin.forget();
        loginFailure="";
        generation++;
        busy = false;
        closePlayer();
        Daisy client = library;
        library = null;
        resetBookDetails();
        if (client != null && !downloads.hasJobs(shelf)) worker.execute(() -> {
            try { client.logout(); } catch (Exception ignored) { }
        });
        if (savedLogin.accounts().isEmpty()) loginScreen();
        else accountsScreen();
    }

    private enum CatalogSection { ALPHABETICAL, GENRES, OTHER }

    private void menu(String question, String response, String heading) {
        menu(question, response, heading, CatalogSection.OTHER);
    }

    private void menu(String question, String response, String heading, CatalogSection section) {
        Daisy client = library;
        request(tr(R.string.ui_loading_section), () -> client.questions(question, response),
                document -> showMenu(document, question, heading, section));
    }

    private void showMenu(Document document, String question, String heading, CatalogSection section) {
            Daisy client = library;
            Element reference = Daisy.first(document, "contentListRef");
            String listId = Daisy.value(reference);
            if (!listId.isEmpty()) {
                if (tr(R.string.ui_search_2).equals(heading)) searchResults(listId);
                else if (section != CatalogSection.OTHER) {
                    screen(heading, "");
                    showBookList(listId, true, new ArrayList<>());
                } else list(listId, 0, heading, true);
                return;
            }
            screen(heading, "");
            Element questions = Daisy.first(document, "questions");
            for (Element choiceQuestion : Daisy.elements(questions, "multipleChoiceQuestion")) {
                String name = Daisy.label(choiceQuestion, "");
                if (!name.isEmpty()) text(name, 20, true);
                for (Element choice : Daisy.elements(choiceQuestion, "choice")) {
                    String label = Daisy.label(choice, tr(R.string.ui_open_section));
                    action(label, false, () -> menu(choiceQuestion.getAttribute("id"), choice.getAttribute("id"), label, section));
                }
            }
            for (Element input : Daisy.elements(questions, "inputQuestion")) {
                String label = Daisy.label(input, tr(R.string.ui_search_query));
                EditText answer = field(label, InputType.TYPE_CLASS_TEXT, "");
                Runnable submit = () -> {
                    String value = answer.getText().toString().trim();
                    if (value.isEmpty()) message(tr(R.string.ui_enter_a_search_query));
                    else menu(input.getAttribute("id"), value, heading, section);
                };
                action(tr(R.string.ui_search), true, submit);
                answer.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
                answer.setOnEditorActionListener((view, actionId, event) -> {
                    if (actionId != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
                    submit.run();
                    return true;
                });
                if (heading.equals(tr(R.string.ui_search_2))) action(tr(R.string.ui_voice_input), false, () -> dictate(answer));
            }
            if (page.getChildCount() == 2) message(Daisy.label(questions, tr(R.string.ui_there_are_no_entries_in_this_section_yet)));
            if ("default".equals(question) && client.hasNewBooks()) {
                action(tr(R.string.ui_new_books), false, () -> list("new", 0, tr(R.string.ui_new_books), true));
            }
            if (section != CatalogSection.ALPHABETICAL) {
                if (library.canGoBack() && !"default".equals(question) && !"search".equals(question)) {
                    action(tr(R.string.ui_previous_catalog_section), false, () -> menu("back", "", tr(R.string.ui_catalog), section));
                }
                action(tr(R.string.ui_back_to_library), false, this::home);
            }
    }

    private Runnable voiceSubmit;

    private void dictate(EditText answer) {
        dictate(answer, null);
    }

    private void dictate(EditText answer, Runnable submit) {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, AppLanguage.locale().toLanguageTag());
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, tr(R.string.ui_book_title_or_author_name));
        voiceTarget = answer;
        voiceSubmit = submit;
        try {
            startActivityForResult(intent, VOICE_REQUEST);
        } catch (android.content.ActivityNotFoundException error) {
            voiceTarget = null;
            message(tr(R.string.ui_this_device_has_no_speech_recognition_service_enter));
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode==INSTALL_SOURCE) { installUpdate(false); return; }
        if (requestCode==ReaderSync.CREATE || requestCode==ReaderSync.OPEN) {
            if (resultCode==RESULT_OK && data!=null && data.getData()!=null)
                mergeDocument(data.getData(),requestCode==ReaderSync.CREATE);
            return;
        }
        if (!radioPages.isEmpty() && RadioScreen.handles(requestCode)) {
            radioPages.peek().onActivityResult(requestCode,resultCode,data);
            return;
        }
        if (requestCode != VOICE_REQUEST) return;
        EditText target = voiceTarget;
        Runnable submit = voiceSubmit;
        voiceSubmit = null;
        voiceTarget = null;
        if (target == null || !target.isAttachedToWindow() || resultCode != RESULT_OK || data == null) return;
        List<String> candidates = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
        if (candidates != null && !candidates.isEmpty()) {
            target.setText(candidates.get(0));
            target.setSelection(target.length());
            if (submit == null) message(tr(R.string.ui_query_entered_tap_search));
            else submit.run();
        }
    }

    private void searchResults(String id) {
        screen(tr(R.string.ui_search_results), "");
        returnableBookList = showBookList(id, true, new ArrayList<>());
    }

    private android.widget.ListView showBookList(String id, boolean borrow, ArrayList<BookEntry> initial) {
        android.widget.ListView list = mountBookList(borrow, initial);
        BookAdapter adapter = (BookAdapter) list.getAdapter();
        loadBookList(id, borrow, adapter);
        return list;
    }

    private android.widget.ListView mountBookList(boolean borrow, ArrayList<BookEntry> initial) {
        android.widget.ListView list = new android.widget.ListView(this);
        list.setDivider(new android.graphics.drawable.ColorDrawable(palette.border));
        list.setDividerHeight(dp(1));
        list.setPadding(dp(14), 0, dp(14), 0);
        list.setItemsCanFocus(false);
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView view, int state) { }
            @Override public void onScroll(android.widget.AbsListView view, int first, int count, int total) {
                scheduleVisibleDetails();
            }
        });
        BookAdapter adapter = new BookAdapter(initial, !borrow);
        if (!borrow) list.setOnItemLongClickListener((parent, view, position, rowId) -> {
            BookEntry book = adapter.getItem(position);
            shelfBookMenu(book, null);
            return true;
        });
        list.setAdapter(adapter);
        list.setOnItemClickListener((parent, view, position, rowId) -> {
            BookEntry book = adapter.getItem(position);
            if (book != null) openBook(book, borrow);
        });
        root.getChildAt(0).setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        root.addView(list, 1, new LinearLayout.LayoutParams(-1, 0, 1));
        if (borrow && !miniControlsMounted) navigation();
        return list;
    }

    private ArrayList<BookEntry> issuedBooks(JSONArray snapshot) {
        java.util.LinkedHashMap<String,BookEntry> combined=new java.util.LinkedHashMap<>();
        java.util.Set<String> removed=bookIds(records("removed"));
        for(JSONArray source:new JSONArray[]{records("added"),snapshot}) {
            for(int i=0;i<source.length();i++) {
                JSONObject item=source.optJSONObject(i);
                if(item==null)continue;
                String id=item.optString("id");
                if(id.isEmpty() || removed.contains(id))continue;
                BookEntry prior=combined.get(id);
                String title=prior==null?item.optString("title"):prior.title;
                combined.put(id,new BookEntry(id,title,new BookFacts(item.optLong("durationMillis"),item.optLong("bytes"))));
            }
        }
        return new ArrayList<>(combined.values());
    }

    private void loadBookList(String id, boolean borrow, BookAdapter adapter) {
        Daisy client = library;
        LinearLayout current = root;
        String scope=recordKey("issuedCache");
        Runnable retry = () -> loadBookList(id, borrow, adapter);
        if (!hasNetwork()) {
            libraryFailure(null, retry);
            return;
        }
        if (adapter.isEmpty()) message(tr(R.string.ui_loading_book_list));
        else message("");
        visibleBookList = (borrow ? worker : shelfWorker).submit(() -> {
            List<BookEntry> books;
            try { books = client.allBooks(id); }
            catch (Exception error) {
                handler.post(() -> {
                    if (root != current || library != client || isDestroyed()) return;
                    libraryFailure(error, retry);
                });
                return;
            }
            handler.post(() -> {
                if (root != current || library != client || isDestroyed()) return;
                if(!borrow && "issued".equals(id)) {
                    if(!scope.equals(recordKey("issuedCache")))return;
                    JSONArray snapshot=new JSONArray();
                    for(BookEntry book:books) {
                        if(book.id.isEmpty())continue;
                        JSONObject item=new JSONObject();
                        try {
                            item.put("id",book.id).put("title",book.title);
                            if(book.facts.duration>0)item.put("durationMillis",book.facts.duration);
                            if(book.facts.bytes>0)item.put("bytes",book.facts.bytes);
                        } catch(org.json.JSONException impossible){throw new IllegalStateException(impossible);}
                        snapshot.put(item);
                    }
                    ((ReaderApplication)getApplication()).libraryStore().cacheShelf(scope,snapshot);
                    ArrayList<BookEntry> updated=issuedBooks(snapshot);
                    adapter.setNotifyOnChange(false);
                    adapter.clear();
                    adapter.addAll(updated);
                    adapter.notifyDataSetChanged();
                    if(shelfTotals!=null)shelfTotals.loadAdded(adapter,true);
                    message(adapter.isEmpty()?tr(R.string.ui_no_books_found):"");
                    return;
                }
                java.util.Set<String> displayed = new java.util.HashSet<>();
                for (int i = 0; i < adapter.getCount(); i++) displayed.add(adapter.getItem(i).id);
                java.util.Set<String> removed = borrow ? java.util.Collections.emptySet() : bookIds(records("removed"));
                List<BookEntry> more = new ArrayList<>();
                for (BookEntry book : books) {
                    if (!displayed.add(book.id)) {
                        rememberFacts(catalogKey(book.id), book.facts);
                        continue;
                    }
                    if (!removed.contains(book.id)) more.add(book);
                }
                if (adapter.isEmpty() && !more.isEmpty()) message("");
                if (!more.isEmpty()) adapter.addAll(more);
                if (returnableBookList != null && returnableBookList.getAdapter() == adapter) restoreBookListViewport();
                if (!borrow && shelfTotals != null) {
                    shelfTotals.loadAdded(adapter, true);
                }
                for (BookRow row : bookRows) row.refreshDetails();
                message(adapter.isEmpty() ? tr(R.string.ui_no_books_found) : "");
            });
        });
    }

    private final class BookAdapter extends android.widget.ArrayAdapter<BookEntry> {
        private final boolean shelfMenu;
        private final java.util.Map<String, Long> rowIds = new java.util.HashMap<>();

        BookAdapter(ArrayList<BookEntry> books, boolean shelfMenu) {
            super(MainActivity.this, android.R.layout.simple_list_item_1, books);
            this.shelfMenu = shelfMenu;
        }

        @Override public boolean hasStableIds() { return true; }

        @Override public long getItemId(int position) {
            BookEntry book = getItem(position);
            return rowIds.computeIfAbsent(book.id, ignored -> (long) rowIds.size());
        }

        @Override public View getView(int position, View reusable, android.view.ViewGroup parent) {
            BookRow row = reusable instanceof BookRow ? (BookRow) reusable : new BookRow(null);
            BookEntry book = getItem(position);
            row.bind(book, BookFacts.UNKNOWN);
            if (shelfMenu) row.addShelfMenu(() -> shelfBookMenu(book, null), false);
            return row;
        }
    }

    private void list(String id, int offset, String heading, boolean borrow) {
        Daisy client = library;
        request(tr(R.string.ui_loading_books), () -> client.list(id, offset), document -> {
            Element list = Daisy.first(document, "contentList");
            List<Element> books = Daisy.elements(list, "contentItem");
            screen(heading, offset == 0 ? "" : tr(R.string.ui_books_starting_at_position) + (offset + 1));
            if (books.isEmpty()) message(tr(R.string.ui_no_books_on_this_page));
            for (Element item : books) {
                BookEntry book = BookEntry.from(item);
                if (book.id.isEmpty()) continue;
                append(bookRow(book, BookFacts.UNKNOWN, () -> openBook(book, borrow)), 3);
            }
            int total = parseInt(list == null ? "" : list.getAttribute("totalItems"), -1);
            if (offset > 0) action(tr(R.string.ui_previous_page), false, () -> list(id, Math.max(0, offset - 30), heading, borrow));
            if (!books.isEmpty() && (total > offset + books.size() || (total < 0 && books.size() == 30))) {
                action(tr(R.string.ui_next_page), false, () -> list(id, offset + books.size(), heading, borrow));
            }
            action(tr(R.string.ui_back_to_library), false, this::home);
        });
    }

    private String positionKey(String id) {
        return (preferences.getBoolean("legacy_position", !preferences.contains("accounts"))
                ? "position/"+preferences.getString("address","") : recordKey("playback"))+"/"+id;
    }

    private String recordKey(String type) {
        return type + "/" + preferences.getString("address", "") + "/" + preferences.getString("name", "");
    }

    private static java.util.Set<String> bookIds(JSONArray books) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        for (int i = 0; i < books.length(); i++) {
            JSONObject book = books.optJSONObject(i);
            if (book != null && !book.optString("id").isEmpty()) ids.add(book.optString("id"));
        }
        return ids;
    }

    private JSONArray records(String type) {
        return ((ReaderApplication) getApplication()).libraryStore().records(recordKey(type));
    }

    private JSONObject record(String type, String id) {
        JSONArray items = records(type);
        for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.optJSONObject(i);
            if (row != null && id.equals(row.optString("id"))) return row;
        }
        return null;
    }

    private void updateRecord(String type, String id, JSONObject value) {
        ((ReaderApplication) getApplication()).libraryStore().update(recordKey(type), id, value,
                "recent".equals(type) ? 30 : Integer.MAX_VALUE, null);
    }

    private JSONObject bookRecord() {
        JSONObject item = new JSONObject();
        try {
            item.put("id", playback.activeId).put("title", playback.bookTitle).put("author", playback.author)
                    .put("narrator", playback.narrator).put("website", playback.bookSite).put("added", playback.added);
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
        return item;
    }

    private void shelf(int kind) {
        if (!onlineLibrary()) kind = 1;
        selectedTab = 1;
        shelfTab = kind;
        screen(tr(R.string.ui_my_books), "");
        LinearLayout tabs = row();
        tabs.setPadding(dp(4),dp(4),dp(4),dp(4));
        tabs.setBackground(ReaderDesign.panel(palette,dp(17),dp(1),false));
        for (int i = 0; i < 2; i++) {
            final int tab = i;
            boolean active = kind == i;
            Button item = button(i == 0 ? tr(R.string.ui_added) : tr(R.string.ui_downloaded), false, () -> {
                generation++;
                busy = false;
                shelf(tab);
            });
            item.setSelected(active);
            item.setEnabled(onlineLibrary() || i == 1);
            item.setGravity(Gravity.CENTER);
            item.setBackground(active?surface(TEAL):quietSurface());
            if (active) {
                item.setTextColor(palette.onAccent);
                item.setTypeface(Typeface.DEFAULT_BOLD);
            }
            tabs.addView(item,new LinearLayout.LayoutParams(0,-1,1));
        }
        append(tabs, 6);
        page.removeView(status);
        append(status,6);
        mountConnectionNotice();
        TextView totalsLabel = text("", 13, false);
        totalsLabel.setTextColor(MUTED);
        totalsLabel.setMinLines(2);
        ShelfTotals totals = new ShelfTotals(totalsLabel, kind == 1);
        shelfTotals = totals;
        if (library != null || offlineShell) navigation();
        else action(tr(R.string.ui_back_to_sign_in), false, this::loginScreen);
        if (kind == 1) {
            DownloadState current = downloads.active();
            if (current != null && current.shelfKey.equals(recordKey("downloads"))) {
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(12), dp(10), dp(12), dp(10));
                card.setBackground(surface(CARD));
                card.setFocusable(true);
                card.setContentDescription(tr(R.string.ui_downloading) + current.title);
                card.setOnClickListener(view -> {
                    if (current.bookId.equals(playback.activeId) && playback.tracks != null) playerScreen();
                    else if (onlineLibrary()) openBook(current.title, current.bookId, false);
                    else message(tr(R.string.ui_an_internet_connection_is_needed_to_open_this));
                });
                card.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host,
                            android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host, info);
                        info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK, tr(R.string.ui_open_book)));
                    }
                });
                TextView loading = caption(tr(R.string.ui_download), 12, TEAL);
                loading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                card.addView(loading);
                TextView title = caption(current.title, 16, INK);
                title.setPadding(0, dp(4), 0, dp(5));
                title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                card.addView(title);
                downloadProgress = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                downloadProgress.setMax(100);
                ReaderDesign.progress(downloadProgress,palette,dp(6));
                downloadProgress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                card.addView(downloadProgress, new LinearLayout.LayoutParams(-1, dp(12)));
                downloadDetail = caption("", 13, MUTED);
                downloadDetail.setPadding(0, dp(4), 0, 0);
                downloadDetail.setLines(3);
                downloadDetail.setEllipsize(android.text.TextUtils.TruncateAt.END);
                downloadDetail.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
                card.addView(downloadDetail);
                append(card, 4);
                action(tr(R.string.pause_download), false, downloads::pause);
                updateDownloadProgress();
            }
            List<DownloadQueue.Job> waiting = downloads.waiting(recordKey("downloads"));
            if (!waiting.isEmpty()) {
                text(tr(R.string.ui_in_the_download_queue), 17, true);
                for (DownloadQueue.Job job : waiting) {
                    Button queued = action(job.title, false, () -> queuedDownloadMenu(job));
                    queued.setStateDescription(tr(R.string.ui_waiting_to_download));
                }
            }
            JSONArray saved = records("downloads");
            List<Runnable> readDownloads = new ArrayList<>();
            if (saved.length() == 0 && downloadDetail == null && waiting.isEmpty()) {
                totalsLabel.setVisibility(View.GONE);
                TextView empty=text(tr(R.string.ui_no_downloaded_books_yet),16,false);
                styleNotice(empty,R.drawable.ic_download);
            }
            for (int i = 0; i < saved.length(); i++) {
                JSONObject book = saved.optJSONObject(i);
                if (book != null) {
                    BookEntry entry = new BookEntry(book.optString("id"), book.optString("title"));
                    String cache="downloadFacts/"+book.optString("directory")+"/";
                    long size=preferences.getLong(cache+"bytes",book.optLong("bytes",-1));
                    long duration=preferences.getLong(cache+"duration",0);
                    if(duration<=0)duration=downloadedDuration(book);
                    BookRow item = bookRow(entry, new BookFacts(duration, size), () -> openDownloaded(book));
                    item.offlineBook=book;
                    item.updateMeter(duration);
                    item.addShelfMenu(() -> shelfBookMenu(entry, book), true);
                    append(item, 3);
                    BookFacts known = item.facts();
                    rememberFacts(catalogKey(entry.id),known);
                    totals.put(entry.id,known);
                    if(known.bytes<=0)totals.pendingSizes++;
                    String key = catalogKey(entry.id);
                    readDownloads.add(() -> {
                        File folder=new File(getFilesDir(),"audio-"+book.optString("directory"));
                        long stamp=folder.lastModified();
                        if(stamp>0 && known.complete() && preferences.getLong(cache+"stamp",-1)==stamp
                                && preferences.getLong(cache+"bytes",0)==known.bytes)return;
                        DownloadFiles files = downloadedFiles(book);
                        long measured = !files.complete ? 0 : known.duration > 0
                                ? known.duration : measureDownloadedDuration(book);
                        if(files.complete && stamp>0 && stamp==folder.lastModified()) {
                            preferences.edit().putLong(cache+"stamp",stamp).putLong(cache+"bytes",files.bytes)
                                    .putLong(cache+"duration",measured).apply();
                        } else if(!files.complete) {
                            preferences.edit().remove(cache+"stamp").remove(cache+"bytes").remove(cache+"duration").apply();
                        }
                        handler.post(() -> {
                            if (shelfTotals != totals) return;
                            if(known.bytes<=0)totals.pendingSizes--;
                            BookFacts local = new BookFacts(measured, files.bytes);
                            totals.put(entry.id, local);
                            totals.refresh();
                            item.local = local;
                            item.refreshDetails();
                            if (measured > 0) applyBookFacts(entry.id, key, local);
                        });
                    });
                }
            }
            totals.refresh();
            if (!readDownloads.isEmpty()) {
                visibleBookList = shelfWorker.submit(() -> {
                    for (Runnable read : readDownloads) {
                        if (Thread.currentThread().isInterrupted()) return;
                        read.run();
                    }
                });
            }
        } else {
            JSONArray snapshot=records("issuedCache");
            ArrayList<BookEntry> books=issuedBooks(snapshot);
            android.widget.ListView list = showBookList("issued", false, books);
            totals.loadAdded((BookAdapter) list.getAdapter(), snapshot.length()>0);
        }
    }

    private ShelfTotals shelfTotals;

    private final class ShelfTotals {
        private final TextView label;
        private final boolean downloaded;
        private final java.util.Map<String, BookFacts> facts = new java.util.HashMap<>();
        private long millis;
        private long bytes;
        private int timed;
        private int estimates;
        private int pendingSizes;
        private boolean addedLoaded;

        ShelfTotals(TextView label, boolean downloaded) {
            this.label = label;
            this.downloaded = downloaded;
        }

        void loadAdded(BookAdapter adapter, boolean complete) {
            facts.clear();
            millis=bytes=0;
            timed=estimates=0;
            for (int i = 0; i < adapter.getCount(); i++) {
                BookEntry book = adapter.getItem(i);
                put(book.id, book.facts.withFallback(cachedFacts(book.id)));
            }
            addedLoaded = complete;
            refresh();
        }

        void put(String id, BookFacts value) {
            BookFacts previous = facts.put(id, value);
            if (previous != null) include(previous, -1);
            include(value, 1);
        }

        private void include(BookFacts value, int sign) {
            long duration = value.duration;
            if (duration <= 0) {
                duration = estimatedDuration(value.bytes);
                if (duration > 0) estimates += sign;
            }
            if (duration > 0) timed += sign;
            millis += Math.max(0,duration) * sign;
            if (downloaded) bytes += Math.max(0,value.bytes) * sign;
        }

        void update(String id, BookFacts available) {
            BookFacts previous = facts.get(id);
            if (previous == null) return;
            put(id, previous.withFallback(available));
            refresh();
        }

        void refresh() {
            int count = facts.size();
            String first = downloaded ? (pendingSizes > 0 ? tr(R.string.ui_size_2) : storageSize(bytes))
                    : tr(addedLoaded ? R.string.shelf_total_books : R.string.shelf_total_local_books, count);
            String duration = timed == 0 && count > 0 ? "—" : (estimates > 0 ? "≈ " : "") + time(millis);
            String coverage = timed > 0 && timed < count ? tr(R.string.shelf_total_coverage, timed, count) : "";
            if(downloaded)first=tr(R.string.shelf_total_books,count)+" · "+first;
            String summary = tr(R.string.shelf_total_line, first, duration, coverage);
            if (!summary.contentEquals(label.getText())) label.setText(summary);
            String spokenFirst = downloaded ? (pendingSizes > 0 ? tr(R.string.ui_calculating_total_size) : tr(R.string.ui_total_size) + storageSize(bytes))
                    : addedLoaded ? first : tr(R.string.ui_books_added_on_this_device) + count;
            if(downloaded)spokenFirst=tr(R.string.shelf_total_books,count)+". "+spokenFirst;
            String spokenDuration = timed == 0 && count > 0 ? tr(R.string.ui_duration_unknown)
                    : tr(R.string.ui_duration) + (estimates > 0 ? tr(R.string.ui_approximately) : "") + spokenTime(millis);
            String spoken = spokenFirst + ". " + spokenDuration + (coverage.isEmpty() ? "" : ". " + coverage.trim());
            if (!spoken.contentEquals(label.getContentDescription() == null ? "" : label.getContentDescription())) {
                label.setContentDescription(spoken);
            }
        }
    }

    private void shelfBookMenu(BookEntry book, JSONObject download) {
        dialog().setTitle(book.title)
                .setItems(new String[]{tr(R.string.ui_open_book), tr(R.string.ui_book_details),
                                download == null ? tr(R.string.ui_remove_from_added) : tr(R.string.ui_delete_download)},
                        (popup, item) -> {
                            if (item == 0) {
                                if (download == null) openBook(book, false);
                                else openDownloaded(download);
                            } else if (item == 1) {
                                BookFacts facts = book.facts.withFallback(cachedFacts(book.id));
                                if (download != null) facts = new BookFacts(downloadedDuration(download),
                                        download.optLong("bytes")).withFallback(facts);
                                long approximate = estimatedDuration(facts.bytes);
                                String duration = facts.duration > 0 ? spokenTime(facts.duration)
                                        : approximate > 0 ? tr(R.string.ui_approximately) + spokenTime(approximate) : tr(R.string.ui_unknown);
                                String size = facts.bytes > 0 ? megabytes(facts.bytes) : tr(R.string.ui_unknown_2);
                                dialog().setTitle(book.title)
                                        .setMessage(tr(R.string.ui_duration_2) + duration + tr(R.string.ui_size_3) + size)
                                        .setPositiveButton(tr(R.string.ui_close), null).show();
                            } else if (download != null) {
                                confirmDeleteDownload(book.id, download, () -> shelf(1));
                            } else {
                                dialog().setTitle(tr(R.string.ui_remove_this_book_from_added))
                                        .setMessage(book.title)
                                        .setNegativeButton(tr(R.string.ui_cancel), null)
                                        .setPositiveButton(tr(R.string.ui_remove), (confirm, which) -> {
                                            setAdded(book.id, false, record("added", book.id));
                                            shelf(0);
                                        }).show();
                            }
                        })
                .setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private void confirmDeleteDownload(String id, JSONObject download, Runnable completed) {
        dialog().setTitle(tr(R.string.ui_delete_download_2))
                .setMessage(download.optString("title"))
                .setNegativeButton(tr(R.string.ui_cancel), null)
                .setPositiveButton(tr(R.string.ui_delete), (popup, which) -> {
                    boolean activeDownload = id.equals(playback.activeId) && playback.tracks != null
                            && playback.tracks.get(0).file != null;
                    boolean leavePlayer = activeDownload && showingPlayer;
                    if (activeDownload) closePlayer();
                    DownloadQueue.purge(new File(getFilesDir(), "audio-" + download.optString("directory")));
                    DownloadQueue.forgetMeasurements(preferences,download.optString("directory"));
                    updateRecord("downloads", id, null);
                    if (leavePlayer) shelf(1);
                    else completed.run();
                }).show();
    }

    private void openDownloaded(JSONObject book) {
        String id = book.optString("id");
        File directory = new File(getFilesDir(), "audio-" + book.optString("directory"));
        JSONArray lengths = book.optJSONArray("durations");
        JSONArray names = book.optJSONArray("names");
        ArrayList<Track> audio = new ArrayList<>();
        int count = book.optInt("tracks");
        for (int i = 0; i < count; i++) {
            File source = new File(directory, i + ".audio");
            if (!source.isFile()) {
                message(tr(R.string.ui_a_downloaded_track_is_missing_download_the_book));
                return;
            }
            Track item = new Track(source);
            if (lengths != null) item.duration = lengths.optInt(i);
            if (names != null) item.name = names.optString(i);
            audio.add(item);
        }
        if (!audio.isEmpty()) {
            String website = book.optString("website");
            rememberFacts(catalogKey(id), cachedFacts(id).withFallback(new BookFacts(downloadedDuration(book), 0)));
            showBook(book.optString("title"), id, audio, book.optString("author"),
                    book.optString("narrator"), website, book.optBoolean("added"));
        }
    }

    private void showBook(String title, String id, List<Track> audio, String creator, String reader, String website, boolean onShelf) {
        playback.savePosition();
        playback.release();
        playback.tracks = audio;
        playback.activeId = id;
        playback.bookTitle = title;
        playback.author = creator;
        playback.narrator = reader;
        playback.bookSite = website;
        playback.added = onShelf;
        if (playback.added) {
            updateRecord("added", id, bookRecord());
        } else if (record("removed", id) == null) {
            updateRecord("removed", id, bookRecord());
        }
        updateRecord("recent", id, bookRecord());
        playback.notifications.select(bookRecord());
        playback.listeningAccount = recordKey("playback");
        playback.bookKey = positionKey(id);
        BookFacts cached = cachedFacts(id);
        long size = cached.bytes>0?cached.bytes:totalBytes(audio);
        rememberFacts(catalogKey(id), new BookFacts(cached.duration > 0 ? cached.duration : playback.trackDuration(), size));
        playback.track = Math.min(audio.size() - 1, Math.max(0, playback.savedTrack()));
        int position = Math.max(0, playback.savedPosition());
        // The first player render already checks whether this book can be downloaded.
        playback.source = library;
        playback.catalogKey = catalogKey(id);
        playerScreen();
        boolean play = id.equals(resumeBookId) || (!id.equals(restorePlayerId) && preferences.getBoolean("auto_play", true));
        restorePlayerId = null;
        resumeBookId = null;
        playback.prepare(position, play);
        requestNotificationPermission(false);
    }

    private void toggleAdded() {
        setAdded(playback.activeId, !playback.added, bookRecord());
        refreshPlayerActions();
    }

    private void setAdded(String id, boolean onShelf, JSONObject entry) {
        if (entry == null) entry = new JSONObject();
        try {
            entry.put("id", id).put("added", onShelf);
            updateRecord("added", id, onShelf ? entry : null);
            updateRecord("removed", id, onShelf ? null : entry);
            if (id.equals(playback.activeId)) playback.added = onShelf;
            JSONObject recent = record("recent", id);
            if (recent != null) updateRecord("recent", id, recent.put("added", onShelf));
            JSONObject download = record("downloads", id);
            if (download != null) updateRecord("downloads", id, download.put("added", onShelf));
        } catch (org.json.JSONException error) {
            throw new IllegalStateException(error);
        }
    }

    private boolean canStartDownload() {
        return playback.source != null && playback.tracks != null && !playback.tracks.isEmpty()
                && playback.tracks.get(0).url != null;
    }

    private void toggleDownload() {
        String id = playback.activeId;
        String shelf = recordKey("downloads");
        JSONObject existing = record("downloads", id);
        if (existing != null) {
            confirmDeleteDownload(id, existing, this::refreshPlayerActions);
        } else if (downloads.isActive(shelf, id)) {
            shelf(1);
        } else {
            DownloadQueue.Job waiting = downloads.findWaiting(shelf, id);
            if (waiting != null) {
                queuedDownloadMenu(waiting);
                return;
            }
            if (!canStartDownload()) {
                message(tr(R.string.ui_open_the_book_from_the_catalog_to_download));
                return;
            }
            if (downloads.enqueue(new DownloadQueue.Job(shelf, id, playback.bookTitle, bookRecord(),
                    playback.tracks, playerFacts(), playback.source))) {
                refreshPlayerActions();
                message(downloads.isActive(shelf, id) ? tr(R.string.ui_downloading_book) : tr(R.string.ui_book_queued_for_download));
            }
        }
    }

    private void queuedDownloadMenu(DownloadQueue.Job job) {
        dialog().setTitle(job.title).setMessage(tr(job.paused ? R.string.download_paused : R.string.ui_book_is_waiting_to_download))
                .setNegativeButton(tr(R.string.ui_close), null)
                .setNeutralButton(tr(R.string.retry_download), (popup, which) -> {
                    downloads.retry(job);
                    if (showingPlayer) refreshPlayerActions();
                    else shelf(1);
                })
                .setPositiveButton(tr(R.string.ui_remove_from_queue), (popup, which) -> {
                    if (!downloads.remove(job)) {
                        message(tr(R.string.ui_this_book_has_already_started_downloading));
                        return;
                    }
                    if (showingPlayer) refreshPlayerActions();
                    else shelf(1);
                    message(tr(R.string.ui_book_removed_from_the_queue));
                }).show();
    }

    private void finishDownload(DownloadQueue.Job job, boolean success) {
        boolean currentShelf = job.shelf.equals(recordKey("downloads"));
        String result = (success ? tr(R.string.ui_book_downloaded) : job.paused ? tr(R.string.download_paused) + " "
                : tr(R.string.ui_could_not_download_the_book)) + job.title;
        if (showingPlayer) {
            refreshPlayerActions();
            if (currentShelf && job.id.equals(playback.activeId)) message(result);
        } else if (selectedTab == 1 && shelfTab == 1 && isRootScreen()) {
            int position = ((ScrollView) root.getChildAt(0)).getScrollY();
            shelf(1);
            if (currentShelf) {
                ReaderDesign.notice(this,palette,result);
            }
            restoreCatalogScroll(position);
        }
    }

    private static final class DownloadFiles {
        final long bytes;
        final boolean complete;

        DownloadFiles(long bytes, boolean complete) {
            this.bytes = bytes;
            this.complete = complete;
        }
    }

    private DownloadFiles downloadedFiles(JSONObject book) {
        File directory = new File(getFilesDir(), "audio-" + book.optString("directory"));
        long bytes = 0;
        int tracks = book.optInt("tracks");
        boolean complete = tracks > 0;
        for (int i = 0; i < tracks; i++) {
            long size = new File(directory, i + ".audio").length();
            bytes += size;
            if (size == 0) complete = false;
        }
        return new DownloadFiles(bytes, complete);
    }

    private long measureDownloadedDuration(JSONObject book) {
        File directory = new File(getFilesDir(), "audio-" + book.optString("directory"));
        JSONArray lengths = book.optJSONArray("durations");
        long total = 0;
        for (int i = 0; i < book.optInt("tracks"); i++) {
            if (Thread.currentThread().isInterrupted()) return 0;
            int duration = lengths == null ? 0 : lengths.optInt(i);
            if (duration <= 0) duration = DownloadQueue.audioDuration(new File(directory, i + ".audio"));
            if (duration <= 0) return 0;
            total += duration;
        }
        return total;
    }

    private long downloadedDuration(JSONObject book) {
        String key="downloadFacts/"+book.optString("directory")+"/duration";
        long cached=preferences.getLong(key,0);
        if(cached>0)return cached;
        long knownDuration = book.optLong("durationMillis");
        JSONArray lengths = book.optJSONArray("durations");
        if (lengths == null || lengths.length() == 0 || lengths.length() != book.optInt("tracks")) return knownDuration;
        long total = 0;
        for (int i = 0; i < lengths.length(); i++) {
            int millis = lengths.optInt(i);
            if (millis <= 0) return knownDuration;
            total += millis;
        }
        if(total>0)preferences.edit().putLong(key,total).apply();
        return total;
    }

    private static long totalBytes(List<Track> source) {
        long total = 0;
        for (Track item : source) {
            if (item.bytes <= 0 || Long.MAX_VALUE - total < item.bytes) return 0;
            total += item.bytes;
        }
        return total;
    }

    private static String megabytes(long bytes) {
        return String.format(AppLanguage.locale(), tr(R.string.ui_1f_mb), bytes / 1_000_000.0);
    }

    private static String storageSize(long bytes) {
        Locale locale = AppLanguage.locale();
        if (bytes >= 1_000_000_000L) return String.format(locale, tr(R.string.ui_2f_gb), bytes / 1_000_000_000.0);
        if (bytes >= 1_000_000L) return megabytes(bytes);
        if (bytes >= 1_000L) return String.format(locale, tr(R.string.ui_1f_kb), bytes / 1_000.0);
        return String.format(locale, tr(R.string.ui_d_b), bytes);
    }

    private void updateDownloadProgress() {
        DownloadState current = downloads.active();
        if (downloadDetail == null || current == null || !current.shelfKey.equals(recordKey("downloads"))) return;
        int percent = current.percent();
        downloadProgress.setProgress(percent);
        double rateBytes = current.bytesPerSecond();
        String rate = rateBytes >= 1_000_000 ? megabytes((long) rateBytes) + tr(R.string.ui_s)
                : String.format(AppLanguage.locale(), tr(R.string.ui_0f_kb_s), rateBytes / 1000);
        String detail = percent + "%" + (current.expectedBytes <= 0 ? tr(R.string.ui_by_track_count) : "") + " · " + rate
                + "\n" + megabytes(current.written)
                + (current.expectedBytes > 0 ? tr(R.string.ui_of) + megabytes(current.expectedBytes) : "")
                + " · " + current.completedTracks + tr(R.string.ui_of) + current.tracks + tr(R.string.ui_tracks);
        long duration = cachedFacts(current.bookId).duration;
        if (duration > 0) detail += tr(R.string.ui_ook_duration) + spokenTime(duration);
        if (!detail.contentEquals(downloadDetail.getText())) {
            downloadDetail.setText(detail);
            downloadDetail.setContentDescription(detail);
        }
    }

    private void openBook(String title, String id, boolean borrow) {
        if (id.equals(playback.activeId) && playback.prepared) {
            updateRecord("recent", id, bookRecord());
            playerScreen();
            if (!playback.player.isPlaying() && preferences.getBoolean("auto_play", true)) playback.startPlayback();
            return;
        }
        JSONObject offline = record("downloads", id);
        if (offline != null) {
            openDownloaded(offline);
            return;
        }
        Daisy client = library;
        boolean onShelf = record("added", id) != null || (!borrow && record("removed", id) == null);
        String[] details = {"", "", ""};
        int separator = title.indexOf(" - ");
        if (separator > 0) details[0] = title.substring(0, separator);
        int bracket = title.lastIndexOf(" (");
        if (bracket > 0 && title.endsWith(")")) details[1] = title.substring(bracket + 2, title.length() - 1);
        request(tr(R.string.ui_loading_audio_tracks), () -> {
            ArrayList<Track> audio = loadTracks(client, id, borrow,preferences);
            if (details[0].isEmpty() || details[1].isEmpty()) try {
                Document metadata = client.metadata(id);
                if (details[0].isEmpty()) details[0] = Daisy.value(Daisy.first(metadata, "creator"));
                if (details[1].isEmpty()) {
                    details[1] = Daisy.value(Daisy.first(metadata, "narrator"));
                    if (details[1].startsWith("Здесь будет")) details[1] = "";
                }
                for (Element link : Daisy.elements(metadata, "source")) {
                    String value = Daisy.value(link);
                    if (LogosReviews.supports(value)) details[2] = value;
                }
            } catch (Exception ignored) { }
            if (details[2].isEmpty() && client.isLogos()) details[2] = LogosReviews.cardFor(id);
            return audio;
        }, audio -> showBook(title, id, audio, details[0], details[1], details[2], onShelf));
    }

    private void openBook(BookEntry book, boolean borrow) {
        rememberFacts(catalogKey(book.id), book.facts);
        openBook(book.title, book.id, borrow);
    }

    static ArrayList<Track> loadTracks(Daisy client, String id, boolean borrow,SharedPreferences prefs) throws Exception {
        ArrayList<Track> audio = new ArrayList<>();
        Document resources = client.resources(id, borrow);
        int[] timings=trackTimings(client,id,resources,prefs);
        for (Element resource : Daisy.elements(resources, "resource")) {
            String uri = resource.getAttribute("uri");
            String mime = resourceMime(resource);
            String localName = resource.getAttribute("localURI");
            boolean lkf = mime.toLowerCase(Locale.ROOT).contains("lkf") || isLkfPath(localName) || isLkfPath(uri);
            if (isAudioResource(resource)) {
                Track item = new Track(client.resource(uri), lkf);
                item.duration = timings[audio.size()];
                try { item.bytes = Long.parseLong(resource.getAttribute("size")); }
                catch (NumberFormatException ignored) { }
                item.name = android.net.Uri.decode(localName.substring(localName.lastIndexOf('/') + 1))
                        .replaceFirst("(?i)\\.(lkf|mp3|m4a|ogg|aac|wav)$", "");
                audio.add(item);
            }
        }
        if (audio.isEmpty()) throw new java.io.IOException(tr(R.string.ui_the_library_did_not_return_supported_audio_tracks));
        return audio;
    }

    private static String resourceMime(Element resource) {
        String mime = resource.getAttribute("mimeType");
        return mime.isEmpty() ? resource.getAttribute("type") : mime;
    }

    private static boolean isAudioResource(Element resource) {
        String uri = resource.getAttribute("uri");
        String local = resource.getAttribute("localURI");
        String mime = resourceMime(resource).toLowerCase(Locale.ROOT);
        return !uri.isEmpty() && !mime.contains("mpegurl") && (mime.startsWith("audio/") || mime.contains("lkf")
                || isAudioPath(local) || isAudioPath(uri) || isLkfPath(local) || isLkfPath(uri));
    }

    // Cache timings, never signed URLs. Validate the sequence against each new resource list.
    private static int[] trackTimings(Daisy client,String id,Document resources,SharedPreferences prefs) {
        List<Element> items=new ArrayList<>();
        long signature=17;
        for(Element item:Daisy.elements(resources,"resource")) {
            if(!isAudioResource(item))continue;
            items.add(item);
            String path=item.getAttribute("localURI");
            if(path.isEmpty())path=item.getAttribute("uri").split("[?#]",2)[0];
            signature=31*signature+path.hashCode();
            signature=31*signature+item.getAttribute("size").hashCode();
            signature=31*signature+item.getAttribute("duration").hashCode();
        }
        int[] lengths=new int[items.size()];
        if(lengths.length==0)return lengths;
        String key=client.positionKey(id)+"/timings";
        String cached=prefs.getString(key,"");
        String prefix=signature+":";
        if(cached.startsWith(prefix)) {
            String[] parts=cached.substring(prefix.length()).split(",");
            if(parts.length==lengths.length) {
                boolean valid=true;
                for(int i=0;i<parts.length;i++) {
                    lengths[i]=parseInt(parts[i],0);
                    if(lengths[i]<=0)valid=false;
                }
                if(valid)return lengths;
            }
        }
        PlaylistDurations playlist=null;
        boolean tried=false, complete=true;
        StringBuilder data=new StringBuilder(prefix);
        for(int i=0;i<items.size();i++) {
            Element item=items.get(i);
            int duration=resourceTrackDuration(item,playlist);
            if(duration<=0 && !tried) {
                tried=true;
                playlist=client.playlist(resources);
                duration=resourceTrackDuration(item,playlist);
            }
            lengths[i]=duration;
            if(duration<=0)complete=false;
            if(i>0)data.append(',');
            data.append(duration);
        }
        if(complete)prefs.edit().putString(key,data.toString()).apply();
        else if(!cached.isEmpty())prefs.edit().remove(key).apply();
        return lengths;
    }

    private static int resourceTrackDuration(Element resource, PlaylistDurations playlist) {
        long duration = PlaybackTime.parseMillis(resource.getAttribute("duration"));
        if (duration > 0 && duration <= Integer.MAX_VALUE) return (int) duration;
        return playlist == null ? 0 : playlist.duration(resource.getAttribute("localURI"), resource.getAttribute("uri"));
    }

    private long estimatedDuration(long bytes) {
        // The official Logos reader assumes 48 kbit/s when it has size without a playlist duration.
        if (bytes < 6000) return 0;
        boolean logos = library != null ? library.isLogos()
                : preferences.getString("address", "").matches("(?i)(https?://)?((www|do)\\.)?av3715\\.ru/?");
        return logos ? bytes / 6 : 0;
    }

    private static boolean isAudioPath(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.(mp3|m4a|ogg|aac|wav)([?#].*)?");
    }

    private static boolean isLkfPath(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".*\\.lkf([?#].*)?");
    }

    private void playerScreen() {
        if (playback.tracks == null || playback.tracks.isEmpty()) return;
        Runnable closeAction = returnableBookList == null ? returnFromPlayer : saveBookListPosition();
        screen("", "");
        returnFromPlayer = closeAction;
        setTitle(tr(R.string.ui_player));
        root.setAccessibilityPaneTitle(tr(R.string.ui_player));
        showingPlayer = true;
        root.setKeepScreenOn(preferences.getBoolean("keep_player_awake", false));
        LinearLayout toolbar = row();
        toolbar.addView(playerControl("‹", tr(R.string.ui_back), false, this::leavePlayer));
        View spacer = new View(this);
        toolbar.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
        if (!playback.author.trim().isEmpty()) {
            Button authorBooks = playerControl("♙", tr(R.string.author_books), false, this::openAuthorBooks);
            authorBooks.setTooltipText(tr(R.string.author_books));
            toolbar.addView(authorBooks);
            toolbar.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 0));
        }
        saveBookButton = playerControl("+", tr(R.string.ui_add_book), false, this::toggleAdded);
        toolbar.addView(saveBookButton);
        toolbar.addView(new View(this), new LinearLayout.LayoutParams(dp(8), 1));
        downloadButton = playerControl("↓", tr(R.string.ui_download_book), false, this::toggleDownload);
        toolbar.addView(downloadButton);
        int toolbarWidth=getResources().getConfiguration().screenWidthDp;
        int countControls=playback.author.trim().isEmpty()?3:4;
        int target=Math.max(touchSize(0),Math.min(touchSize(48),
                (Math.round(toolbarWidth*getResources().getDisplayMetrics().density)-dp(44))/countControls));
        for (int i=0;i<toolbar.getChildCount();i++) {
            View v=toolbar.getChildAt(i);
            if (v instanceof Button) v.getLayoutParams().width=target;
        }
        append(toolbar, 7);
        refreshPlayerActions();
        LinearLayout identity=new LinearLayout(this);
        identity.setOrientation(LinearLayout.VERTICAL);
        identity.setPaddingRelative(dp(15),dp(11),dp(15),dp(10));
        GradientDrawable header=ReaderDesign.panel(palette,dp(19),dp(1),false);
        header.setColors(new int[]{palette.highlight(),CARD});
        identity.setBackground(header);
        ReaderDesign.lift(identity,palette,dp(3),false);
        TextView bookName=styledText(playback.bookTitle,22,true);
        ReaderDesign.heading(bookName,palette,dp(1));
        bookName.setPadding(0,0,0,dp(4));
        identity.addView(bookName,-1,-2);
        if (!playback.author.isEmpty() || !playback.narrator.isEmpty()) {
            String byline = playback.author.isEmpty() ? "" : tr(R.string.ui_author) + playback.author;
            if (!playback.narrator.isEmpty()) byline += (byline.isEmpty() ? "" : "\n") + tr(R.string.ui_narrator) + playback.narrator;
            statsText(identity,byline,15,INK);
        }
        long bytes = playerFacts().bytes;
        TextView weight=statsText(identity,bytes>0?tr(R.string.book_size,megabytes(bytes))
                :tr(R.string.ui_book_size_is_unknown),14,MUTED);
        TextView rating=statsText(identity,"",14,MUTED);
        rating.setVisibility(View.GONE);
        append(identity,4);
        int back = preferences.getInt("jump_back", 15);
        int forward = preferences.getInt("jump_forward", 30);
        LinearLayout transport = row();
        transport.addView(transportItem("│◀", tr(R.string.ui_previous_track), false, () -> playback.selectTrack(playback.track - 1, true)));
        transport.addView(transportItem("↶", tr(R.string.ui_back_2) + back + tr(R.string.ui_sec), false, () -> playback.skip(-back * 1000)));
        playButton = transportItem("▶", tr(R.string.ui_play), true, playback::togglePlayback);
        transport.addView(playButton);
        transport.addView(transportItem("↷", tr(R.string.ui_forward) + forward + tr(R.string.ui_sec), false, () -> playback.skip(forward * 1000)));
        transport.addView(transportItem("▶│", tr(R.string.ui_next_track), false, () -> playback.selectTrack(playback.track + 1, true)));
        arrangeTransport(transport);
        LinearLayout speedRow = row();
        speedRow.addView(playerControl("−", tr(R.string.ui_decrease_speed), false, () -> changeSpeed(-1)));
        speedValue = button("", false, this::quickSpeed);
        speedValue.setTextSize(fontSize(16));
        speedValue.setTypeface(Typeface.DEFAULT_BOLD);
        speedValue.setTextColor(TEAL);
        speedValue.setBackground(quietSurface());
        speedValue.setGravity(Gravity.CENTER);
        speedValue.setText(tr(R.string.playback_speed, speedLabel(playback.speed)));
        speedRow.addView(speedValue, new LinearLayout.LayoutParams(0, -2, 1));
        speedRow.addView(playerControl("+", tr(R.string.ui_increase_speed), false, () -> changeSpeed(1)));
        speedRow.setBackground(ReaderDesign.panel(palette,dp(18),dp(1),false));
        speedRow.setPadding(dp(3),dp(3),dp(3),dp(3));
        append(speedRow, 1);
        scrubber = new SeekBar(this);
        scrubber.setContentDescription(tr(R.string.ui_position_in_the_current_track));
        scrubber.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                SeekBar control = (SeekBar) host;
                info.setStateDescription(time(control.getProgress()) + tr(R.string.ui_of) + time(control.getMax()));
            }
        });
        scrubber.setMinHeight(touchSize(48));
        ReaderDesign.progress(scrubber,palette,dp(7));
        scrubber.setThumbTintList(ColorStateList.valueOf(TEAL));
        scrubber.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onStartTrackingTouch(SeekBar bar) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) { seeking = false; playback.seek(bar.getProgress()); }
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                if (fromUser && !seeking) playback.seek(progress);
            }
        });
        append(scrubber, 3);
        bookTiming = new TimingCard(R.string.playback_progress_book, true);
        trackTiming = new TimingCard(R.string.playback_progress_track, false);
        LinearLayout picker=row();
        fragmentButton=button("",false,this::fragmentPicker);
        fragmentButton.setCompoundDrawablePadding(dp(6));
        fragmentButton.setCompoundDrawablesRelative(null,null,tintedIcon(R.drawable.ic_catalog_next,TEAL,18),null);
        picker.addView(fragmentButton,new LinearLayout.LayoutParams(0,-2,1));
        timerButton=icon("☾",tr(R.string.ui_sleep_timer),false,this::sleepTimer);
        LinearLayout.LayoutParams timerParams=new LinearLayout.LayoutParams(touchSize(52),-2);
        timerParams.setMarginStart(dp(7));
        picker.addView(timerButton,timerParams);
        append(picker,6);
        LinearLayout comments = new LinearLayout(this);
        comments.setOrientation(LinearLayout.VERTICAL);
        append(comments, 5);
        showReviews(weight, rating, comments);
        showDescription();
        updatePlayer();
    }

    private final class TimingCard {
        private final LinearLayout panel = new LinearLayout(MainActivity.this);
        private final TextView elapsed;
        private final TextView remaining;
        private final TextView total;
        private final android.widget.ProgressBar progressLine;
        private final LinearLayout metrics=new LinearLayout(MainActivity.this);
        private final boolean columns;

        TimingCard(int title, boolean showTotal) {
            panel.setOrientation(LinearLayout.VERTICAL);
            panel.setBackground(ReaderDesign.panel(palette,dp(17),dp(1),false));
            panel.setPaddingRelative(dp(14),dp(10),dp(14),dp(9));
            panel.setScreenReaderFocusable(true);
            panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);

            TextView heading = styledText(tr(title), 16, true);
            heading.setTextColor(TEAL);
            heading.setCompoundDrawablesRelative(tintedIcon(showTotal?R.drawable.ic_shelf_book:R.drawable.ic_play,TEAL,17),null,null,null);
            heading.setCompoundDrawablePadding(dp(7));
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setPadding(0,0,0,dp(4));
            heading.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            panel.addView(heading);
            progressLine=showTotal ? statsBar(panel) : null;
            // Compare measured localized labels and a long duration with the actual window.
            TextView probe=styledText("",16,false);
            probe.setTypeface(Typeface.DEFAULT_BOLD);
            float required=probe.getPaint().measureText("≈ 100:00:00");
            probe.setTextSize(fontSize(14));
            for (int id:new int[]{R.string.playback_progress_listened,R.string.playback_progress_remaining,R.string.playback_progress_total})
                required=Math.max(required,probe.getPaint().measureText(tr(id)));
            int available=Math.round(getResources().getConfiguration().screenWidthDp*
                    getResources().getDisplayMetrics().density)-dp(56);
            columns=available>=(showTotal?3:2)*(required+dp(5));
            metrics.setOrientation(columns?LinearLayout.HORIZONTAL:LinearLayout.VERTICAL);
            metrics.setBaselineAligned(false);
            panel.addView(metrics,-1,-2);
            elapsed = metric(R.string.playback_progress_listened);
            remaining = metric(R.string.playback_progress_remaining);
            total = showTotal ? metric(R.string.playback_progress_total) : null;
            append(panel, 7);
        }

        void progress(long elapsedMs,long totalMs) {
            boolean known=totalMs>0 && elapsedMs>=0;
            progressLine.setVisibility(known?View.VISIBLE:View.INVISIBLE);
            if (known)progressLine.setProgress((int)Math.min(1000,1000d*elapsedMs/totalMs));
        }

        private TextView metric(int labelResource) {
            LinearLayout line=columns?new LinearLayout(MainActivity.this):metricRow();
            if (columns)line.setOrientation(LinearLayout.VERTICAL);
            line.setPadding(0,dp(3),0,dp(3));
            line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            TextView label = styledText(tr(labelResource), 14, false);
            label.setTextColor(MUTED);
            label.setPaddingRelative(0,0,columns?0:dp(10),columns?dp(2):0);
            if (columns) label.setGravity(Gravity.CENTER);
            line.addView(label,columns?new LinearLayout.LayoutParams(-1,-2):new LinearLayout.LayoutParams(0,-2,1));
            TextView value = styledText("", 16, false);
            value.setTypeface(Typeface.create("sans-serif-medium",
                    preferences.getBoolean("bold_text", false) ? Typeface.BOLD : Typeface.NORMAL));
            value.setGravity(columns?Gravity.CENTER:Gravity.END);
            value.setFontFeatureSettings("'tnum'");
            line.addView(value,new LinearLayout.LayoutParams(columns?-1:-2,-2));
            metrics.addView(line,columns?new LinearLayout.LayoutParams(0,-2,1):new LinearLayout.LayoutParams(-1,-2));
            return value;
        }
    }

    private void cancelDescriptionLoads() {
        for (Future<?> load : descriptionLoads) load.cancel(true);
        descriptionLoads.clear();
    }

    private void showDescription() {
        text(tr(R.string.ui_book_description), 19, true);
        TextView status = text(tr(R.string.ui_looking_for_descriptions), 16, false);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        append(results, 0);

        String id = playback.activeId;
        String title = playback.bookTitle;
        String author = playback.author;
        String key = catalogKey(id) + "/descriptions/" + AppLanguage.locale().getLanguage()
                + "/" + preferences.getString("name", "");
        Daisy client = onlineLibrary() ? library : null;
        boolean libraryCard = client != null && client.isLogos();
        String site = libraryCard && !LogosReviews.supports(playback.bookSite)
                ? LogosReviews.cardFor(id) : playback.bookSite;
        String login = libraryCard ? logosLogin : "";
        String password = libraryCard ? logosPassword : "";
        boolean connected = hasNetwork();
        LinearLayout current = root;
        int[] pending = {0};
        for (BookDescription.Source source : BookDescription.Source.values()) {
            String sourceKey = key + "/" + source.name();
            BookDescription cached = descriptions.get(sourceKey);
            if (cached != null) {
                renderDescription(results, cached);
                status.setVisibility(View.GONE);
                continue;
            }
            if (!connected || (source == BookDescription.Source.CATALOG && client == null)
                    || (source == BookDescription.Source.LIBRARY_CARD && !LogosReviews.supports(site))) continue;
            pending[0]++;
            descriptionLoads.add(descriptionsWorker.submit(() -> {
                BookDescription found;
                try {
                    found = BookDescription.find(source, client, id, title, author, site, login, password);
                } catch (Exception error) {
                    found = null;
                }
                if (Thread.currentThread().isInterrupted()) return;
                BookDescription result = found;
                handler.post(() -> {
                    if (isDestroyed() || root != current || !id.equals(playback.activeId)) return;
                    pending[0]--;
                    if (result != null) {
                        descriptions.put(sourceKey, result);
                        renderDescription(results, result);
                        status.setVisibility(View.GONE);
                    } else if (results.getChildCount() == 0 && pending[0] == 0) {
                        status.setText(tr(R.string.ui_no_book_description_found));
                    }
                });
            }));
        }
        if (results.getChildCount() == 0 && pending[0] == 0) {
            status.setText(connected ? tr(R.string.ui_no_book_description_found) : tr(R.string.ui_connect_to_the_internet_to_look_for_descriptions));
        }
    }

    private void renderDescription(LinearLayout results, BookDescription result) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        TextView source = styledText(result.source, 16, true);
        source.setPadding(0, dp(8), 0, dp(4));
        section.addView(source);
        section.addView(styledText(result.text, 16, false));
        if (!result.url.isEmpty()) section.addView(button(tr(R.string.book_description_source, result.source),
                false, () -> openDescriptionSource(result.url)));
        if (result.wikipedia) section.addView(button(tr(R.string.ui_wikipedia_text_license_cc_by_sa_4_0), false,
                () -> openDescriptionSource("https://creativecommons.org/licenses/by-sa/4.0/")));
        results.addView(section);
    }


    private void openDescriptionSource(String address) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(address))); }
        catch (android.content.ActivityNotFoundException ignored) { message(tr(R.string.ui_no_browser_is_available_on_this_device)); }
    }

    private String catalogKey(String id) {
        String server = catalogAddress.isEmpty() ? preferences.getString("address", "") : catalogAddress;
        return "position/" + server + "/" + id;
    }

    private BookFacts cachedFacts(String id) {
        String key = catalogKey(id);
        return new BookFacts(preferences.getLong(key + "/duration", 0), preferences.getLong(key + "/bytes", 0));
    }

    private void rememberFacts(String key, BookFacts facts) {
        boolean durationChanged = facts.duration > 0 && facts.duration != preferences.getLong(key + "/duration", 0);
        boolean sizeChanged = facts.bytes > 0 && facts.bytes != preferences.getLong(key + "/bytes", 0);
        if (!durationChanged && !sizeChanged) return;
        SharedPreferences.Editor edit = preferences.edit();
        if (durationChanged) edit.putLong(key + "/duration", facts.duration);
        if (sizeChanged) edit.putLong(key + "/bytes", facts.bytes);
        edit.apply();
    }

    private void resetBookDetails() {
        catalogAddress = "";
        logosLogin = "";
        logosPassword = "";
        logosReviews = new LogosReviews();
        reviewCache.evictAll();
        detailsAttempts.evictAll();
    }

    private void scheduleVisibleDetails() {
        if (loadingDetails || handler.hasCallbacks(loadVisibleDetails)) return;
        if (bookRows.isEmpty() && playerDetailsRequest == null) return;
        handler.postDelayed(loadVisibleDetails, 120);
    }

    private void loadVisibleDetails() {
        if (loadingDetails || isDestroyed() || !onlineLibrary()) return;
        if (playerDetailsRequest != null) {
            Runnable request = playerDetailsRequest;
            playerDetailsRequest = null;
            request.run();
            return;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        android.graphics.Rect bounds = new android.graphics.Rect();
        for (BookRow row : bookRows) {
            String id = row.book.id;
            if (id.isEmpty() || !row.getGlobalVisibleRect(bounds) || row.facts().complete()) continue;
            Long recentAttempt = detailsAttempts.get(id);
            if (recentAttempt != null && now - recentAttempt < 60_000) continue;
            fetchBookDetails(id, LogosReviews.cardFor(id), row.facts(), null);
            return;
        }
    }

    private void fetchBookDetails(String id, String address, BookFacts known,
                                  java.util.function.Consumer<LogosReviews.Result> completed) {
        Daisy daisy = library;
        LogosReviews client = logosReviews;
        String login = logosLogin;
        String password = logosPassword;
        String key = catalogKey(id);
        LogosReviews.Result cached = reviewCache.get(address);
        loadingDetails = true;
        detailsAttempts.put(id, android.os.SystemClock.elapsedRealtime());
        reviewsWorker.execute(() -> {
            BookFacts facts = BookFacts.UNKNOWN;
            boolean logosCard = daisy.isLogos() && LogosReviews.supports(address);
            if (!known.complete()) {
                try { facts = BookFacts.fromDaisy(daisy.metadata(id)); }
                catch (Exception ignored) { }
                if (facts.bytes > 0 || facts.duration > 0) {
                    BookFacts available = facts;
                    handler.post(() -> {
                        if (!isDestroyed() && client == logosReviews) applyBookFacts(id, key, available);
                    });
                }
            }
            LogosReviews.Result card = cached;
            if (card == null && logosCard && (!known.withFallback(facts).complete() || completed != null)) {
                try { card = client.read(address, login, password); }
                catch (Exception ignored) { }
            }
            LogosReviews.Result result = card;
            BookFacts resolved = result == null ? facts : facts.withFallback(result.facts);
            if (known.duration == 0 && resolved.duration == 0) {
                try {
                    Document resources = daisy.resources(id, false);
                    long duration=0;
                    for(int length:trackTimings(daisy,id,resources,preferences)) {
                        if(length<=0){duration=0;break;}
                        duration+=length;
                    }
                    resolved = resolved.withFallback(new BookFacts(duration, 0));
                } catch (Exception ignored) { }
            }
            BookFacts missing = new BookFacts(known.duration == 0 ? resolved.duration : 0,
                    known.bytes == 0 ? resolved.bytes : 0);
            handler.post(() -> {
                loadingDetails = false;
                if (isDestroyed()) return;
                if (client == logosReviews) {
                    applyBookFacts(id, key, missing);
                    if (result != null) reviewCache.put(address, result);
                    if (completed != null) completed.accept(result);
                }
                scheduleVisibleDetails();
            });
        });
    }

    private void applyBookFacts(String id, String key, BookFacts facts) {
        BookFacts cached = cachedFacts(id);
        rememberFacts(key, cached.withFallback(facts));
        if (shelfTotals != null) shelfTotals.update(id, cached.withFallback(facts));
        for (BookRow row : bookRows) {
            if (id.equals(row.book.id)) row.refreshDetails();
        }
        if (id.equals(playback.activeId) && showingPlayer) updatePlayer();
    }

    private void showReviews(TextView weight, TextView rating, LinearLayout comments) {
        if (!onlineLibrary()) return;
        String id = playback.activeId;
        String address = LogosReviews.supports(playback.bookSite) ? playback.bookSite : LogosReviews.cardFor(id);
        boolean showReviews = library.isLogos() && LogosReviews.supports(address)
                && preferences.getBoolean("logos_reviews", true);
        LogosReviews.Result cached = reviewCache.get(address);
        if (showReviews && cached != null) renderReviews(cached, rating, comments);
        if (playerFacts().complete() && (!showReviews || cached != null)) return;
        if (showReviews && cached == null) {
            rating.setVisibility(View.VISIBLE);
            rating.setText(tr(R.string.ui_loading_reader_ratings));
        }
        LinearLayout current = root;
        playerDetailsRequest = () -> {
            LogosReviews.Result ready = reviewCache.get(address);
            if (ready != null && playerFacts().complete()) {
                if (showReviews && cached == null) renderReviews(ready, rating, comments);
                long bytes = playerFacts().bytes;
                weight.setText(tr(R.string.book_size, megabytes(bytes)));
                return;
            }
            fetchBookDetails(id, address, playerFacts(), result -> {
                if (root != current) return;
                long bytes = playerFacts().bytes;
                if (bytes > 0) weight.setText(tr(R.string.book_size, megabytes(bytes)));
                if (!showReviews || cached != null) return;
                if (result == null) {
                    rating.setText(tr(R.string.ui_reader_ratings_are_unavailable));
                } else {
                    renderReviews(result, rating, comments);
                }
            });
        };
        scheduleVisibleDetails();
    }

    private void renderReviews(LogosReviews.Result data, TextView rating, LinearLayout comments) {
        rating.setVisibility(View.VISIBLE);
        rating.setText(data.votes == 0 ? tr(R.string.ui_no_reader_ratings_yet) : String.format(AppLanguage.locale(),
                tr(R.string.ui_reader_rating_1f_out_of_5_d), (double) data.points / data.votes, data.votes));
        if (data.comments.isEmpty()) return;
        TextView heading = new TextView(this);
        heading.setText(tr(R.string.ui_comments));
        heading.setAccessibilityHeading(true);
        heading.setTextColor(INK);
        heading.setTextSize(fontSize(19));
        heading.setPadding(0, dp(10), 0, dp(5));
        comments.addView(heading);
        for (String review : data.comments) {
            TextView entry = new TextView(this);
            entry.setText(review);
            entry.setTextSize(fontSize(15));
            entry.setIncludeFontPadding(false);
            entry.setTextColor(INK);
            entry.setBackground(ReaderDesign.panel(palette,dp(14),dp(1),false));
            entry.setPadding(dp(9), dp(5), dp(9), dp(5));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.bottomMargin = dp(4);
            comments.addView(entry, params);
        }
    }

    private Button playerControl(String glyph, String label, boolean primary, Runnable callback) {
        Button view = icon(glyph, label, primary, callback);
        view.setMinHeight(touchSize(primary?64:48));
        view.setBackground(buttonSurface(primary,primary?40:16,0));
        ReaderDesign.lift(view,palette,dp(primary?7:1),primary);
        setIcon(view, glyph, primary, primary ? 32 : 27);
        return view;
    }

    private Button transportItem(String glyph, String label, boolean primary, Runnable callback) {
        Button view = playerControl(glyph, label, primary, callback);
        if (glyph.equals("↶") || glyph.equals("↷")) {
            boolean forward=glyph.equals("↷");
            int seconds=preferences.getInt(forward?"jump_forward":"jump_back",forward?30:15);
            ReaderDesign.SkipGlyph jump=new ReaderDesign.SkipGlyph(seconds,forward,INK,preferences.getBoolean("bold_text",false));
            android.graphics.drawable.LayerDrawable symbol=new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[]{jump});
            symbol.setLayerSize(0,dp(34),dp(34));
            symbol.setLayerGravity(0,Gravity.CENTER);
            view.setForeground(symbol);
        }
        view.setTooltipText(label);
        if (!primary) {
            view.setBackground(quietSurface());
            view.setElevation(0);
        }
        int diameter=touchSize(64);
        view.setLayoutParams(primary?new LinearLayout.LayoutParams(diameter,diameter)
                :new LinearLayout.LayoutParams(0,touchSize(52),1));
        return view;
    }

    private void arrangeTransport(LinearLayout transport) {
        int inner=getWindowManager().getCurrentWindowMetrics().getBounds().width()-dp(28);
        if (inner<4*touchSize(48)+touchSize(64)+dp(8)) {
            // Never shrink the five targets below the Android touch minimum.
            LinearLayout chapters=row();
            View previous=transport.getChildAt(0), next=transport.getChildAt(4);
            transport.removeView(next);
            transport.removeView(previous);
            chapters.addView(previous);
            chapters.addView(next);
            append(chapters,2);
        }
        transport.setClipChildren(false);
        transport.setPadding(0,dp(7),0,dp(7));
        append(transport,5);
    }

    private void refreshPlayerActions() {
        if (!showingPlayer) return;
        setIcon(saveBookButton, playback.added ? "✓" : "+", false, 27);
        saveBookButton.setContentDescription(playback.added ? tr(R.string.ui_remove_book) : tr(R.string.ui_add_book));
        saveBookButton.setEnabled(library != null);
        boolean downloaded = record("downloads", playback.activeId) != null;
        setIcon(downloadButton, downloaded ? "×" : "↓", false, 27);
        String shelf = recordKey("downloads");
        boolean active = downloads.isActive(shelf, playback.activeId);
        boolean waiting = downloads.findWaiting(shelf, playback.activeId) != null;
        downloadButton.setContentDescription(downloaded ? tr(R.string.ui_delete_downloaded_book)
                : active ? tr(R.string.ui_show_download_progress) : waiting ? tr(R.string.ui_book_queued_download_actions) : tr(R.string.ui_download_book));
        downloadButton.setStateDescription(active ? tr(R.string.ui_downloading_2) : waiting ? tr(R.string.ui_waiting_to_download) : null);
        downloadButton.setEnabled(downloaded || active || waiting || canStartDownload());
    }

    private void fragmentPicker() {
        String[] entries = new String[playback.tracks.size()];
        for (int i = 0; i < playback.tracks.size(); i++) {
            int duration = playback.tracks.get(i).duration;
            String name = playback.tracks.get(i).name;
            entries[i] = (i + 1) + ". " + (name.isEmpty() ? tr(R.string.ui_track) : name)
                    + (duration > 0 ? " · " + time(duration) : "");
        }
        dialog().setTitle(tr(R.string.ui_tracks_2) + playback.tracks.size())
                .setSingleChoiceItems(entries, playback.track, (dialog, choice) -> {
                    dialog.dismiss();
                    playback.selectTrack(choice, true);
                }).setNeutralButton(tr(R.string.ui_enter_number), (dialog, which) -> fragmentNumber())
                .setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private void fragmentNumber() {
        EditText number = new EditText(this);
        number.setHint(tr(R.string.ui_number_from_1_to) + playback.tracks.size());
        number.setInputType(InputType.TYPE_CLASS_NUMBER);
        number.setBackgroundTintList(null);
        number.setBackground(ReaderDesign.field(palette,dp(14),dp(1)));
        number.setTextColor(INK);
        number.setHintTextColor(MUTED);
        number.setTextSize(fontSize(16));
        number.setPaddingRelative(dp(14),dp(10),dp(14),dp(10));
        number.setMinHeight(touchSize(48));
        AlertDialog popup = dialog().setTitle(tr(R.string.ui_go_to_track)).setView(number)
                .setPositiveButton(tr(R.string.ui_go), null).setNegativeButton(tr(R.string.ui_cancel), null).show();
        popup.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            int index = parseInt(number.getText().toString(), 0) - 1;
            if (index < 0 || index >= playback.tracks.size()) {
                number.setError(tr(R.string.ui_enter_a_number_from_1_to) + playback.tracks.size());
                return;
            }
            popup.dismiss();
            playback.selectTrack(index, true);
        });
    }

    private void quickSpeed() {
        float[] values = {0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f, 4f};
        String[] labels = new String[values.length];
        for (int i = 0; i < values.length; i++) labels[i] = speedLabel(values[i]);
        dialog().setTitle(tr(R.string.ui_playback_speed)).setItems(labels, (popup, choice) -> setSpeed(values[choice]))
                .setNeutralButton(tr(R.string.ui_fine_adjustment), (popup, which) ->
                        chooseSpeed(tr(R.string.ui_playback_speed), playback.speed, this::setSpeed))
                .setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private void changeSpeed(int step) {
        setSpeed(Math.max(5, Math.min(40, Math.round(playback.speed * 10) + step)) / 10f);
    }

    private void setSpeed(float value) {
        playback.speed = value;
        speedValue.setText(tr(R.string.playback_speed, speedLabel(playback.speed)));
        speedValue.announceForAccessibility(speedValue.getText());
        if (playback.prepared && playback.player.isPlaying()) playback.applySpeed();
    }

    private interface SpeedChoice { void accept(float value); }

    private void chooseSpeed(String title, float current, SpeedChoice selected) {
        String[] labels = new String[36];
        for (int i = 0; i < labels.length; i++) labels[i] = speedLabel((i + 5) / 10f);
        dialog().setTitle(title)
                .setSingleChoiceItems(labels, Math.round(current * 10) - 5, (dialog, choice) -> {
                    dialog.dismiss();
                    selected.accept((choice + 5) / 10f);
                }).setNegativeButton(tr(R.string.ui_close), null).show();
    }

    private Runnable saveBookListPosition() {
        String heading = getTitle().toString();
        Runnable back = catalogBack;
        ArrayList<BookEntry> books = new ArrayList<>();
        BookAdapter adapter = (BookAdapter) returnableBookList.getAdapter();
        for (int i = 0; i < adapter.getCount(); i++) books.add(adapter.getItem(i));
        int first = returnableBookList.getFirstVisiblePosition();
        View firstRow = returnableBookList.getChildAt(0);
        int offset = firstRow == null ? 0 : firstRow.getTop() - returnableBookList.getPaddingTop();
        return () -> {
            if (back == null) screen(heading, "");
            else catalogScreen(heading, back);
            returnableBookList = mountBookList(true, books);
            if (books.isEmpty()) message(tr(R.string.ui_no_books_found));
            else returnableBookList.setSelectionFromTop(first, offset);
        };
    }

    private void leavePlayer() {
        if (returnFromPlayer != null) returnFromPlayer.run();
        else mainTab();
    }

    private void mainTab() {
        generation++;
        busy = false;
        if (selectedTab == 1) shelf(shelfTab);
        else if (selectedTab == 2) settings();
        else home();
    }

    private static String speedLabel(float speed) {
        return java.text.NumberFormat.getNumberInstance(AppLanguage.locale()).format(speed) + "×";
    }

    private void updatePlayer() {
        if (showingPlayer && playback.tracks==null) {
            shelf(1);
            message(tr(R.string.auto_deleted));
            return;
        }
        boolean playing = playback.prepared && playback.player.isPlaying();
        updateMiniPlayer(playing);
        if (!showingPlayer) {
            for(BookRow row:bookRows) if(row.meterKey.equals(playback.bookKey))
                row.updateMeter(row.facts().duration);
            return;
        }
        int position = playback.prepared ? playback.player.getCurrentPosition()
                : playback.savedPosition();
        String fragment = tr(R.string.ui_track_2) + (playback.track + 1) + tr(R.string.ui_of) + playback.tracks.size() + tr(R.string.ui_select);
        if (!fragment.contentEquals(fragmentButton.getText())) fragmentButton.setText(fragment);
        int duration = playback.prepared ? Math.max(0, playback.player.getDuration()) : 0;
        int fragmentDuration = duration > 0 ? duration : playback.tracks.get(playback.track).duration;
        BookFacts facts = playerFacts();
        PlaybackProgress progress = playback.timeline.read(
                playback.tracks, playback.track, position, fragmentDuration, facts.duration);
        long total = progress.duration;
        long approximate = total == 0 ? estimatedDuration(facts.bytes) : 0;
        long displayedTotal = total > 0 ? total : approximate > 0 ? approximate : PlaybackProgress.UNKNOWN;
        long remaining = progress.remaining;
        boolean approximateRemaining = remaining < 0 && approximate > 0
                && progress.elapsed >= 0 && progress.elapsed <= approximate;
        if (approximateRemaining) remaining = approximate - progress.elapsed;
        bookTiming.progress(progress.elapsed,displayedTotal);
        boolean sleeping=playback.sleepDeadline>android.os.SystemClock.elapsedRealtime();
        if (timerButton.getTag()==null || timerButton.isSelected()!=sleeping) {
            timerButton.setSelected(sleeping);
            timerButton.setTag(sleeping);
            timerButton.setBackground(sleeping?surface(TEAL):surface(CARD));
            setIcon(timerButton,"☾",sleeping,24);
            String timerLabel=tr(sleeping?R.string.ui_sleep_timer_on:R.string.ui_sleep_timer);
            timerButton.setContentDescription(timerLabel);
            timerButton.setTooltipText(timerLabel);
        }
        boolean bookChanged = updateTiming(bookTiming.elapsed, progress.elapsed, false);
        bookChanged |= updateTiming(bookTiming.remaining, remaining, approximateRemaining);
        bookChanged |= updateTiming(bookTiming.total, displayedTotal, approximate > 0);
        if (bookChanged) {
            bookTiming.panel.setContentDescription(tr(R.string.ui_book_listened_2) + spokenProgress(progress.elapsed)
                    + tr(R.string.ui_remaining_2) + (approximateRemaining ? tr(R.string.ui_approximately) : "") + spokenProgress(remaining)
                    + tr(R.string.ui_total_2) + (approximate > 0 ? tr(R.string.ui_approximately) : "") + spokenProgress(displayedTotal));
        }
        boolean trackChanged = updateTiming(trackTiming.elapsed, progress.fragmentElapsed, false);
        trackChanged |= updateTiming(trackTiming.remaining, progress.fragmentRemaining, false);
        if (trackChanged) {
            trackTiming.panel.setContentDescription(tr(R.string.ui_current_track_listened) + spokenProgress(progress.fragmentElapsed)
                    + tr(R.string.ui_remaining_2) + spokenProgress(progress.fragmentRemaining));
        }
        playButton.setEnabled(playback.player == null || playback.prepared);
        String control = playing ? tr(R.string.ui_pause_playback) : tr(R.string.ui_play);
        if (!control.contentEquals(playButton.getContentDescription())) {
            playButton.setContentDescription(control);
            playButton.setTooltipText(control);
            setIcon(playButton, playing ? "Ⅱ" : "▶", true, 32);
        }
        scrubber.setEnabled(duration > 0);
        scrubber.setMax(duration);
        if (!seeking) scrubber.setProgress(position);
    }

    private static boolean updateTiming(TextView view, long millis, boolean approximate) {
        String value = millis < 0 ? "—" : (approximate ? "≈\u00a0" : "") + time(millis);
        if (value.contentEquals(view.getText())) return false;
        view.setText(value);
        return true;
    }

    private String spokenProgress(long millis) {
        return millis < 0 ? tr(R.string.ui_unknown_3) : spokenTime(millis);
    }

    private BookFacts playerFacts() {
        BookFacts cached = cachedFacts(playback.activeId);
        return cached;
    }

    private static String time(long millis) {
        long seconds = millis / 1000;
        return seconds >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private String spokenTime(long millis) {
        long seconds = millis / 1000;
        int hours = (int) Math.min(Integer.MAX_VALUE, seconds / 3600);
        int minutes = (int) (seconds / 60 % 60);
        int remainder = (int) (seconds % 60);
        ArrayList<android.icu.util.Measure> parts = new ArrayList<>(3);
        if (hours > 0) parts.add(new android.icu.util.Measure(hours, android.icu.util.MeasureUnit.HOUR));
        if (minutes > 0) parts.add(new android.icu.util.Measure(minutes, android.icu.util.MeasureUnit.MINUTE));
        if (remainder > 0 || parts.isEmpty()) {
            parts.add(new android.icu.util.Measure(remainder, android.icu.util.MeasureUnit.SECOND));
        }
        return android.icu.text.MeasureFormat.getInstance(AppLanguage.locale(), android.icu.text.MeasureFormat.FormatWidth.WIDE)
                .formatMeasures(parts.toArray(new android.icu.util.Measure[0]));
    }

    private static int parseInt(String value, int fallback) {
        try { return Integer.parseInt(value); } catch (NumberFormatException error) { return fallback; }
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            boolean online=hasNetwork();
            if (screenVisible && radioPages.isEmpty() && isRootScreen()) {
                if (!online && networkWasAvailable && selectedTab==1 && shelfTab==0) {
                    generation++;
                    busy=false;
                    offlineShell=true;
                    shelf(1);
                }
                if (online && !networkWasAvailable && offlineHome && library!=null)home();
                updateConnectionNotice(online);
                networkWasAvailable=online;
            }
            if (screenVisible && statsRefresh != null && android.os.SystemClock.elapsedRealtime() >= nextStatsRefresh)
                statsRefresh.run();
            downloads.networkChanged(online);
            updateDownloadProgress();
            updatePlayer();
            handler.postDelayed(this, 1000);
        }
    };

    private interface Job<T> { T run() throws Exception; }
    private interface Result<T> { void accept(T value); }

    private <T> void request(String label, Job<T> job, Result<T> done) {
        request(label, job, done, null, false);
    }

    private <T> void request(String label, Job<T> job, Result<T> done, Runnable customRetry, boolean reconnecting) {
        if (busy) return;
        Runnable retry = customRetry != null ? customRetry : () -> request(label, job, done);
        if (!hasNetwork()) {
            libraryFailure(null, retry, reconnecting);
            return;
        }
        busy = true;
        int ticket = generation;
        LinearLayout current = root;
        message(label);
        worker.execute(() -> {
            try {
                T data = job.run();
                handler.post(() -> {
                    if (isDestroyed()) return;
                    if (ticket != generation || root != current) {
                        // A successful sign-in belongs to the account, not the screen that started it.
                        if (ticket==generation) busy=false;
                        if (reconnecting) done.accept(data);
                        return;
                    }
                    busy = false;
                    message("");
                    done.accept(data);
                });
            } catch (Exception failure) {
                handler.post(() -> {
                    if (ticket != generation) return;
                    busy = false;
                    if (root != current || isDestroyed()) return;
                    libraryFailure(failure, retry, reconnecting);
                });
            }
        });
    }

    @Override public void onBackPressed() {
        if (!handleBack()) super.onBackPressed();
    }

    private boolean handleBack() {
        if (!radioPages.isEmpty()) {
            closeRadioPage(false);
            return true;
        }
        if (tr(R.string.ui_app_icon_2).contentEquals(getTitle())) {
            appearanceSettings();
            return true;
        }
        if (tr(R.string.ui_gplv3_license).contentEquals(getTitle()) || tr(R.string.ui_lkf_decoder_mit_license).contentEquals(getTitle())) {
            licenses();
            return true;
        }
        if (tr(R.string.ui_license_and_book_rights).contentEquals(getTitle())
                || tr(R.string.about_app).contentEquals(getTitle())) {
            settings();
            return true;
        }
        if (tr(R.string.ui_add_account).contentEquals(getTitle()) || tr(R.string.ui_account_details).contentEquals(getTitle())) {
            generation++;
            busy = false;
            accountsScreen();
            return true;
        }
        if (showingPlayer) {
            generation++;
            busy = false;
            leavePlayer();
            return true;
        }
        if (catalogBack != null) {
            goBackInCatalog();
            return true;
        }
        if (library == null) {
            if (offlineShell && !isRootScreen()) mainTab();
            else return false;
        } else {
            generation++;
            busy = false;
            if (isRootScreen() && selectedTab == 0) moveTaskToBack(true);
            else mainTab();
        }
        return true;
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        if (!radioPages.isEmpty()) {
            ArrayList<Bundle> savedPages = new ArrayList<>();
            for (RadioScreen radio : radioPages) {
                Bundle saved = new Bundle();
                radio.saveState(saved);
                savedPages.add(0,saved);
            }
            out.putParcelableArrayList("radioPage",savedPages);
        }
        out.putString("account", recordKey("downloads"));
        out.putInt("tab", selectedTab);
        out.putInt("shelf", shelfTab);
        out.putString("settings", settingsPage);
        out.putInt("statsPeriod",statsPeriod);
        out.putString("search", currentSearch);
        out.putString("query", libraryQuery == null ? libraryQueryText : libraryQuery.getText().toString());
        out.putInt("scroll", root != null && root.getChildAt(0) instanceof ScrollView
                ? ((ScrollView) root.getChildAt(0)).getScrollY() : 0);
        if (returnableBookList != null && returnableBookList.getCount() > 0) {
            out.putInt("row", returnableBookList.getFirstVisiblePosition());
            View row = returnableBookList.getChildAt(0);
            if (row != null) out.putInt("rowOffset", row.getTop() - returnableBookList.getPaddingTop());
        }
        if (showingPlayer && playback.activeId != null) {
            out.putString("player", playback.activeId);
            out.putString("playerTitle", playback.bookTitle);
        }
        ArrayList<Bundle> path = new ArrayList<>();
        for (CatalogPage node = currentCatalog; node != null && path.size() < 32; node = node.parent) {
            Bundle step = new Bundle();
            step.putString("heading", node.heading);
            step.putInt("scroll", node.parentScroll);
            if (node.question != null) {
                step.putString("type", node.question.getLocalName());
                step.putString("question", node.question.getAttribute("id"));
                if (node.choice != null) step.putString("choice", node.choice.getAttribute("id"));
                else step.putString("answer", node.answer);
            }
            path.add(0, step);
        }
        if (!path.isEmpty() && path.get(0).getString("type") == null) out.putParcelableArrayList("catalog", path);
    }

    private boolean restoreConnectedScreen() {
        Bundle state = restoreScreen;
        restoreScreen = null;
        if (state == null || !recordKey("downloads").equals(state.getString("account"))) return false;
        libraryQueryText = state.getString("query", "");
        restoreListRow = state.getInt("row", -1);
        restoreListOffset = state.getInt("rowOffset");
        int scroll = state.getInt("scroll");
        if (state.getInt("tab") == 1) shelf(state.getInt("shelf"));
        else if (state.getInt("tab") == 2) restoreSettings(state.getString("settings", ""));
        else home();
        restoreCatalogScroll(scroll);
        if (state.getString("player", "").equals(playback.activeId) && playback.tracks != null) {
            playerScreen();
            restoreCatalogScroll(scroll);
            return true;
        }
        String book = state.getString("player", "");
        if (!book.isEmpty()) {
            restorePlayerId = book;
            openBook(state.getString("playerTitle", ""), book, false);
            return true;
        }
        ArrayList<Bundle> path = state.getParcelableArrayList("catalog");
        if (path != null && !path.isEmpty()) {
            Daisy client = library;
            request(tr(R.string.ui_loading_section), () -> replayCatalog(client, path),
                    node -> showRestoredCatalog(node, scroll));
        } else if (!state.getString("search", "").isEmpty()) {
            search(state.getString("search"));
        }
        return true;
    }

    private void restoreSettings(String page) {
        switch (page) {
            case "accounts": accountsScreen(); break;
            case "playback": playbackSettings(); break;
            case "appearance": appearanceSettings(); break;
            case "storage": storageSettings(); break;
            case "sync": syncSettings(); break;
            case "statistics": statistics(); break;
            default: settings();
        }
    }

    private CatalogPage replayCatalog(Daisy client, ArrayList<Bundle> path) throws Exception {
        CatalogPage page = new CatalogPage(null, null, null, "", client);
        page.heading = path.get(0).getString("heading", tr(R.string.ui_catalog));
        for (int i = 1; i < path.size(); i++) {
            Bundle step = path.get(i);
            Element question = findCatalogId(page.serverDocument, step.getString("type"), step.getString("question"));
            String choiceId = step.getString("choice");
            Element choice = choiceId == null ? null : findCatalogId(question, "choice", choiceId);
            page = new CatalogPage(page, question, choice, step.getString("answer", ""), client);
            page.heading = step.getString("heading", tr(R.string.ui_catalog));
            page.parentScroll = step.getInt("scroll");
        }
        return page;
    }

    private Element findCatalogId(org.w3c.dom.Node scope, String type, String id) throws java.io.IOException {
        for (Element element : Daisy.elements(scope, type)) {
            if (element.getAttribute("id").equals(id)) return element;
        }
        throw new java.io.IOException(tr(R.string.ui_could_not_load_the_list_from_the_server));
    }

    private void showRestoredCatalog(CatalogPage node, int scroll) {
        showCatalog(node, node.heading, node.parent == null ? this::home
                : () -> showRestoredCatalog(node.parent, node.parentScroll), scroll);
    }

    private void restoreBookListViewport() {
        if (returnableBookList == null || returnableBookList.getCount() == 0 || restoreListRow < 0) return;
        returnableBookList.setSelectionFromTop(Math.min(restoreListRow, returnableBookList.getCount() - 1), restoreListOffset);
        restoreListRow = -1;
    }

    @Override protected void onStart() {
        super.onStart();
        screenVisible = true;
        offerInstall();
        RadioService.changed=radioChanged;
        updateRadioBar();
        nearby().attach(syncUi);
        if (radioPages.isEmpty() && "sync".equals(settingsPage)) syncSettings();
        if (statsRefresh != null) statsRefresh.run();
        if (!radioPages.isEmpty()) radioPages.peek().start();
    }

    private void showRadioTab(int tab) {
        if (tab == 1) shelf(0);
        else if (tab == 2) settings();
        else home();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent.getBooleanExtra("showRadio",false)) {
            intent.removeExtra("showRadio");
            openRadio(false);
            return;
        }
        if (intent.getBooleanExtra("showDownloads", false)) {
            generation++;
            busy = false;
            shelf(1);
            intent.removeExtra("showDownloads");
        }
        if (Intent.ACTION_MAIN.equals(intent.getAction())) playback.notifications.restoreVisibility();
        if (playback.notifications.shouldResume(intent)) resumeFromNotification();
        playback.refreshNotification();
    }

    private void resumeFromNotification() {
        JSONObject book = playback.notifications.selection();
        String id = book.optString("id");
        if (id.isEmpty()) return;
        if (id.equals(playback.activeId) && playback.tracks != null) {
            if (playback.prepared) playback.startPlayback();
            else if (playback.player == null) playback.togglePlayback();
            resumeBookId = null;
            return;
        }
        resumeBookId = id;
        JSONObject downloaded = record("downloads", id);
        if (downloaded != null) openDownloaded(downloaded);
        else if (onlineLibrary()) openBook(book.optString("title"), id, !book.optBoolean("added"));
        else if (!hasNetwork()) message(tr(R.string.ui_connect_to_the_internet_to_resume_this_book));
    }

    private void requestNotificationPermission(boolean explicit) {
        if (android.os.Build.VERSION.SDK_INT < 33 || !preferences.getBoolean(PlaybackNotifications.PREFERENCE, true)
                || checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        if (explicit || !preferences.getBoolean("notification_permission_requested", false)) {
            preferences.edit().putBoolean("notification_permission_requested", true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == NOTIFICATION_REQUEST) {
            playback.notifications.invalidate();
            playback.refreshNotification();
        }
    }

    @Override protected void onStop() {
        screenVisible = false;
        if (RadioService.changed==radioChanged) RadioService.changed=null;
        nearby().detach(syncUi);
        if (pairPrompt!=null) pairPrompt.dismiss();
        MediaUsage.flush();
        if (!radioPages.isEmpty()) radioPages.peek().stop();
        if (!preferences.getBoolean("background", true)) playback.pausePlayback();
        playback.savePosition();
        super.onStop();
    }

    @Override protected void onDestroy() {
        disposeRadioPages();
        generation++;
        handler.removeCallbacks(tick);
        handler.removeCallbacks(loadVisibleDetails);
        playback.savePosition();
        playback.detach(playbackChanged);
        worker.shutdownNow();
        shelfWorker.shutdownNow();
        downloads.detach(downloadListener);
        reviewsWorker.shutdownNow();
        popularWorker.shutdownNow();
        cancelDescriptionLoads();
        descriptionsWorker.shutdownNow();
        super.onDestroy();
    }


}

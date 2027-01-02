package org.libretale.reader;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import static org.libretale.reader.AppLanguage.tr;
import org.libretale.reader.RadioCatalog.Station;

final class RadioScreen extends ContextWrapper {
    static final int PLAYER = 0, SETTINGS = 1, STATIONS = 2, CHECK = 3;
    final int mode;
    private final Activity host;
    private boolean disposed;

    RadioScreen(Activity host,int mode,Bundle state,RadioScreen previous) {
        super(host);
        this.host = host;
        this.mode = mode;
        if (previous != null && !previous.busy && previous.loaded) {
            catalog = previous.catalog;
            all = previous.all;
            loaded = true;
        }
        create(state);
    }

    LinearLayout content() { return page; }
    private boolean isDestroyed() { return disposed || host.isDestroyed(); }
    private boolean isFinishing() { return disposed || host.isFinishing(); }
    private void runOnUiThread(Runnable action) {
        host.runOnUiThread(() -> { if (!isDestroyed()) action.run(); });
    }
    private WindowManager getWindowManager() { return host.getWindowManager(); }
    void dispose() {
        stop();
        disposed = true;
        request++;
        categoryRequest++;
    }

    static boolean handles(int code) { return code == IMPORT || code == EXPORT; }

    private static final int IMPORT = 11, EXPORT = 12;
    private final int[] fields = {R.string.radio_name, R.string.radio_country, R.string.radio_genre,
            R.string.radio_language, R.string.radio_url, R.string.radio_optional_tags};
    private final int[] categories = {R.string.radio_countries, R.string.radio_genres, R.string.radio_languages, R.string.radio_tags};
    private final String[] selected = {"","","",""};
    private final Button[] categoryButtons = new Button[categories.length];
    private LinearLayout directory;
    private RadioCatalog catalog;
    private boolean loaded;
    private List<Station> all = Collections.emptyList(), visible = Collections.emptyList();
    private String exportUrl;
    private ReaderTheme theme;
    private float scale, font;
    private boolean manage, settingsOnly, busy;
    private LinearLayout page;
    private TextView count, now;
    private ImageButton control;
    private Button check, hide, restoreAll;
    private TextView report;
    private final Runnable checkChanged = this::showCheck;
    private EditText search;
    private ListView list;
    private int request;
    private Set<String> manuallyHidden;
    private Set<String> favorites;
    private boolean favoritesOnly;
    private ImageButton favoriteButton;
    private ImageButton shuffle;
    private Button restart;
    private ProgressBar progress;
    private boolean dashboard, bold;
    private TextView phase, percent, timing, current;
    private Button passed, failed;
    private final Map<String,String> stationNames = new HashMap<>();
    private final Runnable clockTick = this::tickCheck;

    private int dp(int size) { return Math.round(size * scale); }

    private TextView label(String value, int size) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextColor(theme.ink);
        text.setTextSize(size * font);
        if (bold) text.setTypeface(Typeface.DEFAULT_BOLD);
        text.setPadding(dp(6), dp(5), dp(6), dp(5));
        return text;
    }

    private Button button(String title, Runnable click) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setSingleLine(false);
        button.setLetterSpacing(0);
        button.setHyphenationFrequency(android.text.Layout.HYPHENATION_FREQUENCY_NONE);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        if (manage) button.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        button.setTextColor(new android.content.res.ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled},new int[0]},
                new int[]{theme.muted,theme.ink}));
        button.setTextSize(15 * font);
        button.setPaddingRelative(dp(12),dp(9),dp(12),dp(9));
        button.setStateListAnimator(null);
        button.setElevation(0);
        if (bold) button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setMinHeight(Math.max(dp(48), Math.round(48 * getResources().getDisplayMetrics().density)));
        button.setBackgroundTintList(null);
        button.setBackground(new android.graphics.drawable.InsetDrawable(
                ReaderDesign.interactive(theme,card(false),dp(15),dp(1)),0,dp(2),0,dp(2)));
        button.setOnClickListener(v -> click.run());
        return button;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        layout.setBaselineAligned(false);
        page.addView(layout, -1, -2);
        return layout;
    }

    private GradientDrawable card(boolean highlighted) {
        return ReaderDesign.panel(theme,dp(15),dp(1),highlighted);
    }

    private android.graphics.drawable.Drawable icon(int resource, int size) {
        android.graphics.drawable.Drawable image = getDrawable(resource).mutate();
        image.setTint(theme.accent);
        image.setBounds(0,0,dp(size),dp(size));
        return image;
    }

    private boolean pairedFilters;

    private void categoryLabel(int index,int total,String selection) {
        Button button=categoryButtons[index];
        String name=tr(categories[index]);
        boolean active=!selection.isEmpty();
        String value=active?selection:java.text.NumberFormat.getIntegerInstance(AppLanguage.locale()).format(total);
        String prefix=name+(pairedFilters?"\n":" · ");
        android.text.SpannableString label=new android.text.SpannableString(prefix+value);
        label.setSpan(new android.text.style.ForegroundColorSpan(active?theme.accent:theme.muted),
                prefix.length(),label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (!bold) label.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                0,name.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        button.setText(label);
        if (button.isSelected()!=active) {
            button.setSelected(active);
            button.setBackground(ReaderDesign.interactive(theme,card(active),dp(15),dp(1)));
        }
    }

    private void directoryHeader() {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        directory = new LinearLayout(this);
        directory.setOrientation(LinearLayout.VERTICAL);
        directory.setPadding(0,dp(8),0,dp(3));
        if (manage) {
            check = button("", this::openCheck);
            header.addView(check,-1,-2);
            report = label("",14);
            header.addView(report);
        }
        header.addView(directory);
        int[] icons = {R.drawable.ic_radio_globe, R.drawable.ic_radio_genres, R.drawable.ic_radio_languages, R.drawable.ic_radio_tag};
        int available=getWindowManager().getCurrentWindowMetrics().getBounds().width()-dp(28);
        TextView probe=label("",15);
        probe.setTypeface(Typeface.DEFAULT_BOLD);
        pairedFilters=available>=dp(292);
        for (int title:categories)
            if (probe.getPaint().measureText(tr(title))+dp(53)>available/2f) pairedFilters=false;
        LinearLayout pair=null;
        for (int i = 0; i < categories.length; i++) {
            int index = i;
            Button entry = button(tr(categories[i]), () -> chooseCategory(index));
            entry.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            entry.setTextSize(15*font);
            entry.setPaddingRelative(dp(11),dp(8),dp(10),dp(8));
            entry.setCompoundDrawablesRelative(icon(icons[i],21),null,
                    pairedFilters?null:icon(R.drawable.ic_catalog_next,18),null);
            entry.setCompoundDrawablePadding(dp(8));
            entry.setBackground(ReaderDesign.interactive(theme,card(false),dp(15),dp(1)));
            if (pairedFilters) {
                if (i%2==0) {
                    pair=new LinearLayout(this);
                    pair.setBaselineAligned(false);
                    LinearLayout.LayoutParams line=new LinearLayout.LayoutParams(-1,-2);
                    line.bottomMargin=dp(6);
                    directory.addView(pair,line);
                }
                LinearLayout.LayoutParams column=new LinearLayout.LayoutParams(0,-1,1);
                if (i%2==0) column.setMarginEnd(dp(6));
                pair.addView(entry,column);
            } else {
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
                params.bottomMargin = dp(5);
                directory.addView(entry,params);
            }
            categoryButtons[i] = entry;
        }
        header.addView(count);
        list.addHeaderView(header,null,false);
    }

    private void cell(LinearLayout row, View view) {
        row.addView(view, new LinearLayout.LayoutParams(0, -2, 1));
    }

    private void create(Bundle state) {
        SharedPreferences prefs = getSharedPreferences("reader", MODE_PRIVATE);
        manuallyHidden = new HashSet<>(prefs.getStringSet("hidden_radio", Collections.emptySet()));
        favorites = prefs.getStringSet("radio_favorites",Collections.emptySet());
        favoritesOnly = state != null && state.getBoolean("favoritesOnly");
        theme = new ReaderTheme(ReaderTheme.fromStoredSelection(prefs.getInt("theme",-1)), prefs.getBoolean("high_contrast",false));
        scale = getResources().getDisplayMetrics().density * prefs.getFloat("interface_scale",1f);
        font = prefs.getFloat("font_scale",1f);
        bold = prefs.getBoolean("bold_text",false);
        dashboard = mode == CHECK;
        settingsOnly = dashboard || mode == SETTINGS;
        manage = mode != PLAYER;
        if (catalog == null) catalog = new RadioCatalog(this);
        RadioCheck.init(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(10),0,dp(10),0);
        String title = tr(dashboard ? R.string.scan_title : settingsOnly ? R.string.radio_settings
                : manage ? R.string.radio_manage : R.string.radio);
        page.setAccessibilityPaneTitle(title);
        ReaderDesign.enter(page,theme,dp(7));
        LinearLayout top = row();
        TextView heading = label(title,23);
        ReaderDesign.heading(heading,theme,dp(1));
        heading.setPaddingRelative(dp(4),dp(12),dp(4),dp(10));
        heading.setAccessibilityHeading(true);
        cell(top, heading);
        count = label("",14);
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        count.setTextColor(theme.muted);
        list = new ListView(this);
        if (state != null) exportUrl = state.getString("export");
        if (settingsOnly) {
            if (dashboard) checkScreen();
            else settingsScreen();
            loadInitial();
            return;
        }
        LinearLayout tools = row();
        search = new EditText(this);
        search.setHint(tr(R.string.radio_search_tags));
        search.setSingleLine();
        search.setTextColor(theme.ink);
        search.setHintTextColor(theme.muted);
        search.setTextSize(16 * font);
        search.setMinHeight(touch());
        search.setPadding(dp(10),0,dp(6),0);
        GradientDrawable outline = searchOutline();
        search.setBackgroundTintList(null);
        search.setBackground(outline);
        search.setCompoundDrawablePadding(dp(8));
        search.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> {
            int available=r-l-search.getPaddingLeft()-search.getPaddingRight();
            float hint=search.getPaint().measureText(tr(R.string.radio_search_tags));
            boolean showIcon=available>=hint+dp(30);
            if ((search.getCompoundDrawablesRelative()[0]!=null)!=showIcon)
                search.setCompoundDrawablesRelative(showIcon?icon(R.drawable.ic_search,20):null,null,null,null);
            String prompt=tr(available<hint?R.string.ui_search:R.string.radio_search_tags);
            if (!prompt.contentEquals(search.getHint())) search.setHint(prompt);
        });
        cell(tools,search);
        favoriteButton = toolbarIcon(tools,R.drawable.ic_radio_star,R.string.radio_favorites, () -> {
            favoritesOnly = !favoritesOnly;
            updateFavoritesButton();
            filter();
        });
        updateFavoritesButton();
        if (!manage) {
            toolbarIcon(tools,R.drawable.ic_radio_recent,R.string.radio_recent,this::showHistory);
            shuffle = toolbarIcon(tools,R.drawable.ic_radio_shuffle,R.string.radio_shuffle,this::shuffleStation);
            shuffle.setEnabled(false);
        }
        list.setDivider(new android.graphics.drawable.ColorDrawable(theme.paper));
        list.setDividerHeight(dp(5));
        directoryHeader();
        list.setAdapter(adapter);
        if (!manage) list.setOnItemLongClickListener((parent,v,index,id) -> {
            Station station = (Station) parent.getItemAtPosition(index);
            if (station == null || busy) return false;
            stationMenu(station);
            return true;
        });
        list.setOnItemClickListener((parent,v,index,id) -> {
            Station station = (Station) parent.getItemAtPosition(index);
            if (station == null) return;
            if (manage) stationMenu(station);
            else play(station.values[0],station.values[4]);
        });
        page.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout player = row();
        player.setBackground(card(true));
        player.setPadding(dp(6),dp(4),dp(6),dp(4));
        now = label("",15);
        now.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        now.setMaxLines(3);
        now.setEllipsize(android.text.TextUtils.TruncateAt.END);
        now.setCompoundDrawablesRelative(icon(R.drawable.ic_radio,22),null,null,null);
        now.setCompoundDrawablePadding(dp(10));
        now.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        cell(player,now);
        control = toolbarIcon(player,R.drawable.ic_play,R.string.ui_play, () -> {
            if (!RadioService.url.isEmpty()) stopService(new Intent(this,RadioService.class));
            else if (!lastUrl.isEmpty()) play(lastName,lastUrl);
        });
        control.setImageTintList(android.content.res.ColorStateList.valueOf(theme.onAccent));
        control.setBackgroundTintList(android.content.res.ColorStateList.valueOf(theme.accent));
        if (manage) player.setVisibility(View.GONE);
        if (state != null) {
            exportUrl = state.getString("export");
            search.setText(state.getString("search"));
            for (int i=0;i<categories.length;i++) selected[i] = state.getString("filter"+i,"");
        }
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(android.text.Editable s) { filter(); }
        });
        loadInitial();
    }

    private void section(LinearLayout body, int title) {
        TextView heading = label(tr(title),18);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setTextColor(theme.accent);
        heading.setAccessibilityHeading(true);
        heading.setPadding(dp(6),dp(14),dp(6),dp(6));
        body.addView(heading);
    }

    private void openCheck() {
        if (busy) return;
        if (!settingsOnly && !RadioCheck.running && !RadioCheck.paused() && !visible.isEmpty() && visible.size() < all.size()) {
            confirmCheck();
            return;
        }
        ((MainActivity)host).openRadioSettingsPage(CHECK,null);
    }

    private void checkScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout summary = new LinearLayout(this);
        summary.setOrientation(LinearLayout.VERTICAL);
        summary.setBackground(card(false));
        ReaderDesign.lift(summary,theme,dp(2),false);
        summary.setPadding(dp(10),dp(10),dp(10),dp(10));
        body.addView(summary,-1,-2);
        phase = label("",17);
        phase.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        phase.setTypeface(Typeface.DEFAULT_BOLD);
        summary.addView(phase);
        percent = label("",32);
        percent.setTypeface(Typeface.DEFAULT_BOLD);
        percent.setTextColor(theme.accent);
        summary.addView(percent);
        progress = new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);
        ReaderDesign.progress(progress,theme,dp(8));
        progress.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        summary.addView(progress,-1,dp(16));
        report = label("",16);
        summary.addView(report);
        timing = label("",15);
        timing.setTextColor(theme.muted);
        summary.addView(timing);
        current = label("",14);
        current.setMaxLines(2);
        current.setEllipsize(android.text.TextUtils.TruncateAt.END);
        summary.addView(current);
        body.addView(count);
        check = button("",this::startCheck);
        check.setTextColor(theme.onAccent);
        check.setBackground(ReaderDesign.interactive(theme,ReaderDesign.primary(theme,dp(15)),dp(15),dp(1)));
        ReaderDesign.lift(check,theme,dp(3),true);
        body.addView(check,-1,-2);
        restart = button(tr(R.string.radio_restart),this::confirmCheck);
        body.addView(restart,-1,-2);
        section(body,R.string.scan_results);
        passed = button("",() -> showStations(false));
        failed = button("",() -> showStations(true));
        body.addView(passed,-1,-2);
        body.addView(failed,-1,-2);
        TextView hint = label(tr(R.string.scan_hint),14);
        hint.setTextColor(theme.muted);
        body.addView(hint);
    }

    private void shuffleStation() {
        if (busy || visible.isEmpty()) return;
        int index = java.util.concurrent.ThreadLocalRandom.current().nextInt(visible.size());
        if (visible.get(index).values[4].equals(RadioService.url)) {
            if (visible.size() == 1) {
                toast(R.string.radio_only_current);
                return;
            }
            int offset = java.util.concurrent.ThreadLocalRandom.current().nextInt(1,visible.size());
            index = (index + offset) % visible.size();
        }
        Station station = visible.get(index);
        play(station.values[0],station.values[4]);
    }

    private void showHistory() {
        if (busy) return;
        List<String> recent = RadioHistory.recent(this);
        Map<String,Station> byUrl = new HashMap<>();
        for (Station station : all) {
            if (manuallyHidden.contains(RadioCatalog.identity(station))) continue;
            if (RadioCheck.hidden() && RadioCheck.unavailable(station.values[4])) continue;
            byUrl.put(station.values[4],station);
        }
        List<Station> stations = new ArrayList<>();
        for (String url : recent) {
            Station station = byUrl.get(url);
            if (station != null) stations.add(station);
        }
        Dialog history = new Dialog(this);
        LinearLayout items = new LinearLayout(this);
        items.addView(settingsLink(R.string.songs,R.drawable.ic_radio_genres,() -> {
            history.dismiss();
            songHistory();
        }),-1,-2);
        if (stations.isEmpty()) items.addView(label(tr(R.string.radio_recent_empty),15));
        for (Station station : stations) {
            boolean active = station.values[4].equals(RadioService.url);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setPadding(dp(8),dp(6),dp(8),dp(6));
            item.setMinimumHeight(dp(56));
            item.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(theme.light ? 0x22000000 : 0x22FFFFFF),card(active),null));
            TextView title = label(station.values[0],17);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            if (active) title.setTextColor(theme.accent);
            title.setCompoundDrawablesRelative(icon(active ? R.drawable.ic_radio : R.drawable.ic_play,18),null,null,null);
            title.setCompoundDrawablePadding(dp(8));
            item.addView(title);
            String detail = (active ? RadioService.status + " · " : "") + station.filters[0][0]
                    + " · " + String.join(", ",station.filters[1]);
            TextView subtitle = label(detail,14);
            subtitle.setTextColor(theme.muted);
            subtitle.setPaddingRelative(dp(32),0,dp(6),dp(5));
            item.addView(subtitle);
            item.setContentDescription(station.values[0] + ". " + detail);
            item.setScreenReaderFocusable(true);
            item.setFocusable(true);
            item.setOnLongClickListener(v -> {
                history.dismiss();
                stationMenu(station);
                return true;
            });
            item.setOnClickListener(v -> {
                history.dismiss();
                if (!station.values[4].equals(RadioService.url)) play(station.values[0],station.values[4]);
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
            params.bottomMargin = dp(5);
            items.addView(item,params);
        }
        showPanel(history,tr(R.string.radio_recent),items);
    }

    private void showPanel(Dialog dialog,String titleText,LinearLayout items) {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(12),dp(12),dp(12),dp(12));
        panel.setAccessibilityPaneTitle(titleText);
        GradientDrawable surface = card(false);
        surface.setCornerRadius(dp(22));
        panel.setBackground(surface);
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBaselineAligned(false);
        TextView heading = label(titleText,19);
        heading.setMaxLines(2);
        heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        heading.setContentDescription(titleText);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setAccessibilityHeading(true);
        cell(header,heading);
        toolbarIcon(header,R.drawable.ic_shelf_close,R.string.ui_close,dialog::dismiss);
        panel.addView(header,-1,-2);
        ScrollView scroll = new ScrollView(this);
        items.setOrientation(LinearLayout.VERTICAL);
        items.setPadding(0,dp(8),0,0);
        scroll.addView(items);
        panel.addView(scroll,new LinearLayout.LayoutParams(-1,-2,1));
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        window.setDimAmount(0.54f);
        dialog.show();
        android.graphics.Rect bounds = getWindowManager().getCurrentWindowMetrics().getBounds();
        int width = Math.min(dp(480),Math.round(bounds.width() * 0.92f));
        if (bounds.height()>bounds.width() && bounds.width()<dp(640)) {
            window.setGravity(Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL);
            WindowManager.LayoutParams attrs=window.getAttributes();
            attrs.y=dp(12);
            window.setAttributes(attrs);
        }
        int maxHeight = Math.round(bounds.height() * 0.84f);
        panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight,View.MeasureSpec.AT_MOST));
        window.setLayout(width,panel.getMeasuredHeight());
    }

    private void showStations(boolean unavailable) {
        List<String> names = RadioCheck.results(unavailable);
        for (int i = 0; i < names.size(); i++) {
            String url = names.get(i);
            String name = stationNames.get(url);
            names.set(i,name != null ? name : android.net.Uri.parse(url).getHost());
        }
        dialog().setTitle(tr(unavailable ? R.string.scan_failed : R.string.scan_passed,names.size()))
                .setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_list_item_1,names) {
                    @Override public View getView(int position,View recycled,ViewGroup parent) {
                        TextView row = recycled instanceof TextView ? (TextView) recycled : label("",16);
                        row.setText(getItem(position));
                        row.setPaddingRelative(dp(16),dp(12),dp(16),dp(12));
                        row.setBackground(card(false));
                        row.setMinHeight(touch());
                        return row;
                    }
                },null)
                .setNegativeButton(android.R.string.ok,null).show();
    }

    private AlertDialog.Builder dialog() {
        return new ReaderDialog(host,theme,scale,font);
    }

    private Button settingsAction(int title,int art,Runnable action) {
        Button entry = button(tr(title),action);
        entry.setCompoundDrawablesRelative(icon(art,20),null,null,null);
        entry.setCompoundDrawablePadding(dp(10));
        return entry;
    }

    private Button settingsLink(int title, int artwork, Runnable open) {
        Button link = button(tr(title),open);
        link.setCompoundDrawablesRelative(icon(artwork,20),null,icon(R.drawable.ic_catalog_next,18),null);
        link.setCompoundDrawablePadding(dp(10));
        return link;
    }

    private Switch reportPlays;

    private static final class WaitForRefresh extends IOException {
        final long seconds;
        WaitForRefresh(long ms) { seconds = (ms + 999) / 1000; }
    }

    private List<Station> updateDirectory() throws IOException {
        SharedPreferences prefs = getSharedPreferences("radio_browser",MODE_PRIVATE);
        long now = System.currentTimeMillis();
        long wait = prefs.getLong("next",0) - now;
        if (wait > 0 && wait <= RadioBrowser.REFRESH_MS) throw new WaitForRefresh(wait);
        try {
            List<Station> updated = catalog.refresh(all);
            prefs.edit().putLong("next",System.currentTimeMillis() + RadioBrowser.REFRESH_MS).apply();
            RadioBrowser.invalidate();
            return updated;
        } catch (IOException error) {
            prefs.edit().putLong("next",System.currentTimeMillis() + 60_000L).apply();
            throw error;
        }
    }

    private final Map<String,Switch> radioOptions = new HashMap<>();

    private void option(LinearLayout body,String key,int title,boolean fallback) {
        Switch toggle = new Switch(this);
        radioOptions.put(key,toggle);
        toggle.setText(tr(title));
        toggle.setTextSize(15*font);
        toggle.setTextColor(theme.ink);
        toggle.setBackground(ReaderDesign.interactive(theme,card(false),dp(15),dp(1)));
        toggle.setPaddingRelative(dp(12),dp(10),dp(12),dp(10));
        toggle.setMinHeight(touch());
        toggle.setSingleLine(false);
        toggle.setSwitchPadding(dp(10));
        int[][] states = {{android.R.attr.state_checked},{}};
        toggle.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{theme.accent,theme.muted}));
        toggle.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{ReaderTheme.mix(theme.surface,theme.accent,40),theme.border}));
        toggle.setChecked(RadioExtras.prefs(this).getBoolean(key,fallback));
        toggle.setOnCheckedChangeListener((v,on) -> {
            RadioExtras.prefs(this).edit().putBoolean(key,on).apply();
            if (!on && "logos".equals(key)) RadioExtras.clearLogos();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin = dp(5);
        body.addView(toggle,params);
    }

    private void songHistory() {
        Dialog window = new Dialog(this);
        LinearLayout items = new LinearLayout(this);
        org.json.JSONArray history = RadioExtras.songs(this);
        if (history.length()==0) items.addView(label(tr(R.string.no_songs),15));
        for (int i=0;i<history.length();i++) {
            org.json.JSONObject item = history.optJSONObject(i);
            if (item==null) continue;
            String date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                    java.text.DateFormat.SHORT,AppLanguage.locale()).format(new Date(item.optLong("time")));
            infoField(items,R.string.song_label,item.optString("song")+"\n"+item.optString("station")+" · "+date);
        }
        if (history.length()>0) stationAction(window,items,R.string.erase_songs,R.drawable.ic_delete,
                () -> dialog().setTitle(tr(R.string.erase_songs)).setNegativeButton(tr(R.string.ui_cancel),null)
                        .setPositiveButton(tr(R.string.ui_delete),(d,i) -> RadioExtras.prefs(this).edit().remove("songs").apply()).show());
        showPanel(window,tr(R.string.songs),items);
    }

    private void quality(Station station) {
        String base = station.values[4];
        String key = "quality/"+station.uuid;
        SharedPreferences prefs = RadioExtras.prefs(this);
        Dialog window = new Dialog(this);
        LinearLayout items = new LinearLayout(this);
        String chosen = prefs.getString(key,base);
        Button original = button(tr(R.string.default_stream),() -> {
            prefs.edit().remove(key).apply();
            window.dismiss();
            play(station.values[0],base);
        });
        if (base.equals(chosen)) original.setTextColor(theme.accent);
        items.addView(original,-1,-2);
        TextView status = label(tr(R.string.station_more),14);
        items.addView(status);
        showPanel(window,tr(R.string.stream_quality),items);
        RadioCatalog.worker.execute(() -> {
            try {
                List<Map<String,String>> variants = RadioBrowser.variants(station);
                runOnUiThread(() -> {
                    if (!window.isShowing()) return;
                    status.setText(tr(R.string.no_variants));
                    for (Map<String,String> row : variants) {
                        String link = row.get("url_resolved");
                        String rate = row.getOrDefault("bitrate","0");
                        String description = row.getOrDefault("codec","") + ("0".equals(rate) ? "" : " · "+tr(R.string.kbps,rate));
                        if (link.equals(base)) {
                            original.setText(getString(R.string.stream_description,tr(R.string.default_stream),description));
                            continue;
                        }
                        status.setVisibility(View.GONE);
                        Button choice = button(description+"\n"+android.net.Uri.parse(link).getHost(),() -> {
                            prefs.edit().putString(key,link).apply();
                            window.dismiss();
                            play(station.values[0],base);
                        });
                        choice.setSelected(link.equals(chosen));
                        if (choice.isSelected()) choice.setTextColor(theme.accent);
                        items.addView(choice,-1,-2);
                    }
                });
            } catch (Exception e) { runOnUiThread(() -> status.setText(tr(R.string.station_offline))); }
        });
    }

    private void settingsScreen() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        page.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        body.addView(count);
        section(body,R.string.ui_playback);
        option(body,"reconnect",R.string.retry_radio,true);
        option(body,"metadata",R.string.metadata_option,true);
        option(body,"logos",R.string.logos_option,false);
        TextView networkHint = label(tr(R.string.metadata_hint),14);
        networkHint.setTextColor(theme.muted);
        body.addView(networkHint);
        body.addView(settingsLink(R.string.songs,R.drawable.ic_radio_genres,this::songHistory),-1,-2);
        section(body,R.string.radio_directory);
        body.addView(settingsLink(R.string.radio_manage,R.drawable.ic_radio, () -> {
            if (!busy) ((MainActivity)host).openRadioSettingsPage(STATIONS,null);
        }),-1,-2);
        body.addView(settingsAction(R.string.radio_add_station,R.drawable.ic_add, () -> { if (!busy) edit(null); }),-1,-2);
        body.addView(settingsAction(R.string.radio_refresh,R.drawable.ic_radio_refresh, () -> {
            if (!busy) work(this::updateDirectory,R.string.radio_updated);
        }),-1,-2);
        section(body,R.string.radio_availability);
        check = settingsLink(R.string.scan_title,R.drawable.ic_radio_recent,this::openCheck);
        body.addView(check,-1,-2);
        report = label("",14);
        report.setTextColor(theme.muted);
        body.addView(report);
        hide = button("", () -> {
            if (busy) return;
            RadioCheck.toggle();
            showCheck();
            toast(RadioCheck.hidden() ? R.string.radio_hidden : R.string.radio_shown_failed);
        });
        body.addView(hide,-1,-2);
        TextView explanation = label(tr(R.string.radio_hide_help),14);
        explanation.setTextColor(theme.muted);
        body.addView(explanation);
        restoreAll = settingsAction(R.string.radio_restore_all,R.drawable.ic_radio_show, () -> {
            manuallyHidden = Collections.emptySet();
            getSharedPreferences("reader",MODE_PRIVATE).edit().remove("hidden_radio").apply();
            if (RadioCheck.hidden()) RadioCheck.toggle();
            showCheck();
            toast(R.string.radio_shown);
        });
        body.addView(restoreAll,-1,-2);
        section(body,R.string.radio_transfer);
        body.addView(settingsAction(R.string.radio_import,R.drawable.ic_download, () -> {
            if (!busy) host.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),IMPORT);
        }),-1,-2);
        body.addView(settingsAction(R.string.radio_export_all,R.drawable.ic_radio_export, () -> export(null)),-1,-2);
        section(body,R.string.rb_source);
        SharedPreferences browser = getSharedPreferences("radio_browser",MODE_PRIVATE);
        reportPlays = new Switch(this);
        reportPlays.setText(tr(R.string.rb_share));
        reportPlays.setTextSize(15 * font);
        reportPlays.setTextColor(theme.ink);
        reportPlays.setBackground(ReaderDesign.interactive(theme,card(false),dp(15),dp(1)));
        reportPlays.setPaddingRelative(dp(12),dp(10),dp(12),dp(10));
        reportPlays.setMinHeight(touch());
        reportPlays.setSingleLine(false);
        reportPlays.setSwitchPadding(dp(10));
        int[][] states = {{android.R.attr.state_checked},{}};
        reportPlays.setThumbTintList(new android.content.res.ColorStateList(states,new int[]{theme.accent,theme.muted}));
        reportPlays.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{ReaderTheme.mix(theme.surface,theme.accent,40),theme.border}));
        reportPlays.setChecked(browser.getBoolean(RadioBrowser.REPORT,false));
        reportPlays.setOnCheckedChangeListener((v,enabled) -> browser.edit().putBoolean(RadioBrowser.REPORT,enabled).apply());
        body.addView(reportPlays,-1,-2);
        TextView privacy = label(tr(R.string.rb_privacy),14);
        privacy.setTextColor(theme.muted);
        body.addView(privacy);
        section(body,R.string.radio_data);
        Button clear = button(tr(R.string.radio_clear),this::confirmClear);
        clear.setCompoundDrawablesRelative(icon(R.drawable.ic_delete,20),null,null,null);
        clear.setCompoundDrawablePadding(dp(10));
        body.addView(clear,-1,-2);
    }

    private void confirmClear() {
        if (busy) return;
        Dialog prompt = new Dialog(this);
        prompt.requestWindowFeature(Window.FEATURE_NO_TITLE);
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16),dp(8),dp(16),dp(16));
        section(body,R.string.radio_clear);
        body.addView(label(tr(R.string.radio_clear_info),15));
        body.addView(button(tr(R.string.ui_cancel),prompt::dismiss),-1,-2);
        Button confirm = button(tr(R.string.radio_clear_confirm),() -> {
            prompt.dismiss();
            RadioService.clear(this);
            RadioCheck.pause();
            work(() -> {
                List<Station> empty = catalog.clear();
                RadioCheck.clear();
                new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                    MediaUsage.flush();
                    ((ReaderApplication)getApplicationContext()).libraryStore().clearRadioMetrics();
                });
                RadioBrowser.invalidate();
                RadioExtras.clearLogos();
                getSharedPreferences("radio_browser",MODE_PRIVATE).edit().clear().apply();
                SharedPreferences.Editor editor = getSharedPreferences("reader",MODE_PRIVATE).edit();
                RadioHistory.clear(editor);
                for (String key:getSharedPreferences("reader",MODE_PRIVATE).getAll().keySet())
                    if (key.startsWith("fav_sync/")) editor.remove(key);
                editor.remove("hidden_radio").remove("radio_favorites").apply();
                return empty;
            },R.string.radio_cleared);
        });
        confirm.setTextColor(theme.light ? 0xFF992020 : 0xFFFFB4AB);
        body.addView(confirm,-1,-2);
        scroll.addView(body);
        prompt.setContentView(scroll);
        GradientDrawable surface = card(false);
        prompt.getWindow().setBackgroundDrawable(surface);
        prompt.show();
        int width = getWindowManager().getCurrentWindowMetrics().getBounds().width();
        prompt.getWindow().setLayout(Math.min(dp(460),Math.round(width * 0.92f)),-2);
    }

    void saveState(Bundle state) {
        state.putInt("mode",mode);
        state.putString("export",exportUrl);
        state.putBoolean("favoritesOnly",favoritesOnly);
        if (settingsOnly) return;
        state.putString("search",search.getText().toString());
        for (int i=0;i<categories.length;i++) state.putString("filter"+i,selected[i]);
    }

    private String lastName = "", lastUrl = "";
    private void play(String name,String url) {
        lastName = name;
        lastUrl = url;
        search.clearFocus();
        getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(search.getWindowToken(),0);
        Intent playback = new Intent(this,RadioService.class).putExtra("name",name).putExtra("url",url);
        SharedPreferences prefs = RadioExtras.prefs(this);
        for (Station station : all) {
            if (!url.equals(station.values[4])) continue;
            if (!catalog.isLocal(station) && !station.uuid.isEmpty()) {
                playback.putExtra("logoUuid",station.uuid);
                playback.putExtra("stream",prefs.getString("quality/"+station.uuid,url));
                if (prefs.getBoolean(RadioBrowser.REPORT,false)) playback.putExtra("stationuuid",station.uuid);
            }
            break;
        }
        startForegroundService(playback);
    }

    void start() {
        SharedPreferences prefs = getSharedPreferences("reader",MODE_PRIVATE);
        manuallyHidden = prefs.getStringSet("hidden_radio",Collections.emptySet());
        favorites = prefs.getStringSet("radio_favorites",Collections.emptySet());
        RadioCheck.listener = checkChanged;
        showCheck();
        if (dashboard) page.postDelayed(clockTick,1000);
        if (manage) return;
        player();
    }

    void stop() {
        page.removeCallbacks(clockTick);
        if (RadioCheck.listener == checkChanged) RadioCheck.listener = null;
    }

    private void startCheck() {
        if (RadioCheck.running) {
            RadioCheck.pause();
            showCheck();
            return;
        }
        if (RadioCheck.paused()) {
            RadioCheck.resume(this);
            showCheck();
            return;
        }
        confirmCheck();
    }

    private void confirmCheck() {
        if (busy || all.isEmpty() || RadioCheck.running) return;
        AlertDialog.Builder prompt = dialog().setTitle(tr(R.string.radio_check))
                .setMessage(tr(R.string.radio_check_info))
                .setNegativeButton(tr(R.string.ui_cancel),null)
                .setPositiveButton(tr(R.string.radio_check_all,all.size()),(dialog,which) -> {
                    RadioCheck.start(this,all);
                    showCheck();
                    if (!dashboard) openCheck();
                });
        if (!settingsOnly && !visible.isEmpty() && visible.size() < all.size()) {
            prompt.setNeutralButton(tr(R.string.radio_check_results,visible.size()),(dialog,which) -> {
                RadioCheck.start(this,visible);
                showCheck();
                    if (!dashboard) openCheck();
            });
        }
        prompt.show();
    }

    private void tickCheck() {
        if (RadioCheck.running) showCheck();
        page.postDelayed(clockTick,1000);
    }

    private String duration(long millis) {
        long seconds = (millis + 999) / 1000;
        return android.text.format.DateUtils.formatElapsedTime(seconds);
    }

    private void showCheck() {
        if (!manage) {
            if (!RadioCheck.running) filter();
            return;
        }
        int total = RadioCheck.total;
        int done = RadioCheck.checked;
        int errors = RadioCheck.failures;
        boolean running = RadioCheck.running;
        boolean paused = RadioCheck.paused();
        boolean complete = total > 0 && done >= total && !running;
        int state = running ? (RadioCheck.cancelled ? R.string.radio_pausing : R.string.scan_running)
                : paused ? (RadioCheck.offline ? R.string.scan_offline : R.string.scan_paused)
                : complete ? R.string.scan_complete : R.string.scan_ready;
        if (!dashboard) {
            check.setText(tr(R.string.scan_title));
            report.setText(total == 0 ? tr(R.string.scan_summary) :
                    tr(state) + " · " + tr(R.string.radio_progress,done,total,errors));
            if (settingsOnly) {
                restoreAll.setEnabled(!manuallyHidden.isEmpty() || RadioCheck.hidden());
                hide.setText(tr(RadioCheck.hidden() ? R.string.radio_restore_failed : R.string.radio_hide_failed,
                        RadioCheck.unavailableCount()));
                hide.setEnabled(!running && (RadioCheck.hidden() || RadioCheck.unavailableCount() > 0));
            }
            if (!running) adapter.notifyDataSetChanged();
            return;
        }
        String status = tr(state);
        if (!status.contentEquals(phase.getText())) phase.setText(status);
        percent.setText(java.text.NumberFormat.getPercentInstance(AppLanguage.locale())
                .format(total == 0 ? 0 : Math.floor(100.0 * done / total) / 100));
        progress.setMax(Math.max(1,total));
        progress.setProgress(done);
        report.setText(total == 0 ? tr(R.string.scan_summary) : tr(R.string.scan_counts,done,total,total-done));
        String time = "";
        if (RadioCheck.elapsed() > 0) time = tr(R.string.scan_elapsed,duration(RadioCheck.elapsed()));
        if (running || paused) {
            long estimate = RadioCheck.remainingMillis();
            time += "\n" + (estimate < 0 ? tr(R.string.scan_calculating) : tr(R.string.scan_eta,duration(estimate)));
        } else if (complete && RadioCheck.finishedAt > 0) {
            time += "\n" + tr(R.string.scan_finished,java.text.DateFormat.getDateTimeInstance(
                    java.text.DateFormat.SHORT,java.text.DateFormat.SHORT,AppLanguage.locale())
                    .format(new Date(RadioCheck.finishedAt)));
        }
        if (running && RadioCheck.currentLimit > 0) {
            int reason = RadioCheck.limitReason;
            time += "\n" + tr(R.string.scan_limit,RadioCheck.currentLimit);
            if (reason != 0) time += " · " + tr(reason);
            if (RadioCheck.hostLimited) time += "\n" + tr(R.string.scan_host_limit);
        }
        timing.setText(time.trim());
        timing.setVisibility(time.isEmpty() ? View.GONE : View.VISIBLE);
        String name = stationNames.get(RadioCheck.nextUrl());
        current.setVisibility(name == null ? View.GONE : View.VISIBLE);
        if (name != null) current.setText(paused ? tr(R.string.scan_next,name)
                : tr(R.string.scan_parallel,RadioCheck.inFlight,name));
        check.setText(tr(running ? (RadioCheck.cancelled ? R.string.radio_pausing : R.string.radio_pause)
                : paused ? R.string.radio_resume : complete ? R.string.radio_restart : R.string.scan_start));
        check.setEnabled(running ? !RadioCheck.cancelled : paused || (!busy && !all.isEmpty()));
        restart.setVisibility(paused ? View.VISIBLE : View.GONE);
        passed.setText(tr(R.string.scan_passed,done-errors));
        failed.setText(tr(R.string.scan_failed,errors));
        passed.setEnabled(done > errors && RadioCheck.hasDetails());
        failed.setEnabled(errors > 0 && RadioCheck.hasDetails());
    }

    void refreshPlayback() { if (!manage && !disposed) player(); }

    private void player() {
        boolean live = !RadioService.url.isEmpty();
        if (live) {
            lastName = RadioService.name;
            lastUrl = RadioService.url;
        }
        now.setText(lastUrl.isEmpty() ? "" : lastName + "\n" + RadioService.status);
        String action=tr(live ? R.string.radio_stop : R.string.ui_play);
        if (!action.equals(control.getTag())) {
            control.setImageDrawable(icon(live ? R.drawable.ic_stop : R.drawable.ic_play,24));
            control.setContentDescription(action);
            control.setTooltipText(action);
            control.setTag(action);
        }
        ((View)now.getParent()).setVisibility(live || lastUrl.isEmpty() ? View.GONE : View.VISIBLE);
        adapter.notifyDataSetChanged();
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        public int getCount() { return visible.size(); }
        public Station getItem(int position) { return visible.get(position); }
        public long getItemId(int position) { return position; }
        public View getView(int position,View recycled,ViewGroup parent) {
            LinearLayout item = (LinearLayout)recycled;
            if (item == null) {
                item = new LinearLayout(RadioScreen.this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(8),dp(5),dp(8),dp(5));
                item.setMinimumHeight(Math.max(touch(),dp(52)));
                item.setScreenReaderFocusable(true);
                TextView title = label("",17);
                title.setTypeface(Typeface.DEFAULT_BOLD);
                title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                title.setPaddingRelative(dp(6),dp(5),dp(6),dp(2));
                item.addView(title);
                TextView detail = label("",14);
                detail.setTextColor(theme.muted);
                detail.setPaddingRelative(dp(6),dp(2),dp(6),dp(5));
                item.addView(detail);
            }
            Station station = getItem(position);
            if (!manage) {
                item.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View host,
                            android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(host,info);
                        info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                                android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK,tr(R.string.radio_actions)));
                    }

                    @Override public boolean performAccessibilityAction(View host,int action,Bundle args) {
                        if (action == android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK && !busy) {
                            stationMenu(station);
                            return true;
                        }
                        return super.performAccessibilityAction(host,action,args);
                    }
                });
            }
            boolean playing = station.values[4].equals(RadioService.url);
            item.setBackground(ReaderDesign.interactive(theme,card(playing),dp(15),dp(1)));
            TextView title = (TextView)item.getChildAt(0);
            title.setTextColor(playing ? theme.accent : theme.ink);
            boolean favorite = favorites.contains(RadioCatalog.identity(station));
            title.setText(favorite ? "★  " + station.values[0] : station.values[0]);
            title.setContentDescription(favorite ? station.values[0] + ". " + tr(R.string.radio_favorites) : null);
            title.setCompoundDrawablesRelative(playing ? icon(R.drawable.ic_radio,18) : null,null,null,null);
            title.setCompoundDrawablePadding(dp(7));
            title.setTag(null);
            if (!catalog.isLocal(station)) RadioExtras.logo(title,station,dp(36));
            item.setStateDescription(playing ? RadioService.status : null);
            boolean unavailable = manage && RadioCheck.unavailable(station.values[4]);
            String prefix = manage && manuallyHidden.contains(RadioCatalog.identity(station))
                    ? tr(R.string.radio_hidden_one) + " · " : "";
            if (unavailable) prefix += tr(R.string.radio_unavailable) + " · ";
            ((TextView)item.getChildAt(1)).setText(prefix + station.subtitle);
            return item;
        }
    };

    private void filter() {
        if (busy) return;
        if (shuffle != null) shuffle.setEnabled(false);
        int ticket = ++request;
        String[] words = search.getText().toString().trim().toLowerCase(Locale.ROOT).split("[,\\s]+");
        String[] active = selected.clone();
        List<Station> snapshot = all;
        boolean ignoreFailed = !manage && RadioCheck.hidden();
        Set<String> hidden = manuallyHidden;
        Set<String> favoritesFilter = favoritesOnly ? favorites : null;
        RadioCatalog.worker.execute(() -> {
            List<Station> matches = new ArrayList<>();
            outer: for (Station station : snapshot) {
                if (favoritesFilter != null && !favoritesFilter.contains(RadioCatalog.identity(station))) continue;
                if (!manage && hidden.contains(RadioCatalog.identity(station))) continue;
                if (ignoreFailed && RadioCheck.unavailable(station.values[4])) continue;
                for (String word : words) if (!station.matches(word)) continue outer;
                for (int i=0;i<categories.length;i++) {
                    if (!active[i].isEmpty() && !Arrays.asList(station.filters[i]).contains(active[i])) continue outer;
                }
                matches.add(station);
            }
            int[] totals = new int[categories.length];
            for (int i = 0; i < categories.length; i++) {
                Set<String> groups = new HashSet<>();
                for (Station station : matches) Collections.addAll(groups, station.filters[i]);
                totals[i] = groups.size();
            }
            runOnUiThread(() -> {
                if (ticket != request || isDestroyed()) return;
                if (directory != null) {
                    for (int i = 0; i < categories.length; i++) {
                        categoryLabel(i,totals[i],active[i]);
                    }
                }
                visible = matches;
                if (shuffle != null) {
                    shuffle.setEnabled(!matches.isEmpty());
                    shuffle.setAlpha(matches.isEmpty() ? 0.45f : 1f);
                }
                adapter.notifyDataSetChanged();
                list.setSelection(0);
                String summary = favoritesFilter != null && favoritesFilter.isEmpty()
                        ? tr(R.string.radio_empty_favorites) : tr(R.string.radio_count,matches.size());
                for (String value : active) if (!value.isEmpty()) summary += " · " + value;
                count.setText(summary);
            });
        });
    }

    private GradientDrawable searchOutline() {
        return ReaderDesign.field(theme,dp(15),dp(1));
    }

    private int touch() {
        return Math.max(dp(48),Math.round(48 * getResources().getDisplayMetrics().density));
    }

    private ImageButton toolbarIcon(LinearLayout parent,int drawable,int description,Runnable action) {
        int size = touch();
        int inset = (size - dp(24)) / 2;
        ImageButton view = new ImageButton(this);
        view.setBackgroundTintList(null);
        view.setBackground(ReaderDesign.interactive(theme,card(false),dp(15),dp(1)));
        view.setScaleType(ImageView.ScaleType.FIT_CENTER);
        view.setPadding(inset,inset,inset,inset);
        view.setImageDrawable(icon(drawable,24));
        view.setContentDescription(tr(description));
        view.setTooltipText(tr(description));
        view.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size,size);
        params.setMarginStart(dp(6));
        parent.addView(view,params);
        return view;
    }

    private void updateFavoritesButton() {
        favoriteButton.setSelected(favoritesOnly);
        favoriteButton.setImageTintList(android.content.res.ColorStateList.valueOf(
                favoritesOnly ? theme.onAccent : theme.accent));
        favoriteButton.setBackground(ReaderDesign.interactive(theme,
                favoritesOnly?ReaderDesign.primary(theme,dp(15)):card(false),dp(15),dp(1)));
    }

    private int favoriteAction(Station station) {
        return favorites.contains(RadioCatalog.identity(station))
                ? R.string.radio_remove_favorite : R.string.radio_add_favorite;
    }

    void syncFavorites() {
        Set<String> updated=getSharedPreferences("reader",MODE_PRIVATE)
                .getStringSet("radio_favorites",Collections.emptySet());
        if (updated.equals(favorites)) return;
        favorites=updated;
        if (manage || adapter==null) return;
        if (favoritesOnly) filter(); else adapter.notifyDataSetChanged();
    }

    private void toggleFavorite(Station station) {
        Set<String> next = new HashSet<>(favorites);
        String key = RadioCatalog.identity(station);
        if (!next.add(key)) next.remove(key);
        favorites = next;
        getSharedPreferences("reader",MODE_PRIVATE).edit().putStringSet("radio_favorites",next)
                .putLong("fav_sync/"+key,next.contains(key) ? System.currentTimeMillis() : -System.currentTimeMillis()).apply();
        ((ReaderApplication)getApplicationContext()).syncChanged();
        if (favoritesOnly) filter();
        else adapter.notifyDataSetChanged();
    }

    private int categoryRequest;

    private void chooseCategory(int index) {
        if (busy) return;
        int ticket = ++categoryRequest;
        int version = request;
        List<Station> snapshot = all;
        String[] words = search.getText().toString().trim().toLowerCase(Locale.ROOT).split("[,\\s]+");
        String[] active = selected.clone();
        Set<String> only = favoritesOnly ? favorites : null;
        Set<String> hidden = manuallyHidden;
        boolean ignoreFailed = !manage && RadioCheck.hidden();
        RadioCatalog.worker.execute(() -> {
            Map<String,Integer> choices = new HashMap<>();
            outer: for (Station station : snapshot) {
                if (only != null && !only.contains(RadioCatalog.identity(station))) continue;
                if (!manage && hidden.contains(RadioCatalog.identity(station))) continue;
                if (ignoreFailed && RadioCheck.unavailable(station.values[4])) continue;
                for (String word : words) if (!station.matches(word)) continue outer;
                for (int i = 0; i < categories.length; i++) {
                    if (i != index && !active[i].isEmpty()
                            && !Arrays.asList(station.filters[i]).contains(active[i])) continue outer;
                }
                for (String group : station.filters[index]) choices.merge(group,1,Integer::sum);
            }
            List<String> sorted = new ArrayList<>(choices.keySet());
            Collections.sort(sorted,java.text.Collator.getInstance(AppLanguage.locale()));
            runOnUiThread(() -> {
                if (ticket != categoryRequest || version != request || isFinishing() || isDestroyed()) return;
                showCategory(index,choices,sorted);
            });
        });
    }

    private static String categorySearchKey(String text) {
        return text.toLowerCase(Locale.ROOT).replace('ё','е');
    }

    private void showCategory(int index,Map<String,Integer> choices,List<String> sorted) {
            String chosen = selected[index];
            if (!chosen.isEmpty() && !choices.containsKey(chosen)) sorted.add(0,chosen);
            sorted.add(0,"");
            int checked = sorted.indexOf(chosen);
            LinearLayout title = new LinearLayout(this);
            title.setOrientation(LinearLayout.VERTICAL);
            TextView heading = label(tr(categories[index]),20);
            heading.setTextColor(theme.accent);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            heading.setAccessibilityHeading(true);
            heading.setPadding(dp(20),dp(18),dp(20),dp(12));
            title.addView(heading,-1,-2);
            ArrayAdapter<String> options = new ArrayAdapter<String>(this,android.R.layout.simple_list_item_single_choice,
                    new ArrayList<>(sorted)) {
                @Override public View getView(int position, View recycled, ViewGroup parent) {
                    CheckedTextView option = (CheckedTextView)super.getView(position,recycled,parent);
                    String item = getItem(position);
                    option.setText(item.isEmpty() ? tr(R.string.radio_any) : item + " · " + choices.getOrDefault(item,0));
                    boolean active = item.equals(chosen);
                    option.setChecked(active);
                    option.setTextColor(active ? theme.accent : theme.ink);
                    option.setTextSize(16 * font);
                    option.setCheckMarkTintList(android.content.res.ColorStateList.valueOf(active ? theme.accent : theme.muted));
                    option.setBackground(ReaderDesign.interactive(theme,card(active),dp(15),dp(1)));
                    option.setMinHeight(Math.max(touch(),dp(52)));
                    option.setLayoutParams(new AbsListView.LayoutParams(-1,-2));
                    option.setSingleLine(false);
                    option.setPaddingRelative(dp(20),dp(12),dp(16),dp(12));
                    return option;
                }
            };
            EditText query = new EditText(this);
            int hint = categories[index] == R.string.radio_countries ? R.string.radio_find_country
                    : categories[index] == R.string.radio_languages ? R.string.radio_find_language
                    : categories[index] == R.string.radio_tags ? R.string.radio_find_tag : 0;
            if (hint != 0) {
                query.setSingleLine();
                query.setHint(tr(hint));
                query.setHintTextColor(theme.muted);
                query.setTextColor(theme.ink);
                query.setTextSize(16 * font);
                query.setMinHeight(touch());
                query.setPaddingRelative(dp(12),0,dp(12),0);
                query.setCompoundDrawablesRelative(icon(R.drawable.ic_search,20),null,null,null);
                query.setCompoundDrawablePadding(dp(8));
                query.setBackgroundTintList(null);
                query.setBackground(searchOutline());
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
                params.setMargins(dp(16),0,dp(16),dp(10));
                title.addView(query,params);
            }
            AlertDialog dialog = dialog().setCustomTitle(title)
                    .setSingleChoiceItems(options,checked,(window,i) -> {
                        selected[index] = options.getItem(i);
                        window.dismiss();
                        filter();
                    }).setNegativeButton(tr(R.string.ui_cancel),null).show();
            dialog.getListView().setSelection(checked);
            if (query.getParent() != null) {
                dialog.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
                dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                        | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
                query.addTextChangedListener(new android.text.TextWatcher() {
                    public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
                    public void onTextChanged(CharSequence s,int start,int before,int count) {}
                    public void afterTextChanged(android.text.Editable s) {
                        String needle = categorySearchKey(s.toString().trim());
                        List<String> matches = new ArrayList<>();
                        for (String item : sorted) {
                            if (item.isEmpty() || needle.isEmpty() || categorySearchKey(item).contains(needle))
                                matches.add(item);
                        }
                        options.setNotifyOnChange(false);
                        options.clear();
                        options.addAll(matches);
                        options.notifyDataSetChanged();
                        ListView list = dialog.getListView();
                        list.clearChoices();
                        int selectedIndex = matches.indexOf(chosen);
                        if (selectedIndex >= 0) list.setItemChecked(selectedIndex,true);
                        list.setSelection(0);
                    }
                });
            }
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(theme.accent);
    }

    private void toggleHidden(Station station) {
        String key = RadioCatalog.identity(station);
        Set<String> next = new HashSet<>(manuallyHidden);
        boolean hiding = next.add(key);
        if (!hiding) next.remove(key);
        getSharedPreferences("reader",MODE_PRIVATE).edit().putStringSet("hidden_radio",next).apply();
        manuallyHidden = next;
        toast(hiding ? R.string.radio_hidden_one : R.string.radio_restored);
        if (manage) adapter.notifyDataSetChanged();
        else filter();
    }

    private void stationAction(Dialog dialog, LinearLayout items, int title, int artwork, Runnable action) {
        Button entry = button(tr(title), () -> {
            dialog.dismiss();
            action.run();
        });
        entry.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        entry.setCompoundDrawablePadding(dp(12));
        android.graphics.drawable.Drawable image = icon(artwork,21);
        if (title == R.string.ui_delete) {
            int warning = theme.light ? 0xFF992020 : 0xFFFFB4AB;
            entry.setTextColor(warning);
            image.setTint(warning);
        }
        entry.setCompoundDrawablesRelative(image,null,null,null);
        items.addView(entry,-1,-2);
    }

    private void infoField(LinearLayout body,int caption,String text) {
        if (text == null || text.isEmpty()) return;
        TextView key = label(tr(caption),14);
        key.setPaddingRelative(dp(6),dp(10),dp(6),dp(2));
        key.setTextColor(theme.muted);
        TextView value = label(text,16);
        value.setPaddingRelative(dp(6),0,dp(6),dp(6));
        value.setTextIsSelectable(true);
        int copy = caption == R.string.station_homepage ? R.string.radio_copy_site
                : caption == R.string.radio_url ? R.string.radio_copy_stream
                : caption == R.string.station_url ? R.string.radio_copy_original : 0;
        body.addView(key,-1,-2);
        if (copy == 0) {
            body.addView(value,-1,-2);
            return;
        }
        LinearLayout line = new LinearLayout(this);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setBaselineAligned(false);
        cell(line,value);
        toolbarIcon(line,R.drawable.ic_copy,copy,() -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            clipboard.setPrimaryClip(ClipData.newPlainText(tr(caption),text));
            if (android.os.Build.VERSION.SDK_INT < 33) toast(R.string.radio_copied);
        });
        body.addView(line,-1,-2);
    }

    private String yesNo(boolean yes) { return tr(yes ? R.string.station_yes : R.string.station_no); }

    private void selectStationTag(Dialog dialog,String tag) {
        dialog.dismiss();
        Arrays.fill(selected,"");
        selected[3] = tag;
        favoritesOnly = false;
        updateFavoritesButton();
        if (search.length() == 0) filter();
        else search.setText("");
    }

    private void addTags(Dialog dialog,LinearLayout body,Set<String> seen,String tags) {
        int width = Math.min(dp(480),Math.round(getWindowManager().getCurrentWindowMetrics()
                .getBounds().width() * 0.92f)) - dp(32);
        LinearLayout row = null;
        int used = 0;
        for (String part : tags.split(",")) {
            String tag = part.trim().toLowerCase(Locale.ROOT);
            if (tag.isEmpty() || !seen.add(tag)) continue;
            if (seen.size() == 1) {
                TextView caption = label(tr(R.string.station_tags),14);
                caption.setTextColor(theme.muted);
                caption.setPaddingRelative(dp(6),dp(10),dp(6),dp(4));
                body.addView(caption,-1,-2);
            }
            Button chip = button(tag,() -> selectStationTag(dialog,tag));
            chip.setTextColor(theme.accent);
            chip.setGravity(Gravity.CENTER);
            chip.setMinWidth(dp(48));
            chip.setMinimumWidth(dp(48));
            chip.setMaxWidth(width);
            chip.setSelected(selected[3].equals(tag));
            chip.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.AT_MOST),
                    View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
            int size = chip.getMeasuredWidth();
            if (row == null || used + dp(6) + size > width) {
                row = new LinearLayout(this);
                row.setBaselineAligned(false);
                body.addView(row,-1,-2);
                used = 0;
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size,-2);
            if (used > 0) params.setMarginStart(dp(6));
            row.addView(chip,params);
            used += size + params.getMarginStart();
        }
    }

    private void stationInfo(Station station) {
        Dialog dialog = new Dialog(this);
        LinearLayout body = new LinearLayout(this);
        String stream = station.values[4];
        String id = RadioCatalog.identity(station);
        boolean local = catalog.isLocal(station);
        infoField(body,fields[0],station.values[0]);
        infoField(body,fields[1],String.join(", ",station.filters[0]));
        LinearLayout location = new LinearLayout(this);
        location.setOrientation(LinearLayout.VERTICAL);
        body.addView(location,-1,-2);
        infoField(body,fields[2],String.join(", ",station.filters[1]));
        infoField(body,fields[3],String.join(", ",station.filters[2]));
        LinearLayout tags = new LinearLayout(this);
        tags.setOrientation(LinearLayout.VERTICAL);
        body.addView(tags,-1,-2);
        Set<String> shownTags = new HashSet<>();
        addTags(dialog,tags,shownTags,station.tags);
        infoField(body,fields[4],stream);
        infoField(body,R.string.radio_favorites,yesNo(favorites.contains(id)));
        infoField(body,R.string.station_hidden,yesNo(manuallyHidden.contains(id)
                || (RadioCheck.hidden() && RadioCheck.unavailable(stream))));
        int position = RadioHistory.recent(this).indexOf(stream);
        if (position >= 0) infoField(body,R.string.station_recent,String.valueOf(position+1));
        Boolean result = RadioCheck.resultFor(stream);
        if (result != null) infoField(body,R.string.station_check,tr(result ? R.string.station_passed : R.string.radio_unavailable));
        TextView status = label(local ? tr(R.string.station_local) : tr(R.string.station_more),15);
        status.setTextColor(theme.accent);
        status.setPaddingRelative(dp(6),dp(12),dp(6),dp(6));
        body.addView(status,-1,-2);
        showPanel(dialog,tr(R.string.station_about),body);
        if (local) return;
        new Thread(() -> {
            try {
                Map<String,String> data = RadioBrowser.details(station);
                runOnUiThread(() -> {
                    if (!dialog.isShowing() || isDestroyed()) return;
                    status.setText(data.isEmpty() ? tr(R.string.station_missing) : "Radio Browser");

                    String[] keys = {"city","state","homepage","tags","codec","bitrate","hls","geo_lat","geo_long","votes","clickcount","clicktrend","lastchecktime_iso8601","lastchangetime_iso8601","stationuuid","countrycode","iso_3166_2","languagecodes","url","favicon","geo_distance","clicktimestamp_iso8601","lastcheckoktime_iso8601","lastlocalchecktime_iso8601","changeuuid","serveruuid","lastcheckok",
                            "ssl_error","local_votes","has_extended_info","language","country"};
                    int[] labels = {R.string.station_city,
                            R.string.station_state,
                            R.string.station_homepage,
                            R.string.station_tags,
                            R.string.station_codec,
                            R.string.station_bitrate,
                            R.string.station_hls,
                            R.string.station_geo_lat,
                            R.string.station_geo_long,
                            R.string.station_votes,
                            R.string.station_clickcount,
                            R.string.station_clicktrend,
                            R.string.station_lastchecktime_iso8601,
                            R.string.station_lastchangetime_iso8601,
                            R.string.station_stationuuid,
                            R.string.station_countrycode,
                            R.string.station_iso_3166_2,
                            R.string.station_languagecodes,
                            R.string.station_url,
                            R.string.station_favicon,
                            R.string.station_geo_distance,
                            R.string.station_clicktimestamp_iso8601,
                            R.string.station_lastcheckoktime_iso8601,
                            R.string.station_lastlocalchecktime_iso8601,
                            R.string.station_changeuuid,
                            R.string.station_serveruuid,
                            R.string.station_lastcheckok,R.string.station_ssl,R.string.station_local_votes,
                            R.string.station_extended,R.string.station_raw_language,R.string.station_raw_country};
                    for (int i=0;i<keys.length;i++) {
                        String value = data.get(keys[i]);
                        if (value == null || (keys[i].equals("url") && value.equals(stream))
                                || (keys[i].equals("tags") && value.equalsIgnoreCase(station.tags))) continue;
                        if (keys[i].equals("hls") || keys[i].equals("lastcheckok") || keys[i].equals("ssl_error")
                                || keys[i].equals("has_extended_info")) value = yesNo(value.equals("1"));
                        if (keys[i].equals("bitrate") && value.equals("0")) continue;
                        if (keys[i].endsWith("_iso8601")) {
                            try {
                                value = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                                        java.text.DateFormat.SHORT,AppLanguage.locale()).format(Date.from(java.time.Instant.parse(value)));
                            } catch (java.time.DateTimeException ignored) {}
                        }
                        if (labels[i] == R.string.station_tags) addTags(dialog,tags,shownTags,value);
                        else infoField(i < 2 ? location : body,labels[i],value);
                    }
                });
                if (!data.containsKey("city") && data.containsKey("geo_lat") && data.containsKey("geo_long"))
                    resolveLocality(dialog,location,data);
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (dialog.isShowing() && !isDestroyed()) status.setText(tr(R.string.station_offline));
                });
            }
        },"station-details").start();
    }

    private void resolveLocality(Dialog dialog,LinearLayout location,Map<String,String> data) {
        try {
            if (!android.location.Geocoder.isPresent()) return;
            double lat = Double.parseDouble(data.get("geo_lat"));
            double lon = Double.parseDouble(data.get("geo_long"));
            if (lat == 0 && lon == 0) return;
            List<android.location.Address> addresses = new android.location.Geocoder(
                    getApplicationContext(),AppLanguage.locale()).getFromLocation(lat,lon,1);
            if (addresses == null || addresses.isEmpty()) return;
            String city = addresses.get(0).getLocality();
            runOnUiThread(() -> {
                if (dialog.isShowing() && !isDestroyed()) infoField(location,R.string.station_nearby,city);
            });
        } catch (IOException | RuntimeException ignored) {
            // A device may have no working geocoding service.
        }
    }

    private void stationMenu(Station station) {
        Dialog menu = new Dialog(this);
        LinearLayout items = new LinearLayout(this);
        TextView details = label(station.subtitle,14);
        details.setTextColor(theme.muted);
        details.setPaddingRelative(dp(6),0,dp(6),dp(12));
        items.addView(details);
        stationAction(menu,items,R.string.station_about,R.drawable.ic_info,() -> stationInfo(station));
        if (!manage && !catalog.isLocal(station) && !station.uuid.isEmpty())
            stationAction(menu,items,R.string.stream_quality,R.drawable.ic_radio_genres,() -> quality(station));
        if (manage) {
            stationAction(menu,items,R.string.radio_edit,R.drawable.ic_radio_edit,() -> edit(station));
        } else {
            if (station.values[4].equals(RadioService.url)) {
                stationAction(menu,items,R.string.radio_stop,R.drawable.ic_stop,
                        () -> stopService(new Intent(this,RadioService.class)));
            } else {
                stationAction(menu,items,R.string.ui_play,R.drawable.ic_play,
                        () -> play(station.values[0],station.values[4]));
            }
        }
        stationAction(menu,items,favoriteAction(station),R.drawable.ic_radio_star,() -> toggleFavorite(station));
        if (!manage) {
            stationAction(menu,items,R.string.radio_update_one,R.drawable.ic_radio_refresh,
                    () -> work(() -> catalog.refreshOne(all,station),R.string.radio_updated_one));
        }
        stationAction(menu,items,R.string.radio_export,R.drawable.ic_radio_export,() -> export(station));
        boolean hidden = manuallyHidden.contains(RadioCatalog.identity(station));
        stationAction(menu,items,hidden ? R.string.radio_show_one : R.string.radio_hide_one,
                hidden ? R.drawable.ic_radio_show : R.drawable.ic_radio_hide,() -> toggleHidden(station));
        if (manage) {
            stationAction(menu,items,R.string.ui_delete,R.drawable.ic_delete,() ->
                    dialog().setTitle(tr(R.string.ui_delete) + " · " + station.values[0])
                            .setNegativeButton(tr(R.string.ui_cancel),null)
                            .setPositiveButton(tr(R.string.ui_delete),(d,which) ->
                                    work(() -> catalog.update(all,station,Collections.emptyList()),R.string.radio_done)).show());
        }
        showPanel(menu,station.values[0],items);
    }

    private void edit(Station old) {
        Dialog dialog = new Dialog(this);
        LinearLayout form = new LinearLayout(this);
        EditText[] inputs = new EditText[fields.length];
        for (int i=0;i<fields.length;i++) {
            TextView title = label(tr(fields[i]),15);
            title.setTextColor(theme.muted);
            title.setPaddingRelative(dp(4),dp(6),dp(4),dp(4));
            form.addView(title,-1,-2);
            EditText input = new EditText(this);
            input.setTextColor(theme.ink);
            input.setTextSize(16 * font);
            input.setBackgroundTintList(null);
            input.setPaddingRelative(dp(12),dp(9),dp(12),dp(9));
            input.setMinHeight(touch());
            input.setTextColor(theme.ink);
            input.setHintTextColor(theme.muted);
            input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | (i == 4
                    ? android.text.InputType.TYPE_TEXT_VARIATION_URI : android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES));
            input.setImeOptions(i == 5 ? android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    : android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
            if (i == 4) input.setHint("https://…");
            input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(i == 5 ? 4096 : i == 4 ? 2048 : 256)});
            input.setBackground(searchOutline());
            input.setId(View.generateViewId());
            title.setLabelFor(input.getId());
            input.setSingleLine();
            if (old != null) input.setText(i == 5 ? old.tags : old.values[i]);
            inputs[i] = input;
            form.addView(input,-1,-2);
        }
        Button save = button(tr(R.string.radio_save),() -> {});
        save.setGravity(Gravity.CENTER);
        save.setTextColor(theme.onAccent);
        GradientDrawable primary = ReaderDesign.primary(theme,dp(15));
        save.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x26000000),primary,null));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1,-2);
        params.topMargin = dp(16);
        form.addView(save,params);
        inputs[5].setOnEditorActionListener((v,id,event) ->
                id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE && save.performClick());
        save.setOnClickListener(v -> {
            String[] values = new String[5];
            for (int i=0;i<5;i++) {
                values[i] = inputs[i].getText().toString().trim();
                if ((i == 2 || i == 3) && !values[i].isEmpty() &&
                        Arrays.stream(values[i].split(",",-1)).anyMatch(part -> part.trim().isEmpty())) {
                    inputs[i].requestFocus();
                    inputs[i].setError(tr(R.string.radio_list_error));
                    return;
                }
                if (values[i].isEmpty()) {
                    inputs[i].setError(tr(R.string.radio_required));
                    inputs[i].requestFocus();
                    return;
                }
            }
            try {
                Station station = catalog.new Station(values,inputs[5].getText().toString());
                for (Station existing : all) {
                    if (existing != old && existing.values[4].equals(values[4])) {
                        inputs[4].requestFocus();
                        inputs[4].setError(tr(R.string.radio_duplicate));
                        return;
                    }
                }
                dialog.dismiss();
                work(() -> catalog.update(all,old,Collections.singletonList(station)),R.string.radio_done);
            } catch (IOException error) {
                inputs[4].requestFocus();
                inputs[4].setError(tr(R.string.radio_stream_error));
            }
        });
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        showPanel(dialog,tr(old == null ? R.string.radio_add_station : R.string.radio_edit),form);
    }

    private void export(Station station) {
        if (busy) return;
        exportUrl = station == null ? null : station.values[4];
        host.startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/json")
                .putExtra(Intent.EXTRA_TITLE,station == null ? "LibreTale-radio.json" : "LibreTale-station.json"),EXPORT);
    }

    private void loadInitial() {
        if (!loaded) {
            work(catalog::load,0);
        } else if (settingsOnly) {
            if (dashboard) for (Station station : all) stationNames.put(station.values[4],station.values[0]);
            count.setText(tr(R.string.radio_count,all.size()));
        } else filter();
    }

    void syncCatalog(RadioScreen child) {
        if (child.busy || !child.loaded || child.catalog != catalog) {
            work(catalog::load,0);
            return;
        }
        all = child.all;
        count.setText(tr(R.string.radio_count,all.size()));
    }

    void onActivityResult(int code,int result,Intent data) {
        if (result != Activity.RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (code == IMPORT) {
            dialog().setTitle(tr(R.string.radio_import)).setMessage(tr(R.string.radio_merge))
                    .setNegativeButton(tr(R.string.ui_cancel),null).setPositiveButton(tr(R.string.radio_import),(d,i) ->
                    work(() -> {
                        List<Station> added = catalog.read(getContentResolver().openInputStream(uri));
                        if (added.isEmpty()) throw new IOException();
                        return catalog.update(catalog.load(),null,added);
                    },R.string.radio_done)).show();
        } else if (code == EXPORT) {
            String target = exportUrl;
            work(() -> {
                List<Station> snapshot = catalog.load();
                List<Station> items = snapshot;
                if (target != null) {
                    items = new ArrayList<>();
                    for (Station station : snapshot) if (station.values[4].equals(target)) items.add(station);
                    if (items.isEmpty()) throw new IOException();
                }
                try (OutputStream out = getContentResolver().openOutputStream(uri,"wt")) {
                    RadioCatalog.write(out,items);
                }
                return snapshot;
            },R.string.radio_done);
        }
    }

    private void toast(int id) { ReaderDesign.notice(host,theme,tr(id)); }

    private void showUpdate(int[] stats) {
        Dialog dialog = new Dialog(this);
        LinearLayout body = new LinearLayout(this);
        int[] labels = {R.string.radio_before,R.string.radio_added,R.string.radio_changed,
                R.string.radio_same,R.string.radio_removed,R.string.radio_after};
        for (int i=0;i<stats.length;i++) {
            if (i == 4 && stats[i] == 0) continue;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10),dp(8),dp(10),dp(8));
            if (i == 5) row.setBackground(card(false));
            cell(row,label(tr(labels[i]),15));
            TextView number = label(java.text.NumberFormat.getIntegerInstance().format(stats[i]),17);
            number.setTypeface(Typeface.DEFAULT_BOLD);
            if (i == 5 || i == 1) number.setTextColor(theme.accent);
            row.addView(number);
            body.addView(row,-1,-2);
        }
        showPanel(dialog,tr(R.string.radio_updated),body);
    }

    private void work(java.util.concurrent.Callable<List<Station>> task,int success) {
        busy = true;
        list.setEnabled(false);
        boolean updating = success == R.string.radio_updated || success == R.string.radio_updated_one;
        boolean clearing = success == R.string.radio_cleared;
        count.setText(tr(clearing ? R.string.radio_clearing : updating ? R.string.radio_updating : R.string.radio_wait));
        int ticket = ++request;
        RadioCatalog.worker.execute(() -> {
            try {
                List<Station> before = all;
                List<Station> rows = task.call();
                int[] summary = success == R.string.radio_updated ? RadioCatalog.changes(before,rows) : null;
                runOnUiThread(() -> {
                    if (isDestroyed() || ticket != request) return;
                    loaded = true;
                    all = rows;
                    busy = false;
                    list.setEnabled(true);
                    if (clearing) {
                        favorites = manuallyHidden = Collections.emptySet();
                        exportUrl = null;
                        reportPlays.setChecked(false);
                        for (Map.Entry<String,Switch> option : radioOptions.entrySet())
                            option.getValue().setChecked(!"logos".equals(option.getKey()));
                        showCheck();
                    }
                    if (success == R.string.radio_updated_one) RadioBrowser.invalidate();
                    if (summary != null && !isFinishing()) showUpdate(summary);
                    else if (success != 0) toast(success);
                    if (dashboard) {
                        for (Station station : rows) stationNames.put(station.values[4],station.values[0]);
                        count.setText(tr(R.string.radio_count,all.size()));
                        showCheck();
                    } else if (settingsOnly) count.setText(tr(R.string.radio_count,all.size()));
                    else filter();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isDestroyed() || ticket != request) return;
                    busy = false;
                    list.setEnabled(true);
                    if (error instanceof WaitForRefresh) {
                        long seconds = ((WaitForRefresh)error).seconds;
                        String message = tr(R.string.rb_wait,seconds / 60,seconds % 60);
                        count.setText(message);
                        ReaderDesign.notice(host,theme,message);
                        return;
                    }
                    int message = clearing ? R.string.radio_clear_failed :
                            updating ? R.string.radio_refresh_failed : R.string.radio_invalid;
                    count.setText(tr(message));
                    toast(message);
                });
            }
        });
    }
}

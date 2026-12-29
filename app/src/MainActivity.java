package ir.daftar.notes;

import android.app.*;
import android.content.*;
import android.content.ClipboardManager;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

public class MainActivity extends Activity {

    // ==================== Constants ====================
    static final String TRASH = ".trash", MAIN = "عمومی", ARCHIVE = ".archive";
    static final int ACCENT = 0xFFC96442, IMPORT = 1, BACKUP = 2, RESTORE = 3;
    static final int CAFE_GREEN = 0xFF2ECC71;
    static final String DONATE_URL = "https://www.coffeete.ir/Ayhan?type=Donate";
    static final long AUTO_SAVE_DELAY = 1200;
    static final long SEARCH_DELAY = 1500;
    static final int MAX_UNDO = 80;

    // ==================== Note Model ====================
    static class Note {
        File file;
        String title, body, nt, nb;
        long modified;
        int size;
    }

    // ==================== State ====================
    File root, editing;
    String folder, query = "", lastFind = "", sortMode = "date";
    int bg, surface, cardBg, accentBg, borderCol, ink, muted, dim, qColor, aColor;
    int accentLight, accentDark, warnColor, successColor, linkColor;

    EditText title, body, lineGutter;
    TextView count, header, paper, wordCount, readTime, modeBadge;
    ScrollView reader;
    ImageView lockButton, undoButton, redoButton, pinButton;
    View pasteItem, findBar;
    LinearLayout bottomBar, statsBar, topBarView, filterBar;
    boolean locked, focusMode, autoSave, showLineNumbers, showStats, typewriterSound;
    float zoomScale = 1;
    ScaleGestureDetector pinch;
    FrameLayout overlay;
    LinearLayout panel, chips;
    ArrayAdapter<Note> adapter;
    final Map<String, Note> cache = new HashMap<>();
    final List<Note> all = new ArrayList<>(), shown = new ArrayList<>();
    SharedPreferences prefs;

    final List<String> undoStack = new ArrayList<>();
    final List<String> redoStack = new ArrayList<>();
    boolean recording = true;

    EditText findInput, searchInput;
    int findIndex = 0;
    final List<int[]> findMatches = new ArrayList<>();

    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private Runnable searchDebounce, findDebounce, autoSaveRun;
    private boolean gutterSyncing = false;
    private long lastEditTime = 0;
    private String openFolderName = MAIN;
    private int fontSize = 17;

    // ==================== Lifecycle ====================
    @Override
    protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("daftar_prefs", 0);
        boolean dark = prefs.getBoolean("dark",
                (getResources().getConfiguration().uiMode & 0x30) == 0x20);
        initColors(dark);
        super.onCreate(state);
        setupSystemBars(dark);

        root = new File(getFilesDir(), "notes");
        if (!root.exists()) dir("نمونه سوال");
        dir(MAIN);
        dir(TRASH);
        dir(ARCHIVE);

        fontSize = prefs.getInt("size", 17);
        focusMode = prefs.getBoolean("focus", false);
        autoSave = prefs.getBoolean("autosave", true);
        locked = prefs.getBoolean("lock", false);
        showLineNumbers = prefs.getBoolean("linenumbers", true);
        showStats = prefs.getBoolean("stats", true);
        sortMode = prefs.getString("sort", "date");

        build();

        File last = new File(prefs.getString("last", ""));
        if (last.isFile()) open(last);
        else {
            open(newFile(MAIN));
            showDrawer();
        }
        if (state == null) receive(getIntent());
    }

    void initColors(boolean dark) {
        if (dark) {
            bg = 0xFF0F1117;
            surface = 0xFF1A1E27;
            cardBg = 0xFF151922;
            accentBg = 0xFF0A0D12;
            borderCol = 0xFF252B38;
            ink = 0xFFEFF2F8;
            muted = 0xFF8B95A8;
            dim = 0xFF5A6478;
            qColor = 0xFFFF6B6B;
            aColor = 0xFFFFD93D;
            accentLight = 0x33C96442;
            accentDark = 0xFF8B4A2E;
            warnColor = 0xFFF59E0B;
            successColor = 0xFF10B981;
            linkColor = 0xFF60A5FA;
        } else {
            bg = 0xFFF8F7F2;
            surface = 0xFFEDEAE0;
            cardBg = 0xFFFFFFFF;
            accentBg = 0xFFF4F1E8;
            borderCol = 0xFFDDD8C8;
            ink = 0xFF1F1E1D;
            muted = 0xFF75736C;
            dim = 0xFF9A9890;
            qColor = 0xFFD63333;
            aColor = 0xFFB8860B;
            accentLight = 0x33C96442;
            accentDark = 0xFFA04F35;
            warnColor = 0xFFD97706;
            successColor = 0xFF059669;
            linkColor = 0xFF2563EB;
        }
    }

    void setupSystemBars(boolean dark) {
        try { getWindow().setStatusBarColor(bg); } catch (Exception ignored) {}
        try { getWindow().setNavigationBarColor(bg); } catch (Exception ignored) {}
        try {
            getWindow().getDecorView().setSystemUiVisibility(dark ? 0 : 0x2010);
            getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        } catch (Exception ignored) {}
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); receive(i); }

    @Override protected void onPause() {
        if (autoSave) save();
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (findBar != null && findBar.getVisibility() == View.VISIBLE) { closeFind(); return; }
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            overlay.setVisibility(View.GONE);
            return;
        }
        if (focusMode) { toggleFocus(); return; }
        super.onBackPressed();
    }

    // ==================== UI Helpers ====================
    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    GradientDrawable round(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(14));
        return g;
    }

    GradientDrawable roundStroke(int color, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(14));
        g.setStroke(dp(1), stroke);
        return g;
    }

    GradientDrawable roundRect(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    GradientDrawable circle(int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        return g;
    }

    GradientDrawable gradient(int from, int to, int radius) {
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{from, to});
        g.setCornerRadius(dp(radius));
        return g;
    }

    TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    TextView button(String s, int fill, int color, Runnable action) {
        TextView t = text(s, 15, color);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(44));
        t.setMinHeight(dp(44));
        t.setPadding(dp(10), dp(6), dp(10), dp(6));
        t.setBackground(round(fill));
        t.setOnClickListener(v -> action.run());
        return t;
    }

    EditText field(String hint, int size) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setTextSize(size);
        e.setTextColor(ink);
        e.setHintTextColor(dim);
        e.setBackground(null);
        e.setHighlightColor(0x66C96442);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        return e;
    }

    LinearLayout box(int orientation) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(orientation);
        return l;
    }

    LinearLayout.LayoutParams lp(int w, int h, float weight, int margin) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h, weight);
        p.setMargins(dp(margin), dp(margin), dp(margin), dp(margin));
        return p;
    }

    void watch(EditText e, Runnable r) {
        e.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) { r.run(); }
        });
    }

    View divider() {
        View v = new View(this);
        v.setBackgroundColor(borderCol);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(1));
        p.setMargins(dp(12), dp(6), dp(12), dp(6));
        v.setLayoutParams(p);
        return v;
    }

    // ==================== Build UI ====================
    void build() {
        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(bg);

        LinearLayout page = box(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);

        // ---- Top bar ----
        topBarView = buildTopBar();
        page.addView(topBarView, lp(-1, -2, 0, 2));

        // ---- Filter bar ----
        filterBar = buildFilterBar();
        page.addView(filterBar, lp(-1, -2, 0, 0));

        // ---- Find bar ----
        findBar = buildFindBar();
        findBar.setVisibility(View.GONE);
        page.addView(findBar, lp(-1, -2, 0, 0));

        // ---- Editor card ----
        FrameLayout card = new FrameLayout(this);
        card.setBackground(roundStroke(cardBg, borderCol));

        LinearLayout editRow = box(LinearLayout.HORIZONTAL);

        lineGutter = field("", fontSize);
        lineGutter.setEnabled(false);
        lineGutter.setFocusable(false);
        lineGutter.setFocusableInTouchMode(false);
        lineGutter.setGravity(Gravity.TOP | Gravity.END);
        lineGutter.setPadding(dp(10), dp(14), dp(8), dp(14));
        lineGutter.setTextColor(dim);
        lineGutter.setTypeface(Typeface.MONOSPACE);
        lineGutter.setLineSpacing(0, 1.55f);
        lineGutter.setBackgroundColor(accentBg);
        lineGutter.setVerticalScrollBarEnabled(false);
        lineGutter.setOnTouchListener((v, e) -> true);
        editRow.addView(lineGutter, new LinearLayout.LayoutParams(dp(46), -1));

        body = field("متن را بنویس یا بچسبان…", fontSize);
        body.setGravity(Gravity.TOP | Gravity.START);
        body.setLineSpacing(0, 1.55f);
        body.setPadding(dp(14), dp(14), dp(18), dp(14));
        body.setTypeface(Typeface.MONOSPACE);
        body.setHighlightColor(accentLight);
        editRow.addView(body, new LinearLayout.LayoutParams(0, -1, 1));

        card.addView(editRow, new FrameLayout.LayoutParams(-1, -1));

        // Reader
        paper = text("", fontSize, ink);
        paper.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        paper.setLineSpacing(0, 1.7f);
        paper.setPadding(dp(22), dp(18), dp(22), dp(18));
        paper.setTextIsSelectable(true);
        paper.setTypeface(Typeface.DEFAULT);
        reader = new ScrollView(this);
        reader.setOverScrollMode(View.OVER_SCROLL_NEVER);
        reader.addView(paper);
        reader.setVisibility(View.GONE);
        card.addView(reader, new FrameLayout.LayoutParams(-1, -1));

        page.addView(card, lp(-1, 0, 1, 8));

        // ---- Stats bar ----
        statsBar = box(LinearLayout.HORIZONTAL);
        statsBar.setGravity(Gravity.CENTER);
        statsBar.setPadding(dp(8), dp(2), dp(8), dp(2));
        count = text("", 11, muted);
        wordCount = text("", 11, muted);
        readTime = text("", 11, muted);
        statsBar.addView(count);
        statsBar.addView(text(" · ", 11, dim));
        statsBar.addView(wordCount);
        statsBar.addView(text(" · ", 11, dim));
        statsBar.addView(readTime);
        page.addView(statsBar);

        watch(body, () -> {
            updateGutter();
            updateStats();
            recordHistory();
            if (autoSave) scheduleSave();
        });
        watch(title, () -> {
            recordHistory();
            updateStats();
            if (autoSave) scheduleSave();
        });

        if (Build.VERSION.SDK_INT >= 23) {
            body.setOnScrollChangeListener((v, sx, sy, osx, osy) -> {
                if (!gutterSyncing && lineGutter != null) {
                    gutterSyncing = true;
                    lineGutter.scrollTo(0, sy);
                    gutterSyncing = false;
                }
            });
        }

        // ---- Bottom bar ----
        bottomBar = box(LinearLayout.HORIZONTAL);
        bottomBar.setBackground(roundStroke(surface, borderCol));
        bottomBar.setPadding(dp(4), dp(4), dp(4), dp(4));

        bottomBar.addView(item("M 9 9 L 19 9 L 19 20 L 9 20 Z M 15 9 L 15 4 L 5 4 L 5 15 L 9 15",
                "کپی", () -> {
                    clipboard().setPrimaryClip(ClipData.newPlainText("note",
                            body.getText().toString()));
                    toast("✓ کپی شد");
                }), lp(0, -2, 1, 0));

        pasteItem = item("M 6 5 L 18 5 L 18 21 L 6 21 Z M 9 3 L 15 3 L 15 7 L 9 7 Z",
                "چسباندن", () -> {
                    ClipData c = clipboard().getPrimaryClip();
                    if (c != null) body.append((body.length() > 0 ? "\n" : "")
                            + c.getItemAt(0).coerceToText(this));
                });
        bottomBar.addView(pasteItem, lp(0, -2, 1, 0));

        bottomBar.addView(item("O 11 11 6 M 15.5 15.5 L 20 20", "یافتن", this::openFind),
                lp(0, -2, 1, 0));
        bottomBar.addView(item("M 5 12 L 19 12", "ریزتر", () -> zoom(-2)),
                lp(0, -2, 1, 0));
        bottomBar.addView(item("M 12 5 L 12 19 M 5 12 L 19 12", "درشت‌تر", () -> zoom(2)),
                lp(0, -2, 1, 0));
        bottomBar.addView(item("M 12 15 L 12 4 M 8 8 L 12 4 L 16 8 M 5 13 L 5 20 L 19 20 L 19 13",
                "ارسال", () -> startActivity(Intent.createChooser(
                        new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, body.getText().toString()),
                        "ارسال"))), lp(0, -2, 1, 0));

        page.addView(bottomBar, lp(-1, -2, 0, 8));

        frame.addView(page);

        pinch = new ScaleGestureDetector(this,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override public boolean onScale(ScaleGestureDetector d) {
                        zoomScale *= d.getScaleFactor();
                        if (zoomScale > 1.1f || zoomScale < 0.9f) {
                            zoom(zoomScale > 1 ? 1 : -1);
                            zoomScale = 1;
                        }
                        return true;
                    }
                });

        // ---- Drawer ----
        overlay = new FrameLayout(this);
        overlay.setBackgroundColor(0xB3000000);
        overlay.setVisibility(View.GONE);
        overlay.setOnClickListener(v -> overlay.setVisibility(View.GONE));

        panel = box(LinearLayout.VERTICAL);
        panel.setBackgroundColor(bg);
        panel.setClickable(true);
        panel.setPadding(dp(14), dp(18), dp(14), dp(10));

        // Header with icon
        LinearLayout headerRow = box(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPadding(dp(4), 0, dp(4), dp(10));

        TextView hIcon = text("📓", 24, accentColor());
        headerRow.addView(hIcon);

        header = text("", 20, ink);
        header.setTypeface(Typeface.SERIF, Typeface.BOLD);
        headerRow.addView(header, lp(0, -2, 1, 0));

        panel.addView(headerRow);

        // Search box
        searchInput = field("جستجو در همه یادداشت‌ها", 15);
        searchInput.setSingleLine();
        searchInput.setBackground(roundStroke(surface, borderCol));
        searchInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        panel.addView(searchInput, lp(-1, -2, 0, 4));

        watch(searchInput, () -> {
            query = searchInput.getText().toString();
            if (searchDebounce != null) debounceHandler.removeCallbacks(searchDebounce);
            searchDebounce = this::filter;
            debounceHandler.postDelayed(searchDebounce, SEARCH_DELAY);
        });

        // Chips
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        chips = box(LinearLayout.HORIZONTAL);
        scroll.addView(chips);
        panel.addView(scroll);

        panel.addView(divider());

        // Note list
        adapter = new ArrayAdapter<Note>(this, 0, shown) {
            @Override public View getView(int i, View v, ViewGroup parent) {
                return row(shown.get(i));
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setOnItemClickListener((p, v, i, id) -> {
            open(shown.get(i).file);
            if (!query.trim().isEmpty()) {
                int pos = mark(locked ? (Spannable) paper.getText() : body.getText(),
                        words(), -1);
                if (pos >= 0) jump(pos);
            }
        });
        panel.addView(list, lp(-1, 0, 1, 0));

        // Actions
        panel.addView(button("+ یادداشت جدید", ACCENT, -1,
                () -> open(newFile(target()))), lp(-1, -2, 0, 4));

        panel.addView(coffeeCard(), lp(-1, -2, 0, 4));

        panel.addView(button("⚙️ تنظیمات و پشتیبان", surface, ink,
                this::settings), lp(-1, -2, 0, 0));

        int width = Math.min(dp(360),
                getResources().getDisplayMetrics().widthPixels * 88 / 100);
        overlay.addView(panel, new FrameLayout.LayoutParams(width, -1, Gravity.START));

        frame.addView(overlay);

        setContentView(frame);
        applyLock();
        updateFilterBar();
        updateStats();
    }

    int accentColor() { return ACCENT; }

    LinearLayout buildTopBar() {
        LinearLayout top = box(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(4), dp(8), dp(4), dp(8));

        top.addView(iconButton("M 4 7 L 20 7 M 4 12 L 20 12 M 4 17 L 14 17", this::showDrawer));

        title = field("نام یادداشت", 17);
        title.setSingleLine();
        title.setTypeface(Typeface.DEFAULT_BOLD);
        top.addView(title, lp(0, -2, 1, 0));

        pinButton = iconButton("M 12 4 L 12 14 M 8 8 L 12 4 L 16 8 M 6 18 L 18 18",
                this::togglePin);
        top.addView(pinButton);

        top.addView(iconButton("M 12 5 L 12 19 M 5 12 L 19 12",
                () -> { save(); open(newFile(target())); }));

        undoButton = iconButton(
                "M 9 5 L 4 10 L 9 15 M 4 10 L 15 10 L 19 12 L 20 15 L 18 19 L 14 20",
                this::undo);
        top.addView(undoButton);

        redoButton = iconButton(
                "M 15 5 L 20 10 L 15 15 M 20 10 L 9 10 L 5 12 L 4 15 L 6 19 L 10 20",
                this::redo);
        top.addView(redoButton);

        lockButton = iconButton("M 5 12 L 19 12", this::toggleLock);
        top.addView(lockButton);

        top.addView(iconButton("O 12 5 1 O 12 12 1 O 12 19 1", this::noteMenu));

        return top;
    }

    LinearLayout buildFilterBar() {
        LinearLayout bar = box(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(12), dp(0), dp(12), dp(6));

        modeBadge = text("✏️ ویرایش", 11, muted);
        bar.addView(modeBadge, lp(0, -2, 1, 0));

        TextView sortBtn = text("⇅ مرتب‌سازی", 11, accentColor());
        sortBtn.setOnClickListener(v -> showSortMenu());
        bar.addView(sortBtn);

        return bar;
    }

    View buildFindBar() {
        LinearLayout bar = box(LinearLayout.HORIZONTAL);
        bar.setBackground(roundStroke(surface, borderCol));
        bar.setPadding(dp(6), dp(4), dp(6), dp(4));
        bar.setGravity(Gravity.CENTER_VERTICAL);

        findInput = field("جستجو در این یادداشت", 14);
        findInput.setSingleLine();
        findInput.setBackground(null);
        bar.addView(findInput, lp(0, -2, 1, 0));

        bar.addView(button("↑", bg, ink, () -> moveFind(-1)), lp(-2, -2, 0, 2));
        bar.addView(button("↓", bg, ink, () -> moveFind(1)), lp(-2, -2, 0, 2));
        bar.addView(button("×", bg, muted, this::closeFind), lp(-2, -2, 0, 2));

        watch(findInput, () -> {
            if (findDebounce != null) debounceHandler.removeCallbacks(findDebounce);
            findDebounce = this::performFind;
            debounceHandler.postDelayed(findDebounce, SEARCH_DELAY);
        });
        return bar;
    }

    View coffeeCard() {
        LinearLayout card = box(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(12), dp(12), dp(12));
        card.setBackground(roundStroke(surface, borderCol));
        card.setOnClickListener(v -> openDonatePage());

        FrameLayout iconCircle = new FrameLayout(this);
        iconCircle.setBackground(circle(0xFF1F2A24));
        ImageView coffeeIcon = new ImageView(this);
        coffeeIcon.setImageBitmap(icon(
                "M 6 8 L 16 8 L 16 15 L 6 15 Z M 16 10 L 18 10 L 18 14 L 16 14 M 5 19 L 17 19",
                CAFE_GREEN));
        iconCircle.addView(coffeeIcon, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        card.addView(iconCircle, new LinearLayout.LayoutParams(dp(44), dp(44)));

        LinearLayout texts = box(LinearLayout.VERTICAL);
        texts.setPadding(dp(12), 0, dp(6), 0);
        TextView t1 = text("حمایت از سازنده", 14, ink);
        t1.setTypeface(Typeface.DEFAULT_BOLD);
        TextView t2 = text("یک فنجان قهوه ☕", 11, muted);
        texts.addView(t1);
        texts.addView(t2);
        card.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        ImageView arrow = new ImageView(this);
        arrow.setImageBitmap(icon("M 14 8 L 8 12 L 14 16", muted));
        card.addView(arrow, new LinearLayout.LayoutParams(dp(20), dp(20)));

        return card;
    }

    void openDonatePage() {
        try {
            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(DONATE_URL));
            browser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(browser);
        } catch (Exception e) { toast("مرورگر پیدا نشد"); }
    }

    // ==================== AutoSave ====================
    private void scheduleSave() {
        if (autoSaveRun != null) debounceHandler.removeCallbacks(autoSaveRun);
        autoSaveRun = () -> {
            save();
            lastEditTime = System.currentTimeMillis();
        };
        debounceHandler.postDelayed(autoSaveRun, AUTO_SAVE_DELAY);
    }

    // ==================== Icons ====================
    Bitmap icon(String d, int color) {
        Bitmap b = Bitmap.createBitmap(dp(24), dp(24), Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(b);
            c.scale(dp(24) / 24f, dp(24) / 24f);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.7f);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(color);
            Path path = new Path();
            String[] t = d.trim().split("\\s+");
            int i = 0;
            while (i < t.length) {
                String k = t[i++];
                if (k.equals("Z")) { path.close(); continue; }
                try {
                    if (k.equals("M")) {
                        float x = Float.parseFloat(t[i++]);
                        float y = Float.parseFloat(t[i++]);
                        path.moveTo(x, y);
                    } else if (k.equals("L")) {
                        float x = Float.parseFloat(t[i++]);
                        float y = Float.parseFloat(t[i++]);
                        path.lineTo(x, y);
                    } else if (k.equals("O")) {
                        float x = Float.parseFloat(t[i++]);
                        float y = Float.parseFloat(t[i++]);
                        float r = Float.parseFloat(t[i++]);
                        path.addCircle(x, y, r, Path.Direction.CW);
                    }
                } catch (Exception ignored) {}
            }
            c.drawPath(path, p);
        } catch (Exception ignored) {}
        return b;
    }

    ImageView iconButton(String d, Runnable action) {
        ImageView v = new ImageView(this);
        v.setImageBitmap(icon(d, ink));
        v.setPadding(dp(10), dp(10), dp(10), dp(10));
        v.setOnClickListener(x -> action.run());
        return v;
    }

    View item(String d, String label, Runnable action) {
        LinearLayout l = box(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setPadding(0, dp(6), 0, dp(4));
        ImageView v = new ImageView(this);
        v.setImageBitmap(icon(d, ink));
        l.addView(v);
        l.addView(text(label, 10, muted));
        l.setOnClickListener(x -> action.run());
        return l;
    }

    // ==================== Pin ====================
    void togglePin() {
        if (editing == null || !editing.exists()) { toast("یادداشت خالی"); return; }
        String n = editing.getName();
        File to = new File(editing.getParentFile(),
                n.startsWith("!") ? n.substring(1) : "!" + n);
        if (editing.renameTo(to)) {
            editing = to;
            prefs.edit().putString("last", editing.getPath()).apply();
            boolean nowPinned = editing.getName().startsWith("!");
            toast(nowPinned ? "📌 سنجاق شد" : "سنجاق برداشته شد");
            updatePinIcon();
        }
    }

    void updatePinIcon() {
        if (pinButton != null && editing != null) {
            boolean pinned = editing.getName().startsWith("!");
            pinButton.setImageBitmap(icon(
                    pinned ? "M 12 4 L 12 14 M 8 8 L 12 4 L 16 8 M 6 18 L 18 18"
                            : "M 12 4 L 12 14 M 8 8 L 12 4 L 16 8 M 6 18 L 18 18",
                    pinned ? accentColor() : ink));
        }
    }

    // ==================== Sort ====================
    void showSortMenu() {
        menu(new String[]{"📅 جدیدترین", "🔤 بر اساس عنوان", "📏 بر اساس اندازه", "⭐ سنجاق‌شده"}, i -> {
            switch (i) {
                case 0: sortMode = "date"; break;
                case 1: sortMode = "title"; break;
                case 2: sortMode = "size"; break;
                case 3: sortMode = "pinned"; break;
            }
            prefs.edit().putString("sort", sortMode).apply();
            refresh();
            showDrawer();
            toast("مرتب‌سازی: " + new String[]{"جدیدترین", "عنوان", "اندازه", "سنجاق"}[i]);
        });
    }

    // ==================== Find ====================
    void openFind() {
        findBar.setVisibility(View.VISIBLE);
        findInput.requestFocus();
        findInput.setText(lastFind);
        findInput.selectAll();
        showKeyboard(findInput);
        performFind();
    }

    void closeFind() {
        findBar.setVisibility(View.GONE);
        hideKeyboard();
        Spannable t = locked ? (Spannable) paper.getText() : body.getText();
        for (Object o : t.getSpans(0, t.length(), BackgroundColorSpan.class)) t.removeSpan(o);
        findMatches.clear();
    }

    void performFind() {
        String term = findInput.getText().toString();
        lastFind = term;
        findMatches.clear();
        Spannable t = locked ? (Spannable) paper.getText() : body.getText();
        for (Object o : t.getSpans(0, t.length(), BackgroundColorSpan.class)) t.removeSpan(o);
        if (term.isEmpty()) return;

        String full = t.toString();
        int[] map = new int[full.length()];
        String normFull = norm(full, map);
        String normTerm = norm(term, null);

        int idx = 0;
        while ((idx = normFull.indexOf(normTerm, idx)) >= 0) {
            int startOrig = map[idx];
            int endOrig = map[Math.min(idx + normTerm.length() - 1, full.length() - 1)] + 1;
            if (endOrig > full.length()) endOrig = full.length();
            t.setSpan(new BackgroundColorSpan(0x66C96442), startOrig, endOrig,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            findMatches.add(new int[]{startOrig, endOrig});
            idx += normTerm.length();
        }
        findIndex = 0;
        if (!findMatches.isEmpty()) jump(findMatches.get(0)[0]);
        toast(findMatches.size() + " مورد");
    }

    void moveFind(int dir) {
        if (findMatches.isEmpty()) return;
        findIndex = (findIndex + dir + findMatches.size()) % findMatches.size();
        int[] m = findMatches.get(findIndex);
        Spannable t = locked ? (Spannable) paper.getText() : body.getText();
        for (Object o : t.getSpans(0, t.length(), BackgroundColorSpan.class))
            t.removeSpan(o);
        t.setSpan(new BackgroundColorSpan(0x99C96442), m[0], m[1],
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        jump(m[0]);
    }

    // ==================== Zoom ====================
    void zoom(int step) {
        int size = Math.max(12, Math.min(42, prefs.getInt("size", 17) + step));
        prefs.edit().putInt("size", size).apply();
        body.setTextSize(size);
        paper.setTextSize(size);
        lineGutter.setTextSize(size);
        updateGutter();
    }

    // ==================== Lock ====================
    void toggleLock() {
        int pos = topOffset();
        locked = !locked;
        prefs.edit().putBoolean("lock", locked).apply();
        applyLock();
        jump(pos);
        toast(locked ? "🔒 قفل شد: فقط خواندن" : "🔓 قفل باز شد: ویرایش");
    }

    void applyLock() {
        if (locked) {
            save();
            hideKeyboard();
            body.clearFocus();
            String text = body.getText().toString();
            SpannableString ss = formatQuestions(text);
            paper.setText(ss, TextView.BufferType.SPANNABLE);
            if (lineGutter != null) lineGutter.setVisibility(View.GONE);
            body.setVisibility(View.GONE);
            reader.setVisibility(View.VISIBLE);
            pasteItem.setVisibility(View.GONE);
            title.setEnabled(false);
            undoButton.setVisibility(View.GONE);
            redoButton.setVisibility(View.GONE);
            statsBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            findBar.setVisibility(View.GONE);
            if (modeBadge != null) {
                modeBadge.setText("🔒 حالت خواندن");
                modeBadge.setTextColor(accentColor());
            }
        } else {
            body.setVisibility(View.VISIBLE);
            if (lineGutter != null) lineGutter.setVisibility(showLineNumbers ? View.VISIBLE : View.GONE);
            reader.setVisibility(View.GONE);
            pasteItem.setVisibility(View.VISIBLE);
            title.setEnabled(true);
            undoButton.setVisibility(View.VISIBLE);
            redoButton.setVisibility(View.VISIBLE);
            statsBar.setVisibility(showStats ? View.VISIBLE : View.GONE);
            bottomBar.setVisibility(View.VISIBLE);
            if (modeBadge != null) {
                modeBadge.setText("✏️ ویرایش");
                modeBadge.setTextColor(muted);
            }
        }
        String base = "M 6 11 L 18 11 L 18 20 L 6 20 Z M 8 11 L 8 7 L 10 4 L 14 4 L 16 7";
        lockButton.setImageBitmap(icon(locked ? base + " L 16 11" : base,
                locked ? accentColor() : ink));
    }

    SpannableString formatQuestions(String text) {
        SpannableString ss = new SpannableString(text);
        String[] lines = text.split("\n");
        int pos = 0;
        for (String line : lines) {
            int start = pos;
            int end = Math.min(pos + line.length(), text.length());
            if (start < end) {
                String trimmed = line.trim();
                if (trimmed.startsWith("سوال:") || trimmed.startsWith("سؤال:") ||
                        trimmed.startsWith("Q:") || trimmed.startsWith("?")) {
                    ss.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ss.setSpan(new ForegroundColorSpan(qColor), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    ss.setSpan(new RelativeSizeSpan(1.15f), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                } else if (trimmed.startsWith("جواب:") || trimmed.startsWith("پاسخ:") ||
                        trimmed.startsWith("A:") || trimmed.startsWith("💡")) {
                    ss.setSpan(new ForegroundColorSpan(aColor), start, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            pos = end + 1;
        }
        return ss;
    }

    // ==================== Focus Mode ====================
    void toggleFocus() {
        focusMode = !focusMode;
        prefs.edit().putBoolean("focus", focusMode).apply();
        applyFocus();
        toast(focusMode ? "🎯 حالت فوکوس فعال" : "حالت فوکوس غیرفعال");
    }

    void applyFocus() {
        if (focusMode) {
            if (topBarView != null) topBarView.setVisibility(View.GONE);
            if (filterBar != null) filterBar.setVisibility(View.GONE);
            statsBar.setVisibility(View.GONE);
            bottomBar.setVisibility(View.GONE);
            if (lineGutter != null) lineGutter.setVisibility(View.GONE);
        } else {
            if (topBarView != null) topBarView.setVisibility(View.VISIBLE);
            if (filterBar != null) filterBar.setVisibility(View.VISIBLE);
            statsBar.setVisibility(showStats ? View.VISIBLE : View.GONE);
            bottomBar.setVisibility(View.VISIBLE);
            if (lineGutter != null && !locked && showLineNumbers)
                lineGutter.setVisibility(View.VISIBLE);
        }
    }

    // ==================== Helpers ====================
    int topOffset() {
        Layout l = locked ? paper.getLayout() : body.getLayout();
        return l == null ? 0 : l.getLineStart(l.getLineForVertical(
                locked ? reader.getScrollY() : body.getScrollY()));
    }

    void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(body.getWindowToken(), 0);
    }

    void showKeyboard(EditText e) {
        e.requestFocus();
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.showSoftInput(e, InputMethodManager.SHOW_IMPLICIT);
    }

    // ==================== Undo / Redo ====================
    void recordHistory() {
        if (!recording) return;
        String cur = body.getText().toString();
        if (!undoStack.isEmpty() && undoStack.get(undoStack.size() - 1).equals(cur)) return;
        undoStack.add(cur);
        if (undoStack.size() > MAX_UNDO) undoStack.remove(0);
        redoStack.clear();
        updateUndoButtons();
    }

    void undo() {
        if (undoStack.size() < 2) return;
        String cur = undoStack.remove(undoStack.size() - 1);
        redoStack.add(cur);
        recording = false;
        body.setText(undoStack.get(undoStack.size() - 1));
        body.setSelection(body.length());
        recording = true;
        updateUndoButtons();
    }

    void redo() {
        if (redoStack.isEmpty()) return;
        String next = redoStack.remove(redoStack.size() - 1);
        undoStack.add(next);
        recording = false;
        body.setText(next);
        body.setSelection(body.length());
        recording = true;
        updateUndoButtons();
    }

    void updateUndoButtons() {
        if (undoButton != null) undoButton.setAlpha(undoStack.size() < 2 ? 0.3f : 1f);
        if (redoButton != null) redoButton.setAlpha(redoStack.isEmpty() ? 0.3f : 1f);
    }

    // ==================== Gutter ====================
    void updateGutter() {
        if (lineGutter == null) return;
        String text = body.getText().toString();
        int lines = 1;
        for (int i = 0; i < text.length(); i++) if (text.charAt(i) == '\n') lines++;
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= lines; i++) {
            if (i > 1) sb.append('\n');
            sb.append(i);
        }
        lineGutter.setText(sb.toString());
        lineGutter.post(() -> {
            if (lineGutter != null && body != null) {
                gutterSyncing = true;
                lineGutter.scrollTo(body.getScrollX(), body.getScrollY());
                gutterSyncing = false;
            }
        });
    }

    int countLines(String s) {
        int n = 1;
        for (int i = 0; i < s.length(); i++) if (s.charAt(i) == '\n') n++;
        return n;
    }

    int countWords(String s) {
        String t = s.trim();
        if (t.isEmpty()) return 0;
        return t.split("\\s+").length;
    }

    void updateStats() {
        if (count == null) return;
        String bodyText = body.getText().toString();
        int chars = bodyText.length();
        int words = countWords(bodyText);
        int lines = countLines(bodyText);
        int minutes = Math.max(1, words / 200);
        count.setText(chars + " حرف");
        wordCount.setText(words + " کلمه · " + lines + " خط");
        readTime.setText("~" + minutes + " دقیقه");
        if (statsBar != null) statsBar.setVisibility(showStats ? View.VISIBLE : View.GONE);
    }

    // ==================== List rows ====================
    View row(Note n) {
        LinearLayout r = box(LinearLayout.VERTICAL);
        r.setPadding(dp(12), dp(12), dp(12), dp(12));
        if (n.file.equals(editing)) r.setBackground(roundStroke(surface, accentColor()));

        String name = n.title.isEmpty() ? "بدون نام" : n.title;
        boolean pinned = n.file.getName().startsWith("!");
        SpannableString head = new SpannableString((pinned ? "📌 " : "") + name);
        int start = 0;
        String[] w = words();
        if (!w[0].isEmpty()) {
            int[] map = new int[n.body.length()];
            int at = norm(n.body, map).indexOf(w[0]);
            if (at >= 0) start = Math.max(0, map[at] - 30);
            mark(head, w, -1);
        }
        int endIdx = Math.min(n.body.length(), start + 90);
        SpannableString snippet = new SpannableString(
                endIdx > start ? n.body.substring(start, endIdx).replace('\n', ' ') : "");
        if (!w[0].isEmpty()) mark(snippet, w, -1);

        TextView a = text("", 16, ink), b = text("", 13, muted);
        a.setText(head);
        b.setText(snippet);
        a.setSingleLine();
        b.setSingleLine();
        r.addView(a);
        r.addView(b);

        // Meta row: date + size
        LinearLayout meta = box(LinearLayout.HORIZONTAL);
        meta.setPadding(0, dp(4), 0, 0);
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US);
        TextView dateTv = text(sdf.format(new Date(n.file.lastModified())), 10, dim);
        meta.addView(dateTv);
        TextView sizeTv = text(" · " + (n.body.length() / 1000.0 > 0.1 ?
                String.format(Locale.US, "%.1fKB", n.body.length() / 1000.0) :
                n.body.length() + "B"), 10, dim);
        meta.addView(sizeTv);
        r.addView(meta);

        return r;
    }

    void showDrawer() {
        save();
        hideKeyboard();
        refresh();
        overlay.setVisibility(View.VISIBLE);
        panel.setTranslationX(panel.getLayoutParams().width);
        panel.animate().translationX(0).setDuration(180);
    }

    // ==================== Normalize ====================
    static String norm(CharSequence s, int[] map) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x64B && c <= 0x65F) || c == 0x670 || c == 0x640 ||
                    c == 0x200C || c == 0x200F) continue;
            if (c == 'ي' || c == 'ى' || c == 'ئ') c = 'ی';
            else if (c == 'ك') c = 'ک';
            else if (c == 'ة' || c == 'ۀ') c = 'ه';
            else if (c == 'أ' || c == 'إ' || c == 'آ') c = 'ا';
            else if (c == 'ؤ') c = 'و';
            else if (Character.isDigit(c)) c = (char) ('0' + Character.digit(c, 10));
            if (map != null) map[out.length()] = i;
            out.append(Character.toLowerCase(c));
        }
        return out.toString();
    }

    String[] words() { return norm(query, null).trim().split("\\s+"); }

    int mark(Spannable s, String[] words, int after) {
        int[] map = new int[s.length()];
        String n = norm(s, map);
        int first = -1, next = -1;
        for (String w : words) {
            if (w.isEmpty()) continue;
            for (int i = n.indexOf(w); i >= 0; i = n.indexOf(w, i + w.length())) {
                int p = map[i];
                s.setSpan(new BackgroundColorSpan(0x66C96442), p,
                        map[i + w.length() - 1] + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                if (first < 0 || p < first) first = p;
                if (p > after && (next < 0 || p < next)) next = p;
            }
        }
        return next >= 0 ? next : first;
    }

    void jump(int pos) {
        if (!locked) body.setSelection(Math.min(pos, body.length()));
        body.postDelayed(() -> {
            TextView v = locked ? paper : body;
            Layout l = v.getLayout();
            if (l == null) return;
            int y = l.getLineTop(l.getLineForOffset(Math.min(pos, v.length())));
            if (locked) reader.smoothScrollTo(0, y);
            else body.scrollTo(0, y);
        }, 150);
    }

    // ==================== Storage ====================
    File dir(String name) {
        File d = new File(root, name);
        d.mkdirs();
        return d;
    }

    List<String> folders() {
        List<String> list = new ArrayList<>();
        File[] files = root.listFiles();
        if (files != null) {
            for (File f : files)
                if (!f.getName().startsWith(".")) list.add(f.getName());
        }
        Collections.sort(list);
        return list;
    }

    File newFile(String folderName) {
        long id = System.currentTimeMillis();
        File f;
        do f = new File(dir(folderName), id++ + ".txt"); while (f.exists());
        return f;
    }

    String target() { return folder == null || folder.equals(TRASH) ? MAIN : folder; }

    Note read(File f) {
        Note n = cache.get(f.getPath());
        if (n != null) return n;
        n = new Note();
        n.file = f;
        String all = "";
        try {
            if (f.isFile()) all = readFile(f);
        } catch (IOException e) { toast("خواندن نشد"); }
        String[] p = all.split("\n", 2);
        n.title = p[0];
        n.body = p.length > 1 ? p[1] : "";
        n.nt = norm(n.title, null);
        n.nb = norm(n.body, null);
        n.modified = f.lastModified();
        n.size = all.length();
        if (f.isFile()) cache.put(f.getPath(), n);
        return n;
    }

    static String readFile(File f) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[8192];
        int r;
        while ((r = in.read(buf)) > 0) out.write(buf, 0, r);
        in.close();
        return new String(out.toByteArray(), "UTF-8");
    }

    void write(File f, String s) {
        try {
            File tmp = new File(getCacheDir(), "tmp");
            FileOutputStream out = new FileOutputStream(tmp);
            out.write(s.getBytes("UTF-8"));
            out.close();
            if (!tmp.renameTo(f)) {
                FileInputStream in = new FileInputStream(tmp);
                FileOutputStream o2 = new FileOutputStream(f);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) o2.write(buf, 0, n);
                in.close();
                o2.close();
                tmp.delete();
            }
            cache.remove(f.getPath());
        } catch (IOException e) { toast("ذخیره نشد"); }
    }

    void open(File f) {
        save();
        editing = f;
        Note n = read(f);
        recording = false;
        title.setText(n.title);
        body.setText(n.body);
        body.setSelection(body.length());
        undoStack.clear();
        redoStack.clear();
        undoStack.add(n.body);
        updateUndoButtons();
        recording = true;

        prefs.edit().putString("last", f.getPath()).apply();
        overlay.setVisibility(View.GONE);
        body.clearFocus();
        locked = f.exists() && prefs.getBoolean("lock", false);
        findAt = -1;
        findBar.setVisibility(View.GONE);
        applyLock();
        updateGutter();
        updateStats();
        updatePinIcon();
        reader.scrollTo(0, 0);
        updateFilterBar();
    }

    void save() {
        if (editing == null) return;
        String s = title.getText().toString().replace('\n', ' ') + "\n" + body.getText();
        if (s.trim().isEmpty() && !editing.exists()) return;
        Note old = read(editing);
        if (editing.exists() && s.equals(old.title + "\n" + old.body)) return;
        write(editing, s);
    }

    void move(File f, String to) {
        f.renameTo(new File(dir(to), f.getName()));
        cache.remove(f.getPath());
    }

    void refresh() {
        all.clear();
        List<String> names = folder == null ? folders() : Collections.singletonList(folder);
        for (String name : names) {
            File[] files = dir(name).listFiles();
            if (files != null) for (File f : files) all.add(read(f));
        }
        sortNotes();
        header.setText("دفتر من (" + all.size() + ")");
        chips.removeAllViews();
        chip("همه", null);
        for (String f : folders()) chip(f, f);
        chip("سطل زباله", TRASH);
        filter();
    }

    void sortNotes() {
        if ("title".equals(sortMode)) {
            all.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
        } else if ("size".equals(sortMode)) {
            all.sort((a, b) -> Integer.compare(b.body.length(), a.body.length()));
        } else if ("pinned".equals(sortMode)) {
            all.sort((a, b) -> {
                boolean x = a.file.getName().startsWith("!");
                boolean y = b.file.getName().startsWith("!");
                if (x != y) return x ? -1 : 1;
                return Long.compare(b.file.lastModified(), a.file.lastModified());
            });
        } else {
            all.sort((a, b) -> {
                boolean x = a.file.getName().startsWith("!");
                boolean y = b.file.getName().startsWith("!");
                if (x != y) return x ? -1 : 1;
                return Long.compare(b.file.lastModified(), a.file.lastModified());
            });
        }
    }

    void filter() {
        shown.clear();
        String[] w = words();
        for (Note n : all) {
            boolean ok = true;
            for (String s : w) ok &= n.nt.contains(s) || n.nb.contains(s);
            if (ok) shown.add(n);
        }
        if (!w[0].isEmpty())
            shown.sort((a, b) -> Boolean.compare(b.nt.contains(w[0]), a.nt.contains(w[0])));
        adapter.notifyDataSetChanged();
    }

    void chip(String label, String value) {
        boolean on = Objects.equals(folder, value);
        TextView c = button(label, on ? accentColor() : surface, on ? -1 : ink,
                () -> { folder = value; refresh(); });
        chips.addView(c, lp(-2, -2, 0, 3));
        if (value != null && !value.equals(TRASH) && !value.equals(MAIN))
            c.setOnLongClickListener(v -> {
                menu(new String[]{"✏️ تغییر نام پوشه", "🗑️ حذف پوشه"}, i -> {
                    if (i == 0) ask("نام پوشه", value, s -> {
                        String name = clean(s);
                        if (!name.isEmpty() && dir(value).renameTo(new File(root, name)))
                            folder = name;
                        else toast("این نام ممکن نیست");
                        afterFolderChange();
                    });
                    else confirm("پوشه حذف و یادداشت‌هایش به سطل زباله بروند؟", () -> {
                        File[] files = dir(value).listFiles();
                        if (files != null) for (File f : files) move(f, TRASH);
                        dir(value).delete();
                        folder = null;
                        afterFolderChange();
                    });
                });
                return true;
            });
    }

    void afterFolderChange() {
        cache.clear();
        if (editing != null && !editing.exists()) {
            editing = null;
            open(newFile(MAIN));
        }
        showDrawer();
    }

    static String clean(String s) {
        s = s.replace("/", "").trim();
        return s.startsWith(".") ? "" : s;
    }

    // ==================== Menus ====================
    void noteMenu() {
        save();
        if (!editing.exists()) { toast("یادداشت خالی است"); return; }
        boolean trashed = editing.getParentFile().getName().equals(TRASH);
        menu(new String[]{"📌 سنجاق / برداشتن سنجاق", "📁 انتقال / بازیابی",
                "✏️ تغییر نام", "📤 اشتراک‌گذاری",
                "📋 کپی به کلیپ‌بورد",
                "📄 اطلاعات یادداشت",
                trashed ? "🗑️ حذف همیشگی" : "🗑️ انتقال به سطل زباله"}, i -> {
            if (i == 0) togglePin();
            else if (i == 1) {
                List<String> f = folders();
                menu(f.toArray(new String[0]), k -> {
                    File to = new File(dir(f.get(k)), editing.getName());
                    move(editing, f.get(k));
                    editing = to;
                    prefs.edit().putString("last", to.getPath()).apply();
                    toast("منتقل شد");
                    updateFilterBar();
                });
            }
            else if (i == 2) ask("نام جدید", title.getText().toString(), s -> title.setText(s));
            else if (i == 3) {
                startActivity(Intent.createChooser(
                        new Intent(Intent.ACTION_SEND).setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, body.getText().toString()),
                        "ارسال"));
            }
            else if (i == 4) {
                clipboard().setPrimaryClip(ClipData.newPlainText("note",
                        body.getText().toString()));
                toast("✓ کپی شد");
            }
            else if (i == 5) showNoteInfo();
            else if (trashed) confirm("برای همیشه حذف شود؟", () -> {
                editing.delete();
                discard();
            });
            else { move(editing, TRASH); discard(); }
        });
    }

    void showNoteInfo() {
        SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US);
        String info = "📌 عنوان: " + (title.getText().toString().isEmpty() ? "بدون نام" : title.getText()) + "\n\n"
                + "📁 پوشه: " + editing.getParentFile().getName() + "\n\n"
                + "📅 آخرین تغییر: " + sdf.format(new Date(editing.lastModified())) + "\n\n"
                + "📏 اندازه: " + editing.length() + " بایت\n\n"
                + "✍️ حروف: " + body.length() + "\n\n"
                + "📝 کلمات: " + countWords(body.getText().toString()) + "\n\n"
                + "📄 خطوط: " + countLines(body.getText().toString()) + "\n\n"
                + "⏱️ زمان مطالعه: ~" + Math.max(1, countWords(body.getText().toString()) / 200) + " دقیقه";
        new AlertDialog.Builder(this)
                .setTitle("📄 اطلاعات یادداشت")
                .setMessage(info)
                .setPositiveButton("باشه", null)
                .show();
    }

    void discard() {
        cache.remove(editing.getPath());
        editing = null;
        open(newFile(target()));
        showDrawer();
    }

    void updateFilterBar() {
        if (modeBadge == null) return;
        if (locked) {
            modeBadge.setText("🔒 حالت خواندن");
            modeBadge.setTextColor(accentColor());
        } else if (focusMode) {
            modeBadge.setText("🎯 حالت فوکوس");
            modeBadge.setTextColor(accentColor());
        } else {
            modeBadge.setText("✏️ ویرایش");
            modeBadge.setTextColor(muted);
        }
    }

    void settings() {
        menu(new String[]{"📁 پوشه جدید", "📥 وارد کردن فایل‌های متنی",
                "📤 پشتیبان‌گیری", "📂 بازیابی پشتیبان", "📏 اندازه قلم",
                "🎨 حالت تیره / روشن", "☕ حمایت از سازنده",
                "🔢 نمایش شماره خط", "📊 نمایش آمار",
                "💾 ذخیره‌ی خودکار",
                "ℹ️ درباره برنامه"}, i -> {
            if (i == 0) ask("نام پوشه", "", s -> {
                if (clean(s).isEmpty()) return;
                folder = clean(s);
                dir(folder);
                refresh();
                toast("✓ پوشه ساخته شد");
            });
            if (i == 1) pick(Intent.ACTION_OPEN_DOCUMENT, "text/*", IMPORT);
            if (i == 2) pick(Intent.ACTION_CREATE_DOCUMENT, "application/zip", BACKUP);
            if (i == 3) pick(Intent.ACTION_OPEN_DOCUMENT, "application/zip", RESTORE);
            if (i == 4) menu(new String[]{"کوچک", "متوسط", "بزرگ", "خیلی بزرگ"},
                    s -> zoom(12 + s * 4 - prefs.getInt("size", 17)));
            if (i == 5) {
                prefs.edit().putBoolean("dark", bg != 0xFF0F1117).apply();
                recreate();
            }
            if (i == 6) openDonatePage();
            if (i == 7) {
                showLineNumbers = !showLineNumbers;
                prefs.edit().putBoolean("linenumbers", showLineNumbers).apply();
                if (lineGutter != null && !locked)
                    lineGutter.setVisibility(showLineNumbers ? View.VISIBLE : View.GONE);
                toast(showLineNumbers ? "شماره خط روشن" : "شماره خط خاموش");
            }
            if (i == 8) {
                showStats = !showStats;
                prefs.edit().putBoolean("stats", showStats).apply();
                if (statsBar != null)
                    statsBar.setVisibility(showStats ? View.VISIBLE : View.GONE);
                toast(showStats ? "آمار روشن" : "آمار خاموش");
            }
            if (i == 9) {
                autoSave = !autoSave;
                prefs.edit().putBoolean("autosave", autoSave).apply();
                toast(autoSave ? "ذخیره‌ی خودکار روشن" : "ذخیره‌ی خودکار خاموش");
            }
            if (i == 10) showAbout();
        });
    }

    void showAbout() {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("ℹ️ درباره برنامه");
        b.setMessage("📓 دفتر من\n\n" +
                "نسخه ۲.۱\n" +
                "ساخته شده با ❤️\n\n" +
                "✨ ویژگی‌ها:\n" +
                "• شماره خط هوشمند\n" +
                "• Undo / Redo نامحدود\n" +
                "• جستجوی هوشمند با نرمال‌سازی\n" +
                "• حالت قفل (فقط خواندن)\n" +
                "• حالت فوکوس (تمرکز کامل)\n" +
                "• سنجاق کردن یادداشت\n" +
                "• مرتب‌سازی پیشرفته\n" +
                "• آمار زنده (حرف/کلمه/خط)\n" +
                "• ذخیره‌ی خودکار\n" +
                "• پشتیبان‌گیری ZIP\n" +
                "• تم تیره / روشن\n" +
                "• وارد کردن فایل متنی\n" +
                "• حمایت از سازنده ☕\n\n" +
                "🔗 coffeete.ir/Ayhan");
        b.setPositiveButton("☕ حمایت از سازنده", (d, i) -> openDonatePage());
        b.setNegativeButton("بستن", null);
        b.show();
    }

    // ==================== Import / Backup ====================
    void receive(Intent in) {
        if (in == null || !Intent.ACTION_SEND.equals(in.getAction())) return;
        CharSequence s = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
        Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
        try {
            if (s == null && u != null)
                s = new String(bytes(getContentResolver().openInputStream(u)), "UTF-8");
        } catch (Exception e) { toast("خواندن متن نشد"); }
        if (s == null) return;
        String t = s.toString(), first = t.trim().split("\n", 2)[0];
        File f = newFile(target());
        write(f, first.substring(0, Math.min(40, first.length())) + "\n" + t);
        open(f);
        toast("✓ یادداشت ذخیره شد");
    }

    static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    void pick(String action, String type, int code) {
        save();
        Intent i = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(type);
        if (code == IMPORT) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (code == BACKUP)
            i.putExtra(Intent.EXTRA_TITLE, "daftar-" + System.currentTimeMillis() + ".zip");
        startActivityForResult(i, code);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        try {
            if (code == IMPORT) {
                ClipData c = data.getClipData();
                int total = c == null ? 1 : c.getItemCount();
                for (int i = 0; i < total; i++)
                    importFile(c == null ? data.getData() : c.getItemAt(i).getUri());
                toast("✓ " + total + " فایل وارد شد");
            } else if (code == BACKUP) {
                OutputStream os = getContentResolver().openOutputStream(data.getData());
                if (os == null) { toast("خطا در ذخیره"); return; }
                ZipOutputStream zip = new ZipOutputStream(os);
                File[] dirs = root.listFiles();
                if (dirs != null) for (File d : dirs) {
                    File[] fs = d.listFiles();
                    if (fs != null) for (File f : fs) {
                        zip.putNextEntry(new ZipEntry(d.getName() + "/" + f.getName()));
                        zip.write(readFile(f).getBytes("UTF-8"));
                    }
                }
                zip.close();
                toast("✓ پشتیبان ساخته شد");
            } else {
                InputStream is = getContentResolver().openInputStream(data.getData());
                if (is == null) { toast("خطا در خواندن"); return; }
                ZipInputStream zip = new ZipInputStream(is);
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    String[] p = e.getName().split("/");
                    if (p.length != 2 || p[0].equals("..") || p[1].equals("..")) continue;
                    File f = new File(dir(p[0]), p[1]);
                    if (!f.exists()) {
                        byte[] b = bytes(zip);
                        FileOutputStream fo = new FileOutputStream(f);
                        fo.write(b);
                        fo.close();
                    }
                }
                zip.close();
                toast("✓ بازیابی شد");
            }
        } catch (Exception e) { toast("خطا: " + e.getMessage()); }
        showDrawer();
    }

    void importFile(Uri uri) throws IOException {
        String name = "بدون نام";
        android.database.Cursor c = getContentResolver()
                .query(uri, new String[]{"_display_name"}, null, null, null);
        if (c != null) {
            if (c.moveToFirst()) name = c.getString(0).replaceAll("\\.txt$", "");
            c.close();
        }
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) return;
        byte[] b = bytes(in);
        in.close();
        write(newFile(target()), name + "\n" + new String(b, "UTF-8"));
    }

    // ==================== Dialogs ====================
    ClipboardManager clipboard() {
        return (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void menu(String[] items, Consumer<Integer> action) {
        new AlertDialog.Builder(this).setItems(items, (d, i) -> action.accept(i)).show();
    }

    void confirm(String message, Runnable yes) {
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton("بله", (d, i) -> yes.run())
                .setNegativeButton("خیر", null).show();
    }

    void ask(String hint, String old, Consumer<String> done) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setText(old);
        input.setTextColor(ink);
        input.setHintTextColor(dim);
        new AlertDialog.Builder(this).setView(input)
                .setPositiveButton("تأیید", (d, i) -> done.accept(input.getText().toString()))
                .setNegativeButton("لغو", null).show();
    }
}
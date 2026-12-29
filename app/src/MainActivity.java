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
            body
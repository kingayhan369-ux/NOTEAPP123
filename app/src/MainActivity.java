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
    static final String TRASH = ".trash", MAIN = "عمومی", LOCK_SUFFIX = ".lock";
    static final int ACCENT = 0xFFD4AF37;
    static final int IMPORT = 1, BACKUP = 2, RESTORE = 3;
    static final long AUTO_SAVE_DELAY = 1200;
    static final long SEARCH_DELAY = 350;
    static final long STATS_DELAY = 200;
    static final int MAX_UNDO = 80;
    static final int LOCK_MODE_NORMAL = 0, LOCK_MODE_FULLSCREEN = 1;

    // ==================== Model ====================
    static class Note {
        File file;
        String title, body, nt, nb;
        long modified;
        int size;
    }

    // ==================== State ====================
    File root, editing;
    String folder, query = "", lastFind = "", sortMode = "date";
    int bg, surface, cardBg, accentBg, borderCol, ink, muted, dim;
    int qColor, aColor, accentLight, dialogBg, dialogAccent;

    EditText title, body, lineGutter;
    TextView count, header, headerSub, paper, wordCount, readTime, modeBadge;
    ScrollView reader;
    ImageView lockButton, undoButton, redoButton, pinButton;
    View pasteItem, findBar, topBarView, filterBar;
    LinearLayout bottomBar, statsBar, panel, chips;
    TextView emptyTrashButton;
    boolean locked, focusMode, autoSave, showLineNumbers, showStats, fullscreenLock;
    boolean inSettings = false;
    int lockMode = LOCK_MODE_NORMAL;
    float zoomScale = 1;
    ScaleGestureDetector pinch;
    FrameLayout overlay;
    ArrayAdapter<Note> adapter;
    final Map<String, Note> cache = new HashMap<>();
    final List<Note> all = new ArrayList<>(), shown = new ArrayList<>();
    SharedPreferences prefs;

    final List<String> undoStack = new ArrayList<>();
    final List<String> redoStack = new ArrayList<>();
    boolean recording = true;
    String lastUndoSnapshot = "";

    EditText findInput, searchInput;
    int findIndex = 0;
    final List<int[]> findMatches = new ArrayList<>();

    private final Handler debounceHandler = new Handler(Looper.getMainLooper());
    private Runnable searchDebounce, findDebounce, autoSaveRun, statsDebounce;
    private boolean gutterSyncing = false;
    private int fontSize = 17;
    private boolean darkMode = true;
    private final SimpleDateFormat dateFormat =
            new SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US);

    // ==================== Lifecycle ====================
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("daftar_prefs", 0);
        darkMode = prefs.getBoolean("dark",
                (getResources().getConfiguration().uiMode & 0x30) == 0x20);
        initColors(darkMode);
        setupSystemBars(darkMode);

        root = new File(getFilesDir(), "notes");
        if (!root.exists()) dir("نمونه سوال");
        dir(MAIN);
        dir(TRASH);

        fontSize = prefs.getInt("size", 17);
        focusMode = prefs.getBoolean("focus", false);
        autoSave = prefs.getBoolean("autosave", true);
        showLineNumbers = prefs.getBoolean("linenumbers", true);
        showStats = prefs.getBoolean("stats", true);
        sortMode = prefs.getString("sort", "date");
        lockMode = prefs.getInt("lockmode", LOCK_MODE_NORMAL);
        locked = false;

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
            bg = 0xFF0A0C10;
            surface = 0xFF161A22;
            cardBg = 0xFF11151C;
            accentBg = 0xFF0D1016;
            borderCol = 0xFF222834;
            ink = 0xFFF5F7FB;
            muted = 0xFF8A94A6;
            dim = 0xFF5A6478;
            qColor = 0xFFFF6B6B;
            aColor = 0xFFFFD93D;
            accentLight = 0x33D4AF37;
            dialogBg = 0xFF151922;
            dialogAccent = 0xFFD4AF37;
        } else {
            bg = 0xFFF5F3ED;
            surface = 0xFFEAE6DA;
            cardBg = 0xFFFFFFFF;
            accentBg = 0xFFF0ECE0;
            borderCol = 0xFFD8D2C2;
            ink = 0xFF1A1A1A;
            muted = 0xFF6B6B6B;
            dim = 0xFF9A9890;
            qColor = 0xFFD63333;
            aColor = 0xFFB8860B;
            accentLight = 0x33D4AF37;
            dialogBg = 0xFFFFFFFF;
            dialogAccent = 0xFFB8860B;
        }
    }

    void setupSystemBars(boolean dark) {
        try { getWindow().setStatusBarColor(bg); } catch (Exception ignored) {}
        try { getWindow().setNavigationBarColor(bg); } catch (Exception ignored) {}
        try {
            int flags = dark ? 0 : 0x2010;
            getWindow().getDecorView().setSystemUiVisibility(flags);
        } catch (Exception ignored) {}
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); receive(i); }

    @Override protected void onPause() {
        if (autoSave) save();
        super.onPause();
    }

    @Override protected void onDestroy() {
        if (debounceHandler != null) debounceHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        // ✅ ترتیب خروج
        if (inSettings) {
            returnToMain();
            return;
        }
        if (locked && fullscreenLock) {
            exitFullscreenLock();
            return;
        }
        if (findBar != null && findBar.getVisibility() == View.VISIBLE) {
            closeFind();
            return;
        }
        if (overlay != null && overlay.getVisibility() == View.VISIBLE) {
            hideDrawer();
            return;
        }
        if (focusMode) {
            toggleFocus();
            return;
        }
        super.onBackPressed();
    }

    // ==================== UI Helpers ====================
    int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    GradientDrawable round(int color) { return round(color, 16); }

    GradientDrawable roundStroke(int color, int stroke, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        g.setStroke(dp(1), stroke);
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
        t.setBackground(round(fill, 14));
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
        e.setHighlightColor(accentLight);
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
        p.setMargins(dp(12), dp(8), dp(12), dp(8));
        v.setLayoutParams(p);
        return v;
    }

    // ==================== Build Main UI ====================
    void build() {
        // ✅ لغو callbackهای معلق قبلی برای جلوگیری از تداخل
        if (debounceHandler != null) debounceHandler.removeCallbacksAndMessages(null);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(bg);
        frame.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        LinearLayout page = box(LinearLayout.VERTICAL);
        page.setFocusableInTouchMode(true);

        topBarView = buildTopBar();
        page.addView(topBarView, lp(-1, -2, 0, 0));

        filterBar = buildFilterBar();
        page.addView(filterBar, lp(-1, -2, 0, 0));

        findBar = buildFindBar();
        findBar.setVisibility(View.GONE);
        page.addView(findBar, lp(-1, -2, 0, 4));

        // Editor card
        FrameLayout card = new FrameLayout(this);
        card.setBackground(roundStroke(cardBg, borderCol, 20));

        LinearLayout editRow = box(LinearLayout.HORIZONTAL);

        lineGutter = field("", fontSize);
        lineGutter.setEnabled(false);
        lineGutter.setFocusable(false);
        lineGutter.setFocusableInTouchMode(false);
        lineGutter.setGravity(Gravity.TOP | Gravity.END);
        lineGutter.setPadding(dp(10), dp(16), dp(8), dp(16));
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
        body.setPadding(dp(16), dp(16), dp(20), dp(16));
        body.setTypeface(Typeface.MONOSPACE);
        body.setHighlightColor(accentLight);
        editRow.addView(body, new LinearLayout.LayoutParams(0, -1, 1));

        card.addView(editRow, new FrameLayout.LayoutParams(-1, -1));

        paper = text("", fontSize, ink);
        paper.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        paper.setLineSpacing(0, 1.7f);
        paper.setPadding(dp(24), dp(20), dp(24), dp(20));
        paper.setTextIsSelectable(true);
        paper.setTypeface(Typeface.DEFAULT);
        reader = new ScrollView(this);
        reader.setOverScrollMode(View.OVER_SCROLL_NEVER);
        reader.addView(paper);
        reader.setVisibility(View.GONE);
        card.addView(reader, new FrameLayout.LayoutParams(-1, -1));

        page.addView(card, lp(-1, 0, 1, 8));

        // Stats
        statsBar = box(LinearLayout.HORIZONTAL);
        statsBar.setGravity(Gravity.CENTER);
        statsBar.setPadding(dp(8), dp(4), dp(8), dp(4));
        count = text("", 11, muted);
        wordCount = text("", 11, muted);
        readTime = text("", 11, muted);
        statsBar.addView(count);
        statsBar.addView(text("  ·  ", 11, dim));
        statsBar.addView(wordCount);
        statsBar.addView(text("  ·  ", 11, dim));
        statsBar.addView(readTime);
        page.addView(statsBar);

        watch(body, () -> {
            scheduleStats();
            recordHistory();
            if (autoSave) scheduleSave();
        });
        watch(title, () -> {
            recordHistory();
            scheduleStats();
            if (autoSave) scheduleSave();
        });

        body.setOnTouchListener((v, event) -> {
            if (pinch != null) pinch.onTouchEvent(event);
            return false;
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

        // Bottom bar
        bottomBar = box(LinearLayout.HORIZONTAL);
        bottomBar.setBackground(roundStroke(surface, borderCol, 18));
        bottomBar.setPadding(dp(6), dp(6), dp(6), dp(6));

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

        // Drawer
        overlay = new FrameLayout(this);
        overlay.setBackgroundColor(darkMode ? 0xCC000000 : 0x99000000);
        overlay.setVisibility(View.GONE);
        overlay.setOnClickListener(v -> hideDrawer());

        panel = box(LinearLayout.VERTICAL);
        panel.setBackgroundColor(bg);
        panel.setClickable(true);
        panel.setPadding(dp(16), dp(24), dp(16), dp(12));

        // ✅ کارت هدر «دفتر من»
        LinearLayout headerCard = box(LinearLayout.HORIZONTAL);
        headerCard.setGravity(Gravity.CENTER_VERTICAL);
        headerCard.setBackground(roundStroke(surface, borderCol, 16));
        headerCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        headerCard.setElevation(dp(2));
        headerCard.setLayoutParams(lp(-1, -2, 0, 12));

        TextView hIcon = text("📓", 30, ACCENT);
        headerCard.addView(hIcon);

        LinearLayout headerTexts = box(LinearLayout.VERTICAL);
        headerTexts.setPadding(dp(10), 0, 0, 0);

        header = text("دفتر من", 21, ink);
        header.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        header.setLetterSpacing(0.03f);
        headerTexts.addView(header);

        headerSub = text("", 12, muted);
        headerTexts.addView(headerSub);

        headerCard.addView(headerTexts, lp(0, -2, 1, 0));

        panel.addView(headerCard);

        searchInput = field("جستجو در همه یادداشت‌ها", 15);
        searchInput.setSingleLine();
        searchInput.setBackground(roundStroke(surface, borderCol, 14));
        searchInput.setPadding(dp(16), dp(12), dp(16), dp(12));
        panel.addView(searchInput, lp(-1, -2, 0, 6));

        watch(searchInput, () -> {
            query = searchInput.getText().toString();
            if (searchDebounce != null) debounceHandler.removeCallbacks(searchDebounce);
            searchDebounce = this::filter;
            debounceHandler.postDelayed(searchDebounce, SEARCH_DELAY);
        });

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        chips = box(LinearLayout.HORIZONTAL);
        scroll.addView(chips);
        panel.addView(scroll);

        panel.addView(divider());

        adapter = new ArrayAdapter<Note>(this, 0, shown) {
            @Override public View getView(int i, View v, ViewGroup parent) {
                return row(shown.get(i));
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setDivider(null);
        list.setPadding(0, dp(4), 0, dp(4));
        list.setOnItemClickListener((p, v, i, id) -> {
            open(shown.get(i).file);
            if (!query.trim().isEmpty()) {
                int pos = mark(locked ? (Spannable) paper.getText() : body.getText(),
                        words(), -1);
                if (pos >= 0) jump(pos);
            }
        });
        // ✅ لانگ‌پرس روی یادداشت → منوی سریع
        list.setOnItemLongClickListener((p, v, i, id) -> {
            quickNoteMenu(shown.get(i));
            return true;
        });
        panel.addView(list, lp(-1, 0, 1, 0));

        // ✅ دکمه خالی کردن سطل زباله (فقط وقتی تو سطل زباله هستی)
        emptyTrashButton = button("🗑️  خالی کردن سطل زباله", 0xFFFF6B6B, 0xFFFFFFFF,
                this::emptyTrash);
        emptyTrashButton.setVisibility(View.GONE);
        panel.addView(emptyTrashButton, lp(-1, -2, 0, 6));

        panel.addView(button("＋  یادداشت جدید", ACCENT, 0xFF000000,
                () -> open(newFile(target()))), lp(-1, -2, 0, 6));

        panel.addView(button("⚙️  تنظیمات", surface, ink,
                this::openSettingsScreen), lp(-1, -2, 0, 0));

        int width = Math.min(dp(380),
                getResources().getDisplayMetrics().widthPixels * 90 / 100);
        overlay.addView(panel, new FrameLayout.LayoutParams(width, -1, Gravity.START));

        frame.addView(overlay);

        setContentView(frame);
        applyLock();
        updateFilterBar();
        updateStats();
    }

    LinearLayout buildTopBar() {
        LinearLayout top = box(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(6), dp(10), dp(6), dp(10));

        top.addView(iconButton("M 4 7 L 20 7 M 4 12 L 20 12 M 4 17 L 14 17", this::showDrawer));

        title = field("نام یادداشت", 17);
        title.setSingleLine();
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ink);
        title.setHintTextColor(dim);
        top.addView(title, lp(0, -2, 1, 0));

        pinButton = iconButton("M 12 4 L 12 14 M 8 8 L 12 4 L 16 8 M 6 18 L 18 18",
                this::togglePin);
        top.addView(pinButton);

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
        bar.setPadding(dp(14), dp(0), dp(14), dp(8));

        modeBadge = text("✏️ ویرایش", 11, muted);
        bar.addView(modeBadge, lp(0, -2, 1, 0));

        TextView sortBtn = text("⇅ مرتب‌سازی", 11, ACCENT);
        sortBtn.setOnClickListener(v -> showSortMenu());
        bar.addView(sortBtn);

        return bar;
    }

    View buildFindBar() {
        LinearLayout bar = box(LinearLayout.HORIZONTAL);
        bar.setBackground(roundStroke(surface, borderCol, 14));
        bar.setPadding(dp(8), dp(6), dp(8), dp(6));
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

    // ==================== Debounced ====================
    private void scheduleStats() {
        if (statsDebounce != null) debounceHandler.removeCallbacks(statsDebounce);
        statsDebounce = () -> {
            updateGutter();
            updateStats();
        };
        debounceHandler.postDelayed(statsDebounce, STATS_DELAY);
    }

    private void scheduleSave() {
        if (autoSaveRun != null) debounceHandler.removeCallbacks(autoSaveRun);
        autoSaveRun = this::save;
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
                if (k.equals("Z") || k.equals("z")) { path.close(); continue; }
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

    // ==================== قفل per-note ====================
    File lockFileFor(File f) {
        return new File(f.getParentFile(), f.getName() + LOCK_SUFFIX);
    }

    boolean isLockedFile(File f) {
        return f != null && lockFileFor(f).exists();
    }

    void setLockedFile(File f, boolean lock) {
        if (f == null) return;
        File lf = lockFileFor(f);
        if (lock) {
            try { lf.createNewFile(); } catch (IOException ignored) {}
        } else {
            lf.delete();
        }
    }

    void togglePin() {
        if (editing == null || !editing.exists()) { toast("یادداشت خالی"); return; }
        save();
        String n = editing.getName();
        File to = new File(editing.getParentFile(),
                n.startsWith("!") ? n.substring(1) : "!" + n);
        File oldLock = lockFileFor(editing);
        boolean hadLock = oldLock.exists();
        if (editing.renameTo(to)) {
            if (hadLock) oldLock.renameTo(lockFileFor(to));
            cache.remove(editing.getPath());
            editing = to;
            prefs.edit().putString("last", editing.getPath()).commit();
            boolean nowPinned = editing.getName().startsWith("!");
            toast(nowPinned ? "📌 سنجاق شد" : "سنجاق برداشته شد");
            updatePinIcon();
        } else {
            toast("خطا در تغییر نام");
        }
    }

    void updatePinIcon() {
        if (pinButton != null && editing != null) {
            boolean pinned = editing.getName().startsWith("!");
            pinButton.setImageBitmap(icon("M 12 4 L 12 14 M 8 8 L 12 4 L 16 8 M 6 18 L 18 18",
                    pinned ? ACCENT : ink));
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
            prefs.edit().putString("sort", sortMode).commit();
            refresh();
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
        if (normTerm.isEmpty()) return;

        int idx = 0;
        while ((idx = normFull.indexOf(normTerm, idx)) >= 0) {
            int startOrig = map[idx];
            int endIdx = Math.min(idx + normTerm.length() - 1, full.length() - 1);
            if (endIdx < 0 || endIdx >= map.length) break;
            int endOrig = Math.min(map[endIdx] + 1, full.length());
            if (endOrig > startOrig) {
                t.setSpan(new BackgroundColorSpan(0x66D4AF37), startOrig, endOrig,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                findMatches.add(new int[]{startOrig, endOrig});
            }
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
        t.setSpan(new BackgroundColorSpan(0x99D4AF37), m[0], m[1],
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        jump(m[0]);
    }

    // ==================== Zoom ====================
    void zoom(int step) {
        fontSize = Math.max(12, Math.min(42, fontSize + step));
        prefs.edit().putInt("size", fontSize).commit();
        body.setTextSize(fontSize);
        paper.setTextSize(fontSize);
        lineGutter.setTextSize(fontSize);
        updateGutter();
    }

    // ==================== Lock + Fullscreen ====================
    void toggleLock() {
        if (editing == null) return;
        if (!locked) {
            showLockModeDialog();
        } else {
            locked = false;
            fullscreenLock = false;
            setLockedFile(editing, false);
            applyLock();
            restoreSystemBars();
            toast("🔓 قفل باز شد: ویرایش");
        }
    }

    // ✅ خروج از فول‌اسکرین — همچنان قفل می‌مونه
    void exitFullscreenLock() {
        fullscreenLock = false;
        lockMode = LOCK_MODE_NORMAL;
        prefs.edit().putInt("lockmode", LOCK_MODE_NORMAL).commit();
        restoreSystemBars();
        applyLock();
        toast("🔒 خروج از حالت تمام‌صفحه");
    }

    void restoreSystemBars() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(darkMode ? 0 : 0x2010);
            getWindow().setStatusBarColor(bg);
            getWindow().setNavigationBarColor(bg);
        } catch (Exception ignored) {}
    }

    void enterFullscreen() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        } catch (Exception ignored) {}
    }

    void showLockModeDialog() {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle("🔒 حالت قفل");
        b.setMessage("چطور قفل بشه؟");
        b.setPositiveButton("📖 حالت عادی", (d, i) -> {
            lockMode = LOCK_MODE_NORMAL;
            prefs.edit().putInt("lockmode", LOCK_MODE_NORMAL).commit();
            setLockedFile(editing, true);
            locked = true;
            fullscreenLock = false;
            applyLock();
            toast("🔒 قفل شد: حالت خواندن");
        });
        b.setNeutralButton("🎯 تمام صفحه", (d, i) -> {
            lockMode = LOCK_MODE_FULLSCREEN;
            prefs.edit().putInt("lockmode", LOCK_MODE_FULLSCREEN).commit();
            setLockedFile(editing, true);
            locked = true;
            fullscreenLock = true;
            applyLock();
            enterFullscreen();
            toast("🎯 تمام صفحه فعال شد — Back برای خروج");
        });
        b.setNegativeButton("لغو", null);
        AlertDialog d = b.create();
        d.setOnShowListener(dialog -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(dialogAccent);
            d.getButton(AlertDialog.BUTTON_NEUTRAL).setTextColor(dialogAccent);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted);
        });
        d.show();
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

            if (fullscreenLock) {
                if (topBarView != null) topBarView.setVisibility(View.GONE);
                if (filterBar != null) filterBar.setVisibility(View.GONE);
                statsBar.setVisibility(View.GONE);
                bottomBar.setVisibility(View.GONE);
                findBar.setVisibility(View.GONE);
                reader.setBackgroundColor(bg);
                reader.setPadding(dp(8), dp(8), dp(8), dp(8));
                paper.setPadding(dp(28), dp(28), dp(28), dp(28));
                paper.setLineSpacing(0, 1.9f);
                paper.setTextColor(ink);
                if (modeBadge != null) {
                    modeBadge.setText("🎯 تمام صفحه");
                    modeBadge.setTextColor(ACCENT);
                }
            } else {
                if (topBarView != null) topBarView.setVisibility(View.VISIBLE);
                if (filterBar != null) filterBar.setVisibility(View.VISIBLE);
                statsBar.setVisibility(View.GONE);
                bottomBar.setVisibility(View.GONE);
                findBar.setVisibility(View.GONE);
                if (modeBadge != null) {
                    modeBadge.setText("🔒 حالت خواندن");
                    modeBadge.setTextColor(ACCENT);
                }
                reader.setPadding(0, 0, 0, 0);
                paper.setPadding(dp(24), dp(20), dp(24), dp(20));
                paper.setLineSpacing(0, 1.7f);
                paper.setTextColor(ink);
            }
        } else {
            // ✅ بازگشت به ویرایش
            body.setVisibility(View.VISIBLE);
            if (lineGutter != null)
                lineGutter.setVisibility(showLineNumbers ? View.VISIBLE : View.GONE);
            reader.setVisibility(View.GONE);
            pasteItem.setVisibility(View.VISIBLE);
            title.setEnabled(true);
            undoButton.setVisibility(View.VISIBLE);
            redoButton.setVisibility(View.VISIBLE);
            statsBar.setVisibility(showStats ? View.VISIBLE : View.GONE);
            bottomBar.setVisibility(View.VISIBLE);
            if (topBarView != null) topBarView.setVisibility(View.VISIBLE);
            if (filterBar != null) filterBar.setVisibility(View.VISIBLE);
            if (modeBadge != null) {
                modeBadge.setText("✏️ ویرایش");
                modeBadge.setTextColor(muted);
            }
            // ✅ اعمال فوکوس‌مود بعد از آنلاک
            applyFocus();
        }
        String base = "M 6 11 L 18 11 L 18 20 L 6 20 Z M 8 11 L 8 7 L 10 4 L 14 4 L 16 7";
        lockButton.setImageBitmap(icon(locked ? base + " L 16 11" : base,
                locked ? ACCENT : ink));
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

    // ==================== Focus ====================
    void toggleFocus() {
        focusMode = !focusMode;
        prefs.edit().putBoolean("focus", focusMode).commit();
        applyFocus();
        updateFilterBar();
        toast(focusMode ? "🎯 حالت فوکوس فعال" : "حالت فوکوس غیرفعال");
    }

    void applyFocus() {
        if (locked) return;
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
            if (lineGutter != null && showLineNumbers)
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

    // ==================== Undo/Redo ====================
    void recordHistory() {
        if (!recording) return;
        String cur = body.getText().toString();
        if (cur.equals(lastUndoSnapshot)) return;
        lastUndoSnapshot = cur;
        if (undoStack.size() > 0 && undoStack.get(undoStack.size() - 1).equals(cur)) return;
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
        String prev = undoStack.get(undoStack.size() - 1);
        lastUndoSnapshot = prev;
        body.setText(prev);
        body.setSelection(body.length());
        recording = true;
        updateUndoButtons();
    }

    void redo() {
        if (redoStack.isEmpty()) return;
        String next = redoStack.remove(redoStack.size() - 1);
        undoStack.add(next);
        recording = false;
        lastUndoSnapshot = next;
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
        if (statsBar != null)
            statsBar.setVisibility(showStats && !locked && !focusMode ? View.VISIBLE : View.GONE);
    }

    // ==================== Rows ====================
    View row(Note n) {
        LinearLayout r = box(LinearLayout.VERTICAL);
        r.setPadding(dp(14), dp(14), dp(14), dp(14));
        boolean isCurrent = n.file.equals(editing);
        r.setBackground(roundStroke(surface, isCurrent ? ACCENT : borderCol, 14));
        r.setElevation(isCurrent ? dp(3) : dp(1));

        String name = n.title.isEmpty() ? "بدون نام" : n.title;
        boolean pinned = n.file.getName().startsWith("!");
        boolean noteLocked = isLockedFile(n.file);
        String prefix = (pinned ? "📌 " : "") + (noteLocked ? "🔒 " : "");
        SpannableString head = new SpannableString(prefix + name);
        int start = 0;
        String[] w = words();
        if (!w[0].isEmpty()) {
            int[] map = new int[n.body.length()];
            int at = norm(n.body, map).indexOf(w[0]);
            if (at >= 0)
                start = Math.max(0, Math.min(map[at] - 30,
                        Math.max(0, n.body.length() - 1)));
            mark(head, w, -1);
        }
        int endIdx = Math.min(n.body.length(), start + 90);
        SpannableString snippet = new SpannableString(
                endIdx > start && start < n.body.length()
                        ? n.body.substring(start, endIdx).replace('\n', ' ') : "");
        if (!w[0].isEmpty()) mark(snippet, w, -1);

        TextView a = text("", 16, ink), b = text("", 13, muted);
        a.setText(head);
        b.setText(snippet);
        a.setSingleLine();
        b.setSingleLine();
        r.addView(a);
        r.addView(b);

        LinearLayout meta = box(LinearLayout.HORIZONTAL);
        meta.setPadding(0, dp(6), 0, 0);
        TextView dateTv = text(dateFormat.format(new Date(n.file.lastModified())), 10, dim);
        meta.addView(dateTv);
        TextView sizeTv = text("  ·  " + (n.body.length() / 1000.0 > 0.1 ?
                String.format(Locale.US, "%.1fKB", n.body.length() / 1000.0) :
                n.body.length() + "B"), 10, dim);
        meta.addView(sizeTv);
        r.addView(meta);

        return r;
    }

    // ✅ منوی سریع لانگ‌پرس
    void quickNoteMenu(Note n) {
        boolean pinned = n.file.getName().startsWith("!");
        boolean trashed = n.file.getParentFile().getName().equals(TRASH);
        String[] options;
        if (trashed) {
            options = new String[]{"♻️ بازیابی به " + MAIN, "❌ حذف همیشگی", "📋 کپی متن"};
        } else {
            options = new String[]{
                    pinned ? "📌 برداشتن سنجاق" : "📌 سنجاق کردن",
                    "✏️ تغییر نام",
                    "📋 کپی متن",
                    "📁 انتقال به پوشه دیگر",
                    "🗑️ انتقال به سطل زباله"
            };
        }
        menu(options, i -> {
            if (trashed) {
                if (i == 0) {
                    if (move(n.file, MAIN)) {
                        if (n.file.equals(editing)) {
                            editing = new File(dir(MAIN), n.file.getName());
                            prefs.edit().putString("last", editing.getPath()).commit();
                        }
                        refresh();
                        toast("✓ بازیابی شد");
                    } else toast("خطا");
                } else if (i == 1) {
                    confirm("حذف همیشگی؟", () -> {
                        n.file.delete();
                        lockFileFor(n.file).delete();
                        cache.remove(n.file.getPath());
                        if (n.file.equals(editing)) {
                            editing = null;
                            open(newFile(MAIN));
                        }
                        refresh();
                        toast("حذف شد");
                    });
                } else if (i == 2) {
                    clipboard().setPrimaryClip(ClipData.newPlainText("note", n.body));
                    toast("✓ کپی شد");
                }
            } else {
                if (i == 0) {
                    String name = n.file.getName();
                    File to = new File(n.file.getParentFile(),
                            name.startsWith("!") ? name.substring(1) : "!" + name);
                    File oldLock = lockFileFor(n.file);
                    boolean hadLock = oldLock.exists();
                    if (n.file.renameTo(to)) {
                        if (hadLock) oldLock.renameTo(lockFileFor(to));
                        cache.remove(n.file.getPath());
                        if (n.file.equals(editing)) {
                            editing = to;
                            prefs.edit().putString("last", to.getPath()).commit();
                            updatePinIcon();
                        }
                        toast(pinned ? "📌 برداشته شد" : "📌 سنجاق شد");
                        refresh();
                    } else toast("خطا");
                } else if (i == 1) {
                    ask("نام جدید", n.title, s -> {
                        String newTitle = s.trim();
                        if (newTitle.isEmpty()) return;
                        write(n.file, newTitle + "\n" + n.body);
                        cache.remove(n.file.getPath());
                        if (n.file.equals(editing)) title.setText(newTitle);
                        refresh();
                        toast("✓ تغییر نام");
                    });
                } else if (i == 2) {
                    clipboard().setPrimaryClip(ClipData.newPlainText("note", n.body));
                    toast("✓ کپی شد");
                } else if (i == 3) {
                    List<String> f = folders();
                    menu(f.toArray(new String[0]), k -> {
                        if (move(n.file, f.get(k))) {
                            if (n.file.equals(editing)) {
                                editing = new File(dir(f.get(k)), n.file.getName());
                                prefs.edit().putString("last", editing.getPath()).commit();
                            }
                            refresh();
                            toast("منتقل شد");
                        } else toast("خطا");
                    });
                } else if (i == 4) {
                    confirm("به سطل زباله منتقل شود؟", () -> {
                        if (move(n.file, TRASH)) {
                            if (n.file.equals(editing)) {
                                editing = new File(dir(TRASH), n.file.getName());
                                prefs.edit().putString("last", editing.getPath()).commit();
                            }
                            refresh();
                            toast("✓ به سطل زباله رفت");
                        } else toast("خطا");
                    });
                }
            }
        });
    }

    // ✅ خالی کردن سطل زباله
    void emptyTrash() {
        confirm("همه یادداشت‌های سطل زباله برای همیشه حذف شوند؟", () -> {
            File[] files = dir(TRASH).listFiles();
            int count = 0;
            if (files != null) for (File f : files) {
                if (f.getName().endsWith(LOCK_SUFFIX)) {
                    f.delete();
                    continue;
                }
                f.delete();
                lockFileFor(f).delete();
                cache.remove(f.getPath());
                count++;
            }
            if (editing != null && editing.getParentFile().getName().equals(TRASH)) {
                editing = null;
                open(newFile(MAIN));
            }
            refresh();
            toast("✓ " + count + " یادداشت حذف شد");
        });
    }

    void showDrawer() {
        save();
        hideKeyboard();
        refresh();
        overlay.setVisibility(View.VISIBLE);
        panel.setTranslationX(panel.getLayoutParams().width);
        panel.animate().translationX(0).setDuration(200).start();
    }

    // ✅ بستن با انیمیشن
    void hideDrawer() {
        if (overlay == null || panel == null || overlay.getVisibility() != View.VISIBLE) {
            if (overlay != null) overlay.setVisibility(View.GONE);
            return;
        }
        panel.animate()
                .translationX(panel.getLayoutParams().width)
                .setDuration(200)
                .withEndAction(() -> overlay.setVisibility(View.GONE))
                .start();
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
            if (map != null && out.length() < map.length) map[out.length()] = i;
            out.append(Character.toLowerCase(c));
        }
        return out.toString();
    }

    String[] words() {
        String q = norm(query, null).trim();
        if (q.isEmpty()) return new String[]{""};
        return q.split("\\s+");
    }

    int mark(Spannable s, String[] words, int after) {
        int[] map = new int[s.length()];
        String n = norm(s, map);
        int first = -1, next = -1;
        for (String w : words) {
            if (w.isEmpty()) continue;
            int idx = 0;
            while ((idx = n.indexOf(w, idx)) >= 0) {
                int p = map[idx];
                int endPos = Math.min(idx + w.length() - 1, map.length - 1);
                int end = Math.min(map[Math.max(endPos, 0)] + 1, s.length());
                if (p >= 0 && p < s.length() && end > p) {
                    s.setSpan(new BackgroundColorSpan(0x66D4AF37), p, end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    if (first < 0 || p < first) first = p;
                    if (p > after && (next < 0 || p < next)) next = p;
                }
                idx += w.length();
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
        // ✅ فقط اگه داریم فایل رو عوض می‌کنیم save کن
        if (editing != null && !editing.equals(f)) {
            save();
        }
        editing = f;
        Note n = read(f);
        recording = false;
        title.setText(n.title);
        body.setText(n.body);
        body.setSelection(body.length());
        undoStack.clear();
        redoStack.clear();
        lastUndoSnapshot = n.body;
        undoStack.add(n.body);
        updateUndoButtons();
        recording = true;

        prefs.edit().putString("last", f.getPath()).commit();
        overlay.setVisibility(View.GONE);
        body.clearFocus();
        locked = isLockedFile(f);
        fullscreenLock = locked && lockMode == LOCK_MODE_FULLSCREEN;
        findBar.setVisibility(View.GONE);
        applyLock();
        updateGutter();
        updateStats();
        updatePinIcon();
        reader.scrollTo(0, 0);
        updateFilterBar();
        if (fullscreenLock) enterFullscreen();
    }

    void save() {
        if (editing == null) return;
        String s = title.getText().toString().replace('\n', ' ') + "\n" + body.getText();
        if (s.trim().isEmpty() && !editing.exists()) return;
        Note old = read(editing);
        if (editing.exists() && s.equals(old.title + "\n" + old.body)) return;
        write(editing, s);
    }

    boolean move(File f, String to) {
        File target = new File(dir(to), f.getName());
        // ✅ فایل موجود در مقصد رو حذف کن تا overwrite بشه
        if (target.exists() && !target.equals(f)) {
            target.delete();
            lockFileFor(target).delete();
        }
        if (f.renameTo(target)) {
            cache.remove(f.getPath());
            return true;
        }
        return false;
    }

    void refresh() {
        all.clear();
        List<String> names = folder == null ? folders() : Collections.singletonList(folder);
        for (String name : names) {
            File[] files = dir(name).listFiles();
            if (files != null) for (File f : files) {
                if (f.getName().endsWith(LOCK_SUFFIX)) continue;
                all.add(read(f));
            }
        }
        sortNotes();
        // ✅ هدر با عنوان ثابت + زیرنویس آماری
        header.setText("دفتر من");
        long totalSize = 0;
        for (Note n : all) totalSize += n.body.length();
        headerSub.setText(all.size() + " یادداشت · " + formatSize(totalSize));

        chips.removeAllViews();
        chip("همه", null);
        for (String f : folders()) chip(f, f);
        chip("سطل زباله", TRASH);

        // ✅ نمایش دکمه خالی کردن سطل زباله فقط تو اون حالت
        if (emptyTrashButton != null) {
            emptyTrashButton.setVisibility(TRASH.equals(folder) ? View.VISIBLE : View.GONE);
        }
        filter();
    }

    String formatSize(long bytes) {
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1fKB", bytes / 1024.0);
        return String.format(Locale.US, "%.1fMB", bytes / (1024.0 * 1024.0));
    }

    void sortNotes() {
        if ("title".equals(sortMode)) {
            all.sort((a, b) -> a.title.compareToIgnoreCase(b.title));
        } else if ("size".equals(sortMode)) {
            all.sort((a, b) -> Integer.compare(b.body.length(), a.body.length()));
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
        boolean hasQuery = !w[0].isEmpty();
        for (Note n : all) {
            boolean ok = true;
            for (String s : w) {
                if (s.isEmpty()) continue;
                ok &= n.nt.contains(s) || n.nb.contains(s);
            }
            if (ok) shown.add(n);
        }
        if (hasQuery)
            shown.sort((a, b) -> Boolean.compare(b.nt.contains(w[0]), a.nt.contains(w[0])));
        adapter.notifyDataSetChanged();
    }

    void chip(String label, String value) {
        boolean on = Objects.equals(folder, value);
        TextView c = button(label, on ? ACCENT : surface, on ? 0xFF000000 : ink,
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
                        if (files != null) for (File f : files) {
                            if (f.getName().endsWith(LOCK_SUFFIX)) {
                                f.delete();
                                continue;
                            }
                            move(f, TRASH);
                        }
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
                    boolean ok = move(editing, f.get(k));
                    if (ok) {
                        editing = new File(dir(f.get(k)), editing.getName());
                        prefs.edit().putString("last", editing.getPath()).commit();
                        toast("منتقل شد");
                    } else {
                        toast("خطا در انتقال");
                    }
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
                lockFileFor(editing).delete();
                discard();
            });
            else { move(editing, TRASH); discard(); }
        });
    }

    void showNoteInfo() {
        String info = "📌 عنوان: " + (title.getText().toString().isEmpty() ?
                        "بدون نام" : title.getText()) + "\n\n"
                + "📁 پوشه: " + editing.getParentFile().getName() + "\n\n"
                + "📅 آخرین تغییر: " + dateFormat.format(new Date(editing.lastModified())) + "\n\n"
                + "📏 اندازه: " + editing.length() + " بایت\n\n"
                + "✍️ حروف: " + body.length() + "\n\n"
                + "📝 کلمات: " + countWords(body.getText().toString()) + "\n\n"
                + "📄 خطوط: " + countLines(body.getText().toString()) + "\n\n"
                + "⏱️ زمان مطالعه: ~" + Math.max(1, countWords(body.getText().toString()) / 200) + " دقیقه"
                + (isLockedFile(editing) ? "\n\n🔒 قفل‌شده" : "");
        themedDialog("📄 اطلاعات یادداشت", info);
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
            modeBadge.setText(fullscreenLock ? "🎯 تمام صفحه" : "🔒 حالت خواندن");
            modeBadge.setTextColor(ACCENT);
        } else if (focusMode) {
            modeBadge.setText("🎯 حالت فوکوس");
            modeBadge.setTextColor(ACCENT);
        } else {
            modeBadge.setText("✏️ ویرایش");
            modeBadge.setTextColor(muted);
        }
    }

    // ==================== 📱 صفحه تنظیمات ====================
    void openSettingsScreen() {
        overlay.setVisibility(View.GONE);
        save();  // ✅ قبل از رفتن به تنظیمات ذخیره کن
        inSettings = true;
        buildSettingsScreen();
    }

    void buildSettingsScreen() {
        FrameLayout rootFrame = new FrameLayout(this);
        rootFrame.setBackgroundColor(bg);
        rootFrame.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);

        // نوار بالا
        LinearLayout topBar = box(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(6), dp(10), dp(6), dp(10));
        topBar.setBackgroundColor(bg);

        ImageView back = iconButton("M 15 5 L 8 12 L 15 19", this::returnToMain);
        topBar.addView(back);

        TextView titleTv = text("تنظیمات", 18, ink);
        titleTv.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        titleTv.setLetterSpacing(0.02f);
        topBar.addView(titleTv, lp(0, -2, 1, 0));

        rootFrame.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // محتوای اسکرول‌شونده
        ScrollView scroll = new ScrollView(this);
        scroll.setPadding(0, dp(64), 0, dp(20));
        scroll.setFillViewport(true);

        LinearLayout content = box(LinearLayout.VERTICAL);
        content.setPadding(dp(16), dp(16), dp(16), dp(16));

        // بخش ۱: ظاهر
        content.addView(sectionTitle("🎨 ظاهر"));
        content.addView(settingToggle("حالت تیره", "تیره / روشن",
                darkMode, (v) -> {
                    prefs.edit().putBoolean("dark", v).commit();
                    recreate();
                }));
        content.addView(settingToggle("شماره خط", "نمایش شماره خط‌ها",
                showLineNumbers, (v) -> {
                    showLineNumbers = v;
                    prefs.edit().putBoolean("linenumbers", v).commit();
                    if (lineGutter != null && !locked && !focusMode)
                        lineGutter.setVisibility(v ? View.VISIBLE : View.GONE);
                }));
        content.addView(settingToggle("نمایش آمار", "حرف/کلمه/خط",
                showStats, (v) -> {
                    showStats = v;
                    prefs.edit().putBoolean("stats", v).commit();
                    if (statsBar != null)
                        statsBar.setVisibility(v && !locked && !focusMode ? View.VISIBLE : View.GONE);
                }));

        content.addView(divider());

        // بخش ۲: ویرایش
        content.addView(sectionTitle("✏️ ویرایش"));
        content.addView(settingToggle("ذخیره‌ی خودکار", "ذخیره با تأخیر ۱.۲ ثانیه",
                autoSave, (v) -> {
                    autoSave = v;
                    prefs.edit().putBoolean("autosave", v).commit();
                }));

        content.addView(settingRow("📏 اندازه قلم", "فعلی: " + fontSize,
                this::showFontSizePicker));

        content.addView(settingRow("🎯 حالت فوکوس", focusMode ? "فعال — برای خروج ضربه بزن" : "نمایش فقط متن",
                () -> {
                    toggleFocus();
                    buildSettingsScreen();  // refresh subtitle
                }));

        content.addView(divider());

        // بخش ۳: پوشه‌ها و پشتیبان
        content.addView(sectionTitle("📁 پوشه‌ها و پشتیبان"));
        content.addView(settingRow("📁 پوشه جدید", "ساخت پوشه برای دسته‌بندی",
                () -> ask("نام پوشه", "", s -> {
                    if (clean(s).isEmpty()) return;
                    folder = clean(s);
                    dir(folder);
                    refresh();
                    toast("✓ پوشه ساخته شد");
                    returnToMain();
                })));

        content.addView(settingRow("📥 وارد کردن فایل", "فایل‌های متنی",
                () -> pick(Intent.ACTION_OPEN_DOCUMENT, "text/*", IMPORT)));

        content.addView(settingRow("📤 پشتیبان‌گیری", "ذخیره ZIP از همه یادداشت‌ها",
                () -> pick(Intent.ACTION_CREATE_DOCUMENT, "application/zip", BACKUP)));

        content.addView(settingRow("📂 بازیابی پشتیبان", "بازگردانی از ZIP",
                () -> pick(Intent.ACTION_OPEN_DOCUMENT, "application/zip", RESTORE)));

        content.addView(divider());

        // ✅ بخش آمار کلی
        content.addView(sectionTitle("📊 آمار کلی"));
        content.addView(settingInfo("📊 مجموع", getTotalStats()));

        content.addView(divider());

        // بخش ۴: درباره
        content.addView(sectionTitle("ℹ️ درباره"));
        content.addView(settingRow("📓 دفتر من", "نسخه ۳.۱",
                this::showAbout));

        scroll.addView(content);
        rootFrame.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        setContentView(rootFrame);
    }

    // ✅ آمار کلی برنامه
    String getTotalStats() {
        long totalBytes = 0;
        int totalNotes = 0;
        int totalWords = 0;
        File[] dirs = root.listFiles();
        if (dirs != null) {
            for (File d : dirs) {
                if (d.getName().startsWith(".")) continue;
                File[] files = d.listFiles();
                if (files != null) for (File f : files) {
                    if (f.getName().endsWith(LOCK_SUFFIX)) continue;
                    totalNotes++;
                    totalBytes += f.length();
                    try {
                        String content = readFile(f);
                        totalWords += countWords(content);
                    } catch (IOException ignored) {}
                }
            }
        }
        return totalNotes + " یادداشت · " + formatSize(totalBytes) + " · " + totalWords + " کلمه";
    }

    TextView sectionTitle(String s) {
        TextView t = text(s, 14, ACCENT);
        t.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        t.setLetterSpacing(0.02f);
        t.setPadding(dp(4), dp(12), dp(4), dp(8));
        return t;
    }

    View settingToggle(String title, String subtitle, boolean initial, Consumer<Boolean> onChange) {
        final boolean[] value = {initial};
        LinearLayout row = box(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(roundStroke(surface, borderCol, 14));
        row.setLayoutParams(lp(-1, -2, 0, 4));

        LinearLayout texts = box(LinearLayout.VERTICAL);
        TextView t1 = text(title, 15, ink);
        t1.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        TextView t2 = text(subtitle, 12, muted);
        texts.addView(t1);
        texts.addView(t2);
        row.addView(texts, lp(0, -2, 1, 0));

        final Switch toggle = new Switch(this);
        toggle.setChecked(initial);
        toggle.setOnCheckedChangeListener((btn, isChecked) -> {
            value[0] = isChecked;
            onChange.accept(isChecked);
        });
        row.addView(toggle);

        row.setOnClickListener(v -> toggle.setChecked(!toggle.isChecked()));
        return row;
    }

    View settingRow(String title, String subtitle, Runnable action) {
        LinearLayout row = box(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(roundStroke(surface, borderCol, 14));
        row.setLayoutParams(lp(-1, -2, 0, 4));

        LinearLayout texts = box(LinearLayout.VERTICAL);
        TextView t1 = text(title, 15, ink);
        t1.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        TextView t2 = text(subtitle, 12, muted);
        texts.addView(t1);
        texts.addView(t2);
        row.addView(texts, lp(0, -2, 1, 0));

        ImageView arrow = new ImageView(this);
        arrow.setImageBitmap(icon("M 10 8 L 14 12 L 10 16", muted));
        row.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));

        row.setOnClickListener(v -> action.run());
        return row;
    }

    // ✅ ردیف اطلاعاتی بدون فلش
    View settingInfo(String title, String subtitle) {
        LinearLayout row = box(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        row.setBackground(roundStroke(surface, borderCol, 14));
        row.setLayoutParams(lp(-1, -2, 0, 4));

        LinearLayout texts = box(LinearLayout.VERTICAL);
        TextView t1 = text(title, 15, ink);
        t1.setTypeface(Typeface.SANS_SERIF, Typeface.BOLD);
        TextView t2 = text(subtitle, 13, muted);
        texts.addView(t1);
        texts.addView(t2);
        row.addView(texts, lp(0, -2, 1, 0));
        return row;
    }

    void showFontSizePicker() {
        menu(new String[]{"خیلی کوچک (14)", "کوچک (16)", "متوسط (18)",
                        "بزرگ (22)", "خیلی بزرگ (26)"}, i -> {
            fontSize = new int[]{14, 16, 18, 22, 26}[i];
            prefs.edit().putInt("size", fontSize).commit();
            buildSettingsScreen();
            toast("اندازه قلم: " + fontSize);
        });
    }

    // ✅ برگشت از تنظیمات — با save و reset درست
    void returnToMain() {
        inSettings = false;
        save();  // ✅ ذخیره با ویوهای فعلی
        editing = null;  // ✅ جلوگیری از save اشتباه
        build();
        File last = new File(prefs.getString("last", ""));
        if (last.isFile()) open(last);
    }

    // ==================== Dialogs ====================
    ClipboardManager clipboard() {
        return (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void themedDialog(String title, String message) {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(title);
        b.setMessage(message);
        b.setPositiveButton("باشه", null);
        AlertDialog d = b.create();
        d.setOnShowListener(dialog -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(dialogAccent);
        });
        d.show();
    }

    void menu(String[] items, Consumer<Integer> action) {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setItems(items, (d, i) -> action.accept(i));
        AlertDialog d = b.create();
        d.show();
    }

    void confirm(String message, Runnable yes) {
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setMessage(message);
        b.setPositiveButton("بله", (d, i) -> yes.run());
        b.setNegativeButton("خیر", null);
        AlertDialog d = b.create();
        d.setOnShowListener(dialog -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(dialogAccent);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted);
        });
        d.show();
    }

    void ask(String hint, String old, Consumer<String> done) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setText(old);
        input.setTextColor(ink);
        input.setHintTextColor(dim);
        input.setBackground(roundStroke(surface, borderCol, 12));
        input.setPadding(dp(14), dp(12), dp(14), dp(12));
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setView(input);
        b.setPositiveButton("تأیید", (d, i) -> done.accept(input.getText().toString()));
        b.setNegativeButton("لغو", null);
        AlertDialog d = b.create();
        d.setOnShowListener(dialog -> {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(dialogAccent);
            d.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(muted);
        });
        d.show();
    }

    void showAbout() {
        themedDialog("ℹ️ درباره برنامه",
                "📓 دفتر من\n\n" +
                "نسخه ۳.۱\n" +
                "ساخته شده با ❤️\n\n" +
                "✨ ویژگی‌ها:\n" +
                "• شماره خط هوشمند\n" +
                "• Undo / Redo نامحدود\n" +
                "• جستجوی هوشمند با نرمال‌سازی\n" +
                "• قفل per-note (عادی / تمام‌صفحه)\n" +
                "• حالت فوکوس\n" +
                "• سنجاق کردن\n" +
                "• مرتب‌سازی پیشرفته\n" +
                "• آمار زنده\n" +
                "• ذخیره‌ی خودکار\n" +
                "• پشتیبان‌گیری ZIP\n" +
                "• تم تیره / روشن\n" +
                "• pinch-to-zoom\n" +
                "• منوی سریع لانگ‌پرس\n" +
                "• خالی کردن سطل زباله");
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
        int total = 0;
        int limit = 50 * 1024 * 1024;
        while ((n = in.read(buf)) > 0) {
            total += n;
            if (total > limit) throw new IOException("فایل خیلی بزرگ است");
            out.write(buf, 0, n);
        }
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
                        if (f.getName().endsWith(LOCK_SUFFIX)) continue;
                        zip.putNextEntry(new ZipEntry(d.getName() + "/" + f.getName()));
                        zip.write(readFile(f).getBytes("UTF-8"));
                        zip.closeEntry();
                    }
                }
                zip.finish();
                zip.close();
                toast("✓ پشتیبان ساخته شد");
            } else {
                InputStream is = getContentResolver().openInputStream(data.getData());
                if (is == null) { toast("خطا در خواندن"); return; }
                ZipInputStream zip = new ZipInputStream(is);
                ZipEntry e;
                String rootCanon = root.getCanonicalPath() + File.separator;
                while ((e = zip.getNextEntry()) != null) {
                    String name = e.getName();
                    if (name.contains("..")) continue;
                    String[] p = name.split("/");
                    if (p.length != 2) continue;
                    File f = new File(dir(p[0]), p[1]);
                    String fCanon = f.getCanonicalPath();
                    if (!fCanon.startsWith(rootCanon)) continue;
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
        returnToMain();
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
}
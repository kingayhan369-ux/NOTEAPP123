package ir.daftar.notes;

import android.app.*;
import android.content.*;
import android.content.ClipboardManager;
import android.net.Uri;
import android.os.Bundle;
import android.text.*;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.*;

public class MainActivity extends Activity {
    static final String TRASH = ".trash", MAIN = "عمومی";
    static final int NAVY = 0xFF1F3A5F, IMPORT = 1, BACKUP = 2, RESTORE = 3;
    static class Note { File file; String title, body; Note(File f, String t, String b) { file = f; title = t; body = b; } }

    File root, editing;
    String folder, query = "";
    EditText title, body;
    ArrayAdapter<Note> adapter;
    final List<Note> all = new ArrayList<>(), shown = new ArrayList<>();
    SharedPreferences prefs;

    @Override protected void onCreate(Bundle state) {
        prefs = getSharedPreferences("p", 0);
        setTheme(prefs.getBoolean("dark", false) ? android.R.style.Theme_DeviceDefault_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_NoActionBar);
        super.onCreate(state);
        getWindow().setStatusBarColor(NAVY);
        getWindow().getDecorView().setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root = new File(getFilesDir(), "notes");
        if (!root.exists()) dir("نمونه سوال");
        dir(MAIN); dir(TRASH);
        home();
        if (state == null) receive(getIntent());
    }

    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); save(); receive(i); }
    @Override protected void onPause() { save(); super.onPause(); }
    @Override public void onBackPressed() {
        if (editing != null) { save(); home(); } else super.onBackPressed();
    }

    // ---------- storage ----------
    File dir(String name) { File d = new File(root, name); d.mkdirs(); return d; }

    List<String> folders() {
        List<String> list = new ArrayList<>();
        for (File f : root.listFiles()) if (!f.getName().startsWith(".")) list.add(f.getName());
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

    void write(File f, String text) {
        try {
            File tmp = new File(getCacheDir(), "tmp");
            Files.write(tmp.toPath(), text.getBytes("UTF-8"));
            if (!tmp.renameTo(f)) toast("ذخیره نشد");
        } catch (IOException e) { toast("ذخیره نشد"); }
    }

    static byte[] bytes(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }

    void load() {
        all.clear();
        List<String> names = folder == null ? folders() : Collections.singletonList(folder);
        for (String name : names) {
            File[] files = dir(name).listFiles();
            for (File f : files) try {
                String[] p = new String(Files.readAllBytes(f.toPath()), "UTF-8").split("\n", 2);
                all.add(new Note(f, p[0], p.length > 1 ? p[1] : ""));
            } catch (IOException ignored) {}
        }
        // سنجاق‌شده‌ها اول، بعد جدیدترین‌ها
        all.sort((a, b) -> {
            boolean x = a.file.getName().startsWith("!"), y = b.file.getName().startsWith("!");
            return x != y ? (x ? -1 : 1) : Long.compare(b.file.lastModified(), a.file.lastModified());
        });
    }

    void filter() {
        shown.clear();
        String q = query.toLowerCase();
        for (Note n : all) if ((n.title + "\n" + n.body).toLowerCase().contains(q)) shown.add(n);
        adapter.notifyDataSetChanged();
    }

    // ---------- home screen ----------
    LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    Button button(LinearLayout parent, String text, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setOnClickListener(v -> action.run());
        parent.addView(b);
        return b;
    }

    LinearLayout bar(LinearLayout page, String text) {
        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(NAVY);
        bar.setPadding(24, 16, 24, 16);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(20);
        t.setTextColor(-1);
        bar.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(bar);
        return bar;
    }

    EditText field(String hint, String text) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(text);
        e.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG_RTL);
        return e;
    }

    void home() {
        editing = null;
        load();
        LinearLayout page = column();
        LinearLayout top = bar(page, "دفتر من (" + all.size() + ")");
        button(top, "⋮", () -> menu(new String[]{"پوشه جدید", "وارد کردن فایل‌های متنی", "پشتیبان‌گیری", "بازیابی پشتیبان", "اندازه قلم", "حالت تیره / روشن"}, this::homeMenu));
        EditText search = field("جستجو…", query);
        search.setSingleLine();
        page.addView(search);

        LinearLayout chips = new LinearLayout(this);
        chip(chips, "همه", null);
        for (String f : folders()) chip(chips, f, f);
        chip(chips, "سطل زباله", TRASH);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(chips);
        page.addView(scroll);

        adapter = new ArrayAdapter<Note>(this, android.R.layout.simple_list_item_2, android.R.id.text1, shown) {
            @Override public View getView(int i, View v, ViewGroup parent) {
                View row = super.getView(i, v, parent);
                Note n = shown.get(i);
                TextView a = row.findViewById(android.R.id.text1), b = row.findViewById(android.R.id.text2);
                a.setText((n.file.getName().startsWith("!") ? "📌 " : "") + (n.title.isEmpty() ? "بدون نام" : n.title));
                b.setText(n.body.substring(0, Math.min(80, n.body.length())).replace('\n', ' '));
                b.setSingleLine();
                return row;
            }
        };
        ListView list = new ListView(this);
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> edit(shown.get(i).file, shown.get(i).title, shown.get(i).body));
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        button(page, "+ یادداشت جدید", () -> edit(newFile(target()), "", ""));
        setContentView(page);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void afterTextChanged(Editable s) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { query = s.toString(); filter(); }
        });
        filter();
    }

    void chip(LinearLayout parent, String label, String value) {
        Button b = button(parent, label, () -> { folder = value; home(); });
        b.setAlpha(Objects.equals(folder, value) ? 1f : 0.5f);
        if (value != null && !value.equals(TRASH) && !value.equals(MAIN))
            b.setOnLongClickListener(v -> {
                menu(new String[]{"تغییر نام پوشه", "حذف پوشه"}, i -> {
                    if (i == 0) ask(value, name -> {
                        if (dir(value).renameTo(new File(root, name))) folder = name;
                        home();
                    });
                    else confirm("پوشه حذف و یادداشت‌هایش به سطل زباله بروند؟", () -> {
                        for (File f : dir(value).listFiles()) move(f, TRASH);
                        dir(value).delete();
                        folder = null;
                        home();
                    });
                });
                return true;
            });
    }

    void homeMenu(int i) {
        if (i == 0) ask("", name -> { dir(name); folder = name; home(); });
        if (i == 1) pick(Intent.ACTION_OPEN_DOCUMENT, "text/*", IMPORT);
        if (i == 2) pick(Intent.ACTION_CREATE_DOCUMENT, "application/zip", BACKUP);
        if (i == 3) pick(Intent.ACTION_OPEN_DOCUMENT, "application/zip", RESTORE);
        if (i == 4) menu(new String[]{"کوچک", "متوسط", "بزرگ"}, s -> prefs.edit().putInt("size", 14 + s * 4).apply());
        if (i == 5) { prefs.edit().putBoolean("dark", !prefs.getBoolean("dark", false)).apply(); recreate(); }
    }

    // ---------- editor ----------
    void edit(File file, String name, String text) {
        editing = file;
        LinearLayout page = column();
        LinearLayout top = bar(page, text.length() + " حرف");
        button(top, "بازگشت", this::onBackPressed);
        LinearLayout tools = new LinearLayout(this);
        button(tools, "کپی", () -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("note", body.getText()));
            toast("کپی شد");
        });
        button(tools, "چسباندن", () -> {
            ClipData c = ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).getPrimaryClip();
            if (c != null) body.append((body.length() > 0 ? "\n" : "") + c.getItemAt(0).coerceToText(this));
        });
        button(tools, "ارسال", () -> startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                .setType("text/plain").putExtra(Intent.EXTRA_TEXT, body.getText().toString()), "ارسال")));
        button(tools, "بیشتر", this::noteMenu);
        page.addView(tools);
        title = field("نام یادداشت", name);
        title.setSingleLine();
        page.addView(title);
        body = field("متن…", text);
        body.setTextSize(prefs.getInt("size", 18));
        body.setGravity(Gravity.TOP | Gravity.START);
        page.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(page);
    }

    void save() {
        if (editing == null) return;
        String text = title.getText().toString().replace('\n', ' ') + "\n" + body.getText();
        if (text.trim().isEmpty() && !editing.exists()) return;
        try {
            if (editing.exists() && text.equals(new String(Files.readAllBytes(editing.toPath()), "UTF-8"))) return;
        } catch (IOException ignored) {}
        write(editing, text);
    }

    void move(File f, String to) { f.renameTo(new File(dir(to), f.getName())); }

    void noteMenu() {
        save();
        if (!editing.exists()) return;
        boolean trashed = editing.getParentFile().getName().equals(TRASH);
        menu(new String[]{"سنجاق / برداشتن سنجاق", "انتقال / بازیابی", trashed ? "حذف همیشگی" : "انتقال به سطل زباله"}, i -> {
            if (i == 0) {
                String n = editing.getName();
                File to = new File(editing.getParentFile(), n.startsWith("!") ? n.substring(1) : "!" + n);
                if (editing.renameTo(to)) editing = to;
                toast("انجام شد");
                return;
            }
            if (i == 1) {
                List<String> f = folders();
                menu(f.toArray(new String[0]), k -> { move(editing, f.get(k)); home(); });
                return;
            }
            if (trashed) confirm("برای همیشه حذف شود؟", () -> { editing.delete(); home(); });
            else { move(editing, TRASH); home(); }
        });
    }

    // ---------- import / backup ----------
    void receive(Intent in) {
        if (!Intent.ACTION_SEND.equals(in.getAction())) return;
        CharSequence s = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
        Uri u = in.getParcelableExtra(Intent.EXTRA_STREAM);
        try {
            if (s == null && u != null) s = new String(bytes(getContentResolver().openInputStream(u)), "UTF-8");
        } catch (Exception e) { toast("خواندن متن نشد"); }
        if (s == null) return;
        String t = s.toString(), first = t.trim().split("\n", 2)[0];
        File f = newFile(target());
        write(f, first.substring(0, Math.min(40, first.length())) + "\n" + t);
        home();
        toast("یادداشت ذخیره شد");
    }

    void pick(String action, String type, int code) {
        Intent i = new Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(type);
        if (code == IMPORT) i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        if (code == BACKUP) i.putExtra(Intent.EXTRA_TITLE, "daftar-" + System.currentTimeMillis() + ".zip");
        startActivityForResult(i, code);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        try {
            if (code == IMPORT) {
                ClipData c = data.getClipData();
                int count = c == null ? 1 : c.getItemCount();
                for (int i = 0; i < count; i++) importFile(c == null ? data.getData() : c.getItemAt(i).getUri());
                toast(count + " فایل وارد شد");
            } else if (code == BACKUP) {
                try (ZipOutputStream zip = new ZipOutputStream(getContentResolver().openOutputStream(data.getData()))) {
                    for (File d : root.listFiles()) for (File f : d.listFiles()) {
                        zip.putNextEntry(new ZipEntry(d.getName() + "/" + f.getName()));
                        zip.write(Files.readAllBytes(f.toPath()));
                    }
                }
                toast("پشتیبان ساخته شد");
            } else {
                try (ZipInputStream zip = new ZipInputStream(getContentResolver().openInputStream(data.getData()))) {
                    for (ZipEntry e; (e = zip.getNextEntry()) != null; ) {
                        String[] p = e.getName().split("/");
                        if (p.length != 2 || p[0].equals("..") || p[1].equals("..")) continue;
                        File f = new File(dir(p[0]), p[1]);
                        if (!f.exists()) Files.write(f.toPath(), bytes(zip));
                    }
                }
                toast("بازیابی شد");
            }
        } catch (Exception e) { toast("خطا: " + e.getMessage()); }
        home();
    }

    void importFile(Uri uri) throws IOException {
        String name = "بدون نام";
        try (android.database.Cursor c = getContentResolver().query(uri, new String[]{"_display_name"}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0).replaceAll("\\.txt$", "");
        }
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            write(newFile(target()), name + "\n" + new String(bytes(in), "UTF-8"));
        }
    }

    // ---------- dialogs ----------
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    void menu(String[] items, Consumer<Integer> action) {
        new AlertDialog.Builder(this).setItems(items, (d, i) -> action.accept(i)).show();
    }

    void confirm(String message, Runnable yes) {
        new AlertDialog.Builder(this).setMessage(message)
                .setPositiveButton("بله", (d, i) -> yes.run()).setNegativeButton("خیر", null).show();
    }

    void ask(String old, Consumer<String> done) {
        EditText input = field("نام پوشه", old);
        new AlertDialog.Builder(this).setView(input).setPositiveButton("تأیید", (d, i) -> {
            String name = input.getText().toString().replace("/", "").trim();
            if (!name.isEmpty() && !name.startsWith(".")) done.accept(name);
        }).setNegativeButton("لغو", null).show();
    }
}
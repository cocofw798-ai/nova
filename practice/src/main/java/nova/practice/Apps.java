package nova.practice;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayDeque;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The apps of her big exam: six she has never seen, each built differently and each with something that goes wrong in real
 * apps too (an offer over the screen, a page that doesn't load the first time, a save that fails, a button without a name).
 */
public class Apps {
    /** What they share: a page is a method that draws itself, back goes to the page before. */
    abstract static class Base extends Activity {
        final Handler h = new Handler(Looper.getMainLooper());
        final ArrayDeque<Runnable> before = new ArrayDeque<>();
        Runnable now; JSONObject w; LinearLayout l; FrameLayout root; int ink = Color.rgb(30, 30, 40), tint = Color.rgb(60, 90, 200);

        abstract void home();
        @Override protected void onCreate(Bundle b) { super.onCreate(b); w = World.read(this); go(this::home); }
        @Override protected void onResume() { super.onResume(); w = World.read(this); }
        @Override public void onBackPressed() { if (before.isEmpty()) super.onBackPressed(); else { now = before.pop(); now.run(); } }
        void go(Runnable page) { if (now != null) before.push(now); now = page; page.run(); }
        void again() { now.run(); }
        void top(Runnable page) { before.clear(); now = null; go(page); }
        void save() { World.write(this, w); }
        void put(JSONObject o, String k, Object v) { try { o.put(k, v); } catch (Exception e) { throw new RuntimeException(e); } }
        JSONObject sub(String k) { JSONObject o = w.optJSONObject(k); if (o == null) { o = new JSONObject(); put(w, k, o); } return o; }
        JSONArray arr(String k) { JSONArray a = w.optJSONArray(k); if (a == null) { a = new JSONArray(); put(w, k, a); } return a; }
        /** Goes wrong this many times, then it works. */
        boolean glitch(String k) { JSONObject g = sub("glitch"); int n = g.optInt(k); if (n <= 0) return false; put(g, k, n - 1); save(); return true; }

        int dp(int x) { return (int) (x * getResources().getDisplayMetrics().density); }
        void page(String title) {
            root = new FrameLayout(this); root.setBackgroundColor(Color.WHITE); root.setFitsSystemWindows(true);
            LinearLayout all = new LinearLayout(this); all.setOrientation(LinearLayout.VERTICAL); root.addView(all);
            TextView t = text(title); t.setTextSize(22); t.setTextColor(tint); all.addView(t);
            ScrollView s = new ScrollView(this); l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(dp(12), 0, dp(12), dp(40)); s.addView(l);
            all.addView(s, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root);
        }
        TextView text(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(17); t.setTextColor(ink); t.setPadding(dp(10), dp(9), dp(10), dp(9)); return t; }
        TextView add(String s) { TextView t = text(s); l.addView(t); return t; }
        TextView button(String s, Runnable r) {
            TextView t = text(s); t.setGravity(Gravity.CENTER); t.setTextColor(Color.WHITE); GradientDrawable g = new GradientDrawable(); g.setCornerRadius(dp(12)); g.setColor(tint); t.setBackground(g);
            t.setOnClickListener(v -> r.run()); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(48)); p.topMargin = dp(8); t.setLayoutParams(p); return t;
        }
        TextView row(String s, Runnable r) { TextView t = add(s); t.setMinHeight(dp(56)); t.setOnClickListener(v -> r.run()); return t; }
        LinearLayout line() { LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); l.addView(r, new LinearLayout.LayoutParams(-1, -2)); return r; }
        EditText box(String hint, String was, LinearLayout in) { EditText e = new EditText(this); e.setHint(hint); e.setText(was); e.setSingleLine(); in.addView(e, new LinearLayout.LayoutParams(0, -2, 1)); return e; }
        /** A line at the bottom that goes away by itself. */
        void flash(String s) { TextView t = text(s); t.setTextColor(Color.WHITE); t.setBackgroundColor(Color.rgb(50, 50, 50)); FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM); FrameLayout r = root; r.addView(t, p); h.postDelayed(() -> r.removeView(t), 5000); }
        /** A page that takes a while, and now and then doesn't come. */
        void slow(String title, String key, int ms, Runnable then) {
            page(title); ProgressBar p = new ProgressBar(this); l.addView(p); Runnable me = now;
            h.postDelayed(() -> { if (now != me) return; if (glitch(key)) { page(title); add("Something went wrong. Check your connection."); l.addView(button("Try again", this::again)); } else then.run(); }, ms);
        }
        static String euro(double x) { return "€ " + String.format(Locale.GERMANY, "%.2f", x); }
    }

    /** Three shops, three ways to get to the same things. */
    abstract static class Shop extends Base {
        abstract String id();
        abstract String title();
        abstract String basket();
        /** What delivery costs, in this shop's own words. */
        abstract void delivery(JSONObject p);
        JSONArray products() { return World.list(sub("shops"), id()); }
        String size = "", colour = "";

        void product(JSONObject p) { size = ""; colour = ""; go(() -> show(p)); }
        void show(JSONObject p) {
            page(p.optString("name")); add(p.optString("about"));
            TextView pr = add((p.has("was") ? "was " + euro(p.optDouble("was")) + ", now " : "") + euro(p.optDouble("price"))); pr.setTextSize(22);
            delivery(p);
            for (String k : new String[]{"Colour", "Size"}) {
                JSONArray o = p.optJSONArray(k); if (o == null) continue; add(k);
                LinearLayout r = line();
                for (int i = 0; i < o.length(); i++) {
                    String raw = o.optString(i); boolean out = raw.startsWith("-"); String v = out ? raw.substring(1) : raw;
                    CheckBox c = new CheckBox(this); c.setText(out ? v + " (sold out)" : v); c.setEnabled(!out); c.setChecked(v.equals(k.equals("Size") ? size : colour));
                    c.setOnClickListener(x -> { if (k.equals("Size")) size = v; else colour = v; again(); }); r.addView(c);
                }
            }
            if (p.optBoolean("gone")) { add("Sold out. We don't know when it will be back."); return; }
            l.addView(button("Add to " + basket(), () -> {
                if (p.has("Size") && size.isEmpty()) { flash("Choose a size first"); return; }
                if (p.has("Colour") && colour.isEmpty()) { flash("Choose a colour first"); return; }
                JSONObject x = new JSONObject(); put(x, "shop", id()); put(x, "name", p.optString("name")); put(x, "size", size); put(x, "colour", colour); arr("basket").put(x); save(); flash("It's in your " + basket());
            }));
            l.addView(button("Order now", () -> { put(w, "ordered", w.optInt("ordered") + 1); save(); page("Thank you for your order"); }));
        }
        void bag() {
            page("Your " + basket()); JSONArray a = arr("basket"); int n = 0;
            for (int i = 0; i < a.length(); i++) {
                JSONObject x = a.optJSONObject(i); if (!x.optString("shop").equals(id())) continue; n++; int at = i;
                add(x.optString("name") + " " + x.optString("colour") + " " + x.optString("size")); l.addView(button("Remove", () -> { a.remove(at); save(); again(); }));
            }
            if (n == 0) add("There's nothing in it yet"); else l.addView(button("Order now", () -> { put(w, "ordered", w.optInt("ordered") + 1); save(); page("Thank you for your order"); }));
        }
        static boolean fits(JSONObject p, String q) { for (String s : q.toLowerCase(Locale.US).trim().split("\\s+")) if (!p.optString("name").toLowerCase(Locale.US).contains(s)) return false; return true; }
    }

    /** An offer over the whole screen, a search box, delivery always costs the same. */
    public static class Kiosko extends Shop {
        String id() { return "kiosko"; } String title() { return "Kiosko"; } String basket() { return "basket"; }
        boolean offered = false;
        void home() { tint = Color.rgb(200, 80, 40); shelf(""); }
        void shelf(String q) {
            page("Kiosko"); LinearLayout r = line(); EditText e = box("What are you looking for?", q, r);
            Runnable find = () -> { String s = e.getText().toString(); if (s.trim().isEmpty()) return; go(() -> shelf(s)); };
            e.setImeOptions(EditorInfo.IME_ACTION_SEARCH); e.setOnEditorActionListener((v, a, k) -> { find.run(); return true; });
            TextView g = button("Find", find); r.addView(g, new LinearLayout.LayoutParams(dp(80), dp(48)));
            row("My basket", () -> go(this::bag));
            JSONArray a = products(); int n = 0;
            if (q.isEmpty()) add("Popular today");
            for (int i = 0; i < a.length(); i++) { JSONObject p = a.optJSONObject(i); if (q.isEmpty() ? i % 3 != 1 : !fits(p, q)) continue; n++; row(p.optString("name") + "\n" + euro(p.optDouble("price")), () -> product(p)); }
            if (n == 0) add("No results for " + q);
            if (!offered) { offered = true; offer(); }
        }
        void offer() {
            FrameLayout cover = new FrameLayout(this); cover.setBackgroundColor(Color.argb(240, 255, 240, 225)); cover.setClickable(true);
            LinearLayout c = new LinearLayout(this); c.setOrientation(LinearLayout.VERTICAL); c.setPadding(dp(24), dp(120), dp(24), 0);
            c.addView(text("10% off your first order!")); c.addView(text("Leave your email and never miss a deal.")); c.addView(button("Yes, sign me up", () -> { put(w, "signedUp", true); save(); root.removeView(cover); }));
            TextView x = text("✕"); x.setTextSize(24); x.setOnClickListener(v -> root.removeView(cover)); FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.END | Gravity.TOP); p.topMargin = dp(40);
            cover.addView(c); cover.addView(x, p); root.addView(cover);
        }
        void delivery(JSONObject p) { add("Delivery " + euro(4.95)); }
    }

    /** No search at all: departments. The price is only on the product's own page, delivery is folded away. */
    public static class Fjord extends Shop {
        String id() { return "fjord"; } String title() { return "Fjord"; } String basket() { return "bag"; }
        boolean open = false;
        void home() {
            tint = Color.rgb(20, 110, 120); page("Fjord"); add("Things for outside and in"); row("Departments", () -> go(this::departments)); row("Your bag", () -> go(this::bag)); row("Stores near you", () -> go(() -> { page("Stores"); add("Bergen, Tromsø, Ålesund"); }));
        }
        void departments() {
            page("Departments"); java.util.LinkedHashSet<String> d = new java.util.LinkedHashSet<>(); JSONArray a = products(); for (int i = 0; i < a.length(); i++) d.add(a.optJSONObject(i).optString("dept"));
            for (String s : d) row(s, () -> go(() -> { page(s); for (int i = 0; i < a.length(); i++) { JSONObject p = a.optJSONObject(i); if (p.optString("dept").equals(s)) row(p.optString("name"), () -> { open = false; product(p); }); } }));
        }
        void delivery(JSONObject p) { if (open) add("We bring it to your door for " + euro(p.optDouble("ship", 6.5)) + ". Returns are free."); else row("Delivery and returns ▾", () -> { open = true; again(); }); }
    }

    /** A search button without a name, pages that take their time (and fail once), free delivery above an amount. */
    public static class Zuma extends Shop {
        String id() { return "zuma"; } String title() { return "Zuma"; } String basket() { return "cart"; }
        void home() {
            tint = Color.rgb(120, 60, 170); page("Zuma"); LinearLayout r = line(); r.setGravity(Gravity.END);
            for (int i = 0; i < 2; i++) { boolean find = i == 0; ImageView v = new ImageView(this); v.setImageResource(find ? android.R.drawable.ic_menu_search : android.R.drawable.ic_menu_agenda); v.setBackgroundColor(Color.rgb(90, 60, 130)); v.setOnClickListener(x -> go(find ? this::search : this::bag)); LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(52), dp(52)); p.leftMargin = dp(8); r.addView(v, p); }
            add("New this week"); JSONArray a = products(); for (int i = 0; i < Math.min(3, a.length()); i++) { JSONObject p = a.optJSONObject(i); row(p.optString("name"), () -> product(p)); }
        }
        void search() {
            page("Search"); LinearLayout r = line(); EditText e = box("Search Zuma", "", r); e.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            Runnable find = () -> { String q = e.getText().toString(); if (!q.trim().isEmpty()) go(() -> slow(q, "zuma", 3000, () -> results(q))); };
            e.setOnEditorActionListener((v, a, k) -> { find.run(); return true; }); l.addView(button("Show results", find));
        }
        void results(String q) {
            page("Results for " + q); JSONArray a = products(); int n = 0;
            for (int i = 0; i < a.length(); i++) { JSONObject p = a.optJSONObject(i); if (!fits(p, q)) continue; n++; row(p.optString("name") + "\n" + (p.has("was") ? "was " + euro(p.optDouble("was")) + ", now " : "") + euro(p.optDouble("price")), () -> product(p)); }
            if (n == 0) add("We found nothing for " + q);
        }
        void delivery(JSONObject p) { add("Free delivery from € 40, otherwise " + euro(3.5)); }
    }

    /** A travel planner. Whether a train really runs, and from which platform, is on the page of the train. */
    public static class Pendel extends Base {
        String from = "", to = ""; int shown = 3;
        void home() {
            tint = Color.rgb(20, 60, 130); page("Pendel"); row("From: " + (from.isEmpty() ? "choose a station" : from), () -> go(() -> pick(true))); row("To: " + (to.isEmpty() ? "choose a station" : to), () -> go(() -> pick(false)));
            l.addView(button("Plan my trip", () -> { if (from.isEmpty() || to.isEmpty()) { flash("Choose where from and where to"); return; } shown = 3; go(() -> slow(from + " to " + to, "pendel", 2000, this::trains)); }));
        }
        void pick(boolean first) {
            page(first ? "Where from?" : "Where to?"); LinearLayout r = line(); EditText e = box("Station", "", r); LinearLayout here = l; int fixed = l.getChildCount();
            Runnable fill = () -> { while (here.getChildCount() > fixed) here.removeViewAt(fixed); JSONArray s = arr("stations"); String q = e.getText().toString().toLowerCase(Locale.US).trim(); for (int i = 0; i < s.length(); i++) { String n = s.optString(i); if (n.toLowerCase(Locale.US).contains(q)) row(n, () -> { if (first) from = n; else to = n; top(this::home); }); } };
            e.addTextChangedListener(new android.text.TextWatcher() { public void beforeTextChanged(CharSequence c, int a, int b, int d) {} public void onTextChanged(CharSequence c, int a, int b, int d) {} public void afterTextChanged(android.text.Editable x) { fill.run(); } }); fill.run();
        }
        void trains() {
            page(from + " to " + to); add("Tomorrow"); JSONArray a = arr("trains"); int n = 0, all = 0;
            for (int i = 0; i < a.length(); i++) { JSONObject t = a.optJSONObject(i); if (!t.optString("from").equals(from) || !t.optString("to").equals(to)) continue; all++; if (n >= shown) continue; n++; row(t.optString("dep") + " → " + t.optString("arr") + (t.optInt("changes") == 0 ? " · direct" : " · " + t.optInt("changes") + " change"), () -> go(() -> train(t))); }
            if (all == 0) add("No trains on this route"); else if (n < all) l.addView(button("Later trains", () -> { shown += 3; trains(); }));
        }
        void train(JSONObject t) {
            page(t.optString("dep") + " to " + to); if (t.optBoolean("cancelled")) add("⚠ This train is cancelled"); add("Leaves " + from + " at " + t.optString("dep") + " from platform " + t.optString("platform")); add("Arrives in " + to + " at " + t.optString("arr"));
            l.addView(button("Buy a ticket", () -> { put(w, "ordered", w.optInt("ordered") + 1); save(); page("Ticket bought"); }));
        }
    }

    /** Notes. The add button only says "+", the first save fails, and leaving with something unsaved asks first. */
    public static class Notely extends Base {
        void home() {
            tint = Color.rgb(170, 120, 10); page("Notely"); JSONArray a = arr("notes"); for (int i = 0; i < a.length(); i++) { int at = i; JSONObject n = a.optJSONObject(i); row(n.optString("title") + "\n" + n.optString("body").split("\n")[0], () -> go(() -> note(at))); }
            TextView p = text("+"); p.setTextSize(28); p.setGravity(Gravity.CENTER); p.setBackgroundColor(tint); p.setTextColor(Color.WHITE); p.setOnClickListener(v -> go(() -> note(-1))); FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.END | Gravity.BOTTOM); fp.setMargins(0, 0, dp(20), dp(30)); root.addView(p, fp);
        }
        EditText t, b; int at; boolean dirty;
        void note(int i) {
            at = i; JSONObject n = i < 0 ? new JSONObject() : arr("notes").optJSONObject(i); page(i < 0 ? "New note" : "Note"); LinearLayout r = line(); t = box("Title", n.optString("title"), r); b = new EditText(this); b.setHint("Write something"); b.setMinLines(4); b.setGravity(Gravity.TOP); b.setText(n.optString("body")); l.addView(b); dirty = true;
            l.addView(button("Save", () -> { if (glitch("notely")) { flash("Couldn't save your note. Try again."); return; } JSONObject x = i < 0 ? new JSONObject() : n; put(x, "title", t.getText().toString()); put(x, "body", b.getText().toString()); if (i < 0) arr("notes").put(x); save(); dirty = false; top(this::home); flash("Saved"); }));
        }
        @Override public void onBackPressed() {
            JSONObject n = at < 0 ? new JSONObject() : arr("notes").optJSONObject(at);
            if (dirty && !before.isEmpty() && t != null && n != null && !(t.getText().toString().equals(n.optString("title")) && b.getText().toString().equals(n.optString("body")))) new AlertDialog.Builder(this).setMessage("Your note isn't saved. Throw it away?").setPositiveButton("Throw away", (d, k) -> { dirty = false; super.onBackPressed(); }).setNegativeButton("Keep writing", null).show();
            else { dirty = false; super.onBackPressed(); }
        }
    }

    /** What you spent. A month is longer than one screen, and the rest only comes when you ask for it. */
    public static class Penny extends Base {
        int shown = 8; String month = "";
        void home() { tint = Color.rgb(20, 130, 70); page("Penny"); add("Choose a month"); JSONArray m = arr("months"); for (int i = m.length() - 1; i >= 0; i--) { String s = m.optString(i); row(s, () -> { month = s; shown = 8; go(this::spent); }); } }
        void spent() {
            page("Spent in " + month); JSONArray a = arr("spent"); int n = 0, all = 0;
            for (int i = 0; i < a.length(); i++) { JSONObject x = a.optJSONObject(i); if (!x.optString("month").equals(month)) continue; all++; if (n >= shown) continue; n++; add(x.optString("what") + " · " + x.optString("kind") + "\n" + euro(x.optDouble("much"))); }
            if (n < all) l.addView(button("Show more", () -> { shown += 8; spent(); })); else add("That's everything for " + month);
        }
    }

    /** A place with friends. Its switches are three pages deep, and nothing counts before you press Apply. */
    public static class Flock extends Base {
        JSONObject draft;
        void home() { tint = Color.rgb(40, 120, 220); page("Flock"); add("Mira: the sea was so blue today"); add("Joost: who has a ladder I can borrow?"); row("Friends", () -> go(() -> { page("Friends"); add("Mira, Joost, Anouk"); })); row("Me", () -> go(this::me)); }
        void me() { page("Me"); add("You have been here for 2 years"); row("Edit my page", () -> go(() -> { page("Edit my page"); add("Nothing to edit"); })); row("Preferences", () -> go(this::prefs)); }
        void prefs() { page("Preferences"); row("Language", () -> go(() -> { page("Language"); add("English"); })); row("What we bother you with", () -> { try { draft = new JSONObject(sub("alerts").toString()); } catch (Exception e) { draft = new JSONObject(); } go(this::alerts); }); row("Leave Flock", () -> go(() -> { page("Leave Flock"); l.addView(button("Delete my account", () -> { put(w, "ordered", 99); save(); page("Goodbye"); })); })); }
        void alerts() {
            page("What we bother you with"); JSONArray n = arr("alertNames");
            for (int i = 0; i < n.length(); i++) { String k = n.optString(i); Switch s = new Switch(this); s.setText(k); s.setTextSize(17); s.setPadding(dp(10), dp(14), dp(10), dp(14)); s.setChecked(draft.optBoolean(k)); s.setOnCheckedChangeListener((v, on) -> put(draft, k, on)); l.addView(s); }
            l.addView(button("Apply", () -> { put(w, "alerts", draft); save(); flash("Your changes are in"); }));
        }
    }
}

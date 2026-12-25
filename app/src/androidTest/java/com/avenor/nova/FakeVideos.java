package com.avenor.nova;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A stand-in for TikTok, with what made her stuck on a real phone: a search button right under her own bar, that doesn't say it can be tapped. (Java, because it runs without the app's Kotlin library.) */
public class FakeVideos extends Activity {
    /** Tests: does the keyboard's search key work here? */
    private static boolean ime = true;
    private static int taps = 0;
    /** Tests: this many taps on the search button do nothing. */
    private static int deaf = 0;
    private int video = 1, page = 0;
    private float downY;

    @Override protected void onCreate(Bundle b) { super.onCreate(b); show(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }
    private void show(Intent i) { if (i.hasExtra("ime")) ime = i.getBooleanExtra("ime", true); deaf = i.getIntExtra("deaf", 0); video = 1; taps = 0; feed(); }
    @Override public void onBackPressed() { if (page != 0) feed(); else super.onBackPressed(); }

    private int dp(int x) { return (int) (x * getResources().getDisplayMetrics().density); }
    private TextView text(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(18); t.setPadding(dp(10), dp(8), dp(10), dp(8)); return t; }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); l.setPadding(0, dp(32), 0, 0); setContentView(l); return l; }
    private LinearLayout row(LinearLayout l) { LinearLayout r = new LinearLayout(this); r.setGravity(Gravity.CENTER_VERTICAL); l.addView(r, new LinearLayout.LayoutParams(-1, dp(48))); return r; }
    /** Works for a finger, but a screen reader isn't told it can be tapped. */
    private TextView silent(String s, final Runnable r) {
        TextView t = text(s);
        t.setOnTouchListener(new View.OnTouchListener() { @Override public boolean onTouch(View v, MotionEvent e) { if (e.getAction() == MotionEvent.ACTION_UP) { taps++; if (taps > deaf) v.post(r); } return true; } });
        return t;
    }

    private void feed() {
        page = 0; LinearLayout l = column(); LinearLayout top = row(l);
        top.addView(text("Following")); top.addView(text("For You"), new LinearLayout.LayoutParams(0, -2, 1));
        TextView s = text("Search"); s.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { /* like a real app: the next page comes a moment after the press */ v.post(new Runnable() { @Override public void run() { search(""); } }); } }); top.addView(s);
        TextView v = text("Video " + video + " by cat.fan" + video + "\n#funny number " + video * 7); v.setGravity(Gravity.BOTTOM);
        FrameLayout pager = new FrameLayout(this); pager.addView(v, new FrameLayout.LayoutParams(-1, -1)); l.addView(pager, new LinearLayout.LayoutParams(-1, 0, 1));
        pager.setAccessibilityDelegate(new View.AccessibilityDelegate() { @Override public void onInitializeAccessibilityNodeInfo(View w, AccessibilityNodeInfo i) { super.onInitializeAccessibilityNodeInfo(w, i); i.setScrollable(true); i.setClassName("androidx.viewpager.widget.ViewPager"); } });
        v.setOnTouchListener(new View.OnTouchListener() { @Override public boolean onTouch(View w, MotionEvent e) {
            if (e.getAction() == MotionEvent.ACTION_DOWN) downY = e.getRawY();
            if (e.getAction() == MotionEvent.ACTION_UP && downY - e.getRawY() > dp(120)) { video++; w.postDelayed(new Runnable() { @Override public void run() { feed(); } }, 150); }
            return true; } });
        l.addView(text("Home   Friends   Inbox   Profile"));
    }
    private void search(final String typed) {
        page = 1; LinearLayout l = column(); LinearLayout top = row(l);
        final EditText box = new EditText(this); box.setHint("Search"); box.setSingleLine(); box.setText(typed); box.setImeOptions(EditorInfo.IME_ACTION_SEARCH); top.addView(box, new LinearLayout.LayoutParams(0, -2, 1));
        final Runnable go = new Runnable() { @Override public void run() { if (box.getText().length() > 0) results(box.getText().toString()); } };
        box.setOnEditorActionListener(new TextView.OnEditorActionListener() { @Override public boolean onEditorAction(TextView v, int a, KeyEvent e) { if (ime) v.post(go); return true; } });
        top.addView(silent("Search", go));
        l.addView(text("You may like")); l.addView(text("cute cats")); l.addView(text("easy dinner"));
        box.requestFocus();
    }
    private void results(String q) {
        page = 2; LinearLayout l = column(); LinearLayout top = row(l);
        top.addView(text(q)); l.addView(text("Top   Videos   Users   Sounds")); l.addView(text("RESULTS FOR " + q + " after " + taps + " taps"));
        for (int i = 1; i < 5; i++) { TextView t = text(q + " clip number " + i); t.setMinHeight(dp(96)); t.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { video = 20; feed(); } }); l.addView(t); }
    }
}

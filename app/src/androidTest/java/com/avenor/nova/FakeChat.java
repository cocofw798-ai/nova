package com.avenor.nova;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A stand-in for Instagram: profile → Message → chat. (Java, because it runs without the app's Kotlin library.) */
public class FakeChat extends Activity {
    @Override protected void onCreate(Bundle b) { super.onCreate(b); show(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(30, 90, 30, 30);
        setContentView(l);
        return l;
    }
    private TextView text(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(20); return t; }

    private void show(Intent i) {
        final String user = i.getData() == null ? "" : i.getData().getLastPathSegment();
        LinearLayout l = column();
        if (user == null || user.startsWith("gone")) { l.addView(text("Sorry, this page isn't available.")); return; }
        l.addView(text(user));
        final String name = user.startsWith("swap") ? "Bob Other" : "Ali \u2740";
        l.addView(text(user.startsWith("swap") ? "Swap" : name));
        Button follow = new Button(this); follow.setText("Following"); l.addView(follow);
        Button m = new Button(this); m.setText("Message"); m.setAllCaps(false); l.addView(m);
        m.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { v.postDelayed(new Runnable() { @Override public void run() { chat(name); } }, 700); } });
    }

    private void chat(String name) {
        final LinearLayout l = column();
        l.addView(text(name));
        final LinearLayout log = new LinearLayout(this); log.setOrientation(LinearLayout.VERTICAL); l.addView(log);
        Button photo = new Button(this); photo.setText("Send a photo"); l.addView(photo);
        final EditText box = new EditText(this); box.setHint("Message\u2026"); l.addView(box);
        Button send = new Button(this); send.setText("Send"); send.setAllCaps(false); l.addView(send);
        send.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String s = box.getText().toString();
            if (s.isEmpty()) return;
            log.addView(text(s)); box.setText("");
        } });
    }
}

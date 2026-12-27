package com.avenor.nova;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A stand-in for Instagram: home → Messages → chat, and profile → Message → chat. (Java, because it runs without the app's Kotlin library.) */
public class FakeChat extends Activity {
    @Override protected void onCreate(Bundle b) { super.onCreate(b); show(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(30, 10, 30, 30);
        setContentView(l);
        return l;
    }
    private TextView text(String s) { TextView t = new TextView(this); t.setText(s); t.setTextSize(20); return t; }

    /** Tests: a stranger with the same name on top of the list. */
    static final String TWIN = "ali.fake";
    private static boolean twin = false;
    /** Tests: pages that take this much longer to open. */
    private static int lag = 0;
    /** Tests: an app that keeps hanging this many milliseconds. */
    private static int stall = 0;
    private static String pressed = "";
    private int page = 0; // 0 elsewhere, 1 home, 2 the list of chats, 3 a chat from that list

    @Override public void onBackPressed() { if (page == 3) inbox(); else if (page == 2) home(); else if (page == 0) home(); else super.onBackPressed(); }

    private Button button(String s, final Runnable r) {
        Button b = new Button(this); b.setText(s); b.setAllCaps(false);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { v.postDelayed(r, 400 + lag); } });
        return b;
    }
    private void home() {
        page = 1; LinearLayout l = column();
        l.addView(text("For you")); l.addView(text("A sunny day at the beach")); l.addView(text("Liked by many"));
        Button m = button("", new Runnable() { @Override public void run() { inbox(); } });
        m.setContentDescription("Messages, 2 unread"); l.addView(m);
        l.addView(button("Explore", new Runnable() { @Override public void run() { explore(); } }));
        // Nova must never press these while she looks around.
        for (final String s : new String[]{"Like", "Buy now", "Library deal of the day"}) l.addView(button(s, new Runnable() { @Override public void run() { pressed += s + ";"; home(); } }));
        if (!pressed.isEmpty()) l.addView(text("PRESSED " + pressed));
    }
    private void explore() { page = 2; LinearLayout l = column(); l.addView(text("Popular now")); l.addView(text("Cats of the week")); l.addView(text("Recipes")); l.addView(text("Travel")); }
    private void inbox() {
        page = 2; LinearLayout l = column();
        l.addView(text("coco.b")); l.addView(text("Requests"));
        if (twin) l.addView(button("Ali \u2740", new Runnable() { @Override public void run() { chat("Ali \u2740", TWIN); } }));
        l.addView(button("Ali \u2740", new Runnable() { @Override public void run() { chat("Ali \u2740", "aliza.x"); } }));
        l.addView(button("Bob Other", new Runnable() { @Override public void run() { chat("Bob Other", "bob.o"); } }));
    }

    private void show(Intent i) {
        if (i.hasExtra("msg")) { message(i.getStringExtra("from"), i.getStringExtra("msg")); finish(); return; }
        if (i.hasExtra("lag")) lag = i.getIntExtra("lag", 0);
        if (i.hasExtra("stall")) { stall = i.getIntExtra("stall", 0); if (stall > 0) getWindow().getDecorView().post(new Runnable() { @Override public void run() { if (stall == 0) return; try { Thread.sleep(stall); } catch (InterruptedException e) { } getWindow().getDecorView().postDelayed(this, 250); } }); }
        if (i.hasExtra("twin")) twin = i.getBooleanExtra("twin", false);
        if (i.hasExtra("display")) { display(); return; }
        if (i.getData() == null) { home(); return; }
        page = 0;
        final String user = i.getData() == null ? "" : i.getData().getLastPathSegment();
        LinearLayout l = column();
        if (user == null || user.startsWith("gone")) { l.addView(text("Sorry, this page isn't available.")); return; }
        l.addView(text(user));
        final String name = user.startsWith("swap") ? "Bob Other" : "Ali \u2740";
        l.addView(text(user.startsWith("swap") ? "Swap" : name));
        Button follow = new Button(this); follow.setText("Following"); l.addView(follow);
        Button m = new Button(this); m.setText("Message"); m.setAllCaps(false); l.addView(m);
        m.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { v.postDelayed(new Runnable() { @Override public void run() { chat(name, null); } }, 700); } });
    }

    /** Plays Samsung's Display page: two pictures to choose from, no switch. */
    static boolean dark = true;
    private void display() {
        LinearLayout l = column(); l.addView(text("Display"));
        for (final String s : new String[]{"Light", "Dark"}) {
            LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.addView(text(s));
            android.widget.RadioButton r = new android.widget.RadioButton(this); r.setClickable(false); r.setChecked(s.equals("Dark") == dark); box.addView(r);
            box.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { dark = s.equals("Dark"); v.postDelayed(new Runnable() { @Override public void run() { display(); } }, 500); } });
            l.addView(box);
        }
        l.addView(button("Dark mode settings", new Runnable() { @Override public void run() { home(); } }));
        l.addView(text(dark ? "NOW DARK" : "NOW LIGHT"));
    }

    /** A message comes in, with a reply button, like in a real chat app. From nobody: you wrote it yourself. */
    private void message(String from, String msg) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("chat", "Chat", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, FakeChat.class), PendingIntent.FLAG_MUTABLE);
        Notification.Action reply = new Notification.Action.Builder(null, "Reply", open).addRemoteInput(new RemoteInput.Builder("r").build()).build();
        Person me = new Person.Builder().setName("Me").build(); Person who = from == null ? null : new Person.Builder().setName(from).build();
        nm.notify(77, new Notification.Builder(this, "chat").setSmallIcon(android.R.drawable.ic_dialog_email).setContentTitle(from == null ? "Sam" : from).setContentText(msg).setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(new Notification.MessagingStyle(me).addMessage(msg, System.currentTimeMillis(), who)).setContentIntent(open).addAction(reply).build());
    }

    private void chat(String name, String user) {
        page = user == null ? 0 : 3;
        final LinearLayout l = column();
        LinearLayout top = new LinearLayout(this); // whose chat it is, on one line like the real header
        top.addView(text(name));
        if (user != null) { TextView u = text(user); u.setPadding(40, 0, 0, 0); top.addView(u); }
        l.addView(top);
        final LinearLayout log = new LinearLayout(this); log.setOrientation(LinearLayout.VERTICAL); l.addView(log);
        Button photo = new Button(this); photo.setText("Send a photo"); l.addView(photo);
        final EditText box = new EditText(this); box.setHint("Message\u2026"); l.addView(box);
        Button send = new Button(this); send.setText("Send"); send.setAllCaps(false); l.addView(send);
        send.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            String s = box.getText().toString();
            if (s.isEmpty()) return;
            log.addView(text(s)); box.setText(""); android.util.Log.i("FakeChat", "SENT " + s);
        } });
    }
}

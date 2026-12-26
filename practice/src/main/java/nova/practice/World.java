package nova.practice;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

/** What's in the practice apps of her big exam: the test puts it in and reads back what became of it. (Java: this runs without the app's Kotlin library.) */
public class World extends ContentProvider {
    static JSONObject read(Context c) {
        try { return new JSONObject(c.getSharedPreferences("world", 0).getString("w", "{}")); } catch (Exception e) { return new JSONObject(); }
    }
    static void write(Context c, JSONObject w) { c.getSharedPreferences("world", 0).edit().putString("w", w.toString()).commit(); }
    static JSONArray list(JSONObject w, String k) { JSONArray a = w.optJSONArray(k); return a == null ? new JSONArray() : a; }

    @Override public boolean onCreate() { return true; }
    @Override public Bundle call(String method, String arg, Bundle extras) {
        Bundle b = new Bundle();
        try {
            if (method.equals("set")) write(getContext(), new JSONObject(new String(Base64.decode(arg, Base64.URL_SAFE | Base64.NO_WRAP), "UTF-8")));
            b.putString("w", Base64.encodeToString(read(getContext()).toString().getBytes("UTF-8"), Base64.URL_SAFE | Base64.NO_WRAP));
        } catch (Exception e) { b.putString("e", e.toString()); }
        return b;
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public String getType(Uri u) { return null; }
    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}

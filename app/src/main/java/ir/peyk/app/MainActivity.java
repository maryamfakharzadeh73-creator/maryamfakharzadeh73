package ir.peyk.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Scanner;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private int screen; // changes on each screen, so late replies are ignored
    private String peer;
    private long lastId;
    private Runnable poll;

    interface Done { void run(JSONObject r) throws Exception; }

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("peyk", MODE_PRIVATE);
        if (prefs.getString("token", null) == null) showLogin(); else showChats();
    }

    @Override protected void onPause() { super.onPause(); if (poll != null) ui.removeCallbacks(poll); }
    @Override protected void onResume() { super.onResume(); if (poll != null) { ui.removeCallbacks(poll); ui.post(poll); } }
    @Override protected void onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); io.shutdown(); }

    @Override public void onBackPressed() {
        if (peer != null) showChats(); else super.onBackPressed();
    }

    private LinearLayout page(String title) {
        screen++;
        peer = null;
        if (poll != null) ui.removeCallbacks(poll);
        poll = null;
        setTitle(title);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        l.setPadding(32, 32, 32, 32);
        setContentView(l);
        return l;
    }

    private EditText input(LinearLayout l, String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type);
        l.addView(e);
        return e;
    }

    private Button button(LinearLayout l, String text, View.OnClickListener c) {
        Button b = new Button(this);
        b.setText(text);
        b.setOnClickListener(c);
        l.addView(b);
        return b;
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void api(String method, String path, JSONObject body, Done done) {
        final int at = screen;
        final String base = prefs.getString("server", "");
        final String token = prefs.getString("token", null);
        io.execute(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
                c.setRequestMethod(method);
                c.setConnectTimeout(8000);
                c.setReadTimeout(15000);
                if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
                if (body != null) {
                    c.setDoOutput(true);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream o = c.getOutputStream()) {
                        o.write(body.toString().getBytes(StandardCharsets.UTF_8));
                    }
                }
                int status = c.getResponseCode();
                InputStream in = status < 400 ? c.getInputStream() : c.getErrorStream();
                String text;
                try (Scanner s = new Scanner(in, "UTF-8").useDelimiter("\\A")) { text = s.hasNext() ? s.next() : "{}"; }
                JSONObject r = new JSONObject(text);
                ui.post(() -> {
                    if (at != screen) return;
                    try {
                        if (status == 401) { prefs.edit().remove("token").apply(); showLogin(); }
                        else if (status >= 400) toast(r.optString("error", "خطا"));
                        else done.run(r);
                    } catch (Exception e) { toast("خطا"); }
                });
            } catch (Exception e) {
                ui.post(() -> { if (at == screen) toast("اتصال به سرور برقرار نشد"); });
            }
        });
    }

    private static JSONObject json(String... kv) {
        JSONObject o = new JSONObject();
        try { for (int i = 0; i < kv.length; i += 2) o.put(kv[i], kv[i + 1]); } catch (Exception ignored) { }
        return o;
    }

    private void showLogin() {
        LinearLayout l = page("ورود به پیک");
        EditText server = input(l, "آدرس سرور", InputType.TYPE_TEXT_VARIATION_URI | InputType.TYPE_CLASS_TEXT);
        server.setText(prefs.getString("server", "http://"));
        EditText phone = input(l, "شماره موبایل", InputType.TYPE_CLASS_PHONE);
        button(l, "دریافت کد", v -> {
            prefs.edit().putString("server", server.getText().toString().trim().replaceAll("/+$", "")).apply();
            String p = phone.getText().toString();
            api("POST", "/code", json("phone", p), r -> showCode(p));
        });
    }

    private void showCode(String phone) {
        LinearLayout l = page("کد تأیید");
        EditText code = input(l, "کد ۵ رقمی", InputType.TYPE_CLASS_NUMBER);
        button(l, "ورود", v -> api("POST", "/verify", json("phone", phone, "code", code.getText().toString()), r -> {
            prefs.edit().putString("token", r.getString("token")).apply();
            showChats();
        }));
        button(l, "تغییر شماره", v -> showLogin());
    }

    private void showChats() {
        LinearLayout l = page("پیک");
        EditText phone = input(l, "شماره برای گفت‌وگوی جدید", InputType.TYPE_CLASS_PHONE);
        button(l, "شروع گفت‌وگو", v -> {
            String p = phone.getText().toString().trim();
            if (!p.isEmpty()) showChat(p);
        });
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        poll = new Runnable() {
            public void run() {
                api("GET", "/chats", null, r -> {
                    list.removeAllViews();
                    JSONArray a = r.getJSONArray("chats");
                    for (int i = 0; i < a.length(); i++) {
                        JSONObject c = a.getJSONObject(i);
                        String p = c.getString("phone");
                        button(list, p + "\n" + c.getString("last"), v -> showChat(p)).setMaxLines(2);
                    }
                });
                ui.postDelayed(this, 4000);
            }
        };
        ui.post(poll);
    }

    private void showChat(String p) {
        LinearLayout l = page(p);
        peer = p;
        lastId = 0;
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        ScrollView sv = new ScrollView(this);
        sv.addView(list);
        l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        EditText text = input(l, "پیام", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        Done show = r -> {
            JSONArray a = r.getJSONArray("messages");
            for (int i = 0; i < a.length(); i++) {
                JSONObject m = a.getJSONObject(i);
                if (m.getLong("id") <= lastId) continue;
                lastId = m.getLong("id");
                TextView t = new TextView(this);
                t.setText(m.getString("text"));
                t.setTextSize(17);
                t.setPadding(24, 16, 24, 16);
                t.setBackgroundColor(m.getBoolean("mine") ? 0xFFD6F5D6 : 0xFFEEEEEE);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.gravity = m.getBoolean("mine") ? Gravity.START : Gravity.END;
                lp.setMargins(0, 8, 0, 8);
                list.addView(t, lp);
                sv.post(() -> sv.fullScroll(View.FOCUS_DOWN));
            }
        };
        Runnable load = () -> api("GET", "/messages?peer=" + android.net.Uri.encode(p) + "&after=" + lastId, null, show);
        button(l, "ارسال", v -> {
            String s = text.getText().toString().trim();
            if (s.isEmpty()) return;
            api("POST", "/send", json("to", p, "text", s), r -> { text.setText(""); load.run(); });
        });
        poll = new Runnable() {
            public void run() { load.run(); ui.postDelayed(this, 2000); }
        };
        ui.post(poll);
    }
}

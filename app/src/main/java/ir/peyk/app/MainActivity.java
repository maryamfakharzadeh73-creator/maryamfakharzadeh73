package ir.peyk.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import com.chaquo.python.PyObject;
import com.chaquo.python.Python;
import com.chaquo.python.android.AndroidPlatform;
import java.security.SecureRandom;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    static final String BOTFATHER = "BotFather";
    static final String TEMPLATE =
        "# این تابع هر بار که به بات پیام داده می‌شود اجرا می‌شود.\n"
        + "# مقداری که برگردانده شود، جواب بات است.\n"
        + "def on_message(text):\n"
        + "    if \"سلام\" in text:\n"
        + "        return \"سلام! 👋\"\n"
        + "    return \"پیام شما: \" + text\n";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Store store;
    private SharedPreferences prefs;
    private String openPeer;
    private LinearLayout msgBox;
    private ScrollView scroll;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Python.isStarted()) Python.start(new AndroidPlatform(this));
        store = new Store(this);
        prefs = getSharedPreferences("peyk", MODE_PRIVATE);
        showList();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        io.shutdown();
    }

    @Override public void onBackPressed() {
        if (openPeer != null) showList(); else super.onBackPressed();
    }

    private LinearLayout page(String title) {
        openPeer = null;
        msgBox = null;
        setTitle(title);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        l.setPadding(32, 32, 32, 32);
        setContentView(l);
        return l;
    }

    private void showList() {
        LinearLayout l = page("پیک");
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        sv.addView(list);
        l.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        addPeerButton(list, BOTFATHER);
        for (String name : store.botNames()) addPeerButton(list, name);
    }

    private void addPeerButton(LinearLayout list, String peer) {
        Button b = new Button(this);
        b.setText(BOTFATHER.equals(peer) ? "BotFather" : "@" + peer);
        b.setOnClickListener(v -> openChat(peer));
        list.addView(b);
    }

    private void openChat(String peer) {
        LinearLayout l = page(BOTFATHER.equals(peer) ? "BotFather" : "@" + peer);
        openPeer = peer;
        scroll = new ScrollView(this);
        msgBox = new LinearLayout(this);
        msgBox.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(msgBox);
        l.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        EditText input = new EditText(this);
        input.setHint("پیام");
        l.addView(input);
        Button send = new Button(this);
        send.setText("ارسال");
        send.setOnClickListener(v -> {
            String t = input.getText().toString().trim();
            if (t.isEmpty()) return;
            input.setText("");
            send(peer, t);
        });
        l.addView(send);
        render(peer);
    }

    private void render(String peer) {
        if (msgBox == null || !peer.equals(openPeer)) return;
        msgBox.removeAllViews();
        for (String[] m : store.messages(peer)) {
            boolean mine = "1".equals(m[0]);
            TextView t = new TextView(this);
            t.setText(m[1]);
            t.setTextSize(17);
            t.setPadding(24, 16, 24, 16);
            t.setBackgroundColor(mine ? 0xFFD6F5D6 : 0xFFEEEEEE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.gravity = mine ? Gravity.START : Gravity.END;
            lp.setMargins(0, 8, 0, 8);
            msgBox.addView(t, lp);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void send(String peer, String text) {
        store.add(peer, true, text);
        render(peer);
        if (BOTFATHER.equals(peer)) {
            store.add(peer, false, botFather(text));
            render(peer);
            return;
        }
        String script = store.script(peer);
        io.execute(() -> {
            String reply;
            try {
                PyObject runner = Python.getInstance().getModule("runner");
                reply = runner.callAttr("run_bot", script, text).toString();
            } catch (Throwable e) {
                reply = "خطا در اجرای بات: " + e.getMessage();
            }
            String r = reply;
            ui.post(() -> {
                store.add(peer, false, r);
                render(peer);
            });
        });
    }

    private String botFather(String raw) {
        String t = raw.trim();
        String step = prefs.getString("bf_step", "");
        if (t.equals("/start") || t.equals("/help")) return "سلام! با /newbot یک بات جدید بسازید.";
        if (t.equals("/newbot")) {
            prefs.edit().putString("bf_step", "name").apply();
            return "اسم کاربری بات را بفرستید: حروف انگلیسی، عدد و _، حداقل ۳ کاراکتر و شروع با حرف.";
        }
        if (step.equals("name")) {
            if (!t.matches("[A-Za-z][A-Za-z0-9_]{2,31}")) return "اسم نامعتبر است. دوباره بفرستید.";
            if (store.hasBot(t) || t.equalsIgnoreCase(BOTFATHER)) return "این اسم قبلاً گرفته شده. اسم دیگری بفرستید.";
            prefs.edit().putString("bf_step", "script").putString("bf_name", t).apply();
            return "حالا کد پایتون بات را بفرستید (تابع on_message). یا بنویسید «پیش‌فرض».";
        }
        if (step.equals("script")) {
            String name = prefs.getString("bf_name", "");
            String script = t.equals("پیش‌فرض") ? TEMPLATE : raw;
            String token = newToken();
            store.createBot(name, token, script);
            prefs.edit().remove("bf_step").remove("bf_name").apply();
            return "بات ساخته شد!\nاسم: @" + name + "\nشناسه: " + token
                + "\nاز فهرست گفت‌وگوها بازش کنید.";
        }
        return "دستور نامشخص. برای ساخت بات /newbot را بفرستید.";
    }

    private static String newToken() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x));
        return s.toString();
    }
}

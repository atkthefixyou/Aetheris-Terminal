package com.termux.app.terminal;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.UnderlineSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.termux.app.TermuxActivity;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.view.KeyboardUtils;
import com.termux.terminal.TerminalSession;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.WeakHashMap;

/**
 * Giao dien rieng tung bot (khong phai UI mac dinh). Chi hien nut "BOT" khi terminal nhan OSC 6974
 * (script bot bat bang AETHERIS_BOTUI=1). Giao thuc: 6974;<loai>;<id>;<base64>  loai = N|L|S|X.
 */
public class AetherisBotPanel {

    private static final int MAX_LOG = 400;
    private static final int BG = Color.parseColor("#0E1424");
    private static final int FG = Color.parseColor("#86A9DC");
    private static final int DIM = Color.parseColor("#8A94B8");
    private static final int GREEN = Color.parseColor("#7FE08A");
    private static final int TAB_ON = Color.parseColor("#26324F");

    static class Bot {
        final String id;
        String name;
        JSONObject stat;
        final ArrayDeque<String> log = new ArrayDeque<>();
        Bot(String id) { this.id = id; this.name = id; }
    }

    private static final WeakHashMap<TerminalSession, LinkedHashMap<String, Bot>> sBots = new WeakHashMap<>();
    private static final Handler sHandler = new Handler(Looper.getMainLooper());
    private static WeakReference<AetherisBotPanel> sInstance = new WeakReference<>(null);

    private final TermuxActivity mActivity;
    private final Runnable mOnClose;
    private TextView mLauncher, mStat, mLog;
    private LinearLayout mOverlay, mTabs;
    private ScrollView mScroll;
    private EditText mCmd;
    private String mSel = null;
    private String mTabKey = null;
    private String mLastLog = null;
    private boolean mRefreshPending = false;
    private boolean mForceBottom = true;

    // ---------------------------------------------------------------- su kien (goi tu AetherisPanel.applyEvent)

    /** param = "<loai>;<id>;<base64>". Cap nhat du lieu, an toan khi activity da mat. */
    static void onEvent(final TerminalSession session, String param) {
        String[] p = param.split(";", 3);
        if (p.length < 2 || p[1].isEmpty()) return;
        String kind = p[0], id = p[1];
        String data = decode(p.length > 2 ? p[2] : "");
        synchronized (sBots) {
            LinkedHashMap<String, Bot> m = sBots.get(session);
            if (m == null) { m = new LinkedHashMap<>(); sBots.put(session, m); }
            if (kind.equals("X")) {
                m.remove(id);
            } else {
                Bot b = m.get(id);
                if (b == null) { b = new Bot(id); m.put(id, b); }
                switch (kind) {
                    case "N": b.name = data.isEmpty() ? id : data; break;
                    case "L":
                        b.log.add(data);
                        while (b.log.size() > MAX_LOG) b.log.poll();
                        break;
                    case "S":
                        try {
                            b.stat = new JSONObject(data);
                            String n = b.stat.optString("name", "");
                            if (!n.isEmpty()) b.name = n;
                        } catch (JSONException ignored) { }
                        break;
                    default: break;
                }
            }
        }
        sHandler.post(() -> {
            AetherisBotPanel pn = sInstance.get();
            if (pn != null) pn.scheduleRefresh(session);
        });
    }

    private static String decode(String s) {
        try {
            return new String(Base64.decode(s, Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    // ---------------------------------------------------------------- giao dien

    public AetherisBotPanel(TermuxActivity activity, Runnable onClose) {
        mActivity = activity;
        mOnClose = onClose;
        sInstance = new WeakReference<>(this);

        mLauncher = new TextView(activity);
        mLauncher.setTextColor(Color.WHITE);
        mLauncher.setTextSize(15);
        mLauncher.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        mLauncher.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable lb = new GradientDrawable();
        lb.setColor(Color.parseColor("#CC26324F"));
        lb.setCornerRadius(dp(14));
        lb.setStroke(dp(1), FG);
        mLauncher.setBackground(lb);
        mLauncher.setVisibility(View.GONE);
        mLauncher.setOnClickListener(v -> open());
        FrameLayout.LayoutParams llp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        llp.setMargins(0, dp(96), dp(8), 0);
        activity.addContentView(mLauncher, llp);

        mOverlay = new LinearLayout(activity);
        mOverlay.setOrientation(LinearLayout.VERTICAL);
        mOverlay.setBackgroundColor(BG);
        mOverlay.setClickable(true);
        final int padO = dp(8);
        int sbO = 0, nbO = 0;
        int rO1 = activity.getResources().getIdentifier("status_bar_height", "dimen", "android");
        if (rO1 > 0) sbO = activity.getResources().getDimensionPixelSize(rO1);
        int rO2 = activity.getResources().getIdentifier("navigation_bar_height", "dimen", "android");
        if (rO2 > 0) nbO = activity.getResources().getDimensionPixelSize(rO2);
        mOverlay.setPadding(padO, padO + sbO, padO, padO + nbO); // du phong neu chua co insets
        mOverlay.setOnApplyWindowInsetsListener((v, ins) -> { // tranh thanh trang thai, thanh dieu huong, ban phim
            v.setPadding(padO + ins.getSystemWindowInsetLeft(), padO + ins.getSystemWindowInsetTop(),
                padO + ins.getSystemWindowInsetRight(), padO + ins.getSystemWindowInsetBottom());
            return ins;
        });
        mOverlay.setElevation(dp(24));
        mOverlay.setVisibility(View.GONE);

        LinearLayout top = new LinearLayout(activity);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        HorizontalScrollView hs = new HorizontalScrollView(activity);
        hs.setHorizontalScrollBarEnabled(false);
        mTabs = new LinearLayout(activity);
        mTabs.setOrientation(LinearLayout.HORIZONTAL);
        hs.addView(mTabs);
        top.addView(hs, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = button("✕");
        close.setOnClickListener(v -> close());
        top.addView(close);
        mOverlay.addView(top);

        mStat = new TextView(activity);
        mStat.setTextColor(Color.parseColor("#E3EBFF"));
        mStat.setTextSize(15);
        mStat.setTypeface(monoFont());
        mStat.setLineSpacing(dp(3), 1f);
        mStat.setPadding(dp(4), dp(8), dp(4), dp(8));
        mOverlay.addView(mStat);

        mScroll = new ScrollView(activity);
        mLog = new TextView(activity);
        mLog.setTextColor(Color.parseColor("#D5E0F7"));
        mLog.setTextSize(14.5f);
        mLog.setTypeface(monoFont());
        mLog.setLineSpacing(dp(3), 1f);
        mLog.setTextIsSelectable(true);
        mLog.setPadding(dp(4), dp(4), dp(4), dp(4));
        mScroll.addView(mLog);
        mOverlay.addView(mScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        mCmd = new EditText(activity);
        mCmd.setSingleLine(true);
        mCmd.setHint("Lệnh cho bot (vd: farm off, sell)");
        mCmd.setHintTextColor(DIM);
        mCmd.setTextColor(Color.WHITE);
        mCmd.setTextSize(16);
        mCmd.setTypeface(monoFont());
        mCmd.setImeOptions(EditorInfo.IME_ACTION_SEND);
        mCmd.setOnEditorActionListener((v, id, ev) -> { send(); return true; });
        row.addView(mCmd, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView sendBtn = button("Gửi");
        sendBtn.setOnClickListener(v -> send());
        row.addView(sendBtn);
        mOverlay.addView(row);

        activity.addContentView(mOverlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    public boolean isOpen() { return mOverlay != null && mOverlay.getVisibility() == View.VISIBLE; }

    /** Goi khi doi phien terminal. */
    public void onSessionChanged() {
        mTabKey = null;
        mLastLog = null;
        mForceBottom = true;
        refresh();
    }

    private void open() {
        mTabKey = null;
        mLastLog = null;
        mForceBottom = true;
        mOverlay.setVisibility(View.VISIBLE);
        mOverlay.requestApplyInsets();
        refresh();
        mCmd.requestFocus();
        KeyboardUtils.showSoftKeyboard(mActivity, mCmd);
    }

    private void close() {
        mOverlay.setVisibility(View.GONE);
        InputMethodManager imm = (InputMethodManager) mActivity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(mCmd.getWindowToken(), 0);
        refresh();
        if (mOnClose != null) mOnClose.run();
    }

    private void send() {
        String t = mCmd.getText().toString().trim();
        TerminalSession s = mActivity.getCurrentSession();
        if (t.isEmpty() || mSel == null || s == null) return;
        s.write(mSel + " " + t + "\r"); // run.js: "<so|all> <lenh>"
        mCmd.setText("");
    }

    private void scheduleRefresh(TerminalSession session) {
        if (session != mActivity.getCurrentSession() || mRefreshPending) return;
        mRefreshPending = true;
        sHandler.postDelayed(this::refresh, 200);
    }

    private void refresh() {
        mRefreshPending = false;
        TerminalSession s = mActivity.getCurrentSession();
        final List<Bot> bots = new ArrayList<>();
        String statTxt = "", logTxt = "";
        synchronized (sBots) {
            LinkedHashMap<String, Bot> m = s == null ? null : sBots.get(s);
            if (m != null) bots.addAll(m.values());
            Bot sel = null;
            for (Bot b : bots) if (b.id.equals(mSel)) sel = b;
            if (sel == null && !"all".equals(mSel)) {
                sel = bots.isEmpty() ? null : bots.get(0);
                mSel = sel == null ? null : sel.id;
            }
            if (sel != null) {
                statTxt = statText(sel);
                StringBuilder sb = new StringBuilder();
                for (String l : sel.log) sb.append(l).append('\n');
                logTxt = sb.toString();
            } else if (!bots.isEmpty()) {
                statTxt = summary(bots);
                logTxt = "Lệnh gõ bên dưới được gửi tới TẤT CẢ bot (all <lệnh>).";
            }
        }
        int on = 0;
        for (Bot b : bots) if (online(b)) on++;
        mLauncher.setText("BOT " + on + "/" + bots.size());
        mLauncher.setVisibility(bots.isEmpty() || isOpen() ? View.GONE : View.VISIBLE);
        if (!isOpen()) return;
        if (bots.isEmpty()) { close(); return; }

        StringBuilder key = new StringBuilder(String.valueOf(mSel));
        for (Bot b : bots) key.append('|').append(b.id).append(b.name).append(online(b));
        if (!key.toString().equals(mTabKey)) { mTabKey = key.toString(); buildTabs(bots); }
        mStat.setText(statTxt);
        if (!logTxt.equals(mLastLog)) {
            View content = mScroll.getChildAt(0);
            boolean atBottom = mForceBottom || content.getBottom() - (mScroll.getHeight() + mScroll.getScrollY()) < dp(60);
            mLastLog = logTxt;
            mLog.setText(ansi(logTxt));
            if (atBottom) mScroll.post(() -> mScroll.fullScroll(View.FOCUS_DOWN));
        }
        mForceBottom = false;
    }

    private void buildTabs(List<Bot> bots) {
        mTabs.removeAllViews();
        mTabs.addView(tab("ALL", "all", true));
        for (Bot b : bots) mTabs.addView(tab(b.id + " " + b.name, b.id, online(b)));
    }

    private TextView tab(String label, final String id, boolean on) {
        TextView t = button(label);
        t.setTextColor(on ? GREEN : DIM);
        if (id.equals(mSel)) {
            GradientDrawable tb = new GradientDrawable();
            tb.setColor(TAB_ON);
            tb.setCornerRadius(dp(12));
            tb.setStroke(dp(1), FG);
            t.setBackground(tb);
        }
        t.setOnClickListener(v -> {
            mSel = id;
            mTabKey = null;
            mLastLog = null;
            mForceBottom = true;
            refresh();
        });
        return t;
    }

    private TextView button(String text) {
        TextView t = new TextView(mActivity);
        t.setText(text);
        t.setTextColor(FG);
        t.setTextSize(16);
        t.setTypeface(Typeface.create(monoFont(), Typeface.BOLD));
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        return t;
    }

    // ANSI-BEGIN: doi mau SGR (16 mau, 256 mau, truecolor, dam/nghieng/gach) thanh span
    private static final int[] ANSI16 = {
        0xFF555555, 0xFFCD3131, 0xFF0DBC79, 0xFFE5E510, 0xFF2472C8, 0xFFBC3FBC, 0xFF11A8CD, 0xFFE5E5E5,
        0xFF888888, 0xFFF14C4C, 0xFF23D18B, 0xFFF5F543, 0xFF3B8EEA, 0xFFD670D6, 0xFF29B8DB, 0xFFFFFFFF};

    private static int color256(int n) {
        if (n < 16) return ANSI16[n];
        if (n >= 232) { int g = 8 + (n - 232) * 10; return 0xFF000000 | g << 16 | g << 8 | g; }
        n -= 16;
        int r = n / 36, g = (n / 6) % 6, b = n % 6;
        return 0xFF000000 | (r == 0 ? 0 : 55 + r * 40) << 16 | (g == 0 ? 0 : 55 + g * 40) << 8 | (b == 0 ? 0 : 55 + b * 40);
    }

    private static int sgrNum(String t) {
        if (t.isEmpty()) return 0;
        try { return Integer.parseInt(t); } catch (NumberFormatException e) { return -1; }
    }

    private static void paint(SpannableStringBuilder sb, int from, int fg, int st) {
        int to = sb.length();
        if (to <= from) return;
        if (fg != 0) sb.setSpan(new ForegroundColorSpan(fg), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if ((st & 3) != 0) sb.setSpan(new StyleSpan((st & 3) == 3 ? Typeface.BOLD_ITALIC : (st & 1) != 0 ? Typeface.BOLD : Typeface.ITALIC), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if ((st & 4) != 0) sb.setSpan(new UnderlineSpan(), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if ((st & 8) != 0) sb.setSpan(new StrikethroughSpan(), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static CharSequence ansi(String s) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int fg = 0, st = 0, run = 0, n = s.length();
        for (int i = 0; i < n; i++) {
            char c = s.charAt(i);
            if (c != 27) { sb.append(c); continue; }
            if (i + 1 >= n || s.charAt(i + 1) != '[') continue;
            int k = i + 2;
            while (k < n && (s.charAt(k) == ';' || (s.charAt(k) >= '0' && s.charAt(k) <= '9'))) k++;
            if (k >= n) break; // chuoi bi cat
            if (s.charAt(k) == 'm') {
                paint(sb, run, fg, st);
                run = sb.length();
                String[] p = s.substring(i + 2, k).split(";", -1);
                for (int q = 0; q < p.length; q++) {
                    int v = sgrNum(p[q]);
                    if (v == 0) { fg = 0; st = 0; }
                    else if (v == 1) st |= 1;
                    else if (v == 3) st |= 2;
                    else if (v == 4) st |= 4;
                    else if (v == 9) st |= 8;
                    else if (v == 22) st &= ~1;
                    else if (v == 23) st &= ~2;
                    else if (v == 24) st &= ~4;
                    else if (v == 29) st &= ~8;
                    else if (v >= 30 && v <= 37) fg = ANSI16[v - 30];
                    else if (v >= 90 && v <= 97) fg = ANSI16[v - 90 + 8];
                    else if (v == 39) fg = 0;
                    else if (v == 38 || v == 48) {
                        int mode = q + 1 < p.length ? sgrNum(p[q + 1]) : -1;
                        if (mode == 2 && q + 4 < p.length) {
                            if (v == 38) fg = 0xFF000000 | (sgrNum(p[q + 2]) & 255) << 16 | (sgrNum(p[q + 3]) & 255) << 8 | (sgrNum(p[q + 4]) & 255);
                            q += 4;
                        } else if (mode == 5 && q + 2 < p.length) {
                            if (v == 38) fg = color256(Math.max(0, Math.min(255, sgrNum(p[q + 2]))));
                            q += 2;
                        } else q = p.length;
                    }
                }
            }
            i = k;
        }
        paint(sb, run, fg, st);
        return sb;
    }
    // ANSI-END

    private Typeface mMono;

    /** Font cua terminal (~/.termux/font.ttf) neu co, khong thi monospace he thong. */
    private Typeface monoFont() {
        if (mMono == null) {
            mMono = Typeface.MONOSPACE;
            try {
                java.io.File f = new java.io.File(TermuxConstants.TERMUX_HOME_DIR_PATH + "/.termux/font.ttf");
                if (f.isFile()) mMono = Typeface.createFromFile(f);
            } catch (Exception ignored) { }
        }
        return mMono;
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, mActivity.getResources().getDisplayMetrics());
    }

    // ---------------------------------------------------------------- dinh dang

    private static boolean online(Bot b) { return b.stat != null && b.stat.optBoolean("online"); }

    private static String summary(List<Bot> bots) {
        StringBuilder sb = new StringBuilder();
        for (Bot b : bots) {
            JSONObject j = b.stat;
            sb.append('[').append(b.id).append("] ").append(b.name).append("  ")
              .append(online(b) ? "● ON" : "● OFF");
            if (j != null) sb.append("  ").append(j.optBoolean("farm") ? "đào " + j.optLong("count") : "farm tắt");
            sb.append('\n');
        }
        return sb.toString().trim();
    }

    private static String statText(Bot b) {
        JSONObject j = b.stat;
        if (j == null) return b.name + " — chưa có stat";
        StringBuilder sb = new StringBuilder();
        sb.append(j.optBoolean("online") ? "● ONLINE  " : "● OFFLINE  ").append(j.optString("state"))
          .append(j.optBoolean("loggedIn") ? "  ✔login" : "  ✖login");
        sb.append("\nFarm: ").append(j.optBoolean("farm") ? "ĐANG ĐÀO" : "tắt")
          .append("  đợt ").append(j.optLong("count")).append("  tổng ").append(j.optLong("total"));
        JSONArray pos = j.optJSONArray("pos");
        if (pos != null && pos.length() == 3) {
            sb.append(String.format(Locale.US, "\nVị trí: %.1f %.1f %.1f", pos.optDouble(0), pos.optDouble(1), pos.optDouble(2)));
        }
        if (!j.isNull("yaw") && !j.isNull("pitch")) {
            sb.append(String.format(Locale.US, "  nhìn %.1f/%.1f", j.optDouble("yaw"), j.optDouble("pitch")));
        }
        sb.append("\nRAM ").append(j.optLong("rssMB")).append("MB  chạy ").append(upTime(j.optLong("upSec")))
          .append("  retry ").append(j.optInt("retries"));
        String kick = j.optString("kick", "");
        if (!kick.isEmpty()) sb.append("\nKick: ").append(kick);
        return sb.toString();
    }

    private static String upTime(long s) {
        if (s >= 3600) return String.format(Locale.US, "%dh%02dm", s / 3600, (s / 60) % 60);
        if (s >= 60) return String.format(Locale.US, "%dm%02ds", s / 60, s % 60);
        return s + "s";
    }
}
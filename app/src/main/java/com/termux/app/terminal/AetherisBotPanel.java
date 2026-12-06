package com.termux.app.terminal;

import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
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
        mLauncher.setTextSize(12);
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
        mOverlay.setPadding(dp(8), dp(8), dp(8), dp(8));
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
        mStat.setTextColor(FG);
        mStat.setTextSize(12);
        mStat.setTypeface(Typeface.MONOSPACE);
        mStat.setPadding(dp(4), dp(8), dp(4), dp(8));
        mOverlay.addView(mStat);

        mScroll = new ScrollView(activity);
        mLog = new TextView(activity);
        mLog.setTextColor(FG);
        mLog.setTextSize(11);
        mLog.setTypeface(Typeface.MONOSPACE);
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
            mLog.setText(logTxt);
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
        if (id.equals(mSel)) t.setBackgroundColor(TAB_ON);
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
        t.setTextSize(13);
        t.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        t.setPadding(dp(12), dp(8), dp(12), dp(8));
        return t;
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
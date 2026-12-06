package com.termux.terminal;

import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Viet lai thanh tien trinh dang chu ASCII ([####....] cua apt, ####   45% cua curl -#)
 * thanh thanh gradient muc min bang ky tu khoi + mau truecolor. Giu nguyen so cot.
 */
public final class AetherisProgressFilter {

    private static final Pattern APT = Pattern.compile(
        "((?:\\[\\s*(\\d{1,3})%\\])(?:\u001b\\[[0-9;]*m|[^\\[\\r\\n]){0,40}?)?\\[(#*)(\\.*)\\]");
    private static final Pattern CURL = Pattern.compile(
        "(?<![^\\r\\n])(#+)( *)(\\d{1,3}(?:\\.\\d+)?)%(?=[ \\t]*(?:[\\r\\n]|$))");

    private static final int[] FROM = {91, 141, 239};
    private static final int[] TO = {127, 224, 138};
    private static final String TRACK = "\u001b[38;2;38;44;66m";
    private static final String TRACK_BG = "\u001b[48;2;38;44;66m";
    private static final char[] PART = {'\u258F', '\u258E', '\u258D', '\u258C', '\u258B', '\u258A', '\u2589'};

    private AetherisProgressFilter() {}

    /** Nhan % tien trinh (frac 0..1, label co the null) moi khi gap thanh tien trinh. Goi tu luong doc PTY. */
    public interface Listener {
        void onProgress(TerminalSession session, float frac, String label);
    }

    private static volatile Listener sListener;

    public static void setListener(Listener l) { sListener = l; }

    /** Tra ve mang moi neu co thay doi, null neu khong (dung nguyen buffer goc). */
    public static byte[] filter(byte[] buf, int len) {
        return filter(null, buf, len);
    }

    /** Nhu filter(buf, len), dong thoi bao % tien trinh cho Listener (neu co session). */
    public static byte[] filter(TerminalSession session, byte[] buf, int len) {
        boolean hit = false;
        for (int i = 0; i < len; i++) {
            byte b = buf[i];
            if (b == '#' || (b == '[' && i + 1 < len && buf[i + 1] == '.')) { hit = true; break; }
        }
        if (!hit) return null;
        String s = new String(buf, 0, len, StandardCharsets.ISO_8859_1);
        float[] pct = {-1f};
        String r = apply(s, pct);
        if (r == null) return null;
        Listener l = sListener;
        if (l != null && session != null && pct[0] >= 0f) l.onProgress(session, pct[0], null);
        return r.getBytes(StandardCharsets.ISO_8859_1);
    }

    static String apply(String s) {
        return apply(s, null);
    }

    /** pctOut (neu khac null): pctOut[0] = % cuoi cung tim thay (0..1), giu nguyen -1 neu khong co. */
    static String apply(String s, float[] pctOut) {
        boolean changed = false;
        StringBuilder sb = new StringBuilder(s.length() + 256);
        Matcher m = APT.matcher(s);
        int last = 0;
        while (m.find()) {
            int h = m.group(3).length(), d = m.group(4).length(), total = h + d;
            if (total < 8 || (h == 0 && d < 8)) continue;
            sb.append(s, last, m.start());
            if (m.group(1) != null) sb.append(m.group(1));
            double fill = m.group(2) != null ? Math.min(100, Integer.parseInt(m.group(2))) / 100.0 * total : h;
            bar(sb, total, fill, true);
            if (pctOut != null) pctOut[0] = (float) (fill / total);
            last = m.end();
            changed = true;
        }
        sb.append(s, last, s.length());
        String cur = sb.toString();

        sb = new StringBuilder(cur.length() + 256);
        m = CURL.matcher(cur);
        last = 0;
        while (m.find()) {
            int h = m.group(1).length(), sp = m.group(2).length();
            if (h + sp < 10) continue;
            double pct;
            try { pct = Double.parseDouble(m.group(3)); } catch (NumberFormatException e) { continue; }
            if (pct > 100) continue;
            int total = h + Math.max(0, sp - 1);
            sb.append(cur, last, m.start());
            bar(sb, total, pct / 100.0 * total, false);
            if (pctOut != null) pctOut[0] = (float) (pct / 100.0);
            if (sp > 0) sb.append(' ');
            sb.append(cur, m.start(3), m.end());
            last = m.end();
            changed = true;
        }
        if (!changed) return null;
        sb.append(cur, last, cur.length());
        return sb.toString();
    }

    private static void bar(StringBuilder out, int total, double fillCells, boolean caps) {
        fillCells = Math.max(0, Math.min(total, fillCells));
        int full = (int) fillCells;
        int eighth = (int) Math.round((fillCells - full) * 8);
        if (eighth == 8) { full++; eighth = 0; }
        StringBuilder u = new StringBuilder(total * 20 + 64);
        if (caps) u.append(TRACK).append('\u2590');
        for (int i = 0; i < full; i++) { fg(u, i, total); u.append('\u2588'); }
        int used = full;
        if (eighth > 0 && full < total) {
            fg(u, full, total);
            u.append(TRACK_BG).append(PART[eighth - 1]).append("\u001b[49m");
            used++;
        }
        if (used < total) {
            u.append(TRACK);
            for (int i = used; i < total; i++) u.append('\u2588');
        }
        if (caps) u.append(TRACK).append('\u258C');
        u.append("\u001b[39;49m");
        out.append(new String(u.toString().getBytes(StandardCharsets.UTF_8), StandardCharsets.ISO_8859_1));
    }

    private static void fg(StringBuilder u, int i, int total) {
        double t = total > 1 ? i / (total - 1.0) : 0;
        u.append("\u001b[38;2;")
         .append(Math.round(FROM[0] + (TO[0] - FROM[0]) * t)).append(';')
         .append(Math.round(FROM[1] + (TO[1] - FROM[1]) * t)).append(';')
         .append(Math.round(FROM[2] + (TO[2] - FROM[2]) * t)).append('m');
    }
}
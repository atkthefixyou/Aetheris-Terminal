package com.termux.app.terminal;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Thanh tien trinh hien dai: the noi phia tren o INPUT, fill gradient, shimmer, animation muot. */
public class AetherisProgressCard extends LinearLayout {

    private static final int ACCENT = 0xFF6C8CFF, ACCENT2 = 0xFF5EE0C4, DONE = 0xFF7FE08A;

    private final View mAnchor;
    private final TextView mLabel, mPct;
    private final Bar mBar;
    private final Handler mH = new Handler(Looper.getMainLooper());
    private final Runnable mHideTask = this::hide;
    private boolean mWant;

    public AetherisProgressCard(Activity act, View anchor) {
        super(act);
        mAnchor = anchor;
        setOrientation(VERTICAL);
        setPadding(dp(14), dp(12), dp(14), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF2141A2D);
        bg.setCornerRadius(dp(18));
        bg.setStroke(dp(1), 0xFF2A3354);
        setBackground(bg);
        setElevation(dp(10));
        setVisibility(GONE);
        setAlpha(0f);

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        mLabel = new TextView(act);
        mLabel.setTextColor(0xFFE6EAF7);
        mLabel.setTextSize(13f);
        mLabel.setSingleLine(true);
        mLabel.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(mLabel, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        mPct = new TextView(act);
        mPct.setTextColor(0xFFFFFFFF);
        mPct.setTextSize(13f);
        mPct.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        mPct.setGravity(Gravity.END);
        mPct.setMinWidth(dp(44));
        row.addView(mPct, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        mBar = new Bar(act);
        LayoutParams bl = new LayoutParams(LayoutParams.MATCH_PARENT, dp(6));
        bl.topMargin = dp(10);
        addView(mBar, bl);

        ViewGroup content = act.findViewById(android.R.id.content);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        lp.leftMargin = lp.rightMargin = dp(12);
        content.addView(this, lp);
    }

    private int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    /** frac: 0..1, hoac <0 neu khong biet % (chay vo han). */
    public void update(float frac, String label) {
        if (!mWant) show();
        boolean done = frac >= 1f;
        mLabel.setText(done ? "Hoàn tất" : (label != null ? label : "Đang xử lý"));
        mPct.setText(frac < 0 ? "" : Math.round(Math.min(1f, frac) * 100) + "%");
        mBar.setProgress(frac, done);
        position();
        mH.removeCallbacks(mHideTask);
        mH.postDelayed(mHideTask, done ? 900 : 4000);
    }

    private void show() {
        mWant = true;
        bringToFront();
        position();
        animate().cancel();
        if (getVisibility() != VISIBLE) { setTranslationY(dp(14)); setVisibility(VISIBLE); }
        animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
        mBar.start();
    }

    public void hide() {
        mH.removeCallbacks(mHideTask);
        if (!mWant) return;
        mWant = false;
        animate().cancel();
        animate().alpha(0f).translationY(dp(14)).setDuration(180).withEndAction(() -> {
            if (mWant) return;
            setVisibility(GONE);
            mBar.stop();
        }).start();
    }

    /** Dat the ngay tren o INPUT. */
    private void position() {
        View content = (View) getParent();
        if (content == null) return;
        int[] c = new int[2], a = new int[2];
        content.getLocationInWindow(c);
        mAnchor.getLocationInWindow(a);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) getLayoutParams();
        int bottom = (c[1] + content.getHeight()) - a[1] + dp(8);
        if (lp.bottomMargin != bottom) { lp.bottomMargin = bottom; setLayoutParams(lp); }
    }

    private static class Bar extends View {
        private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shine = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF(), fr = new RectF();
        private final Path clip = new Path();
        private final Matrix mx = new Matrix();
        private LinearGradient grad, shineGrad;
        private float cur, target = -1f, phase;
        private boolean done;
        private ValueAnimator move, loop;

        Bar(Context c) {
            super(c);
            track.setColor(0x26FFFFFF);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            grad = new LinearGradient(0, 0, w, 0, ACCENT, ACCENT2, Shader.TileMode.CLAMP);
            shineGrad = new LinearGradient(0, 0, w * 0.3f, 0,
                new int[]{0x00FFFFFF, 0x66FFFFFF, 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        }

        void setProgress(float f, boolean isDone) {
            done = isDone;
            if (f < 0) { target = -1f; invalidate(); return; }
            if (target < 0) cur = 0f; else if (f < cur - 0.2f) cur = f;
            target = f;
            if (move != null) move.cancel();
            move = ValueAnimator.ofFloat(cur, f);
            move.setDuration(300);
            move.setInterpolator(new DecelerateInterpolator());
            move.addUpdateListener(a -> { cur = (float) a.getAnimatedValue(); invalidate(); });
            move.start();
        }

        void start() {
            if (loop != null) return;
            loop = ValueAnimator.ofFloat(0f, 1f);
            loop.setDuration(1300);
            loop.setRepeatCount(ValueAnimator.INFINITE);
            loop.setInterpolator(new LinearInterpolator());
            loop.addUpdateListener(a -> { phase = (float) a.getAnimatedValue(); invalidate(); });
            loop.start();
        }

        void stop() {
            if (loop != null) { loop.cancel(); loop = null; }
            if (move != null) { move.cancel(); move = null; }
            cur = 0f; target = -1f; done = false;
        }

        @Override protected void onDetachedFromWindow() { stop(); super.onDetachedFromWindow(); }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), r = h / 2f;
            if (w <= 0 || grad == null) return;
            rect.set(0, 0, w, h);
            canvas.drawRoundRect(rect, r, r, track);
            clip.reset();
            clip.addRoundRect(rect, r, r, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            if (target < 0) {
                float seg = w * 0.35f, x = phase * (w + seg) - seg;
                fr.set(x, 0, x + seg, h);
                fill.setShader(grad);
                canvas.drawRoundRect(fr, r, r, fill);
            } else {
                float fw = Math.max(h, w * Math.min(1f, cur));
                fr.set(0, 0, fw, h);
                if (done) { fill.setShader(null); fill.setColor(DONE); } else fill.setShader(grad);
                canvas.drawRoundRect(fr, r, r, fill);
                if (!done) {
                    float band = w * 0.3f, x = phase * (fw + band) - band;
                    mx.setTranslate(x, 0);
                    shineGrad.setLocalMatrix(mx);
                    shine.setShader(shineGrad);
                    canvas.save();
                    canvas.clipRect(fr);
                    canvas.drawRect(x, 0, x + band, h, shine);
                    canvas.restore();
                }
            }
            canvas.restore();
        }
    }
}

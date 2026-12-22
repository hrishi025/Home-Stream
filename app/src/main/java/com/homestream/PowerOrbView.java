package com.homestream;

import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.LinearInterpolator;

final class PowerOrbView extends View {
    static final int OFF = 0;
    static final int STARTING = 1;
    static final int LIVE = 2;
    static final int STOPPING = 3;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF arc = new RectF();
    private final ArgbEvaluator argb = new ArgbEvaluator();
    private final ValueAnimator clock = ValueAnimator.ofFloat(0f, 1f);
    private final Drawable icon;
    private ValueAnimator blend;
    private Shader offShader;
    private Shader liveShader;
    private Shader glowShader;
    private Shader highlightShader;
    private float cx;
    private float cy;
    private float orbRadius;
    private float maxRadius;
    private float live;
    private int state = OFF;

    PowerOrbView(Context context) {
        super(context);
        Drawable power = context.getDrawable(R.drawable.ic_ui_power);
        icon = power == null ? null : power.mutate();
        stroke.setStyle(Paint.Style.STROKE);
        clock.setDuration(2600);
        clock.setRepeatCount(ValueAnimator.INFINITE);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(animation -> invalidate());
        setClickable(true);
        setFocusable(true);
    }

    void setState(int newState) {
        if (newState == state) {
            return;
        }
        state = newState;
        if (blend != null) {
            blend.cancel();
        }
        blend = ValueAnimator.ofFloat(live, newState == LIVE ? 1f : 0f);
        blend.setDuration(520);
        blend.setInterpolator(new DecelerateInterpolator(1.6f));
        blend.addUpdateListener(animation -> {
            live = (float) animation.getAnimatedValue();
            invalidate();
        });
        blend.start();
    }

    void setAnimating(boolean animating) {
        if (!animating) {
            clock.pause();
        } else if (clock.isStarted()) {
            clock.resume();
        } else {
            clock.start();
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        clock.cancel();
        if (blend != null) {
            blend.cancel();
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        cx = width / 2f;
        cy = height / 2f;
        float size = Math.min(width, height);
        orbRadius = size * 0.29f;
        maxRadius = size * 0.5f - dp(2);
        offShader = new LinearGradient(cx, cy - orbRadius, cx, cy + orbRadius,
                0xFF23314F, 0xFF0E1527, Shader.TileMode.CLAMP);
        liveShader = new LinearGradient(cx - orbRadius, cy - orbRadius, cx + orbRadius, cy + orbRadius,
                new int[]{0xFFFFC861, 0xFFFF9445, 0xFFFF5F6D}, null, Shader.TileMode.CLAMP);
        glowShader = new RadialGradient(cx, cy, maxRadius,
                new int[]{0x99FF9F45, 0x44FF5F6D, 0x00FF5F6D}, new float[]{0.5f, 0.74f, 1f},
                Shader.TileMode.CLAMP);
        highlightShader = new RadialGradient(cx - orbRadius * 0.35f, cy - orbRadius * 0.5f,
                orbRadius * 0.95f, 0x38FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (offShader == null) {
            return;
        }
        float time = clock.getAnimatedFraction();

        if (live > 0.01f) {
            fill.setShader(glowShader);
            fill.setAlpha((int) (255 * live));
            canvas.drawCircle(cx, cy, maxRadius, fill);

            stroke.setStrokeWidth(dp(2));
            stroke.setColor(0xFFFFDDB0);
            for (int ring = 0; ring < 3; ring++) {
                float progress = (time + ring / 3f) % 1f;
                float fade = 1f - progress;
                stroke.setAlpha((int) (170 * fade * fade * live));
                canvas.drawCircle(cx, cy, orbRadius + progress * (maxRadius - orbRadius), stroke);
            }
        }

        float idle = 1f - live;
        if (idle > 0.01f) {
            float breath = 0.5f + 0.5f * (float) Math.sin(2 * Math.PI * time);
            stroke.setStrokeWidth(dp(1.5f));
            stroke.setColor(0xFF8FB0FF);
            stroke.setAlpha((int) ((45 + 55 * breath) * idle));
            canvas.drawCircle(cx, cy, orbRadius + dp(14) + breath * dp(4), stroke);
            stroke.setAlpha((int) (26 * idle));
            canvas.drawCircle(cx, cy, orbRadius + dp(32) + breath * dp(6), stroke);
        }

        fill.setShader(offShader);
        fill.setAlpha(255);
        canvas.drawCircle(cx, cy, orbRadius, fill);
        if (live > 0.01f) {
            fill.setShader(liveShader);
            fill.setAlpha((int) (255 * live));
            canvas.drawCircle(cx, cy, orbRadius, fill);
        }
        fill.setShader(highlightShader);
        fill.setAlpha(255);
        canvas.drawCircle(cx, cy, orbRadius, fill);

        stroke.setStrokeWidth(dp(1.2f));
        stroke.setColor(0xFFFFFFFF);
        stroke.setAlpha((int) (38 + 40 * live));
        canvas.drawCircle(cx, cy, orbRadius - dp(0.6f), stroke);

        if (state == STARTING || state == STOPPING) {
            float radius = orbRadius + dp(14);
            arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
            stroke.setStrokeWidth(dp(3));
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setColor(state == STARTING ? 0xFFFFC861 : 0xFFFF8A8A);
            canvas.drawArc(arc, (time * 720f) % 360f, 110f, false, stroke);
            stroke.setStrokeCap(Paint.Cap.BUTT);
        }

        if (icon != null) {
            int half = (int) (orbRadius * 0.32f);
            icon.setBounds((int) cx - half, (int) cy - half, (int) cx + half, (int) cy + half);
            icon.setTint((int) argb.evaluate(live, 0xFFC7D6FF, 0xFFFFFFFF));
            icon.draw(canvas);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}

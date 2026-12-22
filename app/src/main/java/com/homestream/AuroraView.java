package com.homestream;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;
import android.view.animation.LinearInterpolator;

final class AuroraView extends View {
    private static final int[] COLORS = {0x991D4ED8, 0x4DF59E0B, 0x4014B8A6, 0x804338CA};
    private static final float[][] BLOBS = {
            {0.10f, 0.06f, 0.95f},
            {1.00f, 0.28f, 0.80f},
            {0.02f, 0.64f, 0.78f},
            {0.92f, 0.94f, 0.80f}
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint veil = new Paint();
    private final RadialGradient[] shaders = new RadialGradient[BLOBS.length];
    private final ValueAnimator clock = ValueAnimator.ofFloat(0f, 1f);
    private float energy = 0.7f;
    private float targetEnergy = 0.7f;

    AuroraView(Context context) {
        super(context);
        clock.setDuration(26000);
        clock.setRepeatCount(ValueAnimator.INFINITE);
        clock.setInterpolator(new LinearInterpolator());
        clock.addUpdateListener(animation -> invalidate());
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

    void setLive(boolean live) {
        targetEnergy = live ? 1f : 0.7f;
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        for (int i = 0; i < BLOBS.length; i++) {
            shaders[i] = new RadialGradient(0, 0, BLOBS[i][2] * width,
                    new int[]{COLORS[i], COLORS[i] & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        }
        veil.setShader(new LinearGradient(0, height * 0.35f, 0, height,
                0x00070B16, 0xC7070B16, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDetachedFromWindow() {
        clock.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int width = getWidth();
        int height = getHeight();
        if (width == 0 || shaders[0] == null) {
            return;
        }
        float time = clock.getAnimatedFraction();
        energy += (targetEnergy - energy) * 0.04f;
        paint.setAlpha((int) (255 * energy));
        for (int i = 0; i < BLOBS.length; i++) {
            double angle = 2 * Math.PI * (time + i * 0.27f);
            float x = BLOBS[i][0] * width + (float) Math.sin(angle) * width * 0.10f;
            float y = BLOBS[i][1] * height + (float) Math.cos(2 * angle) * height * 0.035f;
            float scale = 1f + 0.07f * (float) Math.sin(angle + i);
            canvas.save();
            canvas.translate(x, y);
            canvas.scale(scale, scale);
            paint.setShader(shaders[i]);
            canvas.drawCircle(0, 0, BLOBS[i][2] * width, paint);
            canvas.restore();
        }
        canvas.drawRect(0, 0, width, height, veil);
    }
}

package com.homestream;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.StateListAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

final class Ui {
    static final int BG = 0xFF070B16;
    static final int TEXT = 0xFFF2F5FB;
    static final int SOFT = 0xFFA9B4C8;
    static final int MUTED = 0xFF6E7A90;
    static final int ACCENT = 0xFFFFB25C;
    static final int SKY = 0xFF8FB0FF;
    static final int GREEN = 0xFF34D399;
    static final int AMBER = 0xFFFFC861;
    static final int WARN = 0xFFFF8A8A;
    static final int[] BRAND = {0xFFFFC861, 0xFFFF8A45, 0xFFFF5F6D};
    static final int[] TONE_MOVIES = {0xFFFF9F45, 0xFFFF5F6D};
    static final int[] TONE_MUSIC = {0xFF38BDF8, 0xFF6366F1};
    static final int[] TONE_CAMERA = {0xFFFBBF24, 0xFFF97316};
    static final int[] TONE_PICTURES = {0xFFF472B6, 0xFFA855F7};
    static final int[] TONE_DOWNLOADS = {0xFF34D399, 0xFF0EA5E9};
    static final int[] TONE_FOLDER = {0xFF64748B, 0xFF334155};
    static final int[] TONE_NAVY = {0xFF2B3B63, 0xFF172340};

    private final Context context;

    Ui(Context context) {
        this.context = context;
    }

    int dp(float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    TextView text(CharSequence value, float sizeSp, int color, int weight) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextColor(color);
        text.setTextSize(sizeSp);
        text.setTypeface(Fonts.get(context, weight));
        text.setIncludeFontPadding(false);
        return text;
    }

    TextView single(CharSequence value, float sizeSp, int color, int weight) {
        TextView text = text(value, sizeSp, color, weight);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    TextView caption(String value) {
        TextView caption = single(value, 10, MUTED, 800);
        caption.setLetterSpacing(0.12f);
        return caption;
    }

    TextView number(String value, float sizeSp) {
        TextView number = single(value, sizeSp, TEXT, 800);
        number.setFontFeatureSettings("tnum");
        return number;
    }

    ImageView icon(int res, int tint, int sizeDp) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(res);
        icon.setImageTintList(ColorStateList.valueOf(tint));
        icon.setLayoutParams(lp(dp(sizeDp), dp(sizeDp)));
        return icon;
    }

    ImageView tile(int res, int[] tone, int sizeDp, int iconDp, int radiusDp) {
        ImageView tile = icon(res, 0xFFFFFFFF, sizeDp);
        int padding = (dp(sizeDp) - dp(iconDp)) / 2;
        tile.setPadding(padding, padding, padding, padding);
        tile.setBackground(gradient(tone, dp(radiusDp)));
        return tile;
    }

    LinearLayout row() {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    LinearLayout column() {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    LinearLayout card(int radiusDp, int padH, int padV) {
        LinearLayout card = column();
        card.setPadding(dp(padH), dp(padV), dp(padH), dp(padV));
        card.setBackground(glass(radiusDp));
        return card;
    }

    GradientDrawable glass(int radiusDp) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0x17FFFFFF, 0x07FFFFFF});
        drawable.setCornerRadius(dp(radiusDp));
        drawable.setStroke(dp(1), 0x1AFFFFFF);
        return drawable;
    }

    GradientDrawable pill(int fill, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(999));
        if (stroke != 0) {
            drawable.setStroke(dp(1), stroke);
        }
        return drawable;
    }

    GradientDrawable rounded(int fill, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    static GradientDrawable gradient(int[] colors, float radiusPx) {
        GradientDrawable drawable = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        drawable.setCornerRadius(radiusPx);
        return drawable;
    }

    static GradientDrawable oval(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    static Drawable ripple(Drawable content) {
        return new RippleDrawable(ColorStateList.valueOf(0x30FFFFFF), content, null);
    }

    LinearLayout gradientButton(int iconRes, String label) {
        LinearLayout button = row();
        button.setPadding(dp(12), dp(8), dp(15), dp(8));
        button.setBackground(ripple(gradient(BRAND, dp(999))));
        button.addView(icon(iconRes, 0xFF1A1206, 16));
        TextView text = text(label, 13, 0xFF1A1206, 800);
        LinearLayout.LayoutParams params = lp(-2, -2);
        params.leftMargin = dp(5);
        button.addView(text, params);
        pressable(button, 0.95f);
        return button;
    }

    void pressable(View view, float scale) {
        StateListAnimator animator = new StateListAnimator();
        animator.addState(new int[]{android.R.attr.state_pressed}, scaleTo(view, scale, 110));
        animator.addState(new int[0], scaleTo(view, 1f, 240));
        view.setStateListAnimator(animator);
    }

    private static AnimatorSet scaleTo(View view, float scale, long duration) {
        AnimatorSet set = new AnimatorSet();
        set.play(ObjectAnimator.ofPropertyValuesHolder(view,
                PropertyValuesHolder.ofFloat(View.SCALE_X, scale),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, scale)).setDuration(duration));
        return set;
    }

    void shake(View view) {
        ObjectAnimator.ofFloat(view, View.TRANSLATION_X, 0, -dp(10), dp(10), -dp(7), dp(7), -dp(3), 0)
                .setDuration(420).start();
    }

    static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    LinearLayout.LayoutParams lp(int width, int height, int topMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, height);
        params.topMargin = dp(topMarginDp);
        return params;
    }

    static LinearLayout.LayoutParams weight(float weight) {
        return new LinearLayout.LayoutParams(0, -2, weight);
    }

    LinearLayout.LayoutParams weight(float weight, int leftMarginDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        params.leftMargin = dp(leftMarginDp);
        return params;
    }

    static String clock(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long hours = seconds / 3600;
        long minutes = (seconds % 3600) / 60;
        long secs = seconds % 60;
        return hours > 0 ? String.format(Locale.US, "%d:%02d:%02d", hours, minutes, secs)
                : String.format(Locale.US, "%02d:%02d", minutes, secs);
    }

    static String duration(long millis) {
        long minutes = Math.max(0, millis / 60000);
        if (minutes < 1) {
            return Math.max(0, millis / 1000) + "s";
        }
        return minutes < 60 ? minutes + "m" : (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    static String bytes(long value) {
        if (value < 1024) {
            return value + " B";
        }
        String[] units = {"KB", "MB", "GB", "TB"};
        double size = value;
        int unit = -1;
        while (size >= 1024 && unit < units.length - 1) {
            size /= 1024;
            unit++;
        }
        return String.format(Locale.US, size >= 100 ? "%.0f %s" : "%.1f %s", size, units[unit]);
    }

    static String ago(long timestamp) {
        long elapsed = System.currentTimeMillis() - timestamp;
        if (elapsed < 60_000) {
            return "just now";
        }
        return duration(elapsed) + " ago";
    }
}

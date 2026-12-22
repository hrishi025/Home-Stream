package com.homestream;

import android.content.Context;
import android.graphics.Typeface;
import android.util.SparseArray;

final class Fonts {
    private static final SparseArray<Typeface> CACHE = new SparseArray<>();

    private Fonts() {
    }

    static synchronized Typeface get(Context context, int weight) {
        Typeface typeface = CACHE.get(weight);
        if (typeface != null) {
            return typeface;
        }
        try {
            typeface = new Typeface.Builder(context.getAssets(), "fonts/Manrope.ttf")
                    .setFontVariationSettings("'wght' " + weight)
                    .build();
        } catch (RuntimeException ignored) {
            typeface = null;
        }
        if (typeface == null) {
            typeface = Typeface.create("sans-serif", weight >= 600 ? Typeface.BOLD : Typeface.NORMAL);
        }
        CACHE.put(weight, typeface);
        return typeface;
    }
}

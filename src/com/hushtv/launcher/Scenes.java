package com.hushtv.launcher;

import android.content.Context;

import java.io.IOException;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Living scenes: built-in wallpapers drawn four times, for dawn, day, dusk and night. */
final class Scenes {
    private Scenes() {
    }

    static final List<String> LIVING = Arrays.asList("blue_hour_living", "alpine_lake", "lighthouse_coast", "tropical_bay",
            "winter_village", "autumn_valley", "misty_forest");
    static final String DEFAULT = "asset:alpine_lake@";

    private static Set<String> assets;

    /** True for a saved value naming a living scene, such as "asset:alpine_lake@". */
    static boolean isLiving(String value) {
        return value != null && value.startsWith("asset:") && value.endsWith("@");
    }

    /** The part of the day by the TV's clock: dawn 6-9, day 9-17, dusk 17-20, night 20-6. */
    static String partNow() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 6 && h < 9) return "dawn";
        if (h >= 9 && h < 17) return "day";
        if (h >= 17 && h < 20) return "dusk";
        return "night";
    }

    /** The living scene's picture for this moment, e.g. "asset:alpine_lake@night.jpg". */
    static String now(String living) {
        return living + partNow() + ".jpg";
    }

    /** The living scene's dusk picture, used as its thumbnail. */
    static String thumb(String living) {
        return living + "dusk.jpg";
    }

    /** Pretty name of a living scene value: "asset:alpine_lake@" gives "Alpine lake". */
    static String name(String living) {
        String base = living.substring(6, living.length() - 1).replace("_living", "").replace('_', ' ');
        return Character.toUpperCase(base.charAt(0)) + base.substring(1);
    }

    static synchronized boolean hasAsset(Context ctx, String file) {
        if (assets == null) {
            assets = new HashSet<>();
            try {
                String[] list = ctx.getAssets().list("wallpapers");
                if (list != null) assets.addAll(Arrays.asList(list));
            } catch (IOException ignored) {
            }
        }
        return assets.contains(file);
    }

    /**
     * A saved wallpaper value made safe to show: a built-in picture that no longer exists
     * (aurora, carbon, ember, mist...) becomes the default living scene.
     */
    static String valid(Context ctx, String value) {
        if (value == null || !value.startsWith("asset:")) return value;
        String file = value.substring(6);
        if (isLiving(value)) return LIVING.contains(file.substring(0, file.length() - 1)) ? value : DEFAULT;
        return hasAsset(ctx, file) ? value : DEFAULT;
    }

    /** The picture to show now for a saved value: living scenes follow the clock. */
    static String resolve(Context ctx, String value) {
        value = valid(ctx, value);
        return isLiving(value) ? now(value) : value;
    }
}

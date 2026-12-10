package com.hushtv.launcher;

import android.content.Context;
import android.content.SharedPreferences;

/** Every user-adjustable option. Each one is a short list of named choices stored as an index. */
final class Prefs {

    static final class Setting {
        final String key, group, title;
        final String[] options;
        final int def;

        Setting(String group, String key, String title, int def, String... options) {
            this.group = group;
            this.key = key;
            this.title = title;
            this.def = def;
            this.options = options;
        }
    }

    /** The sub-page under Wallpaper → More. */
    static final String MORE_WALLPAPER = "More wallpaper settings";

    /** The page for the selected tile, its sub-page under More, and the page of easier-to-see options. */
    static final String SELECTED = "Selected app";
    static final String MORE_SELECTED = "More selected app settings";
    static final String EASIER = "Easier to see";
    /** The page for the clock, the corner buttons and the weather (one page since 1.46). */
    static final String CLOCK = "Clock and weather";
    /** The Highlight row: Glow, Colour glow and Shine in one. */
    static final String HIGHLIGHT = "highlight";
    /** Glow, Colour glow and Shine for Highlight Off, Soft and Strong. */
    private static final int[][] HIGHLIGHTS = {{0, 0, 0}, {1, 1, 1}, {2, 2, 2}};

    /** Every setting on the Wallpaper pages, cleared by "Reset wallpaper settings". */
    private static final String[] WALLPAPER_KEYS = {"wp_auto", "sky", "wp_bright", "wp_blur", "online",
            "wp_rotate", "stars", "wp_dim", "night_dim"};

    static final Setting[] ALL = {
            new Setting("Tiles", "tile_size", "Tile size", 1, "Small", "Medium", "Large", "Extra large"),
            new Setting("Tiles", "row_pos", "Row position", 2, "Upper", "Middle", "Lower", "Bottom"),
            new Setting("Tiles", "spacing", "Tile spacing", 1, "Tight", "Normal", "Wide"),
            new Setting("Tiles", "corners", "Corners", 1, "Square", "Soft", "Round"),
            new Setting("Tiles", "finish", "Tile look", 1, "Flat", "Glass", "Deep"),
            new Setting("Tiles", "bright_tiles", "Bright tiles", 1, "Leave", "Soften", "Dark"),
            new Setting("Tiles", "labels", "App names", 0, "Off", "Selected tile only", "Always"),
            new Setting("Tiles", "ambient", "Hide tiles when idle", 0, "Off", "After 1 minute", "After 5 minutes"),
            new Setting(SELECTED, "focus", "Selected tile effect", 0, "Outline and zoom", "Zoom only", "Outline only"),
            new Setting(SELECTED, "zoom", "Zoom amount", 1, "Subtle", "Normal", "Strong"),
            new Setting(SELECTED, "accent", "Outline colour", 0, "White", "Green", "Blue", "Amber", "Red", "Purple", "Match wallpaper"),
            // Not saved itself: sets Glow, Colour glow and Shine together (see setHighlight).
            new Setting(SELECTED, HIGHLIGHT, "Highlight", 1, "Off", "Soft", "Strong"),
            new Setting(SELECTED, "dim", "Dim other tiles", 1, "Off", "Light", "Strong"),
            new Setting(SELECTED, "anim", "Animation speed", 1, "Instant", "Fast", "Smooth"),
            new Setting(MORE_SELECTED, "glow", "Glow", 1, "Off", "Soft", "Strong"),
            new Setting(MORE_SELECTED, "colour_glow", "Colour glow", 1, "Off", "Subtle", "Soft", "Strong"),
            new Setting(MORE_SELECTED, "shine", "Shine", 1, "Off", "Subtle", "Soft", "Strong"),
            new Setting(CLOCK, "clock", "Clock shows", 2, "Off", "Time", "Time and date"),
            new Setting(CLOCK, "clock_size", "Clock size", 1, "Small", "Normal", "Large"),
            new Setting(CLOCK, "clock_fmt", "Time format", 0, "24-hour", "12-hour"),
            new Setting(CLOCK, "status", "Corner buttons", 0, "On", "Off"),
            new Setting(CLOCK, "clock_pos", "Clock position", 0, "Top right", "Top left"),
            new Setting(CLOCK, "greeting", "Greeting", 0, "Off", "On"),
            new Setting(CLOCK, "weather", "Show weather", 0, "Off", "On"),
            new Setting(CLOCK, "temp_unit", "Temperature unit", 0, "\u00B0C", "\u00B0F"),
            new Setting("Wallpaper", "wp_auto", "Change with the time of day", 0, "Off", "On"),
            new Setting("Wallpaper", "sky", "Sky effects", 2, "Off", "Subtle", "Normal"),
            new Setting("Wallpaper", "wp_bright", "Brightness", 1, "Normal", "Softer", "Dim", "Dark", "Darker at night"),
            new Setting(MORE_WALLPAPER, "wp_blur", "Wallpaper blur", 0, "Off", "Light", "Strong"),
            new Setting(MORE_WALLPAPER, "online", "Online wallpapers", 1, "Off", "On"),
            // Shown in the wallpaper gallery once there is at least one picture of your own.
            new Setting("", "wp_rotate", "Change your pictures", 0, "Off", "Every 30 minutes", "Every hour", "Every day"),
            // Before 1.41. No longer shown, but still read once to fill in Sky effects and
            // Brightness, and kept so older backups restore with the right types.
            new Setting("", "stars", "Stars on clear nights", 1, "Off", "On"),
            new Setting("", "wp_dim", "Wallpaper dimming", 1, "None", "Light", "Medium", "Heavy"),
            new Setting("", "night_dim", "Darker at night", 0, "Off", "On"),
            // Before 1.44, replaced by Bright tiles; read once to fill it in.
            new Setting("", "dark_tiles", "Dark tile style", 0, "Off", "On"),
            new Setting("", "soften", "Soften bright tiles", 1, "Off", "On"),
            new Setting("Screensaver", "saver_style", "Shows", 0, "Night scenes", "Current wallpaper",
                    "Your pictures", "Clock on black"),
            new Setting("Screensaver", "saver_every", "Change picture", 1, "Every minute", "Every 5 minutes",
                    "Every 15 minutes"),
            new Setting("Screensaver", "saver_clock", "Clock", 2, "Off", "Small", "Large"),
            new Setting("Screensaver", "saver_dim", "Brightness", 1, "Bright", "Dimmed", "Dark"),
            new Setting("All apps", "down_opens", "Down opens all apps", 0, "Off", "On"),
            new Setting("All apps", "columns", "Columns", 1, "5", "6", "7"),
            new Setting("All apps", "drawer_groups", "Group by type", 1, "Off", "On"),
            // Shown on System, below the Updates row.
            new Setting("", "auto_update", "Automatic updates", 2, "Off", "Tell me", "Install"),
            new Setting(EASIER, "text_size", "Text size", 0, "Normal", "Large", "Extra large"),
            new Setting(EASIER, "contrast", "High contrast", 0, "Off", "On"),
            // Shown on System.
            new Setting("", "lite", "Lite mode", 0, "Off", "On"),
    };

    private static final int[] ACCENTS = {0xFFFFFFFF, 0xFF76B900, 0xFF4C8DFF, 0xFFFFB020, 0xFFFF4D4D, 0xFFA070FF};

    private final SharedPreferences sp;

    Prefs(Context ctx) {
        sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE);
        // On a first run on a small TV, start in Lite mode. An existing setup (any saved setting)
        // keeps its effects, so an update never changes how someone's screen looks.
        if (!sp.contains("lite") && sp.getAll().isEmpty()) {
            android.app.ActivityManager am =
                    (android.app.ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null && (am.isLowRamDevice() || am.getMemoryClass() <= 128)) {
                sp.edit().putInt("lite", 1).apply();
            } else {
                sp.edit().putInt("lite", 0).apply();
            }
        }
    }

    /** Lite mode: the moving and costly effects are off, whatever their own settings say. */
    boolean lite() { return get("lite") == 1; }

    /** Animation speed, read as Fast in Lite mode. */
    private int anim() { return lite() ? 1 : get("anim"); }

    int get(Setting s) {
        if ((s.key.equals("wp_bright") || s.key.equals("sky")) && !sp.contains("wp_bright")) migrateWallpaper();
        if (s.key.equals("bright_tiles") && !sp.contains("bright_tiles")) migrateBrightTiles();
        if (s.key.equals(HIGHLIGHT)) {
            int h = highlightMatch();
            return h >= 0 ? h : Math.min(2, stored(find("glow"))); // a mix of its own steps from the nearest
        }
        return stored(s);
    }

    /** The saved choice, or the starting one if none (or a broken one) is saved. */
    private int stored(Setting s) {
        int v;
        try {
            v = sp.getInt(s.key, s.def);
        } catch (ClassCastException e) {
            return s.def; // a value of the wrong type, e.g. from a hand-edited backup
        }
        return v < 0 || v >= s.options.length ? s.def : v;
    }

    private int get(String key) {
        return get(find(key));
    }

    private static Setting find(String key) {
        for (Setting s : ALL) if (s.key.equals(key)) return s;
        throw new IllegalArgumentException(key);
    }

    void step(Setting s, int delta) {
        int n = s.options.length;
        set(s, ((get(s) + delta) % n + n) % n);
    }

    void set(Setting s, int index) {
        if (index < 0 || index >= s.options.length) return;
        if (s.key.equals(HIGHLIGHT)) {
            int[] h = HIGHLIGHTS[index];
            sp.edit().putInt("glow", h[0]).putInt("colour_glow", h[1]).putInt("shine", h[2]).apply();
        } else sp.edit().putInt(s.key, index).apply();
    }

    /** The words for a setting's current choice; Highlight says "Custom" when set under More. */
    String label(Setting s) {
        if (s.key.equals(HIGHLIGHT) && highlightMatch() < 0) return "Custom";
        return s.options[get(s)];
    }

    /** Which Highlight choice Glow, Colour glow and Shine add up to, or -1 for none. */
    private int highlightMatch() {
        int g = stored(find("glow")), c = stored(find("colour_glow")), sh = stored(find("shine"));
        for (int i = 0; i < HIGHLIGHTS.length; i++) {
            if (HIGHLIGHTS[i][0] == g && HIGHLIGHTS[i][1] == c && HIGHLIGHTS[i][2] == sh) return i;
        }
        return -1;
    }

    /**
     * 1.44 made Dark tile style and Soften bright tiles one row. Dark style wins; otherwise the
     * old Soften choice carries over, so nobody's tiles change look. Runs once, also after
     * restoring an older backup.
     */
    private void migrateBrightTiles() {
        int value = stored(find("dark_tiles")) == 1 ? 2 : stored(find("soften")) == 1 ? 1 : 0;
        sp.edit().putInt("bright_tiles", value).apply();
    }

    void set(String key, int index) {
        for (Setting s : ALL) if (s.key.equals(key)) set(s, index);
    }

    /**
     * 1.41 folded nine wallpaper rows into five. Brightness comes from the old dimming and
     * "Darker at night"; stars now follow Sky effects, so someone who had weather effects off
     * but stars on gets Subtle rather than losing the stars. Runs once (also after restoring an
     * older backup), as Brightness is saved straight away.
     */
    private void migrateWallpaper() {
        int dim = stored(find("wp_dim"));
        int bright = stored(find("night_dim")) == 1 && dim == 0 ? 4 : dim;
        SharedPreferences.Editor ed = sp.edit().putInt("wp_bright", bright);
        if (stored(find("sky")) == 0 && stored(find("stars")) == 1) ed.putInt("sky", 1);
        ed.apply();
    }

    /** Puts every wallpaper setting back to how it started. The pictures themselves stay. */
    void resetWallpaper() {
        SharedPreferences.Editor ed = sp.edit();
        for (String key : WALLPAPER_KEYS) ed.remove(key);
        ed.putInt("wp_bright", 1).apply(); // the starting Brightness, so nothing is migrated
    }

    void reset() {
        sp.edit().clear().apply();
    }

    float tileWidthFrac() { return new float[]{0.125f, 0.150f, 0.178f, 0.210f}[get("tile_size")]; }
    float rowTopFrac() { return new float[]{0.42f, 0.56f, 0.70f, 0.78f}[get("row_pos")]; }
    float gapFrac() { return new float[]{0.009f, 0.016f, 0.026f}[get("spacing")]; }
    float cornerFrac() { return new float[]{0f, 0.11f, 0.24f}[get("corners")]; }
    /** 0 = flat artwork, 1 = light glass finish, 2 = stronger. */
    int finish() { return get("finish"); }
    boolean darkTiles() { return get("bright_tiles") == 2; }
    int labelMode() { return get("labels"); }
    /** Dark style softens too, as it did with the starting settings before 1.44. */
    boolean softenBright() { return get("bright_tiles") != 0; }
    boolean outline() { return get("focus") != 1; }
    float zoom() { return get("focus") == 2 ? 1f : new float[]{1.08f, 1.18f, 1.28f}[get("zoom")]; }
    /** A colour taken from the wallpaper on show, for the "Match wallpaper" outline colour. */
    static volatile int wallpaperAccent = 0xFFFFFFFF;

    boolean accentFromWallpaper() { return get("accent") >= ACCENTS.length; }
    int accent() { return highContrast() ? HIGH_CONTRAST_ACCENT : accentFromWallpaper() ? wallpaperAccent : ACCENTS[get("accent")]; }
    /** Yellow used for every outline while High contrast is on. */
    static final int HIGH_CONTRAST_ACCENT = 0xFFFFD400;
    /** How much larger the launcher's words are drawn: Normal, Large, Extra large. */
    float textScale() { return new float[]{1f, 1.25f, 1.5f}[get("text_size")]; }
    boolean highContrast() { return get("contrast") == 1; }
    float clockScale() { return new float[]{0.80f, 1f, 1.28f}[get("clock_size")]; }
    boolean greeting() { return get("greeting") == 1; }
    boolean weather() { return get("weather") == 1; }
    boolean fahrenheit() { return get("temp_unit") == 1; }
    /** How long the home screen sits untouched before the tiles fade away; 0 = never. */
    long ambientMillis() { return new long[]{0, 60_000L, 300_000L}[get("ambient")]; }
    /** 0 night scenes, 1 the current wallpaper, 2 the owner's pictures, 3 a clock on black. */
    int saverStyle() { return get("saver_style"); }
    long saverMillis() { return new long[]{60_000L, 300_000L, 900_000L}[get("saver_every")]; }
    float saverClockScale() { return new float[]{0f, 0.6f, 1f}[get("saver_clock")]; }
    int saverShade() { return new int[]{0x00, 0x40, 0x80}[get("saver_dim")]; }
    /** Opacity of the light behind the row at its centre, out of 255; 0 = off. */
    int colourGlow() { return lite() ? 0 : new int[]{0, 0x26, 0x44, 0x78}[get("colour_glow")]; }
    /** How bright the band of light that crosses a newly selected tile is, out of 255; 0 = off. */
    int shine() { return lite() ? 0 : new int[]{0, 0x16, 0x30, 0x52}[get("shine")]; }
    boolean onlineWallpapers() { return get("online") == 1; }
    boolean wallpaperAuto() { return get("wp_auto") == 1; }
    /** Stars on clear nights follow Sky effects: shown whenever it is not Off. */
    boolean stars() { return !lite() && get("sky") != 0; }
    boolean autoUpdate() { return get("auto_update") != 0; }
    /** New versions are downloaded and handed to Android's installer without being asked for. */
    boolean autoInstall() { return get("auto_update") == 2; }

    float skyStrength() { return lite() ? 0f : new float[]{0f, 0.55f, 1f}[get("sky")]; }
    /** Brightness is "Darker at night": no dimming by day, Medium at night. */
    boolean nightDim() { return get("wp_bright") == 4; }
    int animMillis() { return new int[]{0, 170, 280}[anim()]; }
    /** Stiffness of the row's scrolling spring; higher settles faster. 0 = jump instantly. */
    float scrollStiffness() { return new float[]{0f, 17f, 11f}[anim()]; }
    /** While Left or Right is held, the shortest time between steps along the row. */
    long holdStepMillis() { return new long[]{70L, 105L, 135L}[anim()]; }
    /** 0 = no glow, otherwise its opacity out of 255. */
    int glowAlpha() { return lite() ? 0 : new int[]{0, 0x70, 0xC8}[get("glow")]; }
    float glowSpreadFrac() { return lite() ? 0f : new float[]{0f, 0.20f, 0.30f}[get("glow")]; }
    int dimAlpha() { return new int[]{0, 0x40, 0x80}[get("dim")]; }
    int clockMode() { return get("clock"); }
    boolean clock12h() { return get("clock_fmt") == 1; }
    boolean statusIcons() { return get("status") == 0; }
    boolean clockLeft() { return get("clock_pos") == 1; }
    /** The wallpaper's dimming by day, out of 255: Normal, Softer, Dim, Dark, Darker at night. */
    int wallpaperDimAlpha() { return new int[]{0, 0x40, 0x80, 0xB3, 0}[get("wp_bright")]; }
    /** The dimming for "Darker at night" after dark (the same as Dim). */
    static final int NIGHT_DIM_ALPHA = 0x80;
    /** The smallest size the wallpaper is shrunk to when blurring it, as a divisor; 0 = no blur. */
    int wallpaperBlur() { return lite() ? 0 : new int[]{0, 8, 32}[get("wp_blur")]; }
    long rotateMillis() { return lite() ? 0 : new long[]{0, 30 * 60000L, 60 * 60000L, 24 * 60 * 60000L}[get("wp_rotate")]; }
    boolean downOpensDrawer() { return get("down_opens") == 1; }
    int columns() { return 5 + get("columns"); }
    boolean drawerGroups() { return get("drawer_groups") == 1; }
}

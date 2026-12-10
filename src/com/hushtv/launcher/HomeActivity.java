package com.hushtv.launcher;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Choreographer;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The home screen: a static wallpaper, a clock, and one row of app tiles.
 * Up reaches the corner buttons for all apps and settings; Menu also opens all apps.
 * Hold OK on a tile for its options.
 */
public final class HomeActivity extends Activity {

    private static final int NONE = 0, DRAWER = 1, SETTINGS = 2;

    private Apps apps;
    private Prefs prefs;
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private List<Apps.App> all = new ArrayList<>();
    private boolean appsDirty = true, resumed;
    private volatile int loadGeneration;
    private int screenW, screenH, overlay = NONE;

    private ImageView wallpaperView, wallpaperBack;
    private LinearLayout cornerLabels;
    private LinearLayout iconCol;
    private LinearLayout clockBox, topBar, iconBox;
    private IconView vpnIcon, netIcon, appsIcon, gearIcon;
    private ConnectivityManager connectivity;
    private String vpnLogoFor;
    private TextView clockView, dateView, greetView, weatherText, weatherWords, weatherRange;
    private LinearLayout cornerBox, weatherRow;
    private WeatherView weatherIcon;
    private Weather weather;
    private boolean weatherBusy;
    /** True while the tiles are faded away because nobody has touched the remote. */
    private boolean ambient;
    private boolean nightNow;
    private final Runnable goAmbient = this::enterAmbient;
    private RowScroll rowScroll;
    private LinearLayout row;
    private FrameLayout drawer, settings;
    private GridLayout drawerGrid;
    private ScrollView drawerScroll;
    private LinearLayout settingsList;
    private TextView settingsTitle, settingsHint;
    /** The settings category being shown, or null for the category list. */
    private String settingsPage;
    /** The setting whose list of choices is being shown, or null. */
    private Prefs.Setting settingsOption;
    /** True while the settings panel is showing the list of apps to open at start-up. */
    private boolean settingsBootPick;
    /** 1 = choosing the kids' apps, 2 = the hidden apps list; 0 = neither. */
    private int settingsAppPick;
    /** Settings were opened with the kids mode PIN; forgotten once they close. */
    private boolean kidsUnlocked;
    private int pinTries;
    private long pinLockedUntil;
    /** Shown in place of the row in kids mode when no apps are chosen yet. */
    private TextView kidsEmpty;
    /** Set after the first press on "Restore settings"; the second press does it. */
    private boolean restoreArmed;
    /** Likewise for "Reset launcher settings". */
    private boolean resetArmed;
    /** Whether this is the launcher's first appearance since the TV started. */
    private boolean bootPending;
    /**
     * Which picture browser the panel is showing: 0 none, 1 wallpapers, 2 adding a picture from
     * the device, 3 icon packs, 4 one tile's picture.
     */
    private int settingsGallery;
    /** The online source being shown (gallery 6): "c:<Commons category>" or "n:<NASA search>". */
    private String onlineSource;
    private int onlineGeneration;
    private boolean onlineDownloading;
    private Apps.App galleryApp;
    private String packBefore;
    private volatile int packGeneration;
    private String wallpaperBefore;
    private volatile int wallpaperGeneration;
    private final ExecutorService thumbs = Executors.newSingleThreadExecutor();
    /** Where Back from settings returns to: the home row or the drawer. */
    private int settingsFrom = NONE;
    private FrameLayout menuLayer;
    private LinearLayout menuList;
    private TextView menuTitle, moveHint, noticeView, drawerCount;
    private TileView menuTile;
    private StarsView starsView;
    private SkyView skyView;
    private GlowView glowView;
    private android.animation.ValueAnimator glowFollow;
    /** The scene on show while the wallpaper follows the time of day. */
    private String autoScene;
    /** How long the next wallpaper change fades for. */
    private int wallpaperFadeMs = 420;
    private final Runnable hideNotice = () -> noticeView.animate().alpha(0f)
            .translationY(-screenH * 0.012f).setDuration(260)
            .withEndAction(() -> noticeView.setVisibility(View.GONE)).start();
    private boolean menuOpen;
    private Apps.App menuApp;
    /** Package of the home tile being carried along the row, or null. */
    private String moving;
    private boolean drawerDirty = true;
    private boolean prebuildQueued, warmedUp, warming;
    private float scrollPos, scrollVel, scrollTarget;
    private boolean springRunning;
    private long lastFrameNanos;
    private String lastFocusedPkg;
    /** The home row's order when a tile was picked up, so Back can put it back; null otherwise. */
    private List<String> moveBefore;
    /** The All apps tile that was selected when settings opened over it, to return to. */
    private String drawerReturnPkg;
    /** The question (text box or OK/Cancel) on screen, or null: closed when Home is pressed. */
    private android.app.Dialog askDialog;
    /** When this screen last came into view, to tell a Home press here from one inside an app. */
    private long startedAt;
    /** The wallpaper's own colour at the last wallpaper change; 0 before the first. */
    private int lastWallpaperAccent;
    private TextView drawerTitle, drawerHint, drawerPillHush, drawerPillAndroid;

    /**
     * Opens the Get started guide by itself, shortly after the home screen appears, and only if
     * the person is still on the plain home screen by then.
     */
    private final Runnable showGuide = () -> {
        if (isDestroyed() || !resumed || overlay != NONE || menuOpen || moving != null
                || askDialog != null || setupDone()) return;
        showOverlay(SETTINGS);
        settingsPage = "Get started";
        buildSettingsList(null);
    };

    /**
     * Holds the row and lets it be wider than the screen. It has no scrolling of its own:
     * the row is moved by the spring in {@link #glideTo}.
     */
    private static final class RowScroll extends FrameLayout {
        RowScroll(Context c) {
            super(c);
        }

        @Override
        protected void measureChildWithMargins(View child, int parentWidthSpec, int widthUsed,
                                               int parentHeightSpec, int heightUsed) {
            child.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
                    getChildMeasureSpec(parentHeightSpec, 0, child.getLayoutParams().height));
        }
    }

    private final BroadcastReceiver tick = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateClock();
            rotateWallpaperIfDue();
            if (prefs.nightDim() && isNight() != nightNow) applyWallpaper();
            updateStars(); // night may have fallen, or the weather changed
            if (autoScene != null && !Scenes.resolve(HomeActivity.this, currentWallpaper()).equals(autoScene)) {
                wallpaperFadeMs = 2600; // a living scene moves to the next part of the day, slowly
                applyWallpaper();
            }
            refreshWeather();
            if (connectivity != null) updateStatusIcons(); // keeps the Wi-Fi bars current
        }
    };

    /** Whether networkCallback is currently registered, so it is never unregistered twice. */
    private boolean networkRegistered;

    private final ConnectivityManager.NetworkCallback networkCallback = new ConnectivityManager.NetworkCallback() {
        @Override
        public void onAvailable(Network network) {
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                updateStatusIcons();
                // Back online with nothing to show: try now rather than after the retry wait.
                if (!weather.hasReading()) {
                    weather.clearRetryWait();
                    refreshWeather();
                }
            });
        }

        @Override
        public void onLost(Network network) {
            runOnUiThread(HomeActivity.this::updateStatusIcons);
        }

        @Override
        public void onCapabilitiesChanged(Network network, NetworkCapabilities caps) {
            runOnUiThread(HomeActivity.this::updateStatusIcons);
        }
    };

    /** Shows how the Shield is connected, and a key while a VPN is up. */
    private void updateStatusIcons() {
        boolean vpn = false, ethernet = false, wifi = false;
        for (Network n : connectivity.getAllNetworks()) {
            NetworkCapabilities caps = connectivity.getNetworkCapabilities(n);
            if (caps == null) continue;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) vpn = true;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) ethernet = true;
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) wifi = true;
        }
        // The key shows whenever a VPN app is installed: bright while connected, faint while not.
        Intent vpnApp = vpnApp();
        String vpnPkg = vpnApp == null ? null : vpnApp.getPackage();
        if (vpnPkg == null ? vpnLogoFor != null : !vpnPkg.equals(vpnLogoFor)) {
            vpnLogoFor = vpnPkg; // only work the logo out again when the VPN app changes
            vpnIcon.setMask(vpnPkg == null ? null : vpnLogo(vpnPkg));
        }
        vpnIcon.setVisibility(vpn || vpnApp != null ? View.VISIBLE : View.GONE);
        vpnIcon.setDim(!vpn);
        vpnIcon.setFocusable(overlay == NONE && !menuOpen && vpnIcon.getVisibility() == View.VISIBLE);
        netIcon.setType(ethernet ? IconView.ETHERNET : wifi ? IconView.WIFI : IconView.OFFLINE);
        if (wifi && !ethernet) {
            try {
                android.net.wifi.WifiManager wm = (android.net.wifi.WifiManager)
                        getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                int rssi = wm.getConnectionInfo().getRssi();
                netIcon.setBars(android.net.wifi.WifiManager.calculateSignalLevel(rssi, 3) + 1);
            } catch (RuntimeException e) {
                netIcon.setBars(3); // strength unavailable: show the plain connected icon
            }
        }
    }

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            // The system sends a burst of these while it boots. Wait for the burst to end, then
            // swap the tiles in quietly rather than replaying the entrance each time.
            appsDirty = true;
            row.removeCallbacks(quietReload);
            row.postDelayed(quietReload, 1000);
        }
    };

    private final Runnable quietReload = () -> {
        if (resumed && appsDirty && !isDestroyed()) loadApps(false);
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        apps = new Apps(this);
        prefs = new Prefs(this);
        weather = new Weather(this);
        screenW = getResources().getDisplayMetrics().widthPixels;
        screenH = getResources().getDisplayMetrics().heightPixels;
        getWindow().setBackgroundDrawable(null);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        setContentView(buildLayout());
        applyIntentConfig(getIntent());
        applyLayoutSettings();
        applyWallpaper();
        if (!setupDone() && !getSharedPreferences("home", MODE_PRIVATE).getBoolean("setup_shown", false)) {
            getSharedPreferences("home", MODE_PRIVATE).edit().putBoolean("setup_shown", true).apply();
            getWindow().getDecorView().postDelayed(showGuide, 900);
        }
        bootPending = apps.firstRunThisBoot(
                Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1));

        IntentFilter f = new IntentFilter();
        f.addAction(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        unregisterReceiver(packages);
        // Nothing queued may run against a finished screen.
        View decor = getWindow().getDecorView();
        decor.removeCallbacks(updateCheck);
        decor.removeCallbacks(showGuide);
        dismissAsk(); // a question left open would outlive the screen it belongs to
        if (Updater.asking == askingUpdate) Updater.asking = null; // not a newer screen's
        row.removeCallbacks(quietReload);
        row.removeCallbacks(goAmbient);
        row.removeCallbacks(slimDown);
        if (noticeView != null) noticeView.removeCallbacks(hideNotice);
        if (settingsList != null) {
            settingsList.removeCallbacks(previewRunnable);
            settingsList.removeCallbacks(previewPackRunnable);
        }
        background.shutdown();
        thumbs.shutdown();
    }

    /** Runs work on the background thread, unless the screen is already gone. */
    private void runInBackground(Runnable work) {
        submit(background, work);
    }

    /** Runs work on the thumbnail thread, unless the screen is already gone. */
    private void runThumb(Runnable work) {
        submit(thumbs, work);
    }

    private void submit(ExecutorService on, Runnable work) {
        if (isDestroyed() || on.isShutdown()) return;
        try {
            on.execute(work);
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            // shut down between the check and the call
        }
    }

    @Override
    public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        int w = getResources().getDisplayMetrics().widthPixels;
        int h = getResources().getDisplayMetrics().heightPixels;
        if (w == screenW && h == screenH) return;
        // A new display mode or size: everything is laid out in fractions of the screen.
        screenW = w;
        screenH = h;
        applyLayoutSettings();
        applyWallpaper();
        loadApps(false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        getWindow().getDecorView().postDelayed(updateCheck, 5000);
        Updater.failed = () -> row.post(() -> {
            if (isDestroyed()) return;
            notice("The update wasn't installed");
            refreshUpdateRow();
        });
        // Android's question opens with Cancel selected, so OK alone would turn the update down.
        // The hint stays up behind the question until this screen is back in front.
        Updater.asking = askingUpdate;
        // Back here with the hint still up: the question has gone (answered, or left with Home),
        // so the hint must not stay and be followed onto the home row.
        if (noticeSticky && hintWasCovered) {
            Updater.awaitingAnswer = false;
            clearStickyNotice();
        }
        hintWasCovered = false;
        Updater.answered = () -> row.post(this::updateAnswered);
        updateAnswered();
        if (!setupDone() && overlay == NONE && getSharedPreferences("home", MODE_PRIVATE).getBoolean("setup_shown", false)
                && !isHomeScreen()) {
            getWindow().getDecorView().removeCallbacks(showGuide);
            getWindow().getDecorView().postDelayed(showGuide, 700);
        }
        // Back from Android's settings with the guide open: step 1 may be done now, so draw the
        // steps again. The selection stays where it was, except on step 1, which picks the next.
        if (overlay == SETTINGS && "Get started".equals(settingsPage) && settingsOption == null
                && settingsGallery == 0 && !settingsBootPick && settingsAppPick == 0 && askDialog == null) {
            View on = settingsList.getFocusedChild();
            Object tag = on == null ? null : on.getTag();
            buildSettingsList(tag instanceof String && !"setup_home".equals(tag) ? (String) tag : null);
        }
        IntentFilter time = new IntentFilter(Intent.ACTION_TIME_TICK);
        time.addAction(Intent.ACTION_TIME_CHANGED);
        time.addAction(Intent.ACTION_TIMEZONE_CHANGED);
        registerReceiver(tick, time);
        updateClock();
        rotateWallpaperIfDue();
        if (appsDirty) loadApps();
        else playEntrance();
        connectivity = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (!networkRegistered) {
            try {
                connectivity.registerNetworkCallback(new NetworkRequest.Builder()
                        .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build(), networkCallback);
                networkRegistered = true;
            } catch (RuntimeException e) {
                // e.g. too many callbacks for this app; the icons just update less often
            }
        }
        updateStatusIcons();
        leaveAmbient();
        restartAmbientTimer();
        updateStars();
        if (autoScene != null && !Scenes.resolve(this, currentWallpaper()).equals(autoScene)) applyWallpaper();
        refreshWeather();
        if (bootPending) {
            bootPending = false;
            openBootApp();
        }
    }

    /** Opens the app chosen in Settings, System, "Open at start-up", once per start of the TV. */
    private void openBootApp() {
        final String pkg = apps.bootApp();
        if (pkg == null || isDemo() || !apps.kidsAllow(pkg)) return;
        // A short wait lets the home screen appear first, so Back from the app lands somewhere tidy.
        row.postDelayed(() -> {
            if (!resumed || overlay != NONE || menuOpen || isDestroyed()) return;
            Intent i = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (i == null) i = getPackageManager().getLaunchIntentForPackage(pkg);
            if (i != null) startSafely(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }, 2500);
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        updateStars();
        row.removeCallbacks(goAmbient);
        getWindow().getDecorView().removeCallbacks(updateCheck);
        getWindow().getDecorView().removeCallbacks(showGuide);
        Updater.failed = null;
        Updater.answered = null;
        if (noticeSticky) hintWasCovered = true;
        unregisterReceiver(tick);
        if (networkRegistered) {
            networkRegistered = false;
            try {
                connectivity.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
            }
        }
    }

    // ---------------------------------------------------------------- memory

    private static final long PROCESS_STARTED = android.os.SystemClock.elapsedRealtime();

    /**
     * The first time the launcher draws after the TV starts or the app is updated, the Shield's
     * graphics driver has to build its drawing programs from scratch, and it keeps about 50 MB
     * for itself afterwards that it will not give back. A later start reuses the saved programs
     * and never pays that. So once the launcher is out of sight behind another app, and only if
     * it is carrying that extra weight, it ends its own process; the next press of Home starts
     * it fresh and light. At most twice per start of the TV, and never on Fire TV or while the
     * Hush Home button is switched on (on any TV), since the Home redirect lives in this process.
     */
    private boolean started;
    private final Runnable slimDown = () -> {
        if (started || isFireTv() || redirectEnabled() || ClockDream.running || SaverPreview.showing) return;
        if (android.os.SystemClock.elapsedRealtime() - PROCESS_STARTED < 45_000) return;
        if (android.os.Debug.getNativeHeapAllocatedSize() < 60L * 1024 * 1024) return;
        int boot = Settings.Global.getInt(getContentResolver(), Settings.Global.BOOT_COUNT, -1);
        if (!apps.maySlimDown(boot)) return;
        android.os.Process.killProcess(android.os.Process.myPid());
    };

    @Override
    protected void onStart() {
        super.onStart();
        started = true;
        startedAt = android.os.SystemClock.uptimeMillis();
        row.removeCallbacks(slimDown);
    }

    @Override
    protected void onStop() {
        super.onStop();
        started = false;
        row.removeCallbacks(slimDown);
        row.postDelayed(slimDown, 20_000);
    }

    /** When Hush is out of sight and memory is short, lets go of what can be rebuilt later. */
    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_UI_HIDDEN) return;
        boolean drawerInUse = overlay == DRAWER || (overlay == SETTINGS && settingsFrom == DRAWER);
        if (!drawerInUse) {
            drawerGrid.removeAllViews();
            drawerDirty = true;
        }
        THUMBS.evictAll();
    }

    /**
     * Pressing Home closes any panel, menu or question. Pressed on the plain home screen it also
     * returns to the first tile; pressed inside another app, or with something open here, the
     * row keeps its place.
     */
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // Android 9 and older pause this screen just before handing over the Home press, so
        // "resumed" alone would miss it there: having been in view for a while counts as well.
        boolean inFront = resumed || (started && android.os.SystemClock.uptimeMillis() - startedAt > 1000);
        boolean plainHome = inFront && overlay == NONE && !menuOpen && moving == null && askDialog == null;
        dismissAsk();
        closeMenu(false);
        if (moving != null) endMove();
        showOverlay(NONE);
        if (plainHome) lastFocusedPkg = null;
        focusRow();
        if (applyIntentConfig(intent)) {
            applyLayoutSettings();
            applyWallpaper();
            loadApps();
        }
    }

    /**
     * Lets the owner configure the launcher from a computer, e.g.
     * {@code adb shell am start -n com.hushtv.launcher/.HomeActivity --es wallpaper file:/path --es icon_pack dir:Name}.
     */
    private boolean applyIntentConfig(Intent intent) {
        if (!testHooksAllowed()) return false;
        boolean changed = false;
        String wallpaper = intent.getStringExtra("wallpaper");
        if (wallpaper != null) {
            apps.setWallpaper(wallpaper);
            changed = true;
        }
        // For testing from a computer, where a held OK press can't be sent: --es open_menu <package>
        final String menuFor = intent.getStringExtra("open_menu");
        if (menuFor != null) {
            row.post(() -> {
                for (Apps.App app : apps.homeApps(all)) {
                    if (app.pkg.equals(menuFor)) {
                        lastFocusedPkg = app.pkg;
                        showHomeTileMenu(app);
                    }
                }
            });
        }
        // Likewise for the tile picture chooser: --es open_tile_picker <package>
        final String pickerFor = intent.getStringExtra("open_tile_picker");
        if (pickerFor != null) {
            row.post(() -> {
                for (Apps.App app : apps.homeApps(all)) {
                    if (app.pkg.equals(pickerFor)) showTileImagePicker(app);
                }
            });
        }
        // For tools/backup.sh and tools/restore.sh: --ez backup true, --ez restore true
        if (intent.getBooleanExtra("backup", false)) {
            intent.removeExtra("backup");
            try {
                Backup.save(this);
            } catch (IOException e) {
                notice("Couldn't save the backup");
            }
        }
        if (intent.getBooleanExtra("restore", false)) {
            intent.removeExtra("restore");
            try {
                Backup.restore(this);
                changed = true;
            } catch (IOException e) {
                notice("Couldn't read the backup");
            }
        }
        // For testing a held button from a computer, which adb cannot do: --es hold "R3000,L3000"
        // holds Right for three seconds, then Left, sending the same repeats a remote would.
        final String page = intent.getStringExtra("open_settings");
        if (page != null) {
            intent.removeExtra("open_settings");
            getWindow().getDecorView().postDelayed(() -> {
                if (isDestroyed()) return;
                showOverlay(SETTINGS);
                settingsPage = page.isEmpty() ? null : page;
                buildSettingsList(null);
            }, 600);
        }
        final String hold = intent.getStringExtra("hold");
        if (hold != null) {
            intent.removeExtra("hold");
            row.postDelayed(() -> playHold(hold.split(","), 0), 600);
        }
        // Sets the weather town without the on-screen keyboard: --es weather_place "London"
        String town = intent.getStringExtra("weather_place");
        if (town != null) {
            intent.removeExtra("weather_place");
            setWeatherPlace(town);
        }
        String sky = intent.getStringExtra("sky");
        if (sky != null) {
            intent.removeExtra("sky");
            final int k = sky.equals("rain") ? Weather.RAIN : sky.equals("snow") ? Weather.SNOW : sky.equals("storm") ? Weather.STORM
                    : sky.equals("fog") ? Weather.FOG : sky.equals("cloud") ? Weather.CLOUD : Weather.CLEAR;
            row.post(() -> {
                skyView.set(k, prefs.skyStrength(), 1f);
                skyView.setRunning(true);
            });
        }
        String pack = intent.getStringExtra("icon_pack");
        if (pack != null) {
            apps.setIconPack(pack.equals("none") ? null : pack);
            changed = true;
        }
        return changed;
    }

    // ---------------------------------------------------------------- layout

    private View buildLayout() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        root.setClipChildren(false); // lets a tile's glow spill past the row's bounds

        // Two layers, so a new wallpaper can fade in over the one it replaces.
        wallpaperBack = new ImageView(this);
        wallpaperBack.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(wallpaperBack, match());
        wallpaperView = new ImageView(this);
        wallpaperView.setScaleType(ImageView.ScaleType.FIT_XY);
        root.addView(wallpaperView, match());
        starsView = new StarsView(this, screenW, screenH);
        starsView.setVisibility(View.GONE);
        root.addView(starsView, match());
        skyView = new SkyView(this, screenW, screenH);
        skyView.setVisibility(View.GONE);
        root.addView(skyView, match());
        glowView = new GlowView(this, screenW, screenH);
        glowView.setAlpha(0f);
        root.addView(glowView, match());

        clockBox = new LinearLayout(this);
        clockBox.setOrientation(LinearLayout.VERTICAL);
        clockView = text(screenH * 0.068f, 0xFAFFFFFF, "sans-serif-light");
        dateView = text(screenH * 0.018f, 0xBFFFFFFF, "sans-serif-medium");
        dateView.setLetterSpacing(0.14f);
        dateView.setPadding(0, (int) (screenH * 0.006f), 0, 0);
        // A soft shadow keeps the clock readable over a bright part of a wallpaper.
        clockView.setShadowLayer(screenH * 0.014f, 0f, screenH * 0.002f, 0x99000000);
        dateView.setShadowLayer(screenH * 0.008f, 0f, screenH * 0.001f, 0xB3000000);
        clockBox.addView(clockView);
        clockBox.addView(dateView);

        // Corner buttons: VPN, network, all apps, and settings. Each one opens the thing it shows.
        int icon = (int) (screenH * 0.046f);
        vpnIcon = new IconView(this, IconView.VPN, icon);
        netIcon = new IconView(this, IconView.OFFLINE, icon);
        vpnIcon.setClickable(true);
        vpnIcon.setContentDescription("VPN");
        vpnIcon.setOnClickListener(v -> openVpn());
        netIcon.setClickable(true);
        netIcon.setContentDescription("Network");
        netIcon.setOnClickListener(v -> openNetworkSettings());
        appsIcon = new IconView(this, IconView.APPS, icon);
        appsIcon.setFocusable(true);
        appsIcon.setClickable(true);
        appsIcon.setContentDescription("All apps");
        appsIcon.setOnClickListener(v -> showOverlay(DRAWER));
        gearIcon = new IconView(this, IconView.GEAR, icon);
        gearIcon.setFocusable(true);
        gearIcon.setClickable(true);
        gearIcon.setContentDescription("Launcher settings");
        gearIcon.setOnClickListener(v -> showOverlay(SETTINGS));
        iconBox = new LinearLayout(this);
        iconBox.setOrientation(LinearLayout.HORIZONTAL);
        iconBox.setGravity(Gravity.CENTER_VERTICAL);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(screenH);
        pillBg.setColor(0x660B0D12); // dark glass with a fine light edge: reads on any wallpaper
        pillBg.setStroke(Math.max(1, (int) (screenH * 0.0014f)), 0x33FFFFFF);
        iconBox.setBackground(pillBg);
        int pillPad = (int) (screenH * 0.008f);
        iconBox.setPadding(pillPad * 2, pillPad, pillPad, pillPad);
        // While the tray has focus, each corner button's name shows under it: the selected one
        // bright, the others dimmed. Otherwise no names, to keep the home screen calm.
        cornerLabels = new LinearLayout(this);
        cornerLabels.setOrientation(LinearLayout.HORIZONTAL);
        cornerLabels.setPadding(pillPad * 2 - (int) (screenH * 0.0f), (int) (screenH * 0.008f), pillPad, 0);
        cornerLabels.setClipChildren(false);
        cornerLabels.setAlpha(0f);
        final String[] cornerNames = {"VPN", "Network", "All apps", "Settings"};
        final View[] corner = {vpnIcon, netIcon, appsIcon, gearIcon};
        final int gap = (int) (screenW * 0.006f), spill = (int) (icon * 0.45f);
        for (int i = 0; i < corner.length; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(icon, icon);
            lp.rightMargin = gap;
            iconBox.addView(corner[i], lp);
            TextView label = text(screenH * 0.020f, 0xB3FFFFFF, "sans-serif-medium");
            label.setText(cornerNames[i]);
            label.setGravity(Gravity.CENTER_HORIZONTAL);
            label.setSingleLine(true);
            label.setShadowLayer(screenH * 0.008f, 0f, screenH * 0.001f, 0xB3000000);
            // Wider than the button and overlapping its neighbours' space, so longer names fit.
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(icon + gap + 2 * spill,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            llp.leftMargin = -spill;
            llp.rightMargin = -spill;
            cornerLabels.addView(label, llp);
            corner[i].setOnFocusChangeListener((v, has) -> {
                v.invalidate();
                // Losing focus to a neighbour is followed at once by that neighbour gaining it.
                iconBox.post(this::updateCornerLabels);
            });
        }
        iconCol = new LinearLayout(this);
        iconCol.setOrientation(LinearLayout.VERTICAL);
        iconCol.setGravity(Gravity.CENTER_HORIZONTAL);
        iconCol.addView(iconBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        iconCol.addView(cornerLabels, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams iconsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        iconsLp.rightMargin = (int) (screenW * 0.014f);
        iconsLp.topMargin = (int) (screenH * 0.006f); // lines the tray up with the clock's digits
        topBar.addView(iconCol, iconsLp);
        topBar.addView(clockBox);
        greetView = text(screenH * 0.036f, 0xE6FFFFFF, "sans-serif-light");
        greetView.setShadowLayer(screenH * 0.012f, 0f, screenH * 0.002f, 0x99000000);
        // Under the greeting, built like the clock: a weather picture and the temperature in large
        // light type, with the conditions and the town and day's range in two small lines beside them.
        weatherIcon = new WeatherView(this, (int) (screenH * 0.058f));
        weatherText = text(screenH * 0.058f, 0xFAFFFFFF, "sans-serif-light");
        weatherText.setShadowLayer(screenH * 0.014f, 0f, screenH * 0.002f, 0x99000000);
        weatherText.setPadding((int) (screenW * 0.007f), 0, (int) (screenW * 0.010f), 0);
        weatherWords = text(screenH * 0.024f, 0xF0FFFFFF, "sans-serif");
        weatherWords.setShadowLayer(screenH * 0.010f, 0f, screenH * 0.002f, 0x99000000);
        weatherRange = text(screenH * 0.021f, 0xD0FFFFFF, "sans-serif-medium");
        weatherRange.setLetterSpacing(0.08f);
        weatherRange.setShadowLayer(screenH * 0.008f, 0f, screenH * 0.001f, 0xB3000000);
        weatherRange.setPadding(0, (int) (screenH * 0.005f), 0, 0);
        LinearLayout weatherLines = new LinearLayout(this);
        weatherLines.setOrientation(LinearLayout.VERTICAL);
        weatherLines.addView(weatherWords);
        weatherLines.addView(weatherRange);
        weatherRow = new LinearLayout(this);
        weatherRow.setOrientation(LinearLayout.HORIZONTAL);
        weatherRow.setGravity(Gravity.CENTER_VERTICAL);
        weatherRow.addView(weatherIcon);
        weatherRow.addView(weatherText);
        weatherRow.addView(weatherLines);
        weatherRow.setPadding(0, (int) (screenH * 0.012f), 0, 0);
        cornerBox = new LinearLayout(this);
        cornerBox.setOrientation(LinearLayout.VERTICAL);
        cornerBox.addView(greetView);
        cornerBox.addView(weatherRow);
        root.addView(cornerBox, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(topBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        rowScroll = new RowScroll(this);
        rowScroll.setClipChildren(false);
        rowScroll.setClipToPadding(false);
        rowScroll.setFocusable(false);
        rowScroll.addView(row);
        root.addView(rowScroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));
        kidsEmpty = text(screenH * 0.030f, 0xE6FFFFFF, "sans-serif-light");
        kidsEmpty.setText("Ask a grown-up to choose apps in Settings \u2192 Kids mode");
        kidsEmpty.setShadowLayer(screenH * 0.01f, 0, 0, 0xCC000000);
        kidsEmpty.setVisibility(View.GONE);
        root.addView(kidsEmpty, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL));

        root.addView(buildDrawer(), match());
        root.addView(buildSettings(), match());
        root.addView(buildMenu(), match());

        moveHint = text(screenH * 0.024f, 0xE6FFFFFF, "sans-serif-medium");
        moveHint.setText("Left or right to move.  OK to keep.  Back to undo.");
        GradientDrawable hintBg = new GradientDrawable();
        hintBg.setCornerRadius(screenH);
        hintBg.setColor(0xCC12151A);
        moveHint.setBackground(hintBg);
        moveHint.setPadding((int) (screenW * 0.016f), (int) (screenH * 0.012f), (int) (screenW * 0.016f), (int) (screenH * 0.012f));
        moveHint.setVisibility(View.GONE);
        FrameLayout.LayoutParams hintLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hintLp.topMargin = (int) (screenH * 0.055f);
        root.addView(moveHint, hintLp);

        // Short messages ("Settings backed up") appear here, in the launcher's own style.
        noticeView = text(screenH * 0.025f, 0xF2FFFFFF, "sans-serif-medium");
        noticeView.setBackground(cardBackground(screenH));
        noticeView.setPadding((int) (screenW * 0.020f), (int) (screenH * 0.015f), (int) (screenW * 0.020f), (int) (screenH * 0.015f));
        noticeView.setMaxWidth((int) (screenW * 0.5f));
        noticeView.setGravity(Gravity.CENTER);
        noticeView.setVisibility(View.GONE);
        noticeView.setElevation(screenH * 0.02f);
        FrameLayout.LayoutParams noticeLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        noticeLp.topMargin = (int) (screenH * 0.19f);
        root.addView(noticeView, noticeLp);
        return root;
    }

    /** Positions and sizes everything that the settings can change, then rebuilds the row. */
    private void applyLayoutSettings() {
        applyLayoutSettings(false);
    }

    /** Text size for headings and other already-large words: grows less, so they don't overflow. */
    private float bigTextScale() {
        return Math.min(1.25f, prefs.textScale());
    }

    /** Subtitle colour: dimmed normally, full white with High contrast. */
    private int subColour() {
        return prefs.highContrast() ? 0xFFFFFFFF : 0xB3FFFFFF;
    }

    /** Applies Text size and High contrast to the words and panels that stay on screen. */
    private void applyTextStyle() {
        float ts = prefs.textScale(), big = bigTextScale();
        boolean hc = prefs.highContrast();
        if (weatherText != null) {
            weatherText.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.058f * big);
            weatherWords.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.024f * ts);
            weatherRange.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.021f * ts);
            weatherRange.setTextColor(hc ? 0xFFFFFFFF : 0xD0FFFFFF);
            greetView.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.036f * big);
            dateView.setTextColor(hc ? 0xFFFFFFFF : 0xBFFFFFFF);
            for (int i = 0; i < cornerLabels.getChildCount(); i++)
                ((TextView) cornerLabels.getChildAt(i)).setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.020f * ts);
            // The corner buttons grow with Text size too: at Normal they stay as they were.
            int icon = (int) (screenH * 0.046f * Math.min(1.3f, ts));
            if (iconBox.getChildAt(0).getLayoutParams().width != icon) {
                for (int i = 0; i < iconBox.getChildCount(); i++) {
                    IconView button = (IconView) iconBox.getChildAt(i);
                    button.setSize(icon);
                    ViewGroup.LayoutParams lp = button.getLayoutParams();
                    lp.width = icon;
                    lp.height = icon;
                    button.setLayoutParams(lp);
                }
            }
            updateCornerLabels(); // the names' size may have changed, and with it the room they need
        }
        // The All apps screen is built once, so its fixed words are resized here. Its group
        // headings are drawn again with the grid the next time it is shown.
        if (drawerTitle != null) {
            drawerTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.040f * big);
            drawerCount.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.018f * ts);
            drawerCount.setTextColor(hc ? 0xFFFFFFFF : 0xB3FFFFFF);
            drawerHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.020f * ts);
            drawerHint.setTextColor(hc ? 0xFFFFFFFF : 0xB3FFFFFF);
            drawerPillHush.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.022f * ts);
            drawerPillAndroid.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.022f * ts);
        }
        if (noticeView != null) {
            noticeView.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.025f * ts);
            noticeView.setBackground(cardBackground(screenH));
        }
        if (settingsTitle != null) {
            settingsTitle.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.046f * big);
            settingsHint.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.022f * ts);
            settingsHint.setTextColor(subColour());
            settingsPanel.setBackground(settingsBackground());
        }
    }

    /** The settings panel's plate: a dark gradient, or solid black with High contrast. */
    private GradientDrawable settingsBackground() {
        GradientDrawable bg = new GradientDrawable();
        // Solid: bright tiles showed faintly through anything less.
        bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        if (prefs.highContrast()) bg.setColors(new int[]{0xFF000000, 0xFF000000});
        else bg.setColors(new int[]{0xFF151921, 0xFF0A0C10});
        bg.setStroke(Math.max(1, (int) (screenH * 0.0014f)), prefs.highContrast() ? 0x66FFFFFF : 0x1FFFFFFF);
        float r = screenH * 0.03f;
        bg.setCornerRadii(new float[]{r, r, 0, 0, 0, 0, r, r});
        return bg;
    }

    private int rowGeneration;

    /**
     * @param inBackground draw the new tiles off the main thread and swap them in when ready.
     *                     Used while stepping through settings, so each step stays smooth.
     */
    private void applyLayoutSettings(boolean inBackground) {
        int tileW = (int) (screenW * prefs.tileWidthFrac());
        int tileH = tileW * 9 / 16;
        int pad = (int) (screenW * 0.045f);
        int headroom = (int) (tileH * 0.30f); // room for the selected tile to grow without clipping
        row.setPadding(pad, headroom, pad, headroom);
        FrameLayout.LayoutParams rowLp = (FrameLayout.LayoutParams) rowScroll.getLayoutParams();
        int labelH = prefs.labelMode() == 0 ? 0 : (int) (tileH * 0.30f * Math.min(1.3f, prefs.textScale()));
        int lowest = screenH - (int) (screenH * 0.04f) - labelH - (int) (tileH * (1f + (prefs.zoom() - 1f) / 2f));
        rowLp.topMargin = Math.min((int) (screenH * prefs.rowTopFrac()), lowest) - headroom;
        rowScroll.setLayoutParams(rowLp);

        int mode = prefs.clockMode();
        clockBox.setVisibility(mode == 0 ? View.GONE : View.VISIBLE);
        dateView.setVisibility(mode == 2 ? View.VISIBLE : View.GONE);
        boolean left = prefs.clockLeft();
        clockBox.setGravity(left ? Gravity.START : Gravity.END);
        FrameLayout.LayoutParams clockLp = (FrameLayout.LayoutParams) topBar.getLayoutParams();
        clockLp.gravity = Gravity.TOP | (left ? Gravity.START : Gravity.END);
        clockLp.topMargin = (int) (screenH * 0.055f);
        clockLp.leftMargin = pad;
        // While settings are open, a right-hand clock sits just left of the panel instead of under it.
        clockLp.rightMargin = pad + (overlay == SETTINGS ? (int) (screenW * PANEL) : 0);
        topBar.setLayoutParams(clockLp);
        // Large text grows the big clock less, so it still fits beside the weather.
        clockView.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.068f * prefs.clockScale() * bigTextScale());
        dateView.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.018f * Math.min(1.15f, prefs.clockScale()) * prefs.textScale());
        applyTextStyle();
        // The greeting takes the top corner the clock isn't using.
        FrameLayout.LayoutParams greetLp = (FrameLayout.LayoutParams) cornerBox.getLayoutParams();
        greetLp.gravity = Gravity.TOP | (left ? Gravity.END : Gravity.START);
        greetLp.topMargin = (int) (screenH * 0.066f);
        greetLp.leftMargin = pad;
        // With the clock on the left this sits on the right, clear of the settings panel.
        greetLp.rightMargin = pad + (overlay == SETTINGS ? (int) (screenW * PANEL) : 0);
        cornerBox.setLayoutParams(greetLp);
        cornerBox.setGravity(left ? Gravity.END : Gravity.START);
        updateCorner();
        restartAmbientTimer();
        iconCol.setVisibility(prefs.statusIcons() ? View.VISIBLE : View.GONE);
        ThumbView.accent = prefs.accent();
        glowView.setStrength(prefs.colourGlow());
        if (prefs.colourGlow() == 0) glowView.setAlpha(0f);
        updateStars();
        updateClock();
        final int generation = ++rowGeneration;
        if (!inBackground || all.isEmpty()) {
            buildRow();
            return;
        }
        final List<Apps.App> from = all;
        runInBackground(() -> {
            if (generation != rowGeneration) return; // a newer change is already queued
            final List<TileView> tiles = makeRowTiles(from);
            runOnUiThread(() -> {
                if (generation != rowGeneration || isDestroyed()) return;
                // The apps may have been read again while these tiles were being drawn: then
                // they show a list that has been thrown away, so make them from the new one.
                if (from == all) buildRow(tiles);
                else buildRow();
            });
        });
    }

    private View buildDrawer() {
        drawer = new FrameLayout(this);
        // The wallpaper shows through, dimmed: least at the top, most where the grid is densest.
        GradientDrawable scrim = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xB8000000, 0xE0000000, 0xF0000000});
        drawer.setBackground(scrim);
        drawer.setVisibility(View.INVISIBLE);

        LinearLayout column = panelColumn();
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        // Sizes and the dimmer colours here are set again by applyTextStyle, for Text size and
        // High contrast.
        TextView title = text(screenH * 0.040f, 0xFFFFFFFF, "sans-serif-light");
        title.setText("All apps");
        drawerTitle = title;
        header.addView(title);
        drawerCount = text(screenH * 0.018f, 0xB3FFFFFF, "sans-serif-medium");
        drawerCount.setLetterSpacing(0.12f);
        drawerCount.setAllCaps(true);
        drawerCount.setPadding((int) (screenW * 0.014f), (int) (screenH * 0.010f), 0, 0);
        header.addView(drawerCount, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        drawerPillHush = pill("Launcher settings", v -> showOverlay(SETTINGS));
        drawerPillAndroid = pill("Android settings", v -> startSafely(new Intent(Settings.ACTION_SETTINGS)));
        header.addView(drawerPillHush);
        header.addView(drawerPillAndroid);
        column.addView(header);

        TextView hint = text(screenH * 0.020f, 0xB3FFFFFF, "sans-serif");
        hint.setText("Hold OK on an app to add it to the home row, remove it, or change its picture.");
        hint.setPadding(0, (int) (screenH * 0.008f), 0, (int) (screenH * 0.035f));
        drawerHint = hint;
        column.addView(hint);

        drawerGrid = new GridLayout(this);
        drawerGrid.setClipChildren(false);
        drawerGrid.setClipToPadding(false);
        column.addView(drawerGrid);

        drawerScroll = panelScroll(column);
        drawer.addView(drawerScroll, match());
        return drawer;
    }

    /** Width of the settings panel, as a fraction of the screen. */
    private static final float PANEL = 0.36f;

    /** A panel on the right; the home screen stays visible beside it so changes preview live. */
    private ScrollView settingsScroll;

    /** The settings panel's plate; the title stays put on it while the rows scroll. */
    private LinearLayout settingsPanel;

    private View buildSettings() {
        settings = new FrameLayout(this);
        settings.setVisibility(View.GONE);
        int padX = (int) (screenW * 0.020f);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        settingsPanel = panel;
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(padX, (int) (screenH * 0.065f), padX, 0);
        settingsTitle = text(screenH * 0.046f, 0xFFFFFFFF, "sans-serif-light");
        settingsTitle.setPadding((int) (screenW * 0.010f), 0, 0, 0);
        header.addView(settingsTitle);
        settingsHint = text(screenH * 0.024f, subColour(), "sans-serif");
        settingsHint.setPadding((int) (screenW * 0.010f), (int) (screenH * 0.010f), 0, (int) (screenH * 0.020f));
        header.addView(settingsHint);
        panel.addView(header);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        // Room below the last row, so it is fully on screen when selected.
        column.setPadding(padX, (int) (screenH * 0.008f), padX, (int) (screenH * 0.10f));
        settingsList = new LinearLayout(this);
        settingsList.setOrientation(LinearLayout.VERTICAL);
        column.addView(settingsList);
        ScrollView scroll = panelScroll(column);
        settingsScroll = scroll;
        scroll.setClipChildren(true); // rows scroll under the title, not over it
        // A soft fade at the bottom (and top) edge while there is more to scroll to. Scrolling
        // also keeps the selected row this far from the edge.
        scroll.setVerticalFadingEdgeEnabled(true);
        scroll.setFadingEdgeLength((int) (screenH * 0.07f));
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        panel.setBackground(settingsBackground());
        settings.addView(panel, new FrameLayout.LayoutParams((int) (screenW * PANEL),
                ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END));
        return settings;
    }

    private LinearLayout panelColumn() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int padX = (int) (screenW * 0.055f);
        column.setPadding(padX, (int) (screenH * 0.07f), padX, (int) (screenH * 0.08f));
        column.setClipChildren(false);
        column.setClipToPadding(false);
        return column;
    }

    private ScrollView panelScroll(View content) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        sv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        sv.setClipChildren(false);
        sv.setFocusable(false);
        sv.addView(content);
        return sv;
    }

    /** The settings categories: name, one-line summary, and glyph. */
    private static final Object[][] PAGES = {
            {"Tiles", "Size, position, corners, look, icon pack", IconView.TILES},
            {Prefs.SELECTED, "Zoom, outline, highlight, dimming, animation", IconView.SELECTION},
            {Prefs.CLOCK, "Clock, corner buttons, weather town", IconView.CLOCK},
            {"Wallpaper", "Picture, sky effects and brightness", IconView.IMAGE},
            {"Screensaver", "What it shows, clock, timing and preview", IconView.MOON},
            {"All apps", "The full list of your apps", IconView.APPS},
            {"Privacy", "Tracker blocking and ad settings", IconView.VPN},
            {"System", "Updates, start-up app, backup, reset", IconView.GEAR},
    };

    /**
     * Shows one of three levels: the categories, the settings in {@link #settingsPage}, or the
     * choices for {@link #settingsOption}. {@code focusTag} names the row to select afterwards.
     */
    private void buildSettingsList(String focusTag) {
        buildSettingsRows(focusTag);
        updateSelectedPreview();
    }

    /** The tile drawn as selected while the Selected app pages are open, so their changes can be seen. */
    private TileView previewTile;

    /**
     * On the Selected app pages nothing on the home row has the selection, so zoom, outline and
     * glow had nothing to show on. The first tile clear of the panel stands in as selected.
     */
    private void updateSelectedPreview() {
        boolean want = overlay == SETTINGS && settingsPage != null && settingsGallery == 0
                && (settingsPage.equals(Prefs.SELECTED) || settingsPage.equals(Prefs.MORE_SELECTED));
        TileView pick = null;
        if (want) {
            int[] at = new int[2];
            for (int i = 0; i < row.getChildCount(); i++) {
                View child = row.getChildAt(i);
                if (!(child instanceof TileView)) continue;
                child.getLocationOnScreen(at);
                if (at[0] >= 0 && at[0] + child.getWidth() < screenW * (1f - PANEL)) {
                    pick = (TileView) child;
                    break;
                }
            }
        }
        if (previewTile != null && previewTile != pick) previewTile.setHeld(false);
        previewTile = pick;
        if (pick != null) pick.setHeld(true);
    }

    private void buildSettingsRows(String focusTag) {
        settingsList.removeAllViews();
        if (settingsGallery == 3) {
            buildPackBrowser();
            return;
        }
        if (settingsGallery == 4) {
            buildTilePicker();
            return;
        }
        if (settingsGallery == 5) {
            buildOnlineSources(focusTag);
            return;
        }
        if (settingsGallery == 6) {
            buildOnlineGrid();
            return;
        }
        if (settingsGallery != 0) {
            buildGallery();
            return;
        }
        if (settingsBootPick) {
            settingsTitle.setText("Open at start-up");
            settingsHint.setText("Opens by itself each time the TV starts. Back cancels.");
            final String current = apps.bootApp();
            settingsList.addView(row(-1, "Nothing", "Stay on the home screen",
                    current == null ? "\u2713" : "", "boot:", v -> pickBootApp(null)));
            for (final Apps.App app : all) {
                if (app.component == null) continue;
                settingsList.addView(row(-1, app.label, null, app.pkg.equals(current) ? "\u2713" : "",
                        "boot:" + app.pkg, v -> pickBootApp(app.pkg)));
            }
            focusTagged(focusTag != null ? focusTag : "boot:" + (current == null ? "" : current));
            return;
        }
        if (settingsAppPick != 0) {
            buildAppPick(focusTag);
            return;
        }
        if (settingsOption != null) {
            final Prefs.Setting s = settingsOption;
            settingsTitle.setText(s.title);
            settingsHint.setText("Choose one. Back cancels.");
            int current = prefs.get(s);
            for (int i = 0; i < s.options.length; i++) {
                final int index = i;
                settingsList.addView(row(-1, s.options[i], null, i == current ? "\u2713" : "", "opt" + i, v -> {
                    prefs.set(s, index);
                    settingChanged(s);
                    settingsOption = null;
                    buildSettingsList(s.key);
                }));
            }
            focusTagged(focusTag != null ? focusTag : "opt" + current);
            return;
        }
        if (settingsPage == null) {
            settingsTitle.setText("Settings");
            settingsHint.setText("Changes show on the home screen as you make them.");
            // Always here, so the guide can be found again after Finish; only its name changes.
            final boolean guideDone = setupDone();
            settingsList.addView(row(IconView.APPS, guideDone ? "Setup guide" : "Get started",
                    guideDone ? "The first-time steps, to run again" : "A few quick steps to make Hush yours",
                    "\u203A", "Get started", v -> {
                        settingsPage = "Get started";
                        buildSettingsList(null);
                    }));
            settingsList.addView(row(IconView.EYE, Prefs.EASIER, "Text size and high contrast", "\u203A",
                    Prefs.EASIER, v -> {
                        settingsPage = Prefs.EASIER;
                        buildSettingsList(null);
                    }));
            for (Object[] page : PAGES) {
                final String name = (String) page[0];
                settingsList.addView(row((Integer) page[2], name, (String) page[1], "\u203A", name, v -> {
                    settingsPage = name;
                    buildSettingsList(null);
                }));
            }
            focusTagged(focusTag);
            return;
        }
        settingsTitle.setText(Prefs.MORE_SELECTED.equals(settingsPage) ? "Fine-tune"
                : settingsPage.equals("Get started") && setupDone() ? "Setup guide" : settingsPage);
        settingsHint.setText(settingsPage.equals("System") ? "Tools for the launcher and the TV."
                : "OK shows the choices. Left and right step through them.");
        if (settingsPage.equals("Wallpaper")) {
            settingsList.addView(row(-1, "Choose wallpaper", wallpaperCredit(), wallpaperName() + OPENS, "wallpaper", v -> {
                wallpaperBefore = currentWallpaper();
                settingsGallery = 1;
                buildSettingsList(null);
            }));
        }
        for (Prefs.Setting s : Prefs.ALL) {
            if (s.group.equals(settingsPage)) settingsList.addView(settingRow(s));
        }
        if (settingsPage.equals(Prefs.SELECTED)) {
            settingsList.addView(row(-1, "Fine-tune", "Glow and shine, one at a time", "\u203A", "sel_more", v -> {
                settingsPage = Prefs.MORE_SELECTED;
                buildSettingsList(null);
            }));
        }
        if (settingsPage.equals("Wallpaper")) {
            settingsList.addView(row(-1, "More", "Blur, online wallpapers and reset", "\u203A", "wp_more", v -> {
                settingsPage = Prefs.MORE_WALLPAPER;
                buildSettingsList(null);
            }));
        }
        if (settingsPage.equals(Prefs.MORE_WALLPAPER)) {
            settingsList.addView(row(-1, "Reset wallpaper settings", "Back to how they started. Your pictures stay",
                    "", "wp_reset", v -> {
                        prefs.resetWallpaper();
                        applyWallpaper();
                        updateStars();
                        notice("Wallpaper settings reset");
                        buildSettingsList("wp_reset");
                    }));
        }
        if (settingsPage.equals(Prefs.CLOCK)) {
            settingsList.addView(row(-1, "Weather town", "Only the town and its rough location are sent, to get the forecast",
                    weather.place() == null ? "Not set" : weather.place(), "weather_place",
                    v -> askWeatherPlace()));
        }
        if (settingsPage.equals("Screensaver")) {
            settingsList.addView(row(-1, "Preview", "See it now. Any button closes it", "\u203A", "saver_preview",
                    v -> startSafely(new Intent(this, SaverPreview.class))));
            settingsList.addView(row(-1, "Use as the TV's screensaver",
                    "Opens the TV's list. Choose Hush there", "\u203A", "dream",
                    v -> openScreensaverSettings()));
        }
        if (settingsPage.equals("Tiles")) settingsList.addView(iconPackRow());
        if (settingsPage.equals("Privacy")) buildPrivacyRows();
        if (settingsPage.equals("Kids mode")) buildKidsRows();
        if (settingsPage.equals("All apps")) {
            // Only hidden apps that are still installed: the same ones the list behind this row shows.
            int hiddenCount = 0;
            List<String> hidden = apps.hiddenApps();
            for (Apps.App app : all) if (app.component != null && hidden.contains(app.pkg)) hiddenCount++;
            settingsList.addView(row(-1, "Hidden apps", "Select one to show it again",
                    hiddenCount + OPENS, "hidden", v -> {
                        settingsAppPick = 2;
                        buildSettingsList(null);
                    }));
        }
        if (settingsPage.equals("Get started")) buildSetupRows();
        if (settingsPage.equals("System")) {
            settingsList.addView(updateRow());
            settingsList.addView(settingRow(findSetting("auto_update")));
            settingsList.addView(settingRow(findSetting("lite")));
            settingsList.addView(row(-1, "Android settings", "Network, display, apps and more", "\u203A",
                    "android", v -> startSafely(new Intent(Settings.ACTION_SETTINGS))));
            settingsList.addView(row(-1, "Hush Home button", "If Home opens the TV's old screen, press OK and turn this on",
                    redirectEnabled() ? "On" : "Off", "redirect", v -> openAccessibility()));
            if (isFireTv()) {
                settingsList.addView(row(-1, "Amazon's home screen", "Opens it and leaves it alone for 5 minutes",
                        "\u203A", "amazon", v -> {
                            HomeRedirectService.pause(5 * 60_000);
                            Intent amazon = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                                    .setPackage(HomeRedirectService.AMAZON_HOME)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                            startSafely(amazon);
                        }));
            }
            settingsList.addView(row(-1, "Open at start-up", "An app to open each time the TV starts",
                    bootAppName() + OPENS, "boot", v -> {
                        settingsBootPick = true;
                        buildSettingsList(null);
                    }));
            final File backup = Backup.file(this);
            settingsList.addView(row(-1, "Back up settings", backup.isFile()
                    ? "Last saved " + new SimpleDateFormat(prefs.clock12h() ? "d MMM, h:mm a" : "d MMM, HH:mm", Locale.getDefault())
                            .format(new Date(backup.lastModified()))
                    : "Home row, options, wallpaper and icon choices", "", "backup", v -> {
                        try {
                            Backup.save(this);
                            notice("Settings backed up");
                        } catch (IOException e) {
                            notice("Couldn't save the backup");
                        }
                        buildSettingsList("backup");
                    }));
            if (backup.isFile()) {
                settingsList.addView(row(-1, "Restore settings", restoreArmed
                        ? "Replaces the current settings. Press OK again to go ahead"
                        : "Put back what was last backed up", "", "restore", v -> {
                            if (!restoreArmed) {
                                restoreArmed = true;
                                resetArmed = false;
                                buildSettingsList("restore");
                                return;
                            }
                            restoreArmed = false;
                            restoreBackup();
                            buildSettingsList("restore");
                        }));
            }
            settingsList.addView(row(-1, "About", "Open source \u00B7 github.com/hush-tv/HushLauncher",
                    "Hush " + Updater.installedVersion(this), "about", null));
            settingsList.addView(row(-1, "Reset launcher settings", resetArmed
                    ? "Puts every option back to how it started. Your home row, pictures and names stay."
                            + " Press OK again to go ahead"
                    : "Puts every option back to how it started. Your home row, pictures and names stay. Asks first", "",
                    "reset", v -> {
                        if (!resetArmed) {
                            resetArmed = true;
                            restoreArmed = false;
                            buildSettingsList("reset");
                            return;
                        }
                        resetArmed = false;
                        prefs.reset();
                        applyLayoutSettings();
                        applyWallpaper();
                        buildSettingsList("reset");
                    }));
        }
        if (focusTag != null || !settingsPage.equals("Get started")) focusTagged(focusTag);
    }

    private void pickBootApp(String pkg) {
        apps.setBootApp(pkg);
        settingsBootPick = false;
        settingsAppPick = 0;
        kidsSetup = false;
        buildSettingsList("boot");
    }

    private String bootAppName() {
        String pkg = apps.bootApp();
        if (pkg == null) return "Nothing";
        for (Apps.App app : all) if (app.pkg.equals(pkg)) return app.label;
        return "Not installed";
    }

    /** Reads the backup file and applies it to the screen. */
    private boolean restoreBackup() {
        try {
            Backup.restore(this);
        } catch (IOException e) {
            notice("Couldn't read the backup");
            return false;
        }
        applyLayoutSettings();
        applyWallpaper();
        loadApps(false);
        notice("Settings restored");
        return true;
    }

    /** True on Fire TV devices, where Amazon's launcher can't be replaced as the home screen. */
    private boolean isFireTv() {
        try {
            getPackageManager().getPackageInfo(HomeRedirectService.AMAZON_HOME, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Names under the corner buttons: shown only while the tray has focus, the selected one bright. */
    private void updateCornerLabels() {
        boolean on = iconBox.hasFocus();
        View focused = iconBox.getFocusedChild();
        // The buttons sit close together when resting; while their names show, they spread out so
        // each name fits under its own button without running into the next one.
        int icon = iconBox.getChildAt(0).getLayoutParams().width;
        int gap = on ? (int) (icon * 1.15f) : (int) (screenW * 0.006f);
        if (on) {
            // Never less room than the longest name needs, at any Text size.
            float widest = 0f;
            for (int i = 0; i < cornerLabels.getChildCount(); i++) {
                TextView label = (TextView) cornerLabels.getChildAt(i);
                widest = Math.max(widest, label.getPaint().measureText(label.getText().toString()));
            }
            gap = Math.max(gap, (int) Math.ceil(widest + screenH * 0.010f) - icon);
        }
        for (int i = 0; i < cornerLabels.getChildCount(); i++) {
            View button = iconBox.getChildAt(i);
            LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) button.getLayoutParams();
            if (blp.rightMargin != gap) {
                blp.rightMargin = gap;
                button.setLayoutParams(blp);
            }
            LinearLayout.LayoutParams llp = (LinearLayout.LayoutParams) cornerLabels.getChildAt(i).getLayoutParams();
            llp.width = icon + gap;
            llp.leftMargin = i == 0 ? -gap / 2 : 0; // centre each name under its button
            llp.rightMargin = 0;
            cornerLabels.getChildAt(i).setLayoutParams(llp);
            ((TextView) cornerLabels.getChildAt(i)).setTextColor(button == focused ? 0xFFFFFFFF : 0xB3FFFFFF);
            cornerLabels.getChildAt(i).setVisibility(button.getVisibility() == View.GONE ? View.GONE : View.VISIBLE);
        }
        cornerLabels.animate().alpha(on ? 1f : 0f).setDuration(on ? 140 : 90).start();
    }

    /** Whether the Home redirect is currently enabled as an accessibility service. */
    private boolean redirectEnabled() {
        String enabled = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabled != null && enabled.contains(getPackageName() + "/");
    }

    /**
     * Selects the row tagged {@code tag}. With none, a list of choices (like Privacy) starts on
     * the ticked one; otherwise the first row.
     */
    private void focusTagged(String tag) {
        if (warming) return;
        settingsList.post(() -> {
            View target = tag == null ? tickedRow() : settingsList.findViewWithTag(tag);
            if (target == null && settingsList.getChildCount() > 0) target = settingsList.getChildAt(0);
            if (target != null) target.requestFocus();
        });
    }

    /** The first row showing "✓", when only one can be chosen; null otherwise. */
    private View tickedRow() {
        if (settingsAppPick == 1) return null; // kids' apps: several can be ticked
        for (int i = 0; i < settingsList.getChildCount(); i++) {
            TextView value = valueOf(settingsList.getChildAt(i));
            if (value != null && "\u2713".contentEquals(value.getText())) return settingsList.getChildAt(i);
        }
        return null;
    }

    /**
     * One settings row: optional glyph (-1 for none), a title with an optional second line, and
     * a value or chevron on the right. {@link #valueOf} returns the right-hand text for updating.
     */
    private LinearLayout row(int glyph, String title, String sub, String value, String tag,
                             View.OnClickListener onClick) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.setGravity(Gravity.CENTER_VERTICAL);
        int px = (int) (screenW * 0.010f), py = (int) (screenH * 0.017f);
        r.setPadding(px, py, px, py);
        r.setFocusable(true);
        r.setClickable(true);
        r.setTag(tag);
        if (glyph >= 0) {
            int size = (int) (screenH * 0.042f);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(size, size);
            ilp.rightMargin = (int) (screenW * 0.011f);
            r.addView(new IconView(this, glyph, size), ilp);
        }
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        final float ts = prefs.textScale();
        final boolean hc = prefs.highContrast();
        final int nameColour = hc ? 0xFFFFFFFF : 0xFFD6D9DE;
        final TextView name = text(screenH * 0.030f * ts, nameColour, "sans-serif");
        name.setText(title);
        words.addView(name);
        if (sub != null) {
            TextView second = text(screenH * 0.023f * ts, subColour(), "sans-serif");
            second.setText(sub);
            second.setPadding(0, (int) (screenH * 0.006f), 0, 0);
            words.addView(second);
        }
        r.addView(words, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final TextView right = text(screenH * 0.026f * ts, hc ? 0xFFFFFFFF : 0xB3FFFFFF, "sans-serif-medium");
        // A value followed by the chevron: the chevron gets its own view, so a long value cut
        // short with "…" never cuts the chevron off with it.
        TextView chevron = null;
        if (value != null && value.endsWith(OPENS) && !value.equals(OPENS)) {
            value = value.substring(0, value.length() - OPENS.length());
            chevron = text(screenH * 0.026f * ts, hc ? 0xFFFFFFFF : 0xB3FFFFFF, "sans-serif-medium");
            chevron.setText("\u203A");
            chevron.setPadding((int) (screenW * 0.008f), 0, 0, 0);
        } else if (OPENS.equals(value)) value = "\u203A";
        right.setText(value);
        // A long value (say a downloaded picture's name) must not squeeze the title to nothing:
        // keep it to two lines and at most about two-fifths of the row, cut off with "…". Larger
        // text gets a little more width, so everyday values ("Every 30 minutes") still fit.
        right.setSingleLine(false);
        right.setMaxLines(2);
        right.setGravity(Gravity.END);
        right.setEllipsize(android.text.TextUtils.TruncateAt.END);
        right.setMaxWidth((int) (screenW * (ts > 1f ? 0.16f : 0.13f)));
        right.setPadding((int) (screenW * 0.008f), 0, 0, 0);
        right.setId(android.R.id.text2);
        r.addView(right);
        if (chevron != null) r.addView(chevron);
        final TextView arrow = chevron;
        final android.graphics.drawable.Drawable focused = focusPlate();
        r.setOnFocusChangeListener((v, has) -> {
            r.setBackground(has ? focused : null);
            name.setTextColor(has ? 0xFFFFFFFF : nameColour);
            right.setTextColor(has || hc ? 0xFFFFFFFF : 0xB3FFFFFF);
            if (arrow != null) arrow.setTextColor(has || hc ? 0xFFFFFFFF : 0xB3FFFFFF);
        });
        if (onClick != null) r.setOnClickListener(onClick);
        return r;
    }

    /** The highlight behind a selected row: a soft plate with a short bar in the outline colour. */
    private android.graphics.drawable.Drawable focusPlate() {
        GradientDrawable plate = new GradientDrawable();
        plate.setCornerRadius(screenH * 0.016f);
        plate.setColor(0xFF262B34);
        if (prefs.highContrast()) plate.setStroke(Math.max(3, (int) (screenH * 0.004f)), Prefs.HIGH_CONTRAST_ACCENT);
        else plate.setStroke(Math.max(1, (int) (screenH * 0.0014f)), 0x24FFFFFF);
        GradientDrawable bar = new GradientDrawable();
        bar.setCornerRadius(screenH);
        bar.setColor(prefs.accent());
        android.graphics.drawable.LayerDrawable both =
                new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{plate, bar});
        both.setLayerWidth(1, Math.max(3, (int) (screenH * 0.0045f)));
        both.setLayerGravity(1, Gravity.START | Gravity.CENTER_VERTICAL);
        int inset = (int) (screenH * 0.014f);
        both.setLayerInset(1, Math.max(2, (int) (screenH * 0.003f)), inset, 0, inset);
        return both;
    }

    /** Put after a row's value when OK opens another page or list: shown as "›" beside the value. */
    private static final String OPENS = "\u2002\u203A";

    private static TextView valueOf(View row) {
        return row.findViewById(android.R.id.text2);
    }

    /**
     * Settings → System row: shows what an update check found; OK checks now or installs. The
     * daily check is its own row below, Automatic updates.
     */
    private View updateRow() {
        String now = Updater.installedVersion(this);
        String sub, value;
        if (Updater.state == 1) { sub = "Checking\u2026"; value = ""; }
        else if (Updater.state == 2) { sub = "Downloading\u2026 " + Updater.progress + "%"; value = ""; }
        else if (Updater.state == 3) {
            sub = Updater.error + ". Press OK to try again";
            value = Updater.updateAvailable(this) ? Updater.latestVersion + " ready" : "Hush " + now;
        }
        else if (Updater.updateAvailable(this)) { sub = "Press OK to install"; value = Updater.latestVersion + " ready"; }
        else if (Updater.latestVersion == null) { sub = "Hush " + now + " \u00B7 press OK to check now"; value = "Hush " + now; }
        else { sub = "Hush " + now + lastCheckedWords(); value = "Up to date"; }
        return row(-1, "Updates", sub, value, "update", v -> {
            if (Updater.updateAvailable(this)) {
                if (Updater.ensureAllowed(this)) Updater.install(this, () -> {
                    refreshUpdateRow();
                    updateAnswered();
                });
                else notice("Allow Hush to install updates, then press OK again");
            } else Updater.check(this, true, this::refreshUpdateRow);
        });
    }

    /** " · last checked today" (or yesterday, or a date) once a check has answered. */
    private String lastCheckedWords() {
        long when = Updater.lastChecked(this);
        if (when <= 0) return "";
        java.util.Calendar then = java.util.Calendar.getInstance(), today = java.util.Calendar.getInstance();
        then.setTimeInMillis(when);
        int days = today.get(java.util.Calendar.DAY_OF_YEAR) - then.get(java.util.Calendar.DAY_OF_YEAR)
                + 365 * (today.get(java.util.Calendar.YEAR) - then.get(java.util.Calendar.YEAR));
        if (days <= 0) return " \u00B7 last checked today";
        if (days == 1) return " \u00B7 last checked yesterday";
        return " \u00B7 last checked " + new SimpleDateFormat("d MMM", Locale.getDefault()).format(new Date(when));
    }

    private void refreshUpdateRow() {
        if (isDestroyed()) return; // the update check can answer after the screen has gone
        if (overlay == SETTINGS && "System".equals(settingsPage) && settingsOption == null && settingsGallery == 0)
            buildSettingsList("update");
    }

    private final Runnable updateCheck = this::maybeCheckForUpdate;

    /** Daily background check; a quiet notice when a new version appears. */
    private void maybeCheckForUpdate() {
        if (!prefs.autoUpdate()) return;
        final boolean had = Updater.updateAvailable(this);
        Updater.check(this, false, () -> {
            if (isDestroyed()) return;
            // Install: fetch it and hand it to Android now, while the home screen is up and nothing
            // else is open. Android asks once (not at all on Android 12 and newer after the first).
            if (prefs.autoInstall() && quietForUpdate() && Updater.autoInstallDue(this)) {
                Updater.autoInstallStarted(this);
                notice("Updating Hush to " + Updater.latestVersion + "\u2026");
                Updater.install(this, () -> {
                    refreshUpdateRow();
                    updateAnswered();
                }, this::quietForUpdate);
            } else if (!had && Updater.updateAvailable(this))
                notice("Hush " + Updater.latestVersion + " is available: Settings \u2192 System \u2192 Updates");
            refreshUpdateRow();
        });
    }

    /** Set when a Get started step opened another screen; Back from there returns to the guide. */
    private boolean guideReturn;
    private String lastGuidePlace;

    private boolean setupDone() {
        return getSharedPreferences("home", MODE_PRIVATE).getBoolean("setup_done", false);
    }

    /** True when the TV opens Hush for the Home button, by setting or through the Home button service. */
    private boolean isHomeScreen() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        android.content.pm.ResolveInfo r = getPackageManager().resolveActivity(home, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
        if (r != null && r.activityInfo != null && getPackageName().equals(r.activityInfo.packageName)) return true;
        return redirectEnabled();
    }

    /** Where this TV keeps Accessibility, in its own menu words. */
    private String accessibilityPath() {
        if (isFireTv()) return "Settings \u2192 Accessibility";
        boolean googleTv;
        try {
            getPackageManager().getPackageInfo("com.google.android.apps.tv.launcherx", 0);
            googleTv = true;
        } catch (Exception e) {
            googleTv = false;
        }
        return googleTv ? "Settings \u2192 System \u2192 Accessibility"
                : "Settings \u2192 Device Preferences \u2192 Accessibility";
    }

    /** Opens Accessibility if the TV allows it; otherwise its Settings, with the path to follow. */
    private void openAccessibility() {
        Intent a11y = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        android.content.pm.ResolveInfo r = getPackageManager().resolveActivity(a11y, 0);
        boolean real = r != null && r.activityInfo != null && !r.activityInfo.packageName.contains("stubs");
        notice("Android will warn that it can see your screen. Hush only notices when the TV's own home screen"
                + " opens and reads nothing else. Choose OK. Turn on \u201CHush Home button\u201D"
                + (real ? "" : ": " + accessibilityPath()));
        startSafely(real ? a11y : new Intent(Settings.ACTION_SETTINGS));
    }

    /** First-run guide: each step opens the place where it is done. */
    private void buildSetupRows() {
        settingsHint.setText("Step 1 matters most; the rest are optional. To see this guide again: Settings \u2192 "
                + (setupDone() ? "Setup guide." : "Get started."));
        boolean home = isHomeScreen();
        final boolean tried = getSharedPreferences("home", MODE_PRIVATE).getBoolean("home_setting_tried", false);
        Intent pickHome = new Intent(Settings.ACTION_HOME_SETTINGS);
        // Some TVs answer with a stub that does nothing, which is as good as no picker.
        android.content.ComponentName picker = pickHome.resolveActivity(getPackageManager());
        final boolean hasPicker = picker != null && !picker.getPackageName().contains("stubs") && !isFireTv();
        final boolean useButton = !hasPicker || tried;
        String sub = home ? "Done: the Home button opens Hush"
                : useButton ? (tried ? "The TV kept its own home screen. Turn on \u201CHush Home button\u201D instead: " : "Turn on \u201CHush Home button\u201D: ")
                        + accessibilityPath()
                : "Opens the TV's home-screen setting. Choose Hush, then press Back";
        settingsList.addView(row(-1, "1. Make Hush your home screen", sub,
                home ? "\u2713" : "\u203A", "setup_home", v -> {
                    if (!useButton) {
                        getSharedPreferences("home", MODE_PRIVATE).edit().putBoolean("home_setting_tried", true).apply();
                        startSafely(new Intent(Settings.ACTION_HOME_SETTINGS));
                    } else openAccessibility();
                }));
        settingsList.addView(row(-1, "2. Choose your apps", "Hold OK on any app to add it to the row or take it off",
                "\u203A", "setup_apps", v -> {
                    showOverlay(DRAWER);
                    guideReturn = true;
                    notice("Hold OK on an app to add it to your row");
                }));
        settingsList.addView(row(-1, "3. Pick a wallpaper", "Built-in scenes or your own pictures", "\u203A",
                "setup_wall", v -> {
                    guideReturn = true;
                    settingsPage = "Wallpaper";
                    wallpaperBefore = currentWallpaper();
                    settingsGallery = 1;
                    buildSettingsList(null);
                }));
        settingsList.addView(row(-1, "4. Show the weather", weather.place() == null ? "Type your town" : weather.place(),
                weather.place() == null ? "\u203A" : "\u2713", "setup_weather", v -> {
                    prefs.set("weather", 1);
                    refreshWeather();
                    askWeatherPlace();
                }));
        settingsList.addView(row(-1, "5. Privacy", "Tracker blocking and ad settings", "\u203A", "setup_privacy", v -> {
            guideReturn = true;
            settingsPage = "Privacy";
            buildSettingsList(null);
        }));
        settingsList.addView(row(-1, "Finish", "Stops this guide opening by itself", "", "setup_done", v -> {
            getSharedPreferences("home", MODE_PRIVATE).edit().putBoolean("setup_done", true).apply();
            showOverlay(NONE);
        }));
        if (settingsList.getChildCount() > 0) focusTagged(!home ? "setup_home" : "setup_apps");
    }

    /** Tracker blocking (Private DNS) and a shortcut to the TV's own ad settings. */
    private void buildPrivacyRows() {
        settingsHint.setText("Uses a filtering DNS service to block most ads and tracking on the whole TV. Not ads inside videos.");
        if (!Privacy.supported()) {
            settingsList.addView(row(-1, "Tracker blocking", "Needs Android 9 or newer", "", "dns0", null));
        } else {
        final boolean allowed = Privacy.canChange(this);
        final int now = Privacy.current(this);
        if (!allowed) settingsList.addView(row(-1, "Tracker blocking (needs a computer once)",
                "Android only allows it after one command from a computer or AI assistant. Steps: github.com/hush-tv/HushLauncher#privacy",
                "", "dns_setup", null));
        if (!allowed) settingsList.addView(row(-1, "No computer? Use your router instead",
                "In your router's settings, set the DNS servers to 94.140.14.14 and 94.140.15.15 (AdGuard). This blocks trackers for every device at home.",
                "", "dns_router", null));
        else for (int i = 0; i < Privacy.SERVICES.length; i++) {
            final int index = i;
            String[] svc = Privacy.SERVICES[i];
            String title = i == 0 ? "Don't block" : (i == 3 ? "Block malware with " : "Block trackers with ") + svc[0];
            if (svc[0].equals("AdGuard")) title += " (recommended)";
            String sub = svc[1];
            settingsList.addView(row(-1, title, sub, index == now ? "\u2713" : "", "dns" + i, v -> {
                if (!Privacy.set(this, index, ok -> {
                    if (ok) notice(index == 0 ? "Tracker blocking off"
                            : (index == 3 ? "Blocking malware with " : "Blocking trackers with ") + Privacy.SERVICES[index][0]);
                    else notice(Privacy.SERVICES[index][0] + " couldn't be reached here, so the TV's previous setting is back");
                    if ("Privacy".equals(settingsPage) && settingsOption == null) buildSettingsList("dns" + index);
                })) notice("Run this from a computer with adb first: " + Privacy.GRANT_COMMAND);
                else if (index > 0) notice("Checking the connection\u2026");
            }));
        }
        if (allowed) {
            final String custom = Privacy.customHost(this);
            final boolean customOn = Privacy.customInUse(this);
            settingsList.addView(row(-1, "Block trackers with your own service",
                    custom == null ? "Use another blocking service (advanced)" : custom,
                    customOn ? "\u2713" : "\u203A", "dns_custom", v -> askDnsHost(custom)));
        }
        if (now == -1 && !Privacy.customInUse(this))
            settingsList.addView(row(-1, "Another blocking service in use", "Set outside Hush, left as it is", "\u2713", "dnsx", null));
        }
        settingsList.addView(row(-1, "Ad personalisation", "Opens Google's ad settings, to reset or limit your ad ID",
                "\u203A", "ads", v -> {
                    Intent ads = new Intent("com.google.android.gms.settings.ADS_PRIVACY");
                    startSafely(ads.resolveActivity(getPackageManager()) != null ? ads
                            : new Intent(Settings.ACTION_PRIVACY_SETTINGS));
                }));
        settingsList.addView(row(-1, "Usage and diagnostics", "Stop sending usage data to Google",
                "\u203A", "privacy", v -> {
                    Intent priv = new Intent(Settings.ACTION_PRIVACY_SETTINGS);
                    android.content.pm.ResolveInfo r = getPackageManager().resolveActivity(priv, 0);
                    if (r != null && r.activityInfo != null && !r.activityInfo.packageName.contains("stubs")) startSafely(priv);
                    else {
                        notice("Open " + (accessibilityPath().contains("System") ? "Settings \u2192 Privacy" : "Settings \u2192 Device Preferences")
                                + " \u2192 Usage & diagnostics and turn it off");
                        startSafely(new Intent(Settings.ACTION_SETTINGS));
                    }
                }));
    }

    /** Asks for the user's own Private DNS host, then switches to it like the listed services. */
    private void askDnsHost(String initial) {
        askText("Your own service", "Type its DNS-over-TLS address, like dns.nextdns.io or family.adguard-dns.com,"
                        + " then press done. Back cancels.", "Address", initial,
                android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI, 253, typed -> {
                    if (typed.trim().isEmpty()) return;
                    final String host = Privacy.cleanHost(typed);
                    if (host == null) {
                        notice("That doesn't look like an address. Use letters, numbers, dots and hyphens, like dns.nextdns.io");
                        return;
                    }
                    boolean trimmed = !host.equals(typed.trim().toLowerCase(java.util.Locale.ROOT));
                    Privacy.setCustomHost(this, host);
                    if (!Privacy.setHost(this, host, ok -> {
                        if (ok) notice("Blocking trackers with " + host);
                        else notice(host + " couldn't be reached here, so the TV's previous setting is back");
                        if ("Privacy".equals(settingsPage) && settingsOption == null) buildSettingsList("dns_custom");
                    })) notice("Run this from a computer with adb first: " + Privacy.GRANT_COMMAND);
                    else notice((trimmed ? "Using just " + host + ". " : "") + "Checking the connection\u2026");
                    if ("Privacy".equals(settingsPage) && settingsOption == null) buildSettingsList("dns_custom");
                });
    }

    /** Applies a changed setting to the home screen straight away. */
    private void settingChanged(Prefs.Setting s) {
        if (s.key.equals("lite")) {
            applyWallpaper();
            applyLayoutSettings(true);
            updateStars();
        } else if (s.key.equals("wp_bright") || s.key.equals("wp_blur")
                || s.key.equals("wp_auto")) applyWallpaper();
        else if (s.key.equals("auto_update")) {
            if (prefs.autoUpdate()) maybeCheckForUpdate();
            return;
        } else applyLayoutSettings(true);
        if (s.key.equals("weather")) refreshWeather();
        if (s.key.equals("sky") || s.key.equals("weather")) updateStars();
        // Bigger tiles than the artwork was loaded for: load it again at the new size.
        if (neededArtWidth() > apps.artWidth()) loadApps(false);
        // The settings rows themselves change size or colour: draw them again.
        // (Selected tile effect too: "Outline only" changes the line under Zoom amount.)
        if ((s.key.equals("text_size") || s.key.equals("contrast") || s.key.equals("focus"))
                && overlay == SETTINGS && settingsOption == null && settingsGallery == 0)
            buildSettingsList(s.key);
    }

    /** The line under a setting's name, or null: what it does, or why it has no effect just now. */
    private String settingSub(Prefs.Setting s) {
        String k = s.key;
        if (prefs.lite() && (k.equals(Prefs.HIGHLIGHT) || k.equals("glow") || k.equals("colour_glow")
                || k.equals("shine") || k.equals("sky") || k.equals("wp_blur") || k.equals("wp_rotate")))
            return "Off while Lite mode is on (Settings → System)";
        if (k.equals("accent") && prefs.highContrast()) return "Yellow while High contrast is on";
        if (k.equals("zoom") && prefs.get(findSetting("focus")) == 2) return "Not used with Outline only";
        return k.equals("lite") ? "For slower TVs: turns off glow, shine, sky effects and blur"
                : k.equals("down_opens") ? "Press Down on the home row to open all apps"
                : k.equals("drawer_groups") ? "Sorts apps into Watch, Listen, Play, and Apps and tools"
                : k.equals("sky") ? "Rain, snow and stars that match the weather"
                : k.equals("wp_auto") ? "Shows a built-in scene that changes from dawn to night, in place of your picture"
                : k.equals("status") ? "The buttons beside the clock. When off, press Up for all apps; Settings is at the top there"
                : k.equals("saver_every") ? "For Night scenes and Your pictures"
                : k.equals("contrast") ? "Black panels, white text, a yellow outline"
                : k.equals("auto_update") ? "Checks once a day. Install fetches it and asks Android to install"
                : k.equals("bright_tiles") ? "Tones down white tiles like YouTube's"
                : null;
    }

    /** A setting: OK opens its list of choices, left and right step through them in place. */
    private View settingRow(Prefs.Setting s) {
        String sub = settingSub(s);
        final LinearLayout r = row(-1, s.title, sub, prefs.label(s), s.key, v -> {
            settingsOption = s;
            buildSettingsList(null);
        });
        r.setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT) {
                prefs.step(s, code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                valueOf(r).setText(prefs.label(s));
                settingChanged(s);
                return true;
            }
            return false;
        });
        return r;
    }

    /** The current wallpaper's name, for the row that opens the picker. */
    /**
     * The wallpaper to show: the one chosen, or with "follow the time of day" on, the chosen
     * living scene (or Alpine lake when the choice isn't one). Living scenes are resolved to
     * the picture for this hour when shown.
     */
    private String currentWallpaper() {
        String chosen = Scenes.valid(this, apps.wallpaper());
        if (prefs.wallpaperAuto() && !Scenes.isLiving(chosen)) return Scenes.DEFAULT;
        return chosen;
    }

    /** The saved credit of the current wallpaper if it came from the online gallery, else null. */
    private String wallpaperCredit() {
        if (prefs.wallpaperAuto()) return null;
        String value = apps.wallpaper();
        if (!value.startsWith("file:")) return null;
        return getSharedPreferences("home", MODE_PRIVATE)
                .getString("wp_credit_" + new File(value.substring(5)).getName(), null);
    }

    private String wallpaperName() {
        if (prefs.wallpaperAuto()) return "Time of day";
        String value = Scenes.valid(this, apps.wallpaper());
        if (Scenes.isLiving(value)) return Scenes.name(value);
        if (value.startsWith("asset:")) return prettyName(value.substring(6));
        if (value.startsWith("file:")) return pictureName(new File(value.substring(5)).getName());
        return "Plain black";
    }

    /**
     * The name shown for a picture of your own: a downloaded one's saved title (kept from 1.44,
     * with its accented letters), otherwise a short name made from the file name.
     */
    private String pictureName(String file) {
        String title = getSharedPreferences("home", MODE_PRIVATE).getString("wp_title_" + file, null);
        if (title != null) {
            String tidy = tidyName(title.replace('_', ' '), 6);
            if (!tidy.isEmpty()) return tidy;
        }
        return shortName(file);
    }

    /**
     * A short name for a picture of your own: a downloaded one loses its "Wikimedia - " or
     * "NASA - " start and anything after " --". Files saved before 1.42 lost their accented
     * letters (so "Dülmen" became "D lmen"); the single letters left behind are dropped.
     */
    private static String shortName(String file) {
        int dot = file.lastIndexOf('.');
        String base = dot > 0 ? file.substring(0, dot) : file;
        for (String prefix : new String[]{"Wikimedia - ", "NASA - "}) {
            if (base.startsWith(prefix)) base = base.substring(prefix.length());
        }
        int noise = base.indexOf(" --");
        if (noise > 0) base = base.substring(0, noise);
        String out = tidyName(base.replace('_', ' '), 5);
        return out.isEmpty() ? prettyName(file) : out;
    }

    /** Up to {@code most} words, leaving out lone letters (but not numbers); first letter upper case. */
    private static String tidyName(String text, int most) {
        StringBuilder out = new StringBuilder();
        int kept = 0;
        for (String word : text.trim().split("\\s+")) {
            if (kept == most) break;
            if (word.isEmpty() || (word.length() == 1 && !Character.isDigit(word.charAt(0)))) continue;
            out.append(kept++ > 0 ? " " : "").append(word);
        }
        // A name cut at the word limit shouldn't end on a joining word ("Grand Canyon South Rim at").
        String cut = out.toString();
        while (kept > 1 && cut.matches("(?i).* (at|and|its|of|the|in|on|de|la|le|du|a|an|to|with|from|for|by)$")) {
            cut = cut.substring(0, cut.lastIndexOf(' '));
            kept--;
        }
        if (cut.isEmpty()) return "";
        return Character.toUpperCase(cut.charAt(0)) + cut.substring(1);
    }

    private TextView pill(String label, View.OnClickListener onClick) {
        TextView t = text(screenH * 0.022f, 0xFFE6E8EC, "sans-serif-medium");
        t.setText(label);
        int px = (int) (screenW * 0.014f), py = (int) (screenH * 0.012f);
        t.setPadding(px, py, px, py);
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(onClick);
        GradientDrawable idle = new GradientDrawable();
        idle.setCornerRadius(screenH);
        idle.setColor(0xFF1B1D22);
        GradientDrawable focused = new GradientDrawable();
        focused.setCornerRadius(screenH);
        focused.setColor(0xFFFFFFFF);
        t.setBackground(idle);
        t.setOnFocusChangeListener((v, has) -> {
            t.setBackground(has ? focused : idle);
            t.setTextColor(has ? 0xFF000000 : 0xFFE6E8EC);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = (int) (screenW * 0.010f);
        t.setLayoutParams(lp);
        return t;
    }

    private TextView text(float sizePx, int color, String family) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx);
        t.setTextColor(color);
        t.setTypeface(Typeface.create(family, Typeface.NORMAL));
        t.setIncludeFontPadding(false);
        return t;
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
    }

    // ---------------------------------------------------------------- content

    /** Reads the installed apps and their artwork off the UI thread, only when something changed. */
    private void loadApps() {
        loadApps(true);
    }

    /** The widest any tile is drawn with the current settings, enlarged for selection. */
    private int neededArtWidth() {
        int columns = prefs.columns();
        int drawerW = (screenW - 2 * (int) (screenW * 0.055f) - (int) (screenW * 0.016f) * (columns - 1)) / columns;
        return (int) Math.ceil(Math.max(screenW * prefs.tileWidthFrac() * prefs.zoom(), drawerW * 1.07f));
    }

    /** @param entrance false to swap the new tiles in without the rising animation */
    private void loadApps(final boolean entrance) {
        appsDirty = false;
        final boolean demo = isDemo();
        apps.setArtWidth(neededArtWidth());
        final int generation = ++loadGeneration;
        runInBackground(() -> {
            // Skip this load if a newer one was queued behind it (e.g. stepping quickly through icon packs).
            if (generation != loadGeneration) return;
            final List<Apps.App> loaded = demo ? apps.demoApps() : apps.loadAll();
            // The tiles' pictures are drawn here too, so the screen never waits on them.
            final List<TileView> tiles = makeRowTiles(loaded);
            runOnUiThread(() -> {
                if (generation != loadGeneration || isDestroyed()) return;
                all = loaded;
                // Asked before the row is rebuilt: taking the selected tile away hands the
                // selection to a corner button for a moment, which must not be mistaken for
                // the person having gone up there.
                // With no tiles yet (first load) Android itself parks the selection on a corner
                // button; that is not the person's choice either.
                final boolean onCorner = iconBox.hasFocus() && row.getChildCount() > 0;
                buildRow(tiles);
                if (overlay == NONE && entrance) row.post(HomeActivity.this::playEntrance);
                else releaseHeldWallpaper(false);
                if (overlay == DRAWER) {
                    final boolean wasEmpty = drawerGrid.getChildCount() == 0;
                    buildDrawerGrid();
                    // All apps opened before the first load finished had no tile to select.
                    drawerGrid.post(() -> {
                        if (overlay == DRAWER && !menuOpen && drawerGrid.getFocusedChild() == null
                                && (wasEmpty || !drawer.hasFocus())) focusFirst(drawerGrid);
                    });
                } else if (overlay == NONE && !onCorner) focusRow();
            });
        });
    }

    /**
     * Coming home: the tiles rise into place one after another and the clock fades in.
     * Only alpha and vertical position are used, which nothing else on the row animates.
     */
    private void playEntrance() {
        if (overlay != NONE || menuOpen || moving != null || prefs.animMillis() == 0) {
            releaseHeldWallpaper(false);
            return;
        }
        final float rise = screenH * 0.035f;
        // Almost invisible rather than fully hidden, so the tiles are drawn (and anything the
        // graphics system has to set up for them is done) before they start to move.
        // Stopping a tile's animations also stops its zoom and the sideways shuffle that makes
        // room for it, part-way through. Put both straight to where they were heading.
        int selected = row.indexOfChild(row.getFocusedChild());
        for (int i = 0; i < row.getChildCount(); i++) {
            TileView v = (TileView) row.getChildAt(i);
            v.animate().cancel();
            v.setScaleX(v.restScale());
            v.setScaleY(v.restScale());
            v.setTranslationX(selected >= 0 && i > selected ? Math.round((prefs.zoom() - 1f) * v.getWidth()) : 0f);
            v.setAlpha(0.01f);
            v.setTranslationY(rise);
        }
        topBar.animate().cancel();
        topBar.setAlpha(0.01f);
        final int generation = ++entranceGeneration;
        afterFrames(3, () -> {
            if (generation != entranceGeneration || isDestroyed()) return;
            for (int i = 0; i < row.getChildCount(); i++) {
                View v = row.getChildAt(i);
                v.animate().alpha(1f).translationY(0f).setStartDelay(Math.min(i, 9) * 32L).setDuration(360)
                        .setInterpolator(TileView.EASE).withEndAction(() -> v.animate().setStartDelay(0)).start();
            }
            topBar.animate().alpha(1f).setDuration(420).start();
            releaseHeldWallpaper(true);
        });
    }

    private int entranceGeneration;
    /** On a cold start the wallpaper waits, unseen, so it can fade in together with the tiles. */
    private boolean wallpaperHeld;

    private void releaseHeldWallpaper(boolean fade) {
        if (!wallpaperHeld) return;
        wallpaperHeld = false;
        wallpaperView.animate().cancel();
        if (fade) wallpaperView.animate().alpha(1f).setDuration(420).start();
        else wallpaperView.setAlpha(1f);
    }

    /** Runs something once the given number of frames have been drawn. */
    private void afterFrames(final int frames, final Runnable then) {
        android.view.Choreographer.getInstance().postFrameCallback(t -> {
            if (frames <= 1) then.run();
            else afterFrames(frames - 1, then);
        });
    }

    /** Preview mode with placeholder tiles: {@code am start --ez demo true}. Never saves the home row. */
    private boolean isDemo() {
        return testHooksAllowed() && getIntent().getBooleanExtra("demo", false);
    }

    /** The computer hooks above only work in a debuggable build (./build.sh --debuggable), so other apps can't use them. */
    private boolean testHooksAllowed() {
        return (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private void buildRow() {
        buildRow(makeRowTiles(all));
    }

    /**
     * Makes the home row's tiles, including drawing each one's picture. Safe to call off the
     * UI thread: nothing here touches the screen until the tiles are added to the row.
     */
    private List<TileView> makeRowTiles(List<Apps.App> from) {
        List<TileView> tiles = new ArrayList<>();
        int tileW = (int) (screenW * prefs.tileWidthFrac());
        for (Apps.App app : apps.homeApps(from)) {
            TileView tile = new TileView(this, app, prefs, tileW, prefs.labelMode());
            tile.setOnClickListener(v -> launch(app));
            tile.setOnLongClickListener(v -> {
                showHomeTileMenu(app);
                return true;
            });
            tile.onFocused = () -> {
                lastFocusedPkg = app.pkg;
                // Wait for layout on a freshly built row so the tile's position is known.
                if (tile.isLaidOut()) glideTo(tile);
                else tile.post(() -> glideTo(tile));
                tile.post(() -> glowTo(tile));
            };
            // If the selection has left the row altogether (up to the corner buttons), the tiles
            // close the gap the enlarged tile needed, so the row rests evenly spaced.
            tile.onBlurred = () -> row.post(() -> {
                if (row.getFocusedChild() == null && !menuOpen) {
                    closeRowGap();
                    glowOff();
                }
            });
            tiles.add(tile);
        }
        TileView.bake(tiles);
        return tiles;
    }

    private void buildRow(List<TileView> tiles) {
        drawerDirty = true; // whatever changed the row (apps, packs, settings) changes the drawer too
        // Someone on the corner buttons stays there when the row is rebuilt behind them (say an
        // app was installed). Asked before the tiles go: removing the selected tile hands the
        // selection to a corner button for a moment, until focusRow takes it back.
        // Not while a tile is being moved, and not before the first tiles exist.
        final boolean onCorner = iconBox.hasFocus() && moving == null && row.getChildCount() > 0;
        row.removeAllViews();
        int gap = (int) (screenW * prefs.gapFrac());
        for (TileView tile : tiles) {
            tile.growFromLeft();
            tile.setMoving(tile.app.pkg.equals(moving));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = gap;
            row.addView(tile, lp);
        }
        boolean emptyKids = tiles.isEmpty() && apps.kidsOn();
        kidsEmpty.setVisibility(emptyKids ? View.VISIBLE : View.GONE);
        if (emptyKids) {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) kidsEmpty.getLayoutParams();
            lp.topMargin = (int) (screenH * prefs.rowTopFrac());
            kidsEmpty.setLayoutParams(lp);
        }
        if (overlay == NONE) {
            if (!onCorner) focusRow();
        } else row.post(this::updateSelectedPreview); // new tiles: the settings preview moves to them
        queueDrawerPrebuild();
    }

    /**
     * Builds the all-apps grid ahead of time, once the home screen has been idle for a moment,
     * so opening it doesn't have to draw thirty tiles on the spot.
     */
    private void queueDrawerPrebuild() {
        if (prebuildQueued) return;
        prebuildQueued = true;
        row.postDelayed(() -> android.os.Looper.myQueue().addIdleHandler(() -> {
            prebuildQueued = false;
            if (drawerDirty && overlay == NONE && !menuOpen && moving == null && !all.isEmpty()
                    && !isDestroyed() && !prefs.lite() && !apps.kidsOn()) {
                buildDrawerGrid();
                // Drawing the panels early costs memory a low-memory TV would rather keep.
                if (!((android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE)).isLowRamDevice()) warmUp();
                tidyMemorySoon();
            }
            return false;
        }), 1500);
    }

    /**
     * Loading every app's artwork leaves a lot of finished-with picture data behind (each app's
     * full-size banner, and working copies of the tiles). Android only clears it when the app's
     * own small heap fills up, which here is almost never, so it is asked to once things settle.
     */
    private void tidyMemorySoon() {
        row.postDelayed(() -> runInBackground(() -> {
            System.gc();
            System.runFinalization();
            System.gc();
        }), 4000);
    }

    /**
     * The first time a panel is ever drawn, the graphics system has one-off setup to do, which
     * showed up as a stutter on first opening all apps or settings. Once, while idle, both are
     * drawn for a moment at 1% opacity (invisible in practice) so that cost is already paid.
     */
    private void warmUp() {
        if (warmedUp || overlay != NONE) return;
        warmedUp = true;
        warming = true; // stops the settings list from taking the selection while it is built
        drawer.setAlpha(0.01f);
        drawer.setVisibility(View.VISIBLE);
        settingsPage = null;
        settingsOption = null;
        settingsBootPick = false;
        settingsAppPick = 0;
        kidsSetup = false;
        settingsGallery = 0;
        buildSettingsList(null);
        settings.setAlpha(0.01f);
        settings.setVisibility(View.VISIBLE);
        row.postDelayed(() -> {
            if (isDestroyed()) return;
            warming = false;
            boolean drawerInUse = overlay == DRAWER || (overlay == SETTINGS && settingsFrom == DRAWER);
            if (!drawerInUse) {
                drawer.setVisibility(View.INVISIBLE);
                drawer.setAlpha(1f);
            }
            if (overlay != SETTINGS) {
                settings.setVisibility(View.GONE);
                settingsList.removeAllViews();
            }
            settings.setAlpha(1f);
        }, 120);
    }

    /**
     * Slides the row so the selected tile lands on a fixed spot at the left, and moves the tiles
     * after it aside to make room for its zoom. The highlight therefore never moves on screen.
     */
    private long lastSideStep;

    private void endSweep() {
        TileView.sweeping = false;
        View now = row.getFocusedChild();
        if (now instanceof TileView) {
            ((TileView) now).settle();
            glideTo((TileView) now);
            glowTo((TileView) now);
        }
    }

    private void playHold(final String[] steps, final int at) {
        if (at >= steps.length || isDestroyed() || !resumed) return;
        final int code = steps[at].startsWith("L") ? KeyEvent.KEYCODE_DPAD_LEFT : steps[at].startsWith("U")
                ? KeyEvent.KEYCODE_DPAD_UP : steps[at].startsWith("D") ? KeyEvent.KEYCODE_DPAD_DOWN : KeyEvent.KEYCODE_DPAD_RIGHT;
        final long millis = Long.parseLong(steps[at].substring(1));
        final long down = android.os.SystemClock.uptimeMillis();
        dispatchKeyEvent(new KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0));
        row.postDelayed(new Runnable() {
            int repeat;
            @Override
            public void run() {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - down < millis) {
                    // Android waits 400 ms before the first repeat, then sends one every 50 ms.
                    dispatchKeyEvent(new KeyEvent(down, now, KeyEvent.ACTION_DOWN, code, ++repeat));
                    row.postDelayed(this, 50);
                } else {
                    dispatchKeyEvent(new KeyEvent(down, now, KeyEvent.ACTION_UP, code, 0));
                    row.postDelayed(() -> playHold(steps, at + 1), 500);
                }
            }
        }, 400);
    }

    private void closeRowGap() {
        int ms = prefs.animMillis();
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (ms == 0) v.setTranslationX(0f);
            else v.animate().translationX(0f).setStartDelay(0).setDuration(ms).setInterpolator(TileView.EASE).start();
        }
    }

    private void glideTo(TileView tile) {
        int index = row.indexOfChild(tile);
        if (index < 0) return; // the row was rebuilt since this was asked for: the tile has gone
        // Whole pixels: a tile resting on a fraction of a pixel is drawn blurred.
        float room = TileView.sweeping ? 0f : Math.round((prefs.zoom() - 1f) * tile.getWidth());
        int ms = TileView.sweeping ? 0 : prefs.animMillis();
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            float tx = i > index ? room : 0f;
            if (ms == 0) {
                v.animate().cancel();
                v.setTranslationX(tx);
            } else v.animate().translationX(tx).setStartDelay(0).setDuration(ms).setInterpolator(TileView.EASE).start();
        }
        // Normally the selected tile sits at a fixed spot on the left. Near the end of the row
        // the row stops with its last tile at the screen's right edge, and the highlight travels.
        View last = row.getChildAt(row.getChildCount() - 1);
        float maxScroll = Math.max(0f, last.getRight() + room + row.getPaddingLeft() - screenW);
        scrollTarget = Math.min(tile.getLeft() - row.getPaddingLeft(), maxScroll);
        if (prefs.scrollStiffness() == 0f || !row.isLaidOut()) {
            scrollPos = scrollTarget;
            scrollVel = 0f;
            row.setTranslationX(-scrollPos);
        } else if (!springRunning) {
            springRunning = true;
            lastFrameNanos = 0;
            Choreographer.getInstance().postFrameCallback(spring);
        }
    }

    /**
     * A critically damped spring, stepped once per display frame. Unlike a fixed-length animation
     * it keeps its speed when the target changes, so quick presses and a held button scroll as
     * one continuous movement.
     */
    private final Choreographer.FrameCallback spring = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long nanos) {
            float dt = lastFrameNanos == 0 ? 1f / 60f : Math.min(0.034f, (nanos - lastFrameNanos) / 1e9f);
            lastFrameNanos = nanos;
            float w = prefs.scrollStiffness();
            if (w == 0f) w = 17f;
            float x = scrollPos - scrollTarget;
            float decay = (float) Math.exp(-w * dt);
            float k = scrollVel + w * x;
            scrollPos = scrollTarget + (x + k * dt) * decay;
            scrollVel = (scrollVel - k * w * dt) * decay;
            if (Math.abs(scrollPos - scrollTarget) < 0.3f && Math.abs(scrollVel) < 2f) {
                scrollPos = Math.round(scrollTarget);
                scrollVel = 0f;
                springRunning = false;
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
            row.setTranslationX(-scrollPos);
        }
    };

    /** Moves between the corner buttons that are showing; stops at either end. */
    private void stepCorner(int delta) {
        int at = iconBox.indexOfChild(iconBox.getFocusedChild());
        for (int i = at + delta; i >= 0 && i < iconBox.getChildCount(); i += delta) {
            View v = iconBox.getChildAt(i);
            if (v.getVisibility() == View.VISIBLE && v.isFocusable()) {
                v.requestFocus();
                return;
            }
        }
    }

    /** The installed VPN app, if there is exactly one that can be opened; otherwise null. */
    private Intent vpnApp() {
        Intent found = null;
        for (android.content.pm.ResolveInfo ri : getPackageManager()
                .queryIntentServices(new Intent("android.net.VpnService"), 0)) {
            String pkg = ri.serviceInfo.packageName;
            Intent launch = getPackageManager().getLeanbackLaunchIntentForPackage(pkg);
            if (launch == null) launch = getPackageManager().getLaunchIntentForPackage(pkg);
            if (launch == null) continue;
            if (found != null && !pkg.equals(found.getPackage())) return null; // more than one: don't guess
            found = launch.setPackage(pkg);
        }
        return found;
    }

    /**
     * The VPN app's own logo as a single-colour shape for the corner tray, or null if it can't
     * be separated from its background. Modern app icons keep the logo on its own layer.
     */
    private Bitmap vpnLogo(String pkg) {
        try {
            android.graphics.drawable.Drawable icon = getPackageManager().getApplicationIcon(pkg);
            if (!(icon instanceof android.graphics.drawable.AdaptiveIconDrawable)) return null;
            android.graphics.drawable.Drawable logo =
                    ((android.graphics.drawable.AdaptiveIconDrawable) icon).getForeground();
            if (logo == null) return null;
            int size = 144;
            Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            // The logo layer has a wide empty margin; draw it oversized so the logo fills the bitmap.
            int extra = size / 3;
            logo.setBounds(-extra, -extra, size + extra, size + extra);
            logo.draw(new Canvas(bmp));
            int[] px = new int[size * size];
            bmp.getPixels(px, 0, size, 0, 0, size, size);
            int solid = 0;
            for (int p : px) if ((p >>> 24) > 128) solid++;
            float covered = solid / (float) px.length;
            // Nearly empty or nearly full means there is no usable outline.
            return covered < 0.04f || covered > 0.80f ? null : bmp;
        } catch (android.content.pm.PackageManager.NameNotFoundException | RuntimeException | OutOfMemoryError e) {
            return null;
        }
    }

    /** Opens the VPN app, or Android's VPN settings when there isn't one clear app to open. */
    private void openVpn() {
        Intent app = vpnApp();
        if (app != null) {
            app.setPackage(null);
            startSafely(app.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else {
            startSafely(new Intent("android.net.vpn.SETTINGS"));
        }
    }

    private void openNetworkSettings() {
        Intent wifi = new Intent(Settings.ACTION_WIFI_SETTINGS);
        if (wifi.resolveActivity(getPackageManager()) != null) startSafely(wifi);
        else startSafely(new Intent(Settings.ACTION_SETTINGS));
    }

    /** Moves the selection one tile along the row; stops at either end. */
    private void moveSelection(int delta) {
        int count = row.getChildCount();
        if (count == 0) return;
        int index = row.indexOfChild(row.getFocusedChild());
        int next = index < 0 ? 0 : Math.max(0, Math.min(count - 1, index + delta));
        if (next != index) row.getChildAt(next).requestFocus();
    }

    private void buildDrawerGrid() {
        // Rebuilding removes the selected tile, so note which app it was and select it again after.
        View focused = drawerGrid.getFocusedChild();
        final String keep = focused instanceof TileView ? ((TileView) focused).app.pkg : null;
        drawerGrid.removeAllViews();
        int columns = prefs.columns();
        drawerGrid.setColumnCount(columns);
        int usable = screenW - 2 * (int) (screenW * 0.055f);
        int gap = (int) (screenW * 0.016f);
        int tileW = (usable - gap * (columns - 1)) / columns;
        drawerDirty = false;
        // The apps on the home row, in the row's order, then everything else by name: under Watch,
        // Listen, Play and Apps and tools if grouping is on, otherwise in one list.
        List<Apps.App> shown = apps.visible(all);
        List<Apps.App> home = apps.homeApps(all), rest = new ArrayList<>(shown);
        rest.removeAll(home);
        drawerCount.setText(shown.size() + " apps  \u00B7  " + home.size() + " on the home row");
        List<List<Apps.App>> lists = new ArrayList<>();
        List<String> names = new ArrayList<>();
        lists.add(home);
        names.add("On your home row");
        if (prefs.drawerGroups()) {
            for (int g = 0; g < Apps.GROUP_NAMES.length; g++) {
                List<Apps.App> in = new ArrayList<>();
                for (Apps.App a : rest) if (a.group == g) in.add(a);
                lists.add(in);
                names.add(Apps.GROUP_NAMES[g]);
            }
        } else {
            lists.add(rest);
            names.add(home.isEmpty() ? "All apps" : "Everything else");
        }
        boolean first = true;
        // Tiles by visual row, so Up and Down can go to the row above or below, even a short one.
        List<List<TileView>> rows = new ArrayList<>();
        for (int group = 0; group < lists.size(); group++) {
            List<Apps.App> list = lists.get(group);
            if (list.isEmpty()) continue;
            // A heading clearly unlike an app name: a larger title beside a short bar in the
            // outline colour (softened), with a faint count of the apps under it.
            LinearLayout heading = new LinearLayout(this);
            heading.setOrientation(LinearLayout.HORIZONTAL);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            View bar = new View(this);
            bar.setBackgroundColor((prefs.accent() & 0x00FFFFFF) | 0xE6000000);
            int barH = (int) (screenH * 0.040f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(Math.max(3, (int) (screenH * 0.006f)), barH);
            blp.rightMargin = (int) (screenH * 0.014f);
            heading.addView(bar, blp);
            TextView title = text(screenH * 0.042f * bigTextScale(), 0xF2FFFFFF, "sans-serif-medium");
            title.setText(names.get(group));
            heading.addView(title);
            TextView count = text(screenH * 0.030f * bigTextScale(), subColour(), "sans-serif");
            count.setText(String.valueOf(list.size()));
            count.setPadding((int) (screenH * 0.014f), 0, 0, 0);
            heading.addView(count);
            heading.setContentDescription(names.get(group) + ", " + list.size() + (list.size() == 1 ? " app" : " apps"));
            if (android.os.Build.VERSION.SDK_INT >= 28) heading.setAccessibilityHeading(true);
            heading.setFocusable(false);
            heading.setPadding(0, first ? 0 : (int) (screenH * 0.040f), 0, (int) (screenH * 0.022f));
            first = false;
            GridLayout.LayoutParams hlp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(0, columns, GridLayout.FILL));
            hlp.width = usable;
            drawerGrid.addView(heading, hlp);
            for (int i = 0; i < list.size(); i++) {
                final Apps.App app = list.get(i);
                TileView tile = new TileView(this, app, prefs, tileW, 1, 1.25f, false);
                tile.capZoom(1.07f); // neighbours are close in the grid, so the selected tile grows less
                tile.setId(View.generateViewId());
                if (i % columns == 0) rows.add(new ArrayList<>());
                rows.get(rows.size() - 1).add(tile);
                // Selecting a group's first row brings its heading into view too.
                if (i < columns) tile.onFocused = () -> drawerScroll.post(() -> drawerScroll.smoothScrollTo(0,
                        Math.max(0, drawerGrid.getTop() + heading.getTop() - (int) (screenH * 0.02f))));
                tile.setOnClickListener(v -> launch(app));
                tile.setOnLongClickListener(v -> {
                    showDrawerTileMenu(app);
                    return true;
                });
                GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                        GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(i % columns));
                lp.rightMargin = (i % columns == columns - 1) ? 0 : gap;
                lp.bottomMargin = (int) (screenH * 0.030f);
                drawerGrid.addView(tile, lp);
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            List<TileView> line = rows.get(r);
            for (int c = 0; c < line.size(); c++) {
                if (r > 0) {
                    List<TileView> above = rows.get(r - 1);
                    line.get(c).setNextFocusUpId(above.get(Math.min(c, above.size() - 1)).getId());
                }
                if (r < rows.size() - 1) {
                    List<TileView> below = rows.get(r + 1);
                    line.get(c).setNextFocusDownId(below.get(Math.min(c, below.size() - 1)).getId());
                }
            }
        }
        List<TileView> made = new ArrayList<>();
        for (int i = 0; i < drawerGrid.getChildCount(); i++) {
            if (drawerGrid.getChildAt(i) instanceof TileView) made.add((TileView) drawerGrid.getChildAt(i));
        }
        TileView.bake(made);
        if (keep != null && overlay == DRAWER) {
            drawerGrid.post(() -> {
                for (int i = 0; i < drawerGrid.getChildCount(); i++) {
                    if (!(drawerGrid.getChildAt(i) instanceof TileView)) continue;
                    TileView t = (TileView) drawerGrid.getChildAt(i);
                    if (t.app.pkg.equals(keep)) {
                        t.requestFocus();
                        return;
                    }
                }
                focusFirst(drawerGrid);
            });
        }
    }

    private void focusRow() {
        row.post(() -> {
            View target = null;
            for (int i = 0; i < row.getChildCount(); i++) {
                TileView t = (TileView) row.getChildAt(i);
                if (t.app.pkg.equals(lastFocusedPkg)) target = t;
            }
            if (target == null && row.getChildCount() > 0) target = row.getChildAt(0);
            if (target != null) target.requestFocus();
        });
    }

    private static void focusFirst(ViewGroup group) {
        group.post(() -> {
            for (int i = 0; i < group.getChildCount(); i++) {
                View v = group.getChildAt(i);
                if (v.isFocusable()) {
                    v.requestFocus();
                    return;
                }
            }
        });
    }

    private void updateClock() {
        Date now = new Date();
        if (prefs.clock12h()) {
            // The am/pm marker sits small beside the digits.
            String time = new SimpleDateFormat("h:mm", Locale.getDefault()).format(now);
            String half = new SimpleDateFormat("a", Locale.getDefault()).format(now).toLowerCase(Locale.getDefault());
            android.text.SpannableString s = new android.text.SpannableString(time + " " + half);
            s.setSpan(new android.text.style.RelativeSizeSpan(0.36f), time.length(), s.length(), 0);
            clockView.setText(s);
        } else {
            clockView.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
        }
        dateView.setText(new SimpleDateFormat("EEEE d MMMM", Locale.getDefault()).format(now)
                .toUpperCase(Locale.getDefault()));
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        greetView.setText(hour < 5 ? "Good night" : hour < 12 ? "Good morning"
                : hour < 18 ? "Good afternoon" : "Good evening");
    }

    /** Shows or hides the greeting and the weather, and fills the weather in from the last reading. */
    private void updateCorner() {
        if (overlay == SETTINGS && "Get started".equals(settingsPage) && settingsOption == null && settingsGallery == 0
                && settingsList.findViewWithTag("setup_weather") != null && weather.place() != null
                && !String.valueOf(weather.place()).equals(lastGuidePlace)) {
            lastGuidePlace = weather.place();
            settingsList.post(() -> buildSettingsList("setup_weather"));
        }
        // Stays up while settings are open, so switching these on and off shows straight away.
        boolean drawerUp = overlay == DRAWER || (overlay == SETTINGS && settingsFrom == DRAWER);
        cornerBox.setVisibility(drawerUp ? View.GONE : View.VISIBLE);
        greetView.setVisibility(prefs.greeting() ? View.VISIBLE : View.GONE);
        boolean show = prefs.weather() && weather.hasReading();
        if (show && weatherRow.getVisibility() != View.VISIBLE) {
            weatherRow.setAlpha(0f); // arrives with a fade rather than popping in
            weatherRow.animate().alpha(1f).setDuration(420).start();
        }
        weatherRow.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;
        weatherIcon.set(weather.kind(), weather.day());
        updateStars();
        weatherText.setText(degrees(weather.tempC()));
        weatherWords.setText(weather.words());
        weatherRange.setText((weather.place() + "  \u00B7  H " + degrees(weather.highC()) + "  L "
                + degrees(weather.lowC())).toUpperCase(Locale.getDefault()));
    }

    private String degrees(float celsius) {
        return Math.round(prefs.fahrenheit() ? celsius * 9f / 5f + 32f : celsius) + "\u00B0";
    }

    /** Fetches the weather if it is switched on and the last reading has gone old. */
    private void refreshWeather() {
        if (!prefs.weather() || weatherBusy || !weather.due()) return;
        weatherBusy = true;
        new Thread(() -> {
            try {
                weather.refresh();
            } catch (IOException | RuntimeException ignored) {
                // No connection, or the service is down: keep the last reading until it goes stale.
            }
            runOnUiThread(() -> {
                weatherBusy = false;
                if (!isDestroyed()) updateCorner();
            });
        }, "weather").start();
    }

    /** Looks up a typed town name and, if it exists, shows its weather from now on. */
    private void setWeatherPlace(final String typed) {
        if (typed == null || typed.trim().isEmpty()) return;
        new Thread(() -> {
            String found = null;
            boolean failed = false;
            try {
                found = weather.choosePlace(typed);
                if (found != null) weather.refresh();
            } catch (IOException | RuntimeException e) {
                failed = true;
            }
            final String name = found;
            final boolean offline = failed && name == null;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                notice(offline ? "Couldn't reach the weather service"
                        : name == null ? "Couldn't find a town called " + typed.trim()
                        : "Weather set to " + name);
                updateCorner();
                if (overlay == SETTINGS && Prefs.CLOCK.equals(settingsPage) && settingsOption == null) {
                    buildSettingsList("weather_place");
                }
            });
        }, "weather").start();
    }

    /** The dark plate with a fine light edge that the launcher's cards and messages sit on. */
    private GradientDrawable cardBackground(float radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(radius);
        bg.setColor(prefs.highContrast() ? 0xFF000000 : 0xF2171A20);
        bg.setStroke(Math.max(1, (int) (screenH * 0.0014f)), prefs.highContrast() ? 0x66FFFFFF : 0x2EFFFFFF);
        return bg;
    }

    /** True once Android's question (or anything else) has covered this screen with the hint up. */
    private boolean hintWasCovered;

    /**
     * Android's question opens with Cancel selected, so OK alone would turn the update down. The
     * hint stays up behind the question until this screen is back in front. The Shield's box
     * (and others on Android 11 and older) has Install on the right; Fire TV and newer Android
     * lay theirs out differently, so those only name the choice.
     */
    private final Updater.Listener askingUpdate = () -> row.post(() -> {
        if (isDestroyed()) return;
        hintWasCovered = false;
        String which = Build.VERSION.SDK_INT >= 31 ? "choose Update, not Cancel"
                : isFireTv() ? "choose Install, not Cancel"
                : "choose INSTALL (press Right, then OK)";
        stickyNotice("Updating Hush to " + Updater.latestVersion + ": " + which);
    });

    /** True when an update nobody asked for may be handed to Android: home screen up, nothing open. */
    private boolean quietForUpdate() {
        boolean idle = overlay == NONE || (overlay == SETTINGS && "Get started".equals(settingsPage));
        return resumed && idle && !menuOpen && moving == null && !isDestroyed();
    }

    /** Takes the Install hint down once Android has its answer, and says so if the answer was Cancel. */
    private void updateAnswered() {
        if (isDestroyed()) return;
        if (noticeSticky && !Updater.awaitingAnswer) clearStickyNotice();
        if (Updater.failedPending) {
            Updater.failedPending = false;
            notice("Hush couldn't update itself. Try Settings \u2192 System \u2192 Updates");
            refreshUpdateRow();
        }
        if (Updater.declined) {
            Updater.declined = false;
            notice(prefs.autoInstall() ? "Update not installed. Hush will offer it again tomorrow"
                    : "Update not installed");
            refreshUpdateRow();
        }
    }

    /** True while a message is up that stays until it is taken down (see {@link #stickyNotice}). */
    private boolean noticeSticky;

    /** A message that stays until {@link #clearStickyNotice}, or until another message replaces it. */
    private void stickyNotice(final String message) {
        notice(message);
        runOnUiThread(() -> {
            if (isDestroyed() || noticeView == null) return;
            noticeView.removeCallbacks(hideNotice);
            noticeSticky = true;
            // Safety net: never left up for good if Android's answer is somehow missed.
            noticeView.postDelayed(hideNotice, 5 * 60_000L);
        });
    }

    private void clearStickyNotice() {
        if (!noticeSticky || noticeView == null) return;
        noticeSticky = false;
        noticeView.removeCallbacks(hideNotice);
        noticeView.post(hideNotice);
    }

    /** Shows a short message for a few seconds, then fades it away. */
    private void notice(final String message) {
        runOnUiThread(() -> {
            if (isDestroyed() || noticeView == null) return;
            noticeSticky = false;
            noticeView.removeCallbacks(hideNotice);
            noticeView.animate().cancel();
            noticeView.setText(message);
            // Centred in the part of the screen the settings panel leaves free.
            noticeView.setTranslationX(overlay == SETTINGS ? -screenW * PANEL / 2f : 0f);
            if (noticeView.getVisibility() != View.VISIBLE) {
                noticeView.setAlpha(0f);
                noticeView.setTranslationY(screenH * 0.012f);
                noticeView.setVisibility(View.VISIBLE);
            }
            noticeView.animate().alpha(1f).translationY(0f).setDuration(220).start();
            noticeView.postDelayed(hideNotice, 2200 + Math.min(2800, message.length() * 45L));
        });
    }

    /** Asks for the town with the TV's on-screen keyboard. */
    private void askWeatherPlace() {
        askText("Weather town", "Type a town or city, then press the keyboard's done key. Back cancels.",
                "Town or city", weather.place(), android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS, 0, this::setWeatherPlace);
    }

    interface TextAnswer {
        void accept(String text);
    }

    /**
     * Asks for a line of text with the TV's on-screen keyboard; {@code then} gets it when the
     * keyboard's done key is pressed. {@code maxLength} 0 = no limit.
     */
    private void askText(String heading, String help, String boxHint, String initial, int inputType,
                         int maxLength, final TextAnswer then) {
        final android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        FrameLayout back = new FrameLayout(this);
        back.setBackgroundColor(0x99000000);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (screenW * 0.022f);
        card.setPadding(pad, (int) (screenH * 0.036f), pad, (int) (screenH * 0.032f));
        card.setBackground(cardBackground(screenH * 0.030f));
        card.setElevation(screenH * 0.03f);

        TextView title = text(screenH * 0.038f * bigTextScale(), 0xFFFFFFFF, "sans-serif-light");
        title.setText(heading);
        card.addView(title);
        TextView hint = text(screenH * 0.021f * prefs.textScale(), subColour(), "sans-serif");
        hint.setText(help);
        hint.setPadding(0, (int) (screenH * 0.008f), 0, (int) (screenH * 0.024f));
        card.addView(hint);

        final android.widget.EditText box = new android.widget.EditText(this);
        box.setSingleLine(true);
        box.setHint(boxHint);
        box.setHintTextColor(0x66FFFFFF);
        box.setTextColor(0xFFFFFFFF);
        box.setTextSize(TypedValue.COMPLEX_UNIT_PX, screenH * 0.032f * prefs.textScale());
        box.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        box.setInputType(inputType);
        if (maxLength > 0) box.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(maxLength)});
        box.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        GradientDrawable field = new GradientDrawable();
        field.setCornerRadius(screenH * 0.016f);
        field.setColor(0xFF262B34);
        field.setStroke(Math.max(2, (int) (screenH * 0.0028f)), prefs.accent());
        box.setBackground(field);
        int fx = (int) (screenW * 0.012f), fy = (int) (screenH * 0.016f);
        box.setPadding(fx, fy, fx, fy);
        if (initial != null) {
            box.setText(initial);
            box.selectAll(); // so typing replaces the old text
        }
        card.addView(box, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // In the upper part of the screen, clear of the keyboard that rises from the bottom.
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams((int) (screenW * 0.42f),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cardLp.topMargin = (int) (screenH * 0.12f);
        back.addView(card, cardLp);
        dialog.setContentView(back);
        box.setOnEditorActionListener((v, action, event) -> {
            // Some keyboards send both a key down and up; answer only once.
            if (!dialog.isShowing()) return true;
            dialog.dismiss();
            then.accept(box.getText().toString());
            return true;
        });
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
                            | android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
        }
        // The settings rows behind would show through as half-words: hide them while it is open.
        // (Faded rather than hidden, so the selected row keeps its focus for afterwards.)
        if (settingsPanel != null) settingsPanel.setAlpha(0f);
        dialog.setOnDismissListener(d -> {
            if (settingsPanel != null) settingsPanel.setAlpha(1f);
            askClosed(dialog);
        });
        dismissAsk(); // never two questions at once
        askDialog = dialog;
        dialog.show();
        box.requestFocus();
    }

    /** Closes the question on screen, if any, without answering it. */
    private void dismissAsk() {
        android.app.Dialog open = askDialog;
        askDialog = null;
        if (open != null && open.isShowing()) open.dismiss();
    }

    /**
     * A question has closed. Android reports this a moment later, by when the next question of
     * a pair (a new PIN, typed twice) may already be up, so only the one that closed is let go.
     * A question asked from a tile's menu leaves nothing selected behind it: select the tile.
     */
    private void askClosed(android.app.Dialog closed) {
        if (askDialog == closed) askDialog = null;
        selectIfNone(menuApp == null ? null : menuApp.pkg);
    }

    /**
     * After a tile's menu has done its work, or a question has closed: if that left nothing
     * selected on the home row or in All apps, selects the tile it was about (or the nearest
     * thing to it). Does nothing while a menu, a move, a question or the settings panel is up.
     */
    private void selectIfNone(final String pkg) {
        row.post(() -> {
            if (isDestroyed() || menuOpen || moving != null || askDialog != null) return;
            if (overlay == DRAWER) {
                if (!drawer.hasFocus()) focusDrawerTile(pkg); // falls back to the first tile if it has gone
            } else if (overlay == NONE && !row.hasFocus() && !iconBox.hasFocus()) focusRow();
        });
    }

    private static final int PIN_INPUT = android.text.InputType.TYPE_CLASS_NUMBER
            | android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD;

    /** Asks for the kids mode PIN and runs {@code then} if it is right. Three wrong tries: a 30-second wait. */
    private void askPin(String heading, final Runnable then) {
        long wait = pinLockedUntil - android.os.SystemClock.elapsedRealtime();
        if (wait > 0) {
            notice("Too many tries. Wait " + ((wait + 999) / 1000) + " seconds");
            return;
        }
        askText(heading, "Type the 4-number PIN, then press done. Back cancels.", "PIN", null,
                PIN_INPUT, 4, typed -> {
                    if (apps.checkPin(typed)) {
                        pinTries = 0;
                        then.run();
                    } else if (++pinTries >= 3) {
                        pinTries = 0;
                        pinLockedUntil = android.os.SystemClock.elapsedRealtime() + 30_000L;
                        notice("Wrong PIN. Wait 30 seconds");
                    } else {
                        notice("Wrong PIN");
                    }
                });
    }

    /** Asks for a new PIN twice and saves it. */
    private void chooseNewPin(final Runnable then) {
        askText("Choose a PIN", "Type 4 numbers, then press done. Back cancels.", "New PIN", null,
                PIN_INPUT, 4, first -> {
                    if (!first.matches("[0-9]{4}")) {
                        notice("The PIN must be 4 numbers");
                        return;
                    }
                    askText("Type it again", "The same 4 numbers, then press done.", "PIN again", null,
                            PIN_INPUT, 4, second -> {
                                if (!first.equals(second)) {
                                    notice("The PINs didn't match");
                                    return;
                                }
                                apps.setPin(first);
                                notice("PIN saved");
                                if (then != null) then.run();
                            });
                });
    }

    private void setKidsMode(boolean on) {
        if (on && apps.kidsApps().isEmpty()) {
            notice("Kids mode needs at least one app");
            return;
        }
        apps.setKidsOn(on);
        buildRow();
        drawerDirty = true;
        notice(on ? "Kids mode is on" : "Kids mode is off");
        if (overlay == SETTINGS && "Kids mode".equals(settingsPage) && settingsOption == null) {
            buildSettingsList("kids_on");
        }
    }

    /** Set while Kids mode is being set up: Back from the apps list goes on to the PIN. */
    private boolean kidsSetup;

    /** Turning Kids mode on: first the apps, then the PIN, then on. Never with no apps. */
    private void continueKidsSetup() {
        if (apps.kidsApps().isEmpty()) {
            kidsSetup = true;
            settingsAppPick = 1;
            buildSettingsList(null);
        } else if (!apps.hasPin()) chooseNewPin(() -> setKidsMode(true));
        else setKidsMode(true);
    }

    private void buildKidsRows() {
        settingsHint.setText("Only the chosen apps show. Settings need the PIN.");
        final boolean on = apps.kidsOn();
        final boolean ready = apps.hasPin() && !apps.kidsApps().isEmpty();
        settingsList.addView(row(-1, "Kids mode", on || ready ? null : "OK walks you through choosing apps and a PIN",
                on ? "On" : ready ? "Off" : "Off \u2014 set up", "kids_on", v -> {
            if (on) askPin("Enter the PIN", () -> setKidsMode(false));
            else continueKidsSetup();
        }));
        settingsList.addView(row(-1, "Kids' apps", "The apps on the home row in kids mode",
                apps.kidsApps().size() + OPENS, "kids_apps", v -> {
                    settingsAppPick = 1;
                    buildSettingsList(null);
                }));
        settingsList.addView(row(-1, "Change PIN", apps.hasPin() ? null : "No PIN set yet", "\u203A", "kids_pin",
                v -> {
                    if (apps.hasPin()) askPin("Current PIN", () -> chooseNewPin(null));
                    else chooseNewPin(null);
                }));
    }

    /** The kids' apps chooser (OK ticks or unticks) or the hidden apps list (OK shows it again). */
    private void buildAppPick(String focusTag) {
        final boolean kids = settingsAppPick == 1;
        settingsTitle.setText(kids && kidsSetup ? "Choose the apps" : kids ? "Kids' apps" : "Hidden apps");
        settingsHint.setText(kids && kidsSetup ? "Pick at least one app, then press Back."
                : kids ? "OK adds or removes an app. Back when done."
                : "OK shows an app again. Back when done.");
        List<String> chosen = kids ? apps.kidsApps() : apps.hiddenApps();
        boolean any = false;
        for (final Apps.App app : all) {
            if (app.component == null || (!kids && !chosen.contains(app.pkg))) continue;
            any = true;
            settingsList.addView(row(-1, app.label, null, kids && chosen.contains(app.pkg) ? "\u2713" : "",
                    "app:" + app.pkg, v -> {
                        if (kids) {
                            List<String> now = apps.kidsApps();
                            if (!now.remove(app.pkg)) now.add(app.pkg);
                            apps.setKidsApps(now);
                        } else {
                            apps.setHidden(app.pkg, false);
                            notice(app.label + " is shown again");
                        }
                        buildRow();
                        buildSettingsList("app:" + app.pkg);
                    }));
        }
        if (!any) settingsList.addView(row(-1, "No hidden apps", "Hold OK on an app in All apps to hide it",
                "", "app:", null));
        focusTagged(focusTag);
    }

    /** Gives an app a new name on its tile; an empty name puts its own back. */
    private void askRename(final Apps.App app) {
        askText("Rename", "Type a new name, then press done. Leave it empty for the app's own name.",
                "Name", app.label, android.text.InputType.TYPE_CLASS_TEXT
                        | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS, 40, typed -> {
                    apps.setLabel(app.pkg, typed);
                    loadApps(false);
                    notice(typed.trim().isEmpty() ? "Name put back" : "Renamed");
                });
    }

    /** Between ten at night and seven in the morning. */
    private static boolean isNight() {
        int hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY);
        return hour >= 22 || hour < 7;
    }

    // ---------------------------------------------------------------- ambient

    /** Starts the idle countdown again; called on every key press and whenever the screen changes. */
    private void restartAmbientTimer() {
        row.removeCallbacks(goAmbient);
        long wait = prefs.ambientMillis();
        if (wait > 0 && resumed) row.postDelayed(goAmbient, wait);
    }

    /** Nobody has touched the remote for a while: fade the tiles and corner buttons away. */
    private void enterAmbient() {
        if (ambient || !resumed || overlay != NONE || menuOpen || moving != null) return;
        ambient = true;
        updateStars();
        rowScroll.animate().alpha(0f).setDuration(1200).start();
        glowView.animate().alpha(0f).setDuration(1200).start();
        iconCol.animate().alpha(0f).setDuration(1200).start();
    }

    /** Brings the tiles back. Returns true if they had been hidden. */
    private boolean leaveAmbient() {
        if (!ambient) return false;
        ambient = false;
        updateStars();
        rowScroll.animate().alpha(1f).setDuration(260).start();
        if (row.getFocusedChild() != null && prefs.colourGlow() != 0) glowView.animate().alpha(1f).setDuration(260).start();
        iconCol.animate().alpha(1f).setDuration(260).start();
        return true;
    }

    // ---------------------------------------------------------------- panels

    private void showOverlay(int which) {
        if (which == overlay) return;
        if (apps.kidsOn() && which == DRAWER) {
            // Settings opened from all apps return home instead.
            if (overlay == SETTINGS) showOverlay(NONE);
            else notice("Kids mode is on");
            return;
        }
        if (apps.kidsOn() && which == SETTINGS && !kidsUnlocked) {
            askPin("Enter the PIN", () -> {
                kidsUnlocked = true;
                showOverlay(SETTINGS);
            });
            return;
        }
        if (which != SETTINGS) kidsUnlocked = false;
        if (which == NONE && guideReturn && overlay == DRAWER) {
            guideReturn = false;
            showOverlay(NONE);
            showOverlay(SETTINGS);
            settingsPage = "Get started";
            buildSettingsList("setup_apps");
            return;
        }
        if (overlay == SETTINGS && settingsGallery != 0) closeGallery(); // drop any unsaved preview
        // Settings left some other way than Back (Home, say): a guide step's way back is forgotten.
        if (overlay == SETTINGS) guideReturn = false;
        // Back from settings to All apps returns to the tile the person was on: the one whose
        // picture was being chosen, or the one selected when settings opened.
        final String returnTo = overlay == SETTINGS && which == DRAWER && settingsFrom == DRAWER
                ? (galleryApp != null ? galleryApp.pkg : drawerReturnPkg) : null;
        if (which == SETTINGS) {
            View on = overlay == DRAWER ? drawerGrid.getFocusedChild() : null;
            drawerReturnPkg = on instanceof TileView ? ((TileView) on).app.pkg : null;
            galleryApp = null; // set again straight after this by the tile picture chooser
            settingsFrom = overlay;
            settingsPage = null;
            settingsOption = null;
            settingsBootPick = false;
        settingsAppPick = 0;
        kidsSetup = false;
            restoreArmed = false;
            resetArmed = false;
            settingsGallery = 0;
        }
        overlay = which;
        updateSelectedPreview();
        applyFocusability();
        // The drawer stays up behind the settings panel when settings were opened from it.
        boolean drawerShown = which == DRAWER || (which == SETTINGS && settingsFrom == DRAWER);
        // Hidden but still laid out, so that showing it has no measuring or layout left to do.
        drawer.setVisibility(drawerShown ? View.VISIBLE : View.INVISIBLE);
        // The drawer sits on the dimmed wallpaper, so the home row and clock step aside for it.
        rowScroll.setVisibility(drawerShown ? View.INVISIBLE : View.VISIBLE);
        topBar.setVisibility(drawerShown ? View.INVISIBLE : View.VISIBLE);
        updateCorner();
        updateStars(); // the sky effect rests while All apps covers it
        if (which != NONE) {
            // No tile is selected now, so close the gap that was left for the selected tile's zoom.
            for (int i = 0; i < row.getChildCount(); i++) row.getChildAt(i).animate().translationX(0f).setStartDelay(0).start();
        }
        settings.setVisibility(which == SETTINGS ? View.VISIBLE : View.GONE);
        if (which != SETTINGS) settingsList.removeAllViews(); // lets go of any thumbnails it was showing
        if (which == NONE) queueDrawerPrebuild();
        FrameLayout.LayoutParams barLp = (FrameLayout.LayoutParams) topBar.getLayoutParams();
        barLp.rightMargin = (int) (screenW * 0.045f) + (which == SETTINGS ? (int) (screenW * PANEL) : 0);
        topBar.setLayoutParams(barLp);
        FrameLayout.LayoutParams cornerLp = (FrameLayout.LayoutParams) cornerBox.getLayoutParams();
        cornerLp.rightMargin = cornerLp.leftMargin + (which == SETTINGS ? (int) (screenW * PANEL) : 0);
        cornerBox.setLayoutParams(cornerLp);
        int ms = prefs.animMillis();
        if (which == DRAWER) {
            if (drawerDirty) buildDrawerGrid();
            if (returnTo == null) drawerScroll.scrollTo(0, 0);
            if (ms > 0) {
                drawer.setAlpha(0f);
                drawerScroll.setTranslationY(screenH * 0.04f);
                drawer.animate().alpha(1f).setDuration(ms).start();
                drawerScroll.animate().translationY(0f).setDuration(ms + 60).setInterpolator(TileView.EASE).start();
            } else {
                drawer.setAlpha(1f);
            }
            if (returnTo != null) {
                focusDrawerTile(returnTo); // the first tile instead, if that app has gone
            } else {
                focusFirst(drawerGrid);
                drawerScroll.post(() -> drawerScroll.scrollTo(0, 0)); // the top heading, not just its first tile
            }
        } else if (which == SETTINGS) {
            warming = false;
            settings.setAlpha(1f);
            buildSettingsList(null);
            View panel = settings.getChildAt(0);
            if (ms > 0) {
                panel.setTranslationX(screenW * PANEL);
                panel.animate().translationX(0f).setDuration(ms + 60).setInterpolator(TileView.EASE).start();
            } else {
                panel.setTranslationX(0f);
            }
        } else {
            focusRow();
        }
    }

    /** Only the layer the user is actually in may hold focus; everything behind it is blocked. */
    private void applyFocusability() {
        boolean home = overlay == NONE && !menuOpen;
        row.setDescendantFocusability(home ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        drawer.setDescendantFocusability(overlay == DRAWER && !menuOpen
                ? ViewGroup.FOCUS_AFTER_DESCENDANTS : ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        gearIcon.setFocusable(home);
        appsIcon.setFocusable(home);
        netIcon.setFocusable(home);
        vpnIcon.setFocusable(home && vpnIcon.getVisibility() == View.VISIBLE);
    }

    // ---------------------------------------------------------------- menu

    /** One entry in a tile's menu. */
    private static final class MenuItem {
        final String label;
        final Runnable action;

        MenuItem(String label, Runnable action) {
            this.label = label;
            this.action = action;
        }
    }

    private View buildMenu() {
        menuLayer = new FrameLayout(this);
        menuLayer.setBackgroundColor(0x66000000);
        menuLayer.setVisibility(View.GONE);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (screenW * 0.012f);
        card.setPadding(pad, (int) (screenH * 0.030f), pad, (int) (screenH * 0.024f));
        GradientDrawable bg = new GradientDrawable();
        bg.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        bg.setColors(new int[]{0xFA171B23, 0xFA0D0F14});
        bg.setStroke(Math.max(1, (int) (screenH * 0.0014f)), 0x29FFFFFF);
        bg.setCornerRadius(screenH * 0.028f);
        card.setBackground(bg);
        card.setElevation(screenH * 0.03f);
        menuTitle = text(screenH * 0.036f, 0xFFFFFFFF, "sans-serif-light");
        menuTitle.setPadding((int) (screenW * 0.010f), 0, 0, (int) (screenH * 0.016f));
        card.addView(menuTitle);
        menuList = new LinearLayout(this);
        menuList.setOrientation(LinearLayout.VERTICAL);
        card.addView(menuList);
        menuLayer.addView(card, new FrameLayout.LayoutParams((int) (screenW * 0.26f),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        return menuLayer;
    }

    /** Shows a small menu over whatever is on screen. Back closes it without doing anything. */
    private void showMenu(String title, Apps.App about, List<MenuItem> items) {
        menuApp = about;
        menuTitle.setText(title);
        menuList.removeAllViews();
        for (final MenuItem item : items) {
            menuList.addView(row(-1, item.label, null, "", null, v -> {
                closeMenu(false);
                // The menu held the selection. On the home row it goes straight back to the
                // menu's own tile, or Android would hand it to a corner button and the action
                // (a move, say) would then be working with nothing selected on the row.
                if (overlay == NONE && about != null) {
                    for (int i = 0; i < row.getChildCount(); i++) {
                        View t = row.getChildAt(i);
                        if (t instanceof TileView && ((TileView) t).app.pkg.equals(about.pkg)) {
                            t.requestFocus();
                            break;
                        }
                    }
                }
                item.action.run();
                // Closing the menu took the selection with it. Unless the action put it
                // somewhere itself (or opened settings, a question or a move), give it back.
                selectIfNone(about == null ? null : about.pkg);
            }));
        }
        menuOpen = true;
        applyFocusability();
        menuLayer.setVisibility(View.VISIBLE);
        View card = menuLayer.getChildAt(0);
        placeMenu(card, about);
        // The tile the menu is for keeps its selected look while the selection is in the menu.
        menuTile = null;
        android.view.ViewGroup tiles = overlay == DRAWER ? drawerGrid : overlay == NONE ? row : null;
        for (int i = 0; about != null && tiles != null && i < tiles.getChildCount(); i++) {
            View v = tiles.getChildAt(i);
            if (v instanceof TileView && ((TileView) v).app.pkg.equals(about.pkg)) menuTile = (TileView) v;
        }
        if (menuTile != null) menuTile.setHeld(true);
        int ms = prefs.animMillis();
        if (ms > 0) {
            menuLayer.setAlpha(0f);
            menuLayer.animate().alpha(1f).setDuration(ms).start();
            // Grows out of the tile it belongs to as the screen behind dims.
            card.setScaleX(0.90f);
            card.setScaleY(0.90f);
            card.animate().scaleX(1f).scaleY(1f).setDuration(ms + 40).setInterpolator(TileView.EASE).start();
        }
        focusFirst(menuList);
    }

    /** @param refocus put the selection back on the tile the menu was for (false when an action follows) */
    /**
     * Puts the menu beside the tile it is for: above a tile in the lower half of the screen,
     * below one in the upper half, lined up with the tile's left edge where there is room.
     */
    private void placeMenu(View card, Apps.App about) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) card.getLayoutParams();
        View tile = null;
        android.view.ViewGroup from = overlay == DRAWER ? drawerGrid : overlay == NONE ? row : null;
        for (int i = 0; about != null && from != null && i < from.getChildCount(); i++) {
            View v = from.getChildAt(i);
            if (v instanceof TileView && ((TileView) v).app.pkg.equals(about.pkg)) tile = v;
        }
        if (tile == null || !tile.isLaidOut()) {
            lp.gravity = Gravity.CENTER;
            lp.leftMargin = lp.topMargin = 0;
            card.setLayoutParams(lp);
            card.setPivotX(lp.width / 2f);
            return;
        }
        card.measure(View.MeasureSpec.makeMeasureSpec(lp.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int cardH = card.getMeasuredHeight(), gap = (int) (screenH * 0.022f), edge = (int) (screenW * 0.03f);
        int[] at = new int[2];
        tile.getLocationOnScreen(at);
        float shownW = tile.getWidth() * tile.getScaleX(), shownH = tile.getHeight() * tile.getScaleY();
        float tileTop = at[1], tileBottom = at[1] + shownH;
        boolean above = tileTop + shownH / 2f > screenH / 2f;
        int top = above ? (int) (tileTop - gap - cardH) : (int) (tileBottom + gap);
        int left = Math.max(edge, Math.min(at[0], screenW - edge - lp.width));
        // No room above or below (a tall menu by a tile in the middle): sit beside the tile.
        if (top < edge || top + cardH > screenH - edge) {
            top = Math.max(edge, Math.min((int) (tileTop + shownH / 2f - cardH / 2f), screenH - edge - cardH));
            left = at[0] + shownW + gap + lp.width <= screenW - edge ? (int) (at[0] + shownW + gap)
                    : (int) (at[0] - gap - lp.width);
            left = Math.max(edge, left);
        }
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.leftMargin = left;
        lp.topMargin = top;
        card.setLayoutParams(lp);
        card.setPivotX(Math.max(0f, Math.min(lp.width, at[0] + shownW / 2f - left)));
        card.setPivotY(above ? cardH : 0f);
    }

    private void closeMenu(boolean refocus) {
        if (!menuOpen) return;
        menuOpen = false;
        if (menuTile != null) menuTile.setHeld(false);
        menuTile = null;
        menuLayer.setVisibility(View.GONE);
        applyFocusability();
        if (!refocus) return;
        if (overlay == DRAWER) focusDrawerTile(menuApp == null ? null : menuApp.pkg);
        else if (overlay == NONE) focusRow();
    }

    private void focusDrawerTile(final String pkg) {
        drawerGrid.post(() -> {
            for (int i = 0; i < drawerGrid.getChildCount(); i++) {
                if (!(drawerGrid.getChildAt(i) instanceof TileView)) continue;
                TileView t = (TileView) drawerGrid.getChildAt(i);
                if (t.app.pkg.equals(pkg)) {
                    t.requestFocus();
                    return;
                }
            }
            focusFirst(drawerGrid);
        });
    }

    // ---------------------------------------------------------------- moving a tile

    /**
     * Picks a home tile up: left and right carry it along the row, OK puts it down, and Back
     * puts it back where it was picked up.
     */
    private void startMove(Apps.App app) {
        moving = app.pkg;
        moveBefore = apps.homePackages();
        lastFocusedPkg = app.pkg;
        moveHint.setVisibility(View.VISIBLE);
        buildRow();
    }

    private void endMove() {
        moving = null;
        moveBefore = null;
        moveHint.setVisibility(View.GONE);
        buildRow();
    }

    /** Back during a move: the row goes back to the order it had, with the tile still selected. */
    private void cancelMove() {
        if (moveBefore != null) saveHome(moveBefore);
        lastFocusedPkg = moving;
        endMove();
    }

    private void carry(int delta) {
        List<String> home = apps.homePackages();
        List<String> shown = installedHome();
        int at = shown.indexOf(moving), to = at + delta;
        if (at < 0 || to < 0 || to >= shown.size()) return;
        swap(home, moving, shown.get(to));
        saveHome(home);
        buildRow();
    }

    private void fadeIn(View v) {
        int ms = prefs.animMillis();
        if (ms == 0) {
            v.setAlpha(1f);
            return;
        }
        v.setAlpha(0f);
        v.animate().alpha(1f).setDuration(ms).withLayer().start();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        restartAmbientTimer();
        if (ambient) {
            // The first press only brings the tiles back, whatever the button.
            if (e.getAction() == KeyEvent.ACTION_UP) leaveAmbient();
            return true;
        }
        // A held direction button repeats about twenty times a second: faster than each tile's
        // animation can play, so everything is restarted mid-way and it looks rushed. The repeats
        // are thinned to a steady pace that lets each step finish most of its movement.
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() > 0) {
            int held = e.getKeyCode();
            if (held == KeyEvent.KEYCODE_DPAD_LEFT || held == KeyEvent.KEYCODE_DPAD_RIGHT
                    || held == KeyEvent.KEYCODE_DPAD_UP || held == KeyEvent.KEYCODE_DPAD_DOWN) {
                long now = android.os.SystemClock.uptimeMillis();
                if (now - lastSideStep < prefs.holdStepMillis()) return true;
                lastSideStep = now;
            }
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN) {
            int code = e.getKeyCode();
            if (menuOpen) {
                // Only up, down and OK mean anything in a menu; Back closes it.
                if (code == KeyEvent.KEYCODE_BACK) closeMenu(true);
                if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_DPAD_LEFT
                        || code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_MENU) return true;
                return super.dispatchKeyEvent(e);
            }
            if (moving != null) {
                if (code == KeyEvent.KEYCODE_DPAD_LEFT) carry(-1);
                else if (code == KeyEvent.KEYCODE_DPAD_RIGHT) carry(1);
                else if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) endMove();
                else if (code == KeyEvent.KEYCODE_BACK) cancelMove();
                boolean ours = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                        || code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN
                        || code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
                        || code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU;
                if (ours) return true;
            }
            if (overlay == NONE && moving == null && lastAppKey(code)) {
                if (e.getRepeatCount() == 0) reopenLastApp();
                return true;
            }
            boolean onCorner = iconBox.hasFocus();
            if (overlay == NONE && onCorner) {
                // On the corner buttons: left and right move between them, Down or Back returns
                // to the row, Menu opens all apps, and OK falls through to press the button.
                // Anything else (OK, volume, media keys) is left alone.
                if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BACK) {
                    focusRow();
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT) {
                    stepCorner(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    return true;
                } else if (code == KeyEvent.KEYCODE_MENU) {
                    showOverlay(DRAWER);
                    return true;
                } else if (code == KeyEvent.KEYCODE_DPAD_UP) {
                    return true;
                }
            } else if (overlay == NONE && (code == KeyEvent.KEYCODE_MENU
                    || (code == KeyEvent.KEYCODE_DPAD_DOWN && prefs.downOpensDrawer()))) {
                showOverlay(DRAWER);
                return true;
            } else if (overlay == NONE && code == KeyEvent.KEYCODE_DPAD_DOWN) {
                return true; // nothing below the row
            } else if (overlay == NONE && code == KeyEvent.KEYCODE_DPAD_UP) {
                // With the corner buttons hidden, Up is the only way left to reach all apps.
                if (prefs.statusIcons()) appsIcon.requestFocus();
                else showOverlay(DRAWER);
                return true;
            }
            if (overlay == NONE && (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                moveSelection(code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                return true;
            }
            if (code == KeyEvent.KEYCODE_BACK) {
                if (overlay == SETTINGS && settingsGallery == 2) {
                    settingsGallery = 1; // back from "add a picture" to the gallery
                    buildSettingsList(null);
                } else if (overlay == SETTINGS && settingsGallery == 1) {
                    closeGallery();
                    buildSettingsList("wallpaper");
                } else if (overlay == SETTINGS && settingsGallery == 6) {
                    settingsGallery = 5; // back from a source's pictures to the list of sources
                    onlineGeneration++;
                    buildSettingsList("src:" + onlineSource);
                } else if (overlay == SETTINGS && settingsGallery == 5) {
                    settingsGallery = 1;
                    buildSettingsList(null);
                } else if (overlay == SETTINGS && settingsGallery == 3) {
                    closeGallery();
                    buildSettingsList("icon_pack");
                } else if (overlay == SETTINGS && settingsGallery == 4) {
                    showOverlay(settingsFrom); // the tile picker was opened straight from a tile
                } else if (overlay == SETTINGS && settingsAppPick != 0) {
                    String tag = settingsAppPick == 1 ? "kids_apps" : "hidden";
                    boolean setup = settingsAppPick == 1 && kidsSetup;
                    settingsAppPick = 0;
                    kidsSetup = false;
                    if (setup) {
                        buildSettingsList("kids_on");
                        if (apps.kidsApps().isEmpty()) notice("Kids mode needs at least one app");
                        else continueKidsSetup();
                    } else buildSettingsList(tag);
                } else if (overlay == SETTINGS && settingsBootPick) {
                    settingsBootPick = false;
                    buildSettingsList("boot");
                } else if (overlay == SETTINGS && settingsOption != null) {
                    String key = settingsOption.key; // back to the setting it came from
                    settingsOption = null;
                    buildSettingsList(key);
                } else if (overlay == SETTINGS && Prefs.MORE_SELECTED.equals(settingsPage)) {
                    settingsPage = Prefs.SELECTED; // back from More to the Selected app page
                    buildSettingsList("sel_more");
                } else if (overlay == SETTINGS && Prefs.MORE_WALLPAPER.equals(settingsPage)) {
                    settingsPage = "Wallpaper"; // back from More to the Wallpaper page
                    buildSettingsList("wp_more");
                } else if (overlay == SETTINGS && guideReturn && "Privacy".equals(settingsPage)) {
                    guideReturn = false; // Privacy was opened from the guide's step 5: back to it
                    settingsPage = "Get started";
                    buildSettingsList("setup_privacy");
                } else if (overlay == SETTINGS && settingsPage != null) {
                    String page = settingsPage; // back to the category it came from
                    settingsPage = null;
                    restoreArmed = false;
                    resetArmed = false;
                    buildSettingsList(page);
                } else if (overlay == SETTINGS) showOverlay(settingsFrom);
                else if (overlay == DRAWER) showOverlay(NONE);
                return true; // Back never leaves the home screen.
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        // The home screen has nowhere to go back to.
    }

    // ---------------------------------------------------------------- actions

    private void launch(Apps.App app) {
        if (app.component == null) return; // placeholder tile
        if (!apps.kidsAllow(app.pkg)) {
            notice("Kids mode is on");
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(app.component);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        getSharedPreferences("home", MODE_PRIVATE).edit().putString("last_app", app.pkg).apply();
        startSafely(i);
    }

    /** True for the remote buttons that reopen the last app: previous track, last channel, red. */
    private static boolean lastAppKey(int code) {
        return code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_LAST_CHANNEL
                || code == KeyEvent.KEYCODE_PROG_RED;
    }

    /** Opens the app last started from Hush again (in kids mode, only if it is a kids' app). */
    private void reopenLastApp() {
        String pkg = getSharedPreferences("home", MODE_PRIVATE).getString("last_app", null);
        if (pkg == null) {
            notice("Open an app from Hush first");
            return;
        }
        if (!apps.kidsAllow(pkg)) return;
        for (Apps.App a : all) {
            if (pkg.equals(a.pkg) && a.component != null) {
                launch(a);
                return;
            }
        }
    }

    /**
     * Opens the system's screensaver chooser. Android TV devices don't all answer the standard
     * request for it (the Shield doesn't), so the TV settings app's own screen is tried next.
     */
    private void openScreensaverSettings() {
        // Fire TV has no screensaver chooser for other apps. With the one-time permission Hush
        // already uses for tracker blocking, it can choose itself directly instead.
        if (isFireTv() && checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            try {
                Settings.Secure.putString(getContentResolver(), "screensaver_components",
                        getPackageName() + "/" + ClockDream.class.getName());
                Settings.Secure.putInt(getContentResolver(), "screensaver_enabled", 1);
                notice("Hush is now the screensaver");
                return;
            } catch (RuntimeException ignored) {
                // Fall through to the usual settings screens.
            }
        }
        Intent[] tries = {
                new Intent(Settings.ACTION_DREAM_SETTINGS),
                new Intent().setClassName("com.android.tv.settings",
                        "com.android.tv.settings.device.display.daydream.DaydreamActivity"),
        };
        for (Intent i : tries) {
            try {
                HomeRedirectService.pause(3000);
                startActivity(i);
                return;
            } catch (RuntimeException ex) {
                // Not on this device; try the next one.
            }
        }
        notice("This TV keeps its screensaver choice in Android settings, under Device Preferences");
    }

    private void startSafely(Intent i) {
        // On Fire TV, system settings open by way of Amazon's home screen. Hold the Home redirect
        // off for a moment so it can't cover the screen that was just asked for.
        String action = i.getAction();
        if (action != null && action.startsWith("android.settings.")) HomeRedirectService.pause(3000);
        try {
            startActivity(i);
        } catch (RuntimeException ex) {
            notice("Couldn't open that");
        }
    }

    private void showHomeTileMenu(final Apps.App app) {
        if (apps.kidsOn()) return;
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem("Open", () -> launch(app)));
        items.add(new MenuItem("Move", () -> startMove(app)));
        items.add(new MenuItem("Tile picture", () -> showTileImagePicker(app)));
        items.add(new MenuItem("Remove from home row", () -> {
            // The selection moves to the tile that slides into the gap (or the one before, at
            // the end of the row) rather than jumping to the first tile.
            List<String> shown = installedHome();
            int at = shown.indexOf(app.pkg);
            if (at >= 0 && shown.size() > 1) lastFocusedPkg = shown.get(at + 1 < shown.size() ? at + 1 : at - 1);
            List<String> home = apps.homePackages();
            home.remove(app.pkg);
            saveHome(home);
            buildRow();
        }));
        items.add(new MenuItem("Rename", () -> askRename(app)));
        items.add(new MenuItem("App info", () -> appInfo(app)));
        showMenu(app.label, app, items);
    }

    private void showDrawerTileMenu(final Apps.App app) {
        if (apps.kidsOn()) return;
        final boolean onHome = installedHome().contains(app.pkg);
        List<MenuItem> items = new ArrayList<>();
        items.add(new MenuItem("Open", () -> launch(app)));
        items.add(new MenuItem(onHome ? "Remove from home row" : "Add to home row", () -> {
            List<String> home = apps.homePackages();
            if (onHome) home.remove(app.pkg);
            else if (!home.contains(app.pkg)) home.add(app.pkg);
            saveHome(home);
            buildRow();
            focusDrawerTile(app.pkg);
            notice(onHome ? "Removed from home row" : "Added to home row");
        }));
        items.add(new MenuItem("Tile picture", () -> showTileImagePicker(app)));
        items.add(new MenuItem("Rename", () -> askRename(app)));
        items.add(new MenuItem("Hide", () -> {
            apps.setHidden(app.pkg, true);
            buildRow();
            buildDrawerGrid();
            notice("Hidden. Settings \u2192 All apps shows it again");
        }));
        items.add(new MenuItem("App info", () -> appInfo(app)));
        showMenu(app.label, app, items);
    }

    /** Swaps two entries of the saved home list, leaving any not-currently-installed ones where they are. */
    private static void swap(List<String> home, String a, String b) {
        int i = home.indexOf(a), j = home.indexOf(b);
        if (i >= 0 && j >= 0) java.util.Collections.swap(home, i, j);
    }

    /** Saves the home row, except in preview mode, whose placeholder apps must not replace the real list. */
    private void saveHome(List<String> home) {
        if (!isDemo()) apps.saveHome(home);
    }

    /** The home row as currently shown: the saved list without packages that aren't installed. */
    private List<String> installedHome() {
        List<String> out = new ArrayList<>();
        for (Apps.App a : apps.homeApps(all)) out.add(a.pkg);
        return out;
    }

    private void appInfo(Apps.App app) {
        startSafely(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", app.pkg, null)));
    }

    // ---------------------------------------------------------------- images

    /** Images in this folder can be chosen as the wallpaper. */
    private File wallpaperDir() {
        return dir("wallpapers");
    }

    /** Images in this folder can be chosen as a tile's picture. */
    private File tileDir() {
        return dir("tiles");
    }

    private File dir(String name) {
        File d = new File(Apps.filesDir(this), name);
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static List<File> images(File dir) {
        List<File> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        Arrays.sort(files);
        for (File f : files) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")) out.add(f);
        }
        return out;
    }

    private static String prettyName(String file) {
        if (file.equals("blue_hour.jpg")) return "Blue hour classic"; // the living one is "Blue hour"
        int dot = file.lastIndexOf('.');
        String base = (dot > 0 ? file.substring(0, dot) : file).replace('_', ' ').replace('-', ' ');
        return base.isEmpty() ? file : Character.toUpperCase(base.charAt(0)) + base.substring(1);
    }

    /** Opens the settings panel on the picture choices for one app's tile. */
    private void showTileImagePicker(Apps.App app) {
        showOverlay(SETTINGS);
        galleryApp = app;
        settingsGallery = 4;
        buildSettingsList(null);
    }

    /**
     * Picture choices for one tile: follow the icon pack, the app's own banner, that app's
     * picture from each pack that has one, and anything in the tiles folder.
     */
    private void buildTilePicker() {
        final Apps.App app = galleryApp;
        settingsTitle.setText(app.label);
        settingsHint.setText("Choose this tile's picture.");
        final List<String[]> choices = new ArrayList<>(); // {saved value or null, name, picture to show}
        choices.add(new String[]{null, "Follow icon pack", null});
        choices.add(new String[]{Apps.OWN, "App's own", null});
        for (String[] pack : apps.packChoices()) {
            File f = apps.packFile(pack[0], app.pkg);
            if (f != null) choices.add(new String[]{f.getAbsolutePath(), pack[1], "file:" + f.getAbsolutePath()});
        }
        for (File f : images(tileDir())) {
            choices.add(new String[]{f.getAbsolutePath(), prettyName(f.getName()), "file:" + f.getAbsolutePath()});
        }
        final GridLayout grid = thumbGrid();
        int thumbW = thumbWidth(2);
        final String current = apps.tileImage(app.pkg);
        View toFocus = null;
        for (int i = 0; i < choices.size(); i++) {
            final String value = choices.get(i)[0];
            final String picture = choices.get(i)[2];
            final ThumbView thumb = new ThumbView(this, choices.get(i)[1], thumbW);
            boolean isCurrent = value == null ? current == null : value.equals(current);
            thumb.setChecked(isCurrent);
            if (isCurrent) toFocus = thumb;
            thumb.setOnClickListener(v -> {
                apps.setTileImage(app.pkg, value);
                apps.loadCustomInto(app);
                for (int k = 0; k < grid.getChildCount(); k++) ((ThumbView) grid.getChildAt(k)).setChecked(false);
                thumb.setChecked(true);
                lastFocusedPkg = app.pkg;
                buildRow();
                if (settingsFrom == DRAWER) buildDrawerGrid();
            });
            addThumb(grid, thumb, i, 2);
            if (picture != null) loadThumb(thumb, picture);
            else if (Apps.OWN.equals(value)) thumb.setBitmap(app.banner != null ? app.banner : app.icon);
            else thumb.setBitmap(app.packArt != null ? app.packArt : app.banner != null ? app.banner : app.icon);
        }
        settingsList.addView(grid);
        final View target = toFocus != null ? toFocus : grid.getChildAt(0);
        settingsList.post(target::requestFocus);
    }

    // ---- shared thumbnail-grid pieces

    private GridLayout thumbGrid() {
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        grid.setPadding((int) (screenW * 0.010f), 0, 0, 0);
        return grid;
    }

    /** Width of one thumbnail when {@code columns} of them share the panel. */
    private int thumbWidth(int columns) {
        int gap = (int) (screenW * 0.010f);
        int inner = (int) (screenW * PANEL) - 2 * (int) (screenW * 0.020f) - 2 * (int) (screenW * 0.010f);
        return (inner - gap * (columns - 1)) / columns;
    }

    private void addThumb(GridLayout grid, ThumbView thumb, int index, int columns) {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
        lp.rightMargin = index % columns == columns - 1 ? 0 : (int) (screenW * 0.010f);
        lp.bottomMargin = (int) (screenH * 0.012f);
        grid.addView(thumb, lp);
    }

    /** Decodes a small copy of a picture off the UI thread and shows it in the thumbnail. */
    private void loadThumb(final ThumbView thumb, final String value) {
        Bitmap kept = THUMBS.get(value);
        if (kept != null) {
            thumb.setBitmap(kept); // already made on an earlier visit: no work, no waiting
            return;
        }
        if (!thumbsPruned) {
            thumbsPruned = true;
            runThumb(this::pruneThumbFiles);
        }
        runThumb(() -> {
            // Below normal priority, so making thumbnails never competes with drawing frames.
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            Bitmap bmp = null;
            File saved = thumbFile(value);
            if (saved != null && saved.isFile()) bmp = BitmapFactory.decodeFile(saved.getAbsolutePath());
            if (bmp == null) {
                try {
                    bmp = decode(value, 320, 180);
                } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                }
                if (bmp != null && saved != null) bmp = saveThumbFile(bmp, saved, value);
            }
            final Bitmap result = Apps.gpuOnly(bmp);
            if (result != null) synchronized (THUMBS) { THUMBS.put(value, result); }
            runOnUiThread(() -> thumb.setBitmap(result));
        });
    }

    /** Set once the saved thumbnails have been tidied in this run of the app. */
    private static boolean thumbsPruned;

    private File thumbDir() {
        return new File(getCacheDir(), "thumbs");
    }

    /**
     * What tells one version of a picture from another: for a file its date and size, for a
     * built-in picture the version of Hush it came with.
     */
    private String thumbStamp(String value) {
        if (value.startsWith("file:")) {
            File f = new File(value.substring(5));
            return f.isFile() ? f.lastModified() + "-" + f.length() : null;
        }
        return "v" + Updater.installedVersion(this);
    }

    /** Where the saved thumbnail of this version of the picture lives, or null if it can't be. */
    private File thumbFile(String value) {
        String stamp = thumbStamp(value);
        if (stamp == null) return null;
        return new File(thumbDir(), Integer.toHexString(value.hashCode()) + "_"
                + Integer.toHexString((value + "|" + stamp).hashCode()) + ".jpg");
    }

    /**
     * Saves a thumbnail at 320 pixels wide, with a note of its picture beside it so it can be
     * tidied away later. Older saved versions of the same picture go. Returns the bitmap to show.
     */
    private Bitmap saveThumbFile(Bitmap bmp, File dest, String value) {
        if (bmp.getWidth() > 320) {
            try {
                Bitmap small = Bitmap.createScaledBitmap(bmp, 320,
                        Math.max(1, Math.round(bmp.getHeight() * 320f / bmp.getWidth())), true);
                if (small != bmp) bmp.recycle();
                bmp = small;
            } catch (RuntimeException | OutOfMemoryError ignored) {
            }
        }
        File dir = dest.getParentFile();
        if (dir == null || (!dir.isDirectory() && !dir.mkdirs())) return bmp;
        String prefix = dest.getName().substring(0, dest.getName().indexOf('_') + 1);
        File[] old = dir.listFiles();
        if (old != null) for (File f : old) if (f.getName().startsWith(prefix)) f.delete();
        File part = new File(dir, dest.getName() + ".part");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out);
        } catch (IOException | RuntimeException e) {
            part.delete();
            return bmp;
        }
        try (java.io.FileOutputStream note = new java.io.FileOutputStream(srcNote(dest))) {
            note.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
        if (!part.renameTo(dest)) part.delete();
        return bmp;
    }

    private static File srcNote(File thumb) {
        return new File(thumb.getParentFile(), thumb.getName().replace(".jpg", ".src"));
    }

    /** Removes saved thumbnails whose picture has gone or changed since. */
    private void pruneThumbFiles() {
        File[] files = thumbDir().listFiles();
        if (files == null) return;
        for (File f : files) {
            String name = f.getName();
            if (name.endsWith(".part")) {
                f.delete();
                continue;
            }
            if (!name.endsWith(".jpg")) continue;
            File note = srcNote(f);
            String value = null;
            try (InputStream in = new java.io.FileInputStream(note)) {
                byte[] buf = new byte[(int) Math.min(note.length(), 8192)];
                int n = in.read(buf);
                if (n > 0) value = new String(buf, 0, n, java.nio.charset.StandardCharsets.UTF_8);
            } catch (IOException ignored) {
            }
            File want = value == null ? null : thumbFile(value);
            if (want == null || !want.getName().equals(name)) {
                f.delete();
                note.delete();
            }
        }
        // Notes left without their picture.
        File[] rest = thumbDir().listFiles();
        if (rest != null) for (File f : rest) {
            if (f.getName().endsWith(".src") && !new File(f.getParentFile(),
                    f.getName().replace(".src", ".jpg")).isFile()) f.delete();
        }
    }

    /** Gallery thumbnails kept between visits; each is small (320 x 180). */
    private static final android.util.LruCache<String, Bitmap> THUMBS = new android.util.LruCache<>(40);

    // ---- icon packs

    /**
     * One card per icon pack: its name, how many of your apps it covers, and the start of your
     * home row drawn in that style. Moving onto a card previews it on the real home row.
     */
    private void buildPackBrowser() {
        settingsTitle.setText("Icon pack");
        settingsHint.setText("OK keeps a pack. Back leaves it as it was.");
        final List<Apps.App> home = apps.homeApps(all);
        final String current = apps.iconPack();
        View toFocus = null;
        for (final String[] pack : apps.packChoices()) {
            final String value = pack[0];
            boolean isCurrent = value == null ? current == null : value.equals(current);
            String coverage;
            if (value == null) {
                coverage = "Each app's own banner";
            } else if (value.startsWith(Apps.DIR_PACK)) {
                int total = 0, onHome = 0;
                for (Apps.App a : all) if (apps.packFile(value, a.pkg) != null) total++;
                for (Apps.App a : home) if (apps.packFile(value, a.pkg) != null) onHome++;
                coverage = onHome + " of " + home.size() + " home tiles, " + total + " of " + all.size() + " apps";
            } else {
                coverage = "Installed icon pack";
            }
            final LinearLayout card = row(-1, shortPackName(pack[1]), coverage, isCurrent ? "\u2713" : "",
                    "pack:" + value, null);
            // Put the title row and a strip of sample tiles into one focusable card.
            final LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setFocusable(true);
            box.setClickable(true);
            box.setTag("pack:" + value);
            card.setFocusable(false);
            card.setClickable(false);
            card.setTag(null);
            card.setDuplicateParentStateEnabled(true);
            box.addView(card);
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            int px = (int) (screenW * 0.010f);
            strip.setPadding(px, 0, px, (int) (screenH * 0.016f));
            int count = Math.min(4, home.size());
            int thumbW = thumbWidth(4);
            for (int i = 0; i < count; i++) {
                Apps.App a = home.get(i);
                ThumbView t = new ThumbView(this, "", thumbW);
                t.setFocusable(false);
                t.setClickable(false);
                File f = apps.packFile(value, a.pkg);
                if (f != null) loadThumb(t, "file:" + f.getAbsolutePath());
                else t.setBitmap(a.banner != null ? a.banner : a.icon);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.rightMargin = i == count - 1 ? 0 : (int) (screenW * 0.010f);
                strip.addView(t, lp);
            }
            box.addView(strip);
            final android.graphics.drawable.Drawable focused = focusPlate();
            box.setOnFocusChangeListener((v, has) -> {
                box.setBackground(has ? focused : null);
                if (has) previewPack(value);
            });
            box.setOnClickListener(v -> {
                apps.setIconPack(value);
                packBefore = value;
                for (int k = 0; k < settingsList.getChildCount(); k++) {
                    View other = settingsList.getChildAt(k);
                    valueOf(other).setText(other == box ? "\u2713" : "");
                }
            });
            settingsList.addView(box);
            if (isCurrent) toFocus = box;
        }
        final View target = toFocus != null ? toFocus : settingsList.getChildAt(0);
        settingsList.post(target::requestFocus);
    }

    private String previewPackValue;
    private final Runnable previewPackRunnable = () -> applyPackAsync(previewPackValue);

    /** Shows a pack on the home row without saving it, shortly after the selection settles. */
    private void previewPack(String value) {
        previewPackValue = value;
        settingsList.removeCallbacks(previewPackRunnable);
        settingsList.postDelayed(previewPackRunnable, 200);
    }

    /** Re-dresses the tiles in {@code pack} off the UI thread, then redraws the row (and drawer). */
    private void applyPackAsync(final String pack) {
        final int generation = ++packGeneration;
        final List<Apps.App> target = all;
        runInBackground(() -> {
            if (generation != packGeneration) return;
            apps.applyPack(target, pack);
            runOnUiThread(() -> {
                if (generation != packGeneration || target != all || isDestroyed()) return;
                buildRow();
                if (overlay == DRAWER || settingsFrom == DRAWER) buildDrawerGrid();
            });
        });
    }

    private int currentPackIndex(List<String[]> choices) {
        String current = apps.iconPack();
        for (int i = 0; i < choices.size(); i++) {
            String v = choices.get(i)[0];
            if (v == null ? current == null : v.equals(current)) return i;
        }
        return 0;
    }

    /** Left and right step through the icon packs; OK lists them all. */
    private View iconPackRow() {
        final LinearLayout[] holder = new LinearLayout[1];
        final Runnable show = () -> {
            List<String[]> choices = apps.packChoices();
            valueOf(holder[0]).setText(shortPackName(choices.get(currentPackIndex(choices))[1]));
        };
        holder[0] = row(-1, "Icon pack", null, OPENS, "icon_pack", v -> {
            packBefore = apps.iconPack();
            settingsGallery = 3;
            buildSettingsList(null);
        });
        show.run();
        holder[0].setOnKeyListener((v, code, e) -> {
            if (e.getAction() != KeyEvent.ACTION_DOWN) return false;
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT) {
                List<String[]> choices = apps.packChoices();
                int n = choices.size();
                int next = ((currentPackIndex(choices) + (code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1)) % n + n) % n;
                apps.setIconPack(choices.get(next)[0]);
                show.run();
                applyPackAsync(apps.iconPack());
                return true;
            }
            return false;
        });
        return holder[0];
    }

    /** The picker spells out "Standard (apps' own banners)"; the row only has room for the first word. */
    private static String shortPackName(String name) {
        int paren = name.indexOf(" (");
        return paren > 0 ? name.substring(0, paren) : name;
    }

    /** Every wallpaper that can be chosen, as {value, name}: plain black, the built-in set, then your own. */
    private List<String[]> wallpaperChoices() {
        List<String[]> out = new ArrayList<>();
        // Your own pictures first, then the living scenes, Cosy Christmas, the older scenes, the plain dark ones.
        for (File f : images(wallpaperDir())) {
            out.add(new String[]{"file:" + f.getAbsolutePath(), pictureName(f.getName())});
        }
        for (String scene : Scenes.LIVING) {
            String value = "asset:" + scene + "@";
            out.add(new String[]{value, Scenes.name(value)});
        }
        List<String> plain = Arrays.asList("graphite.jpg", "midnight.jpg");
        try {
            String[] bundled = getAssets().list("wallpapers");
            if (bundled != null) {
                Arrays.sort(bundled);
                java.util.Set<String> mine = new java.util.HashSet<>();
                for (String[] o : out) mine.add(o[1]);
                if (Arrays.asList(bundled).contains("cosy_christmas.jpg")) {
                    out.add(new String[]{"asset:cosy_christmas.jpg", prettyName("cosy_christmas.jpg")});
                }
                for (String name : bundled) {
                    if (name.contains("@") || name.equals("cosy_christmas.jpg")) continue; // living scene parts
                    if (!plain.contains(name) && !mine.contains(prettyName(name))) {
                        out.add(new String[]{"asset:" + name, prettyName(name)});
                    }
                }
                for (String name : bundled) {
                    if (plain.contains(name)) out.add(new String[]{"asset:" + name, prettyName(name)});
                }
            }
        } catch (IOException ignored) {
        }
        out.add(new String[]{"none", "Plain black"});
        return out;
    }

    /** Pictures the device knows about (internal storage and any USB drive), widest first, as {value, name}. */
    private List<String[]> devicePictures() {
        List<String[]> out = new ArrayList<>();
        String[] columns = {android.provider.MediaStore.Images.Media._ID,
                android.provider.MediaStore.Images.Media.DISPLAY_NAME,
                android.provider.MediaStore.Images.Media.WIDTH};
        Uri base = android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        try (android.database.Cursor c = getContentResolver().query(base, columns,
                android.provider.MediaStore.Images.Media.WIDTH + " >= 1280", null,
                android.provider.MediaStore.Images.Media.WIDTH + " DESC")) {
            while (c != null && c.moveToNext() && out.size() < 60) {
                String name = c.getString(1);
                out.add(new String[]{"content:" + android.content.ContentUris.withAppendedId(base, c.getLong(0)),
                        name == null ? "Picture" : prettyName(name)});
            }
        } catch (RuntimeException e) {
            // No permission or no media database: the gallery just shows nothing found.
        }
        return out;
    }

    /**
     * The wallpaper gallery (and, in mode 2, pictures found on the device to add to it).
     * Moving onto a thumbnail previews it on the home screen; OK keeps it; Back puts back
     * the wallpaper that was set before the gallery opened.
     */
    private void buildGallery() {
        final boolean adding = settingsGallery == 2;
        settingsTitle.setText(adding ? "Add a picture" : "Wallpaper");
        settingsHint.setText(adding ? "OK copies it into your wallpapers and sets it."
                : "OK keeps a wallpaper. Back leaves it as it was.");
        final List<String[]> choices = adding ? devicePictures() : wallpaperChoices();
        int thumbW = thumbWidth(2);
        final GridLayout grid = thumbGrid();
        final String current = currentWallpaper();
        View toFocus = null;
        List<ThumbView> later = new ArrayList<>();
        List<String> laterValues = new ArrayList<>();
        for (int i = 0; i < choices.size(); i++) {
            final String value = choices.get(i)[0];
            final ThumbView thumb = new ThumbView(this, choices.get(i)[1], thumbW);
            thumb.setChecked(value.equals(current));
            if (value.equals(current)) toFocus = thumb;
            thumb.setOnFocusChangeListener((v, has) -> {
                if (has) previewWallpaper(value);
            });
            thumb.setOnClickListener(v -> {
                if (adding) addPicture(value, thumb.getContentDescription().toString());
                else {
                    apps.setWallpaper(value);
                    prefs.set("wp_auto", 0); // choosing a picture by hand stops it following the clock
                    wallpaperBefore = value;
                    for (int k = 0; k < grid.getChildCount(); k++) ((ThumbView) grid.getChildAt(k)).setChecked(false);
                    thumb.setChecked(true);
                }
            });
            addThumb(grid, thumb, i, 2);
            if (value.equals("none")) thumb.setPlaceholder(false);
            else if (value.equals(current)) loadThumb(thumb, value); // the chosen one first
            else {
                later.add(thumb);
                laterValues.add(value);
            }
        }
        // Thumbnails are made one at a time, in this order: with many large downloaded pictures
        // at the top, the chosen wallpaper further down used to wait seconds and looked blank.
        for (int i = 0; i < later.size(); i++) loadThumb(later.get(i), laterValues.get(i));
        settingsList.addView(grid);
        if (adding && choices.isEmpty()) {
            settingsList.addView(row(-1, "No pictures found", "Put images on a USB stick or in Downloads", "",
                    "none", null));
        }
        if (!adding) {
            settingsList.addView(row(-1, "Add a picture", "From this device or a USB stick", "\u203A",
                    "add", v -> openDevicePictures()));
            if (onlineAllowed()) {
                settingsList.addView(row(-1, "Online wallpapers", "Large photos from Wikimedia Commons and NASA", "\u203A",
                        "online", v -> openOnline()));
            }
            if (!images(wallpaperDir()).isEmpty()) settingsList.addView(rotateRow());
        }
        final View target = toFocus != null ? toFocus : grid.getChildCount() > 0 ? grid.getChildAt(0)
                : settingsList.getChildAt(settingsList.getChildCount() - 1);
        settingsList.post(target::requestFocus);
    }

    /**
     * "Change your pictures", in the gallery. The gallery has no page of choices to open, so
     * OK steps to the next choice, as Right does.
     */
    private View rotateRow() {
        final Prefs.Setting s = findSetting("wp_rotate");
        final LinearLayout r = (LinearLayout) settingRow(s);
        r.setOnClickListener(v -> {
            prefs.step(s, 1);
            valueOf(r).setText(s.options[prefs.get(s)]);
            settingChanged(s);
        });
        return r;
    }

    private static Prefs.Setting findSetting(String key) {
        for (Prefs.Setting s : Prefs.ALL) if (s.key.equals(key)) return s;
        throw new IllegalArgumentException(key);
    }

    private String previewValue;
    private final Runnable previewRunnable = () -> renderWallpaper(previewValue);

    /** Shows a wallpaper on the home screen without saving it, shortly after the selection settles. */
    private void previewWallpaper(String value) {
        previewValue = value;
        settingsList.removeCallbacks(previewRunnable);
        // Waits until the selection rests, so moving through the gallery never also re-draws
        // the full-size wallpaper underneath on every step.
        settingsList.postDelayed(previewRunnable, 340);
    }

    /** Leaves the gallery, putting back the saved wallpaper if a preview was showing. */
    private void closeGallery() {
        settingsList.removeCallbacks(previewRunnable);
        settingsList.removeCallbacks(previewPackRunnable);
        int was = settingsGallery;
        settingsGallery = 0;
        if (was == 1 || was == 2) applyWallpaper();
        if (guideReturn && was == 1) {
            guideReturn = false;
            settingsPage = "Get started";
        }
        if (was == 3) applyPackAsync(apps.iconPack());
    }

    private void openDevicePictures() {
        String permission = android.os.Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_IMAGES" : android.Manifest.permission.READ_EXTERNAL_STORAGE;
        if (checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{permission}, 1);
            return;
        }
        settingsGallery = 2;
        buildSettingsList(null);
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        if (request != 1 || overlay != SETTINGS) return;
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            openDevicePictures();
        } else {
            notice("Without that permission the launcher can't see your pictures.");
        }
    }

    /** Copies a picture found on the device into the launcher's wallpapers folder and sets it. */
    private void addPicture(final String value, final String name) {
        runInBackground(() -> {
            String safe = name.replaceAll("[^\\p{L}\\p{N} _-]", "").trim();
            if (safe.isEmpty()) safe = "Picture";
            // A number on the end, so a picture with the same name doesn't replace an earlier one.
            File pick = new File(wallpaperDir(), safe + ".jpg");
            for (int i = 2; pick.exists(); i++) pick = new File(wallpaperDir(), safe + " " + i + ".jpg");
            final File dest = pick;
            synchronized (THUMBS) { THUMBS.remove("file:" + dest.getAbsolutePath()); }
            boolean ok = false;
            try (InputStream in = open(value); java.io.OutputStream out = new java.io.FileOutputStream(dest)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                ok = true;
            } catch (IOException | RuntimeException e) {
                dest.delete();
            }
            final boolean copied = ok;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!copied) {
                    notice("Couldn't copy that picture");
                    return;
                }
                apps.setWallpaper("file:" + dest.getAbsolutePath());
                wallpaperBefore = apps.wallpaper();
                // Copying a large picture takes a moment. If the person has gone elsewhere by
                // now, the page they are on is left alone and a message says what happened.
                if (overlay == SETTINGS && settingsGallery == 2) {
                    settingsGallery = 1;
                    buildSettingsList(null);
                } else notice("Picture added and set as your wallpaper");
                applyWallpaper();
            });
        });
    }

    // ---- online wallpapers

    /** Online wallpapers can be hidden in Settings, and are never offered in kids mode. */
    private boolean onlineAllowed() {
        return prefs.onlineWallpapers() && !apps.kidsOn();
    }

    /** Opens the online sources, asking once first, since it is the first contact with Wikimedia Commons and NASA. */
    private void openOnline() {
        if (!onlineAllowed()) return;
        final android.content.SharedPreferences home = getSharedPreferences("home", MODE_PRIVATE);
        if (home.getBoolean("online_ok", false)) {
            showOnlineSources();
            return;
        }
        askOk("Online wallpapers", "Pictures come from Wikimedia Commons and NASA. Opening this sends your TV's address"
                + " to them, like visiting a website. Nothing else is sent.", () -> {
            home.edit().putBoolean("online_ok", true).apply();
            showOnlineSources();
        });
    }

    private void showOnlineSources() {
        try {
            Online.agent = "Hush-TV-launcher/" + getPackageManager().getPackageInfo(getPackageName(), 0).versionName
                    + " (https://github.com/hush-tv/HushLauncher)";
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {
        }
        settingsGallery = 5;
        buildSettingsList(null);
    }

    /** The list of online sources: Wikimedia Commons featured-photo categories and NASA searches. */
    private void buildOnlineSources(String focusTag) {
        settingsTitle.setText("Online wallpapers");
        settingsHint.setText("Pictures are only downloaded when you choose one. They stay with their makers:"
                + " Commons photos keep their creators' credit and licence; NASA's are public domain.");
        for (final String[] cat : Online.COMMONS) {
            settingsList.addView(row(-1, cat[0], "Wikimedia Commons: featured photos", "\u203A", "src:c:" + cat[1],
                    v -> {
                        onlineSource = "c:" + cat[1];
                        settingsGallery = 6;
                        buildSettingsList(null);
                    }));
        }
        for (final String q : Online.NASA) {
            String name = Character.toUpperCase(q.charAt(0)) + q.substring(1);
            settingsList.addView(row(-1, name, "NASA, public domain", "›", "src:n:" + q, v -> {
                onlineSource = "n:" + q;
                settingsGallery = 6;
                buildSettingsList(null);
            }));
        }
        if (focusTag != null) focusTagged(focusTag);
        else settingsList.post(() -> settingsList.getChildAt(0).requestFocus());
    }

    /** One source's pictures as thumbnails, fetched in the background. */
    private void buildOnlineGrid() {
        final String source = onlineSource;
        final boolean nasa = source.startsWith("n:");
        final String name = source.substring(2);
        String shown = name;
        if (!nasa) {
            for (String[] cat : Online.COMMONS) if (cat[1].equals(name)) shown = cat[0];
        }
        settingsTitle.setText((nasa ? "NASA: " : "Wikimedia Commons: ") + shown);
        settingsHint.setText("Loading pictures…");
        final View loading = row(-1, "Loading pictures…", null, "", "loading", null);
        settingsList.addView(loading);
        settingsList.post(loading::requestFocus);
        final int generation = ++onlineGeneration;
        runInBackground(() -> {
            List<Online.Item> found = null;
            try {
                found = nasa ? Online.nasa(name) : Online.commons(name);
            } catch (IOException | RuntimeException ignored) {
            }
            final List<Online.Item> items = found;
            runOnUiThread(() -> {
                if (isDestroyed() || generation != onlineGeneration || overlay != SETTINGS
                        || settingsGallery != 6) return;
                settingsList.removeAllViews();
                if (items == null || items.isEmpty()) {
                    settingsHint.setText("");
                    View retry = row(-1, "Couldn't load pictures", "Check the internet and try again. OK tries again",
                            "", "retry", v -> buildSettingsList(null));
                    settingsList.addView(retry);
                    settingsList.post(retry::requestFocus);
                    notice("Couldn't load pictures. Check the internet and try again");
                    return;
                }
                showOnlineItems(items);
            });
        });
    }

    private void showOnlineItems(List<Online.Item> items) {
        settingsHint.setText("OK downloads a picture and sets it as your wallpaper.");
        int thumbW = thumbWidth(2);
        final GridLayout grid = thumbGrid();
        for (int i = 0; i < items.size(); i++) {
            final Online.Item item = items.get(i);
            final ThumbView thumb = new ThumbView(this, item.title, thumbW);
            thumb.setOnFocusChangeListener((v, has) -> {
                if (has) settingsHint.setText(item.credit + ". OK sets it as your wallpaper.");
            });
            thumb.setOnClickListener(v -> downloadOnline(item));
            addThumb(grid, thumb, i, 2);
            loadOnlineThumb(thumb, item.thumb);
        }
        settingsList.addView(grid);
        settingsList.post(() -> grid.getChildAt(0).requestFocus());
    }

    /** Fetches and shows one online thumbnail; a picture that turns out not to be landscape is left out. */
    private void loadOnlineThumb(final ThumbView thumb, final String url) {
        Bitmap kept = THUMBS.get(url);
        if (kept != null) {
            thumb.setBitmap(kept);
            return;
        }
        runThumb(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            Bitmap bmp = null;
            boolean failed = false;
            try {
                bmp = Online.thumbnail(url, 320, 180);
            } catch (IOException | RuntimeException | OutOfMemoryError e) {
                failed = true; // no picture, but keep the card: it may still download
            }
            final Bitmap result = Apps.gpuOnly(bmp);
            final boolean hide = result == null && !failed;
            if (result != null) synchronized (THUMBS) { THUMBS.put(url, result); }
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                if (!hide) {
                    thumb.setBitmap(result);
                    return;
                }
                if (thumb.isFocused()) {
                    View next = thumb.focusSearch(View.FOCUS_RIGHT);
                    if (next == null) next = thumb.focusSearch(View.FOCUS_DOWN);
                    if (next != null) next.requestFocus();
                }
                thumb.setVisibility(View.GONE);
            });
        });
    }

    /** Downloads the full picture into your wallpapers and sets it. */
    private void downloadOnline(final Online.Item item) {
        if (onlineDownloading) return;
        onlineDownloading = true;
        notice("Downloading…");
        runInBackground(() -> {
            File dest = null;
            try {
                dest = Online.fileFor(wallpaperDir(), item);
                synchronized (THUMBS) { THUMBS.remove("file:" + dest.getAbsolutePath()); }
                Online.download(item, dest);
            } catch (IOException | RuntimeException e) {
                dest = null;
            }
            final File saved = dest;
            runOnUiThread(() -> {
                onlineDownloading = false;
                if (isDestroyed()) return;
                if (saved == null) {
                    notice("Couldn't load pictures. Check the internet and try again");
                    return;
                }
                getSharedPreferences("home", MODE_PRIVATE).edit()
                        .putString("wp_credit_" + saved.getName(), item.credit)
                        .putString("wp_title_" + saved.getName(), item.title).apply();
                apps.setWallpaper("file:" + saved.getAbsolutePath());
                prefs.set("wp_auto", 0);
                wallpaperBefore = apps.wallpaper();
                applyWallpaper();
                notice("Wallpaper saved");
            });
        });
    }

    /** A short question with OK and Cancel; {@code then} runs only on OK. */
    private void askOk(String heading, String message, final Runnable then) {
        final android.app.Dialog dialog = new android.app.Dialog(this,
                android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        FrameLayout back = new FrameLayout(this);
        back.setBackgroundColor(0x99000000);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (screenW * 0.022f);
        card.setPadding(pad, (int) (screenH * 0.036f), pad, (int) (screenH * 0.032f));
        card.setBackground(cardBackground(screenH * 0.030f));
        card.setElevation(screenH * 0.03f);
        TextView title = text(screenH * 0.038f * bigTextScale(), 0xFFFFFFFF, "sans-serif-light");
        title.setText(heading);
        card.addView(title);
        TextView body = text(screenH * 0.024f * prefs.textScale(), 0xCCFFFFFF, "sans-serif");
        body.setText(message);
        body.setPadding(0, (int) (screenH * 0.012f), 0, (int) (screenH * 0.024f));
        card.addView(body);
        LinearLayout buttons = new LinearLayout(this);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        TextView ok = askButton("OK"), cancel = askButton("Cancel");
        LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gap.rightMargin = (int) (screenW * 0.012f);
        buttons.addView(ok, gap);
        buttons.addView(cancel);
        card.addView(buttons);
        back.addView(card, new FrameLayout.LayoutParams((int) (screenW * 0.42f),
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(back);
        ok.setOnClickListener(v -> {
            if (!dialog.isShowing()) return;
            dialog.dismiss();
            then.run();
        });
        cancel.setOnClickListener(v -> dialog.dismiss());
        dialog.setOnDismissListener(d -> askClosed(dialog));
        dismissAsk(); // never two questions at once
        askDialog = dialog;
        dialog.show();
        ok.requestFocus();
    }

    private TextView askButton(String label) {
        TextView b = text(screenH * 0.028f * prefs.textScale(), 0xFFFFFFFF, "sans-serif");
        b.setText(label);
        int px = (int) (screenW * 0.016f), py = (int) (screenH * 0.012f);
        b.setPadding(px, py, px, py);
        b.setFocusable(true);
        b.setClickable(true);
        final GradientDrawable on = new GradientDrawable();
        on.setCornerRadius(screenH * 0.016f);
        on.setColor(0xFF262B34);
        on.setStroke(Math.max(2, (int) (screenH * 0.0028f)), prefs.accent());
        b.setOnFocusChangeListener((v, has) -> v.setBackground(has ? on : null));
        return b;
    }

    /** Moves to the next of your own images when the chosen interval has passed. */
    private void rotateWallpaperIfDue() {
        long every = prefs.rotateMillis();
        if (every == 0) return;
        // The clock is asked first: this runs every minute, and reading the pictures folder
        // is only worth doing once a change is actually due.
        long now = System.currentTimeMillis();
        if (apps.lastRotation() == 0) {
            apps.setLastRotation(now); // just switched on: wait one full interval first
            return;
        }
        if (now - apps.lastRotation() < every) return;
        apps.setLastRotation(now); // whatever happens below, the folder isn't read again until next time
        List<File> mine = images(wallpaperDir());
        if (mine.size() < 2) return; // nothing to change to
        int idx = -1;
        for (int i = 0; i < mine.size(); i++) {
            if (("file:" + mine.get(i).getAbsolutePath()).equals(apps.wallpaper())) idx = i;
        }
        // A built-in scene chosen by hand stays: only your own pictures take turns.
        if (idx < 0) return;
        apps.setWallpaper("file:" + mine.get((idx + 1) % mine.size()).getAbsolutePath());
        applyWallpaper();
    }

    /** Shows the saved wallpaper. */
    private void applyWallpaper() {
        String chosen = currentWallpaper();
        String value = Scenes.resolve(this, chosen);
        autoScene = Scenes.isLiving(chosen) ? value : null; // re-applied when the part of the day changes
        renderWallpaper(value);
    }

    /**
     * Decodes a wallpaper off the UI thread and bakes the blur, the dimming and the lower shade
     * into one screen-sized bitmap, so the home screen draws a single background layer per frame.
     */
    private void renderWallpaper(final String value) {
        nightNow = isNight();
        final int dim = prefs.nightDim() && nightNow ? Prefs.NIGHT_DIM_ALPHA : prefs.wallpaperDimAlpha();
        final int blur = prefs.wallpaperBlur();
        final boolean matchAccent = prefs.accentFromWallpaper();
        final int generation = ++wallpaperGeneration;
        runInBackground(() -> {
            if (generation != wallpaperGeneration) return; // a newer request is already queued
            Bitmap out = null;
            try {
                Bitmap src = value.equals("none") ? null : decode(value, screenW, screenH);
                if (src != null) {
                    out = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888);
                    Canvas c = new Canvas(out);
                    float scale = Math.max(screenW / (float) src.getWidth(), screenH / (float) src.getHeight());
                    float w = src.getWidth() * scale, h = src.getHeight() * scale;
                    float l = (screenW - w) / 2f, t = (screenH - h) / 2f;
                    Paint p = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
                    c.drawBitmap(src, null, new RectF(l, t, l + w, t + h), p);
                    src.recycle();
                    Prefs.wallpaperAccent = accentOf(out);
                    if (blur > 1) {
                        // Halve the picture repeatedly, then double it back up step by step.
                        // Going in steps keeps edges smooth; one big jump leaves visible blocks.
                        List<Bitmap> steps = new ArrayList<>();
                        Bitmap level = out;
                        for (int f = 2; f <= blur; f *= 2) {
                            // Drawn into a fresh bitmap, which (unlike a scaled copy) can be drawn on later.
                            Bitmap half = Bitmap.createBitmap(Math.max(1, screenW / f),
                                    Math.max(1, screenH / f), Bitmap.Config.ARGB_8888);
                            new Canvas(half).drawBitmap(level, null,
                                    new RectF(0, 0, half.getWidth(), half.getHeight()), p);
                            steps.add(half);
                            level = half;
                        }
                        for (int i = steps.size() - 1; i > 0; i--) {
                            Bitmap from = steps.get(i), to = steps.get(i - 1);
                            new Canvas(to).drawBitmap(from, null, new RectF(0, 0, to.getWidth(), to.getHeight()), p);
                        }
                        c.drawBitmap(steps.get(0), null, new RectF(0, 0, screenW, screenH), p);
                        for (Bitmap b : steps) b.recycle();
                    }
                    if (dim > 0) c.drawColor(dim << 24);
                    Paint shade = new Paint();
                    // A gentle shade under the tiles, and a faint one behind the clock.
                    shade.setShader(new LinearGradient(0, screenH * 0.55f, 0, screenH,
                            new int[]{0x00000000, 0x59000000, 0xA6000000}, null, Shader.TileMode.CLAMP));
                    c.drawRect(0, screenH * 0.55f, screenW, screenH, shade);
                    shade.setShader(new LinearGradient(0, 0, 0, screenH * 0.22f,
                            0x47000000, 0x00000000, Shader.TileMode.CLAMP));
                    c.drawRect(0, 0, screenW, screenH * 0.22f, shade);
                }
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                out = null;
            }
            if (out == null) Prefs.wallpaperAccent = 0xFFFFFFFF;
            final Bitmap result = Apps.gpuOnly(out);
            runOnUiThread(() -> {
                if (generation != wallpaperGeneration) return;
                showWallpaper(result); // null = plain black
                // Stars twinkle only over the built-in night scenes, which have a sky for them.
                starsOk = value.startsWith("asset:") && blur <= 1 && (SCENE_NAMES.contains(value.substring(6))
                        || value.endsWith("@night.jpg")); // living scenes only in their night picture
                updateStars();
                // Tiles drawn before this wallpaper was known carry the old colour. Only when the
                // colour really changed: most renders (brightness, the night dimming, a preview
                // of the same picture) leave it as it was, and the row need not be drawn again.
                final int wallpaperAccent = Prefs.wallpaperAccent;
                final boolean accentChanged = wallpaperAccent != lastWallpaperAccent;
                lastWallpaperAccent = wallpaperAccent;
                if (matchAccent && accentChanged && !all.isEmpty() && row.getChildCount() > 0) {
                    ThumbView.accent = prefs.accent();
                    buildRow();
                }
            });
        });
    }

    /**
     * Picks one colour that belongs to a picture: the hue its most vivid areas agree on, made
     * light enough to work as an outline. A picture with no real colour gives white.
     */
    static int accentOf(Bitmap picture) {
        Bitmap small = Bitmap.createScaledBitmap(picture, 32, 18, true);
        float[] hsv = new float[3];
        double x = 0, y = 0, weight = 0;
        for (int py = 0; py < small.getHeight(); py++) {
            for (int px = 0; px < small.getWidth(); px++) {
                android.graphics.Color.colorToHSV(small.getPixel(px, py), hsv);
                double w = hsv[1] * hsv[1] * hsv[2];
                x += Math.cos(Math.toRadians(hsv[0])) * w;
                y += Math.sin(Math.toRadians(hsv[0])) * w;
                weight += w;
            }
        }
        if (small != picture) small.recycle();
        if (weight < 6 || Math.hypot(x, y) / weight < 0.25) return 0xFFFFFFFF;
        float hue = (float) ((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
        return android.graphics.Color.HSVToColor(new float[]{hue, 0.50f, 1f});
    }

    private static final List<String> SCENE_NAMES = Arrays.asList("dusk_ridge.jpg", "moonrise.jpg",
            "northern_lights.jpg", "blue_hour.jpg", "ember_dunes.jpg", "emerald_pines.jpg",
            "alpine_peaks.jpg", "still_water.jpg", "city_lights.jpg", "cosy_christmas.jpg");
    private boolean starsOk;

    private void updateStars() {
        int sky = prefs.weather() && weather.hasReading() ? weather.kind() : Weather.CLEAR;
        // Stars come out at night under a clear or broken sky, as they would outside.
        boolean night = prefs.weather() && weather.hasReading() ? !weather.day() : isNight();
        boolean starry = sky == Weather.CLEAR || sky == Weather.PARTLY;
        starsView.setRunning(starsOk && prefs.stars() && resumed && night && starry);
        skyView.set(sky, prefs.skyStrength(), sky == Weather.RAIN || sky == Weather.SNOW ? weather.amount() : 1f);
        // Not behind All apps (or settings opened from it), where it would only cost frames.
        boolean drawerUp = overlay == DRAWER || (overlay == SETTINGS && settingsFrom == DRAWER);
        skyView.setRunning(resumed && !ambient && !drawerUp);
    }

    // ---------------------------------------------------------------- colour glow

    /** Moves the light behind the row to a tile and turns it that tile's colour. */
    private void glowTo(final TileView tile) {
        if (prefs.colourGlow() == 0 || TileView.sweeping) return;
        glowView.tintTo(tile.tint, glowView.getAlpha() < 0.05f ? 0 : 520);
        glowView.animate().alpha(overlay == NONE && !ambient ? 1f : 0f).setDuration(380).start();
        // The row is still sliding, so keep the light on the tile until everything has settled.
        if (glowFollow != null) glowFollow.cancel();
        glowFollow = android.animation.ValueAnimator.ofFloat(0f, 1f);
        glowFollow.setDuration(1100);
        final int[] at = new int[2];
        glowFollow.addUpdateListener(a -> {
            if (!tile.isAttachedToWindow()) return;
            tile.getLocationOnScreen(at);
            glowView.moveTo(at[0] + tile.getWidth() * tile.getScaleX() / 2f,
                    at[1] + tile.getHeight() * tile.getScaleY() * 0.38f);
        });
        glowFollow.start();
    }

    private void glowOff() {
        glowView.animate().alpha(0f).setDuration(380).start();
    }

    /** Puts a finished wallpaper on screen, fading it in over the one before. */
    private void showWallpaper(Bitmap next) {
        try {
            showWallpaperNow(next);
        } finally {
            wallpaperFadeMs = 420;
        }
    }

    private void showWallpaperNow(Bitmap next) {
        wallpaperView.animate().cancel();
        wallpaperBack.animate().cancel();
        android.graphics.drawable.Drawable old = wallpaperView.getDrawable();
        if (old == null && next != null && all.isEmpty() && prefs.animMillis() != 0) {
            // Cold start: the tiles aren't ready yet. Hold the picture back so nothing is
            // animating while they are prepared; the entrance fades it in with them.
            wallpaperBack.setImageDrawable(null);
            wallpaperView.setAlpha(0.01f);
            wallpaperView.setImageBitmap(next);
            wallpaperHeld = true;
            return;
        }
        wallpaperHeld = false;
        if (prefs.animMillis() == 0 || !resumed || (old == null && next == null)) {
            wallpaperBack.setImageDrawable(null);
            wallpaperView.setAlpha(1f);
            wallpaperView.setImageBitmap(next);
            return;
        }
        wallpaperBack.setImageDrawable(old);
        wallpaperBack.setAlpha(1f);
        wallpaperView.setImageBitmap(next);
        if (next == null) {
            // Going to plain black: there is nothing to fade in, so the old picture fades out.
            wallpaperBack.animate().alpha(0f).setDuration(wallpaperFadeMs)
                    .withEndAction(() -> wallpaperBack.setImageDrawable(null)).start();
        } else {
            wallpaperView.setAlpha(0f);
            wallpaperView.animate().alpha(1f).setDuration(wallpaperFadeMs)
                    .withEndAction(() -> wallpaperBack.setImageDrawable(null)).start();
        }
    }

    /** Opens a wallpaper value: a bundled asset, a file, or a picture known to the device. */
    private InputStream open(String value) throws IOException {
        if (value.startsWith("asset:")) {
            value = Scenes.valid(this, value);
            if (Scenes.isLiving(value)) value = Scenes.thumb(value); // a living scene's thumbnail is its dusk
            return getAssets().open("wallpapers/" + value.substring(6));
        }
        if (value.startsWith("file:")) return new FileInputStream(value.substring(5));
        if (value.startsWith("content:")) {
            InputStream in = getContentResolver().openInputStream(Uri.parse(value.substring(8)));
            if (in != null) return in;
        }
        throw new IOException("Unknown wallpaper: " + value);
    }

    /** Decodes a picture at roughly the size it will be shown, however large the file is. */
    private Bitmap decode(String value, int targetW, int targetH) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = open(value)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        int sample = 1;
        while (bounds.outWidth / (sample * 2) >= targetW && bounds.outHeight / (sample * 2) >= targetH) {
            sample *= 2;
        }
        // A very long or tall picture can still be huge at that size; cap it at twice the target's pixels.
        while ((long) (bounds.outWidth / sample) * (bounds.outHeight / sample) > 2L * targetW * targetH) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        try (InputStream in = open(value)) {
            return BitmapFactory.decodeStream(in, null, opts);
        }
    }
}

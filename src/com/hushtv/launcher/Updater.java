package com.hushtv.launcher;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;

/**
 * In-app updates from the project's GitHub releases. A check sends one request to GitHub's
 * public API, at most once a day while the home screen is showing, and only if "Automatic
 * updates" is not Off. Installing downloads the release's launcher.apk and hands it to Android's own
 * installer, which asks the user to confirm and refuses any file not signed with the same key.
 */
final class Updater {
    private static final String LATEST = "https://api.github.com/repos/hush-tv/HushLauncher/releases/latest";
    /** The only place an update is downloaded from. */
    private static final String DOWNLOADS = "https://github.com/hush-tv/HushLauncher/releases/download/";
    private static final long DAY = 24 * 60 * 60 * 1000L, HOUR = 60 * 60 * 1000L;
    /** The release list is a few kilobytes and the app a few megabytes; anything far larger is not ours. */
    private static final int JSON_MAX = 1024 * 1024;
    private static final long APK_MAX = 60L * 1024 * 1024;

    interface Listener { void changed(); }

    /** What the last check found. */
    static volatile String latestVersion, apkUrl;
    static volatile int state; // 0 idle, 1 checking, 2 downloading, 3 failed
    static volatile String error;
    static volatile int progress; // download percent
    /** Told when Android reports that an install failed; the home screen sets it while it's open. */
    static volatile Listener failed;
    /**
     * Told when Android is about to ask "install this update?". Unlike {@link #failed} it stays
     * set while that question covers the home screen, which is when the hint has to show.
     */
    static volatile Listener asking;
    /** True from Android asking until it answers; the home screen takes its hint down after that. */
    static volatile boolean awaitingAnswer;
    /** Set when the person chose Cancel on Android's question; the home screen says so once. */
    static volatile boolean declined;
    /** Told when Android's answer arrives while the home screen is in front (it can come just after). */
    static volatile Listener answered;
    /** Set when an update could not be fetched or installed; the home screen says so once. */
    static volatile boolean failedPending;

    /** Asked just before an automatic update is handed to Android: is this still a good moment? */
    interface Gate { boolean open(); }

    private Updater() {}

    static String installedVersion(Context ctx) {
        try {
            return ctx.getPackageManager().getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    static boolean updateAvailable(Context ctx) {
        return latestVersion != null && apkUrl != null && newer(latestVersion, installedVersion(ctx));
    }

    /** True if version a (like "1.28") is newer than b. */
    static boolean newer(String a, String b) {
        String[] x = a.replaceFirst("^v", "").split("\\."), y = b.replaceFirst("^v", "").split("\\.");
        for (int i = 0; i < Math.max(x.length, y.length); i++) {
            int p = i < x.length ? num(x[i]) : 0, q = i < y.length ? num(y[i]) : 0;
            if (p != q) return p > q;
        }
        return false;
    }

    private static int num(String s) {
        try { return Integer.parseInt(s.replaceAll("[^0-9].*$", "")); } catch (NumberFormatException e) { return 0; }
    }

    /** When a check last answered, or 0 if never. */
    static long lastChecked(Context ctx) {
        return sp(ctx).getLong("update_checked", 0);
    }

    private static SharedPreferences sp(Context ctx) {
        return ctx.getSharedPreferences("home", Context.MODE_PRIVATE);
    }

    // A value of the wrong type (say from an edited backup) reads as unset rather than crashing.
    private static long time(Context ctx, String key) {
        try { return sp(ctx).getLong(key, 0); } catch (ClassCastException e) { return 0; }
    }

    private static String text(Context ctx, String key) {
        try { return sp(ctx).getString(key, null); } catch (ClassCastException e) { return null; }
    }

    /** Checks if a day has passed since the last check (or always, if {@code force}). */
    static void check(Context ctx, boolean force, Listener done) {
        final Context app = ctx.getApplicationContext();
        // What the last good check found is read back first, so an update already known about is
        // still offered after a restart, even while GitHub can't be reached.
        if (latestVersion == null) latestVersion = text(app, "update_latest");
        if (apkUrl == null) apkUrl = trusted(text(app, "update_url"));
        long now = System.currentTimeMillis();
        long age = now - time(app, "update_checked"), sinceTry = now - time(app, "update_tried");
        // A negative age means the clock was put back: that counts as due, not as "just checked".
        // After a check that failed, the next one waits an hour rather than running on every visit.
        if (!force && ((age >= 0 && age < DAY) || (sinceTry >= 0 && sinceTry < HOUR))) {
            done.changed();
            return;
        }
        if (state == 1 || state == 2) return;
        state = 1;
        error = null;
        done.changed();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                JSONObject rel = new JSONObject(new String(get(LATEST), "UTF-8"));
                String tag = rel.getString("tag_name");
                String url = null;
                JSONArray assets = rel.optJSONArray("assets");
                for (int i = 0; assets != null && i < assets.length(); i++) {
                    JSONObject a = assets.getJSONObject(i);
                    if (a.optString("name").endsWith(".apk")) url = trusted(a.getString("browser_download_url"));
                }
                latestVersion = tag.replaceFirst("^v", "");
                apkUrl = url;
                sp(app).edit().putLong("update_checked", System.currentTimeMillis()).remove("update_tried")
                        .putString("update_latest", latestVersion).putString("update_url", url).apply();
                state = 0;
            } catch (Exception e) {
                sp(app).edit().putLong("update_tried", System.currentTimeMillis()).apply();
                state = 3;
                error = "Couldn't reach GitHub";
            }
            main.post(done::changed);
        }, "update-check").start();
    }

    /** True when Android lets Hush install updates; if not, opens the setting that allows it. */
    static boolean ensureAllowed(Context ctx) {
        if (ctx.getPackageManager().canRequestPackageInstalls()) return true;
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.getPackageName()))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        // As in HomeActivity.startSafely: keep the Fire TV Home redirect from covering the setting.
        HomeRedirectService.pause(3000);
        try {
            ctx.startActivity(i);
        } catch (Exception e) {
            try {
                ctx.startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception ignored) { }
        }
        return false;
    }

    /**
     * True when an automatic install may start now: Android already allows Hush to install, and
     * none has been started in the last day (so saying no to Android's question, or a failed
     * download, isn't followed by another try every time the home screen shows).
     */
    static boolean autoInstallDue(Context ctx) {
        if (state == 1 || state == 2 || !updateAvailable(ctx)) return false;
        if (!ctx.getPackageManager().canRequestPackageInstalls()) return false;
        long since = System.currentTimeMillis() - time(ctx, "update_auto_tried");
        return since >= DAY || since < 0; // a clock put back must not hold updates off
    }

    static void autoInstallStarted(Context ctx) {
        sp(ctx).edit().putLong("update_auto_tried", System.currentTimeMillis()).apply();
    }

    /** The address if it is one of the project's own release downloads, otherwise null. */
    private static String trusted(String url) {
        return url != null && url.startsWith(DOWNLOADS) ? url : null;
    }

    /** Downloads the newest release and hands it to Android's installer. */
    static void install(Context ctx, Listener changed) {
        install(ctx, changed, null);
    }

    /**
     * As {@link #install(Context, Listener)}, for an update nobody asked for: once it is fetched,
     * {@code gate} is asked whether the home screen is still up with nothing open. If not, the
     * update is dropped and tried again the next time the home screen shows, so Android's
     * question never lands on another app or in the middle of something.
     */
    static void install(Context ctx, Listener changed, final Gate gate) {
        final Context app = ctx.getApplicationContext();
        final String url = apkUrl;
        if (url == null || state == 2) return;
        state = 2;
        progress = 0;
        error = null;
        changed.changed();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            File apk = new File(app.getCacheDir(), "update.apk");
            PackageInstaller pi = app.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                HttpURLConnection c = open(url);
                long total, done = 0;
                try {
                    total = c.getContentLengthLong();
                    if (total > APK_MAX) throw new Exception("download too large");
                    try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(apk)) {
                        byte[] buf = new byte[64 * 1024];
                        int n, lastPct = -1;
                        while ((n = in.read(buf)) > 0) {
                            // The length a server states can be missing or wrong, so the count decides.
                            if (done + n > APK_MAX) throw new Exception("download too large");
                            out.write(buf, 0, n);
                            done += n;
                            int pct = total > 0 ? (int) (done * 100 / total) : 0;
                            if (pct != lastPct) {
                                lastPct = pct;
                                progress = pct;
                                main.post(changed::changed);
                            }
                        }
                    }
                } finally {
                    c.disconnect();
                }
                if (total > 0 && done != total) throw new Exception("incomplete download");
                if (!sameApp(app, apk)) throw new Exception("not signed by the same key");
                if (gate != null && !gate.open()) {
                    sp(app).edit().remove("update_auto_tried").apply();
                    apk.delete();
                    state = 0;
                    main.post(changed::changed);
                    return;
                }
                PackageInstaller.SessionParams params =
                        new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                params.setAppPackageName(app.getPackageName());
                // Android 12 and newer install an app's update to itself without asking; if they
                // decide to ask after all, or on older versions, Android's question is shown.
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
                }
                id = pi.createSession(params);
                try (PackageInstaller.Session session = pi.openSession(id)) {
                    try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("hush.apk", 0, apk.length())) {
                        byte[] buf = new byte[64 * 1024];
                        int n;
                        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                        session.fsync(out);
                    }
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    PendingIntent pending = PendingIntent.getBroadcast(app, id,
                            new Intent(app, Result.class), flags);
                    session.commit(pending.getIntentSender());
                }
                state = 0;
            } catch (Exception e) {
                if (id != -1) {
                    try { pi.abandonSession(id); } catch (Exception ignored) { }
                }
                state = 3;
                error = "Download failed";
                failedPending = true;
            }
            apk.delete();
            main.post(changed::changed);
        }, "update-install").start();
    }

    /** True if the downloaded file is this app, signed with the same key as the installed copy. */
    @SuppressWarnings("deprecation")
    private static boolean sameApp(Context ctx, File apk) throws Exception {
        PackageManager pm = ctx.getPackageManager();
        // Both ways of asking, because Android 9 and some later versions answer the newer one
        // with nothing for a file that is not installed yet.
        int flag = Build.VERSION.SDK_INT >= 28
                ? PackageManager.GET_SIGNING_CERTIFICATES | PackageManager.GET_SIGNATURES : PackageManager.GET_SIGNATURES;
        PackageInfo theirs = pm.getPackageArchiveInfo(apk.getPath(), flag);
        if (theirs == null || !ctx.getPackageName().equals(theirs.packageName)) return false;
        PackageInfo ours = pm.getPackageInfo(ctx.getPackageName(), flag);
        // Only ever forwards: a release whose file is not newer than this copy would otherwise
        // be installed again every day.
        if (versionCode(theirs) <= versionCode(ours)) return false;
        // Like is compared with like: the newer answer from both, or else the older one from both.
        Signature[] s = signers(theirs), mine = signers(ours);
        if (s == null || s.length == 0 || mine == null || mine.length == 0) {
            s = theirs.signatures;
            mine = ours.signatures;
        }
        // Never accepted when either side has no signer to show.
        return s != null && s.length > 0 && mine != null && mine.length > 0 && sameSet(s, mine);
    }

    /** True if both lists hold the same signers, in any order. */
    private static boolean sameSet(Signature[] a, Signature[] b) {
        return new java.util.HashSet<>(Arrays.asList(a)).equals(new java.util.HashSet<>(Arrays.asList(b)));
    }

    @SuppressWarnings("deprecation")
    private static long versionCode(PackageInfo info) {
        return Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
    }

    @SuppressWarnings("deprecation")
    private static Signature[] signers(PackageInfo info) {
        if (Build.VERSION.SDK_INT < 28) return info.signatures;
        return info.signingInfo == null ? null : info.signingInfo.getApkContentsSigners();
    }

    private static HttpURLConnection open(String address) throws Exception {
        String u = address;
        for (int hops = 0; hops < 5; hops++) {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", "tv-launcher");
            c.setRequestProperty("Accept", "application/vnd.github+json, application/octet-stream, */*");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                u = new URL(new URL(u), c.getHeaderField("Location")).toString();
                if (!u.startsWith("https://")) throw new Exception("insecure redirect");
                c.disconnect();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new Exception("HTTP " + code);
            }
            return c;
        }
        throw new Exception("too many redirects");
    }

    private static byte[] get(String address) throws Exception {
        HttpURLConnection c = open(address);
        try (InputStream in = c.getInputStream()) {
            if (c.getContentLengthLong() > JSON_MAX) throw new Exception("reply too large");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > JSON_MAX) throw new Exception("reply too large");
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** Receives the installer's answer; shows its confirmation screen when it asks for one. */
    public static final class Result extends BroadcastReceiver {
        @Override
        public void onReceive(Context ctx, Intent intent) {
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    try {
                        ctx.startActivity(confirm);
                        awaitingAnswer = true;
                        Listener l = asking;
                        if (l != null) l.changed();
                    } catch (Exception ignored) { }
                }
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                state = 0; // the user said no
                awaitingAnswer = false;
                declined = true;
                Listener l = answered;
                if (l != null) l.changed();
            } else if (status != PackageInstaller.STATUS_SUCCESS) {
                awaitingAnswer = false;
                if (failed == null) failedPending = true; // the home screen isn't in front to be told
                state = 3;
                error = "Android didn't install the update";
                Listener l = failed;
                if (l != null) l.changed();
            }
        }
    }
}

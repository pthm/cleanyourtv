package com.gathin.tvhome;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.tv.TvContract;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/**
 * The Continue watching row's data: every app's Watch Next rows (docs/watch-next.md), and their posters.
 * Needs READ_TV_LISTINGS (build-and-install grants it); without it the row stays empty. Reads only rows
 * the apps mark searchable, which is all a sideloaded launcher can see.
 */
final class ContinueWatching {
    static final class Item {
        String pkg, title, meta, poster, link;
        float progress;   // 0..1, or 0 when the app gave no position
        long engaged;

        String key() {
            return pkg + '\n' + title;
        }
    }

    private static final String[] COLS = {
            TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME,
            TvContract.WatchNextPrograms.COLUMN_TITLE,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_TITLE,
            TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
            TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
            TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS,
            TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI,
            TvContract.WatchNextPrograms.COLUMN_THUMBNAIL_URI,
            TvContract.WatchNextPrograms.COLUMN_INTENT_URI,
    };
    private static final int MAX_ITEMS = 15;

    private ContinueWatching() {
    }

    /** Newest first: continue, next and new episodes engaged within maxDays, not nearly finished, one per title. */
    static List<Item> load(Context c, int maxDays) {
        List<Item> out = new ArrayList<>();
        if (c.checkSelfPermission("android.permission.READ_TV_LISTINGS") != PackageManager.PERMISSION_GRANTED) return out;
        PackageManager pm = c.getPackageManager();
        long since = System.currentTimeMillis() - maxDays * 86_400_000L;
        Map<String, Item> newest = new HashMap<>();
        Map<String, String> labels = new HashMap<>();
        // No selection: a caller without ACCESS_ALL_EPG_DATA gets a SecurityException for one (docs/watch-next.md).
        try (Cursor q = c.getContentResolver().query(TvContract.WatchNextPrograms.CONTENT_URI, COLS, null, null, null)) {
            while (q != null && q.moveToNext()) {
                int type = q.isNull(5) ? -1 : q.getInt(5);
                if (type == TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_WATCHLIST) continue;
                long engaged = q.getLong(6);
                if (engaged < since) continue;
                long pos = q.getLong(7), dur = q.getLong(8);
                float progress = dur > 0 ? Math.min(1f, pos / (float) dur) : 0f;
                if (progress >= 0.95f) continue;
                Item it = new Item();
                it.pkg = q.getString(0);
                it.title = q.getString(1);
                if (it.pkg == null || it.title == null || it.title.isEmpty()) continue;
                String label = labels.computeIfAbsent(it.pkg, p -> appLabel(pm, p));
                if (label == null) continue;   // not installed, or disabled
                it.meta = meta(q.getString(3), q.getString(4), q.getString(2), label);
                it.poster = q.getString(9) != null ? q.getString(9) : q.getString(10);
                it.link = q.getString(11);
                it.progress = progress;
                it.engaged = engaged;
                Item old = newest.get(it.key());
                if (old == null || old.engaged < engaged) newest.put(it.key(), it);
            }
        } catch (RuntimeException e) {
            return out;   // a provider that refuses or breaks: no row, Home carries on
        }
        out.addAll(newest.values());
        out.sort((a, b) -> Long.compare(b.engaged, a.engaged));
        return out.size() > MAX_ITEMS ? new ArrayList<>(out.subList(0, MAX_ITEMS)) : out;
    }

    private static String appLabel(PackageManager pm, String pkg) {
        try {
            if (!pm.getApplicationInfo(pkg, 0).enabled) return null;
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return null;
        }
    }

    /** "S6 E5 · Tethics · Max", or just the app's name for a film. */
    static String meta(String season, String episode, String episodeTitle, String app) {
        StringBuilder s = new StringBuilder();
        if (season != null && !season.isEmpty()) s.append('S').append(season);
        if (episode != null && !episode.isEmpty()) s.append(s.length() > 0 ? " E" : "E").append(episode);
        if (episodeTitle != null && !episodeTitle.isEmpty()) s.append(s.length() > 0 ? " · " : "").append(episodeTitle);
        return s.length() > 0 ? s.append(" · ").append(app).toString() : app;
    }

    /** The row's link, opened in its own app; the app's start screen when there is no link or it does not resolve. */
    static Intent intent(Context c, Item it) {
        PackageManager pm = c.getPackageManager();
        if (it.link != null) {
            try {
                Intent i = it.link.startsWith("intent:")
                        ? Intent.parseUri(it.link, Intent.URI_INTENT_SCHEME)
                        : new Intent(Intent.ACTION_VIEW, Uri.parse(it.link));
                i.setPackage(it.pkg);
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (pm.resolveActivity(i, 0) != null) return i;
            } catch (Exception ignored) {
                // a malformed link: fall back to the app
            }
        }
        Intent launch = pm.getLeanbackLaunchIntentForPackage(it.pkg);
        if (launch == null) launch = pm.getLaunchIntentForPackage(it.pkg);
        return launch;
    }

    /**
     * Posters: kept on disk for a month, decoded about 480 px wide, the last few held in memory.
     * ponytail: count-based memory cache, size it in bytes if posters get large.
     */
    static final class Posters {
        private static final long MAX_AGE_MS = 30L * 86_400_000L;
        private final LruCache<String, Bitmap> mem = new LruCache<>(20);
        private final ExecutorService pool = Executors.newFixedThreadPool(2);
        private final Handler main = new Handler(Looper.getMainLooper());
        private final ContentResolver resolver;
        private final File dir;

        Posters(Context c) {
            resolver = c.getContentResolver();
            dir = new File(c.getCacheDir(), "posters");
            pool.execute(() -> {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
                File[] files = dir.listFiles();
                long old = System.currentTimeMillis() - MAX_AGE_MS;
                if (files != null) for (File f : files) if (f.lastModified() < old) //noinspection ResultOfMethodCallIgnored
                    f.delete();
            });
        }

        Bitmap cached(String url) {
            return url == null ? null : mem.get(url);
        }

        /** Calls back on the main thread, with null when the poster could not be had. */
        void load(String url, Consumer<Bitmap> done) {
            Bitmap hit = cached(url);
            if (hit != null || url == null) {
                done.accept(hit);
                return;
            }
            pool.execute(() -> {
                Bitmap b = null;
                try {
                    b = decode(url);
                } catch (Exception | OutOfMemoryError ignored) {
                    // offline, gone or not an image: the card keeps its plain face
                }
                if (b != null) mem.put(url, b);
                Bitmap result = b;
                main.post(() -> done.accept(result));
            });
        }

        void shutdown() {
            pool.shutdownNow();
        }

        private Bitmap decode(String url) throws Exception {
            File f = null;
            if (url.startsWith("http://") || url.startsWith("https://")) {
                f = new File(dir, Integer.toHexString(url.hashCode()) + "_" + url.length());
                if (!f.exists()) download(url, f);
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = open(url, f)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            o.inSampleSize = 1;
            while (o.outWidth / (o.inSampleSize * 2) >= 480) o.inSampleSize *= 2;
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            try (InputStream in = open(url, f)) {
                return BitmapFactory.decodeStream(in, null, o);
            }
        }

        private InputStream open(String url, File cached) throws Exception {
            return cached != null ? new FileInputStream(cached) : resolver.openInputStream(Uri.parse(url));
        }

        private static void download(String url, File to) throws Exception {
            HttpURLConnection http = (HttpURLConnection) new URL(url).openConnection();
            http.setConnectTimeout(8000);
            http.setReadTimeout(8000);
            try {
                if (http.getResponseCode() != 200) throw new Exception("HTTP " + http.getResponseCode());
                File tmp = new File(to.getPath() + ".part");
                try (InputStream in = http.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[16384];
                    for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
                }
                if (!tmp.renameTo(to)) throw new Exception("rename");
            } finally {
                http.disconnect();
            }
        }
    }
}

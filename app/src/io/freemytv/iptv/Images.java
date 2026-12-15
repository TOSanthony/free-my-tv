package io.freemytv.iptv;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Logos and posters: downloaded off the UI thread, kept in memory and on the TV (`DiskCache`), one try a day each. */
final class Images {
    interface Got {
        void got(String url, Bitmap b);
    }

    private static final LruCache<String, Bitmap> CACHE =
            new LruCache<String, Bitmap>((int) (Runtime.getRuntime().maxMemory() / 8)) {
                @Override protected int sizeOf(String key, Bitmap b) { return b.getByteCount(); }
            };
    private static final Set<String> BAD = Collections.synchronizedSet(new HashSet<String>());
    /**
     * Six downloads at once, and the newest request first: what was asked last is what's on screen, so a fast scroll
     * doesn't wait for the pictures it already left behind.
     */
    private static final ExecutorService POOL = new ThreadPoolExecutor(6, 6, 30, TimeUnit.SECONDS,
            new LinkedBlockingDeque<Runnable>() {
                @Override public boolean offer(Runnable r) {
                    return offerFirst(r);
                }
            }, background("images"));
    /** Pictures a row or two ahead of the scroll: one at a time, after everything on screen. */
    private static final ExecutorService WARM = Executors.newSingleThreadExecutor(background("warm"));
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** What is kept on the TV: a picture never needs more than this, so it decodes fast the next time. */
    private static final int STORE_W = 400;
    private static final int STORE_H = 600;

    private Images() {}

    /** Background threads: decoding pictures must never take the UI thread's turn. */
    private static ThreadFactory background(final String name) {
        return new ThreadFactory() {
            @Override public Thread newThread(final Runnable r) {
                return new Thread(new Runnable() {
                    @Override public void run() {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
                        r.run();
                    }
                }, "tvosiptv-" + name);
            }
        };
    }

    static Bitmap peek(String url) {
        return CACHE.get(url);
    }

    static void load(String url, int maxW, int maxH, Got cb) {
        load(url, maxW, maxH, cb, null);
    }

    /** Gets the picture into memory without showing it yet (the next rows of a grid). */
    static void warm(final String url, final int maxW, final int maxH) {
        if (url == null || !url.startsWith("http") || CACHE.get(url) != null) return;
        WARM.execute(new Runnable() {
            @Override public void run() {
                fetch(url, maxW, maxH);
            }
        });
    }

    /** failed (may be null) runs on the UI thread when the picture can't be had, so a card can look elsewhere. */
    static void load(final String url, final int maxW, final int maxH, final Got cb, final Runnable failed) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                Bitmap b = fetch(url, maxW, maxH);
                if (b == null) {
                    if (failed != null) MAIN.post(failed);
                    return;
                }
                final Bitmap got = b;
                MAIN.post(new Runnable() {
                    @Override public void run() { cb.got(url, got); }
                });
            }
        });
    }

    /** A big picture (a film's backdrop) kept at up to 1280x720, apart from the light copies of posters. */
    static void wide(final String url, final Got cb) {
        POOL.execute(new Runnable() {
            @Override public void run() {
                final String key = url + "#wide";
                Bitmap b = CACHE.get(key);
                try {
                    if (b == null && !BAD.contains(key)) {
                        byte[] data = DiskCache.read(DiskCache.IMAGES, key);
                        if (data != null) {
                            b = decode(data, 1280, 720);
                        } else {
                            byte[] raw = Http.bytes(url, 6 << 20);
                            if (raw != null) {
                                b = decode(raw, 1280, 720);
                                if (b != null) store(key, b);
                            }
                        }
                        if (b != null) CACHE.put(key, b);
                        else BAD.add(key);
                    }
                } catch (Exception e) {
                    b = null;
                } catch (OutOfMemoryError e) {
                    b = null;
                    CACHE.evictAll();
                }
                final Bitmap got = b;
                if (got != null) MAIN.post(new Runnable() {
                    @Override public void run() { cb.got(url, got); }
                });
            }
        });
    }

    /** Memory, then the TV, then the server (a picture never seen). Off the UI thread. */
    private static Bitmap fetch(String url, int maxW, int maxH) {
        Bitmap b = CACHE.get(url);
        if (b != null) return b;
        if (BAD.contains(url) || DiskCache.isBad(url)) return null;
        try {
            byte[] data = DiskCache.read(DiskCache.IMAGES, url);
            if (data == null) {
                byte[] raw = Http.bytes(url, 4 << 20);
                if (raw != null) {
                    Bitmap big = decode(raw, STORE_W, STORE_H);
                    if (big != null) {
                        store(url, big);
                        b = fit(big, maxW, maxH);
                    }
                }
            } else {
                b = decode(data, maxW, maxH);
                // A copy kept by an earlier version is the original (heavy): keep a light one instead.
                if (b != null && data.length > 150000) {
                    Bitmap big = decode(data, STORE_W, STORE_H);
                    if (big != null) store(url, big);
                }
            }
        } catch (Exception e) {
            b = null;
        } catch (OutOfMemoryError e) {
            b = null;
            CACHE.evictAll();
        }
        if (b != null) CACHE.put(url, b);
        else {
            BAD.add(url);
            DiskCache.markBad(url);
        }
        return b;
    }

    private static void store(String url, Bitmap big) {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(48 << 10);
        boolean ok = big.hasAlpha() ? big.compress(Bitmap.CompressFormat.PNG, 100, out)
                : big.compress(Bitmap.CompressFormat.JPEG, 88, out);
        if (ok) DiskCache.write(DiskCache.IMAGES, url, out.toByteArray());
    }

    /** Decoded at the smallest size that still covers maxW x maxH, then brought to it. */
    private static Bitmap decode(byte[] data, int maxW, int maxH) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0) return null;
        int s = 1;
        while (o.outWidth / (s * 2) >= maxW && o.outHeight / (s * 2) >= maxH) s *= 2;
        o = new BitmapFactory.Options();
        o.inSampleSize = s;
        Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        return b == null ? null : fit(b, maxW, maxH);
    }

    /** A picture a lot bigger than its card is scaled down to cover it: less memory, so more pictures stay in the cache. */
    private static Bitmap fit(Bitmap b, int maxW, int maxH) {
        float f = Math.max((float) maxW / b.getWidth(), (float) maxH / b.getHeight());
        if (f >= 0.85f) return b;
        int w = Math.max(1, Math.round(b.getWidth() * f));
        int h = Math.max(1, Math.round(b.getHeight() * f));
        Bitmap r = Bitmap.createScaledBitmap(b, w, h, true);
        if (r != b) b.recycle();
        return r;
    }
}

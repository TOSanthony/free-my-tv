package io.freemytv.iptv;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Pictures and pages kept on the TV so the provider isn't asked twice (fewer requests, no ban). Files sit in the app's
 * cache folder, named by a hash of the address (the address can hold the account's password, so it is never a name), and
 * the oldest are removed when a folder goes over its size. Android may also empty the cache folder when space runs out:
 * everything here can simply be downloaded again.
 */
final class DiskCache {
    static final String IMAGES = "img";
    static final String PAGES = "pages";
    static final long IMAGES_MAX = 150L << 20;
    static final long PAGES_MAX = 20L << 20;
    /** A picture that failed isn't asked again for a day. */
    static final long BAD_FOR = 24L * 3600 * 1000;

    private static File root;
    private static final AtomicInteger writes = new AtomicInteger();

    private DiskCache() {}

    static synchronized void init(Context c) {
        if (root != null) return;
        root = new File(c.getApplicationContext().getCacheDir(), "tvosiptv");
        new Thread(new Runnable() {
            @Override public void run() {
                trim(IMAGES, IMAGES_MAX);
                trim(PAGES, PAGES_MAX);
            }
        }, "cache-trim").start();
    }

    private static File file(String dir, String key, String ext) {
        if (root == null) return null;
        File d = new File(root, dir);
        if (!d.isDirectory() && !d.mkdirs()) return null;
        return new File(d, hash(key) + ext);
    }

    private static String hash(String s) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-1").digest(s.getBytes("UTF-8"));
            StringBuilder b = new StringBuilder();
            for (byte x : h) b.append(String.format("%02x", x & 0xff));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /** The saved bytes, or null; reading marks the file as recently used. */
    static byte[] read(String dir, String key) {
        File f = file(dir, key, "");
        if (f == null || !f.isFile()) return null;
        try {
            InputStream in = new FileInputStream(f);
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream((int) Math.max(16, f.length()));
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                f.setLastModified(System.currentTimeMillis());
                return out.toByteArray();
            } finally {
                in.close();
            }
        } catch (IOException e) {
            return null;
        }
    }

    /** When the file was written, 0 when there is none. Reading a picture moves its time; pages are read through ageOf. */
    static long writtenAt(String dir, String key) {
        File f = file(dir, key, "");
        return f != null && f.isFile() ? f.lastModified() : 0;
    }

    static void write(String dir, String key, byte[] data) {
        File f = file(dir, key, "");
        if (f == null) return;
        File tmp = new File(f.getPath() + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(data);
            } finally {
                out.close();
            }
            if (!tmp.renameTo(f)) tmp.delete();
        } catch (IOException e) {
            tmp.delete();
        }
        if (writes.incrementAndGet() % 100 == 0) trim(dir, IMAGES.equals(dir) ? IMAGES_MAX : PAGES_MAX);
    }

    static boolean isBad(String key) {
        File f = file(IMAGES, key, ".bad");
        return f != null && f.isFile() && System.currentTimeMillis() - f.lastModified() < BAD_FOR;
    }

    static void markBad(String key) {
        File f = file(IMAGES, key, ".bad");
        if (f == null) return;
        try {
            new FileOutputStream(f).close();
            f.setLastModified(System.currentTimeMillis());
        } catch (IOException e) {
            // Not kept: it is asked again next time.
        }
    }

    /** Removes the least recently used files until the folder is under max. */
    static void trim(String dir, long max) {
        if (root == null) return;
        File[] all = new File(root, dir).listFiles();
        if (all == null) return;
        long total = 0;
        for (File f : all) total += f.length();
        if (total <= max) return;
        Arrays.sort(all, new Comparator<File>() {
            @Override public int compare(File a, File b) {
                return Long.compare(a.lastModified(), b.lastModified());
            }
        });
        for (File f : all) {
            if (total <= max * 9 / 10) break;
            total -= f.length();
            f.delete();
        }
    }
}

package io.freemytv.iptv;

import java.nio.charset.StandardCharsets;
import java.util.zip.CRC32;

/** Where the person stopped in a movie or an episode. Kept under a hash of the address, never the address itself. */
final class Resume {
    private Resume() {}

    private static String key(String url) {
        byte[] b = url.getBytes(StandardCharsets.UTF_8);
        CRC32 c = new CRC32();
        c.update(b, 0, b.length);
        return "r" + Long.toHexString(c.getValue()) + Integer.toHexString(url.hashCode());
    }

    /** Milliseconds to start from; 0 when never started, -1 when seen to the end. */
    static long get(String url) {
        return Prefs.getLong(key(url), 0L);
    }

    static void set(String url, long ms) {
        Prefs.putLong(key(url), ms);
    }

    static String time(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long r = s % 60;
        if (h > 0) return h + ":" + (m < 10 ? "0" : "") + m + ":" + (r < 10 ? "0" : "") + r;
        return m + ":" + (r < 10 ? "0" : "") + r;
    }

    /** 00:00 or 1:02:03, as the player's bar shows it. */
    static String clock(long ms) {
        long s = Math.max(0, ms / 1000);
        long h = s / 3600;
        long m = (s % 3600) / 60;
        long r = s % 60;
        String mm = (m < 10 ? "0" : "") + m;
        String ss = (r < 10 ? "0" : "") + r;
        return h > 0 ? h + ":" + mm + ":" + ss : mm + ":" + ss;
    }
}

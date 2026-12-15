package io.freemytv.iptv;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.zip.GZIPInputStream;

/** Plain downloads. Errors carry no address: it can hold the account's password. */
final class Http {
    static final String UA = "Mozilla/5.0 (Linux; Android 12; TV) tvosiptv/1.0";

    private Http() {}

    static InputStream open(String address) throws IOException {
        String cur = address;
        for (int i = 0; i < 6; i++) {
            HttpURLConnection c = (HttpURLConnection) new URL(cur).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("User-Agent", UA);
            c.setRequestProperty("Accept-Encoding", "gzip");
            int code = c.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("Redirection invalide");
                cur = new URL(new URL(cur), loc).toString();
                continue;
            }
            if (code != 200) {
                c.disconnect();
                throw new IOException("Erreur HTTP " + code);
            }
            InputStream in = c.getInputStream();
            if ("gzip".equalsIgnoreCase(c.getContentEncoding())) in = new GZIPInputStream(in);
            return in;
        }
        throw new IOException("Trop de redirections");
    }

    static String string(String address) throws IOException {
        InputStream in = open(address);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } finally {
            in.close();
        }
    }

    /** At most max bytes; null when the file is bigger. */
    static byte[] bytes(String address, int max) throws IOException {
        InputStream in = open(address);
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                if (out.size() > max) return null;
            }
            return out.toByteArray();
        } finally {
            in.close();
        }
    }

    /**
     * A page kept on the TV for maxAge: asked again only when it is older (and, if the server then fails, the old copy is used
     * rather than nothing). Only answers that hold something are kept.
     */
    static String cached(String address, long maxAge) throws IOException {
        long at = DiskCache.writtenAt(DiskCache.PAGES, address);
        byte[] old = at == 0 ? null : DiskCache.read(DiskCache.PAGES, address);
        if (old != null && System.currentTimeMillis() - at < maxAge) return new String(old, "UTF-8");
        try {
            String fresh = string(address);
            if (fresh.length() > 2) DiskCache.write(DiskCache.PAGES, address, fresh.getBytes("UTF-8"));
            return fresh;
        } catch (IOException e) {
            if (old != null) return new String(old, "UTF-8");
            throw e;
        }
    }
}

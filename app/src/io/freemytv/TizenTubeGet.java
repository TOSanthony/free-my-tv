package io.freemytv;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * "Download TizenTube" in Home Settings > YouTube App: the latest release of TizenTube Cobalt (the Android and Google TV
 * client) from GitHub, its size and SHA-256 checked against what GitHub lists, then Android's own installer asks the
 * person. Only on their OK in that picker; nothing is asked of GitHub before.
 */
final class TizenTubeGet {
    static final String KEY = "get-tizentube";
    private static final String LATEST = "https://api.github.com/repos/reisxd/TizenTubeCobalt/releases/latest";
    private static final String HOST = "https://github.com/reisxd/TizenTubeCobalt/releases/download/";
    private static final String ACTION = "io.freemytv.TIZENTUBE_STATUS";
    private static final long MAX_SIZE = 150L << 20;
    private static boolean busy;

    private TizenTubeGet() {}

    static synchronized void start(final Context c) {
        if (busy) return;
        busy = true;
        final Context app = c.getApplicationContext();
        toast(app, Ui.tr("Downloading TizenTube…"));
        new Thread(() -> {
            try {
                File apk = download(app);
                install(app, apk);
            } catch (Exception e) {
                // Our own short reasons (HTTP code, asset names) are safe to show; any other exception is only its class.
                String why = e instanceof IOException && e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
                AppLog.w("TizenTube: " + why);
                toast(app, Ui.tr("TizenTube couldn't be downloaded.") + " (" + why + ")");
                synchronized (TizenTubeGet.class) {
                    busy = false;
                }
            }
        }, "tizentube-get").start();
    }

    private static File download(Context c) throws Exception {
        JSONObject release = new JSONObject(get(LATEST));
        JSONArray assets = release.getJSONArray("assets");
        JSONObject pick = null;
        for (String abi : Build.SUPPORTED_ABIS) {   // the build for this TV's processor, else the only APK
            for (int i = 0; i < assets.length() && pick == null; i++) {
                JSONObject a = assets.getJSONObject(i);
                String n = a.optString("name").toLowerCase(java.util.Locale.ROOT);
                if (n.endsWith(".apk") && abiMatches(n, abi)) pick = a;
            }
            if (pick != null) break;
        }
        if (pick == null) {
            JSONObject only = null;
            int count = 0;
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.getJSONObject(i);
                if (a.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                    only = a;
                    count++;
                }
            }
            if (count == 1) pick = only;
            else if (count > 1) {   // several and none named for this processor: the one that names no processor, else the first
                for (int i = 0; i < assets.length() && pick == null; i++) {
                    JSONObject a = assets.getJSONObject(i);
                    String n = a.optString("name").toLowerCase(java.util.Locale.ROOT);
                    if (n.endsWith(".apk") && !n.contains("arm") && !n.contains("x86") && !n.contains("v8a") && !n.contains("v7a")) pick = a;
                }
                if (pick == null) pick = only;
            }
        }
        if (pick == null) {
            StringBuilder names = new StringBuilder();
            for (int i = 0; i < assets.length(); i++) names.append(i > 0 ? ", " : "").append(assets.getJSONObject(i).optString("name"));
            throw new IOException("no APK among: " + names);
        }
        String url = pick.getString("browser_download_url"), digest = pick.optString("digest");
        long size = pick.getLong("size");
        if (!url.startsWith(HOST) || size <= 0 || size > MAX_SIZE) throw new IOException("unexpected asset");
        File dir = new File(c.getCacheDir(), "tizentube");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        File to = new File(dir, "TizenTube.apk"), part = new File(dir, "TizenTube.apk.part");
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        long total = 0;
        HttpURLConnection h = open(url);
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buffer = new byte[16384];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    total += n;
                    if (total > size) throw new IOException("larger than GitHub says");
                    sha.update(buffer, 0, n);
                    out.write(buffer, 0, n);
                }
            }
            if (total != size || digest.startsWith("sha256:") && !digest.substring(7).equalsIgnoreCase(hex(sha.digest()))) {
                throw new IOException("doesn't match GitHub's size or SHA-256");
            }
            if (!part.renameTo(to)) throw new IOException("couldn't save");
        } catch (Exception e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw e;
        } finally {
            h.disconnect();
        }
        return to;
    }

    private static boolean abiMatches(String name, String abi) {
        switch (abi) {
            case "arm64-v8a": return name.contains("arm64") || name.contains("v8a");
            case "armeabi-v7a": return name.contains("armeabi") || name.contains("v7a") || name.contains("armv7");
            case "x86_64": return name.contains("x86_64") || name.contains("x64");
            case "x86": return name.contains("x86") && !name.contains("x86_64");
            default: return false;
        }
    }

    private static void install(final Context c, File apk) throws Exception {
        PackageInstaller installer = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        params.setSize(apk.length());
        int id = installer.createSession(params);
        final BroadcastReceiver[] holder = new BroadcastReceiver[1];
        holder[0] = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent intent) {
                int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
                if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                    Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                    try {
                        if (confirm != null) ctx.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (RuntimeException e) {
                        AppLog.w("TizenTube: Android's installer didn't open");
                    }
                    return;
                }
                try {
                    c.unregisterReceiver(holder[0]);
                } catch (RuntimeException ignored) {
                }
                //noinspection ResultOfMethodCallIgnored
                apk.delete();
                synchronized (TizenTubeGet.class) {
                    busy = false;
                }
                if (status == PackageInstaller.STATUS_SUCCESS) toast(c, Ui.tr("TizenTube is installed."));
                else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) toast(c, Ui.tr("TizenTube couldn't be installed."));
            }
        };
        IntentFilter filter = new IntentFilter(ACTION);
        if (Build.VERSION.SDK_INT >= 33) c.registerReceiver(holder[0], filter, 4);   // RECEIVER_NOT_EXPORTED
        else c.registerReceiver(holder[0], filter);
        try (PackageInstaller.Session session = installer.openSession(id)) {
            try (InputStream in = new FileInputStream(apk); OutputStream out = session.openWrite("TizenTube.apk", 0, apk.length())) {
                byte[] buffer = new byte[16384];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                session.fsync(out);
            }
            Intent done = new Intent(ACTION).setPackage(c.getPackageName());
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            session.commit(PendingIntent.getBroadcast(c, id, done, flags).getIntentSender());
        }
    }

    private static void toast(final Context c, final String text) {
        new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(c, text, Toast.LENGTH_LONG).show());
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(30000);
        h.setRequestProperty("User-Agent", "FreeMyTV");
        return h;
    }

    private static String get(String url) throws IOException {
        HttpURLConnection h = open(url);
        h.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int n;
                while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
                return out.toString("UTF-8");
            }
        } finally {
            h.disconnect();
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder();
        for (byte b : bytes) s.append(String.format("%02x", b & 255));
        return s.toString();
    }
}

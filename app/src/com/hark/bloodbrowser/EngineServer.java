package com.hark.bloodbrowser;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Runs the Blood Browser engine (libbloodbrowser.so, an executable packaged as a
 * native library so Android extracts it executable into nativeLibraryDir) as a
 * loopback-only HTTP API server: "blood-browser serve --host 127.0.0.1".
 */
final class EngineServer {
    private static final String TAG = "BloodEngine";

    private final Context ctx;
    private Process process;
    private int port;
    private String token;
    private final StringBuilder log = new StringBuilder();

    EngineServer(Context ctx) { this.ctx = ctx.getApplicationContext(); }

    synchronized boolean isRunning() {
        if (process == null) return false;
        try { process.exitValue(); return false; } catch (IllegalThreadStateException e) { return true; }
    }

    synchronized int port() { return port; }
    synchronized String token() { return token; }

    synchronized String recentLog() {
        int n = log.length();
        return n > 2000 ? log.substring(n - 2000) : log.toString();
    }

    /** Starts the engine if needed and waits until /health answers. Call off the UI thread. */
    synchronized void ensureStarted() throws Exception {
        if (isRunning() && healthy()) return;
        stop();
        File bin = new File(ctx.getApplicationInfo().nativeLibraryDir, "libbloodbrowser.so");
        if (!bin.exists()) throw new IllegalStateException("Engine binary missing: " + bin);
        File home = ctx.getFilesDir();
        File cache = ctx.getCacheDir();
        File fontsConf = new File(home, "fonts.conf");
        writeText(fontsConf,
                "<?xml version=\"1.0\"?>\n<fontconfig>\n"
                + "  <dir>/system/fonts</dir>\n  <dir>/product/fonts</dir>\n"
                + "</fontconfig>\n");
        File resolv = new File(home, "resolv.conf");
        writeText(resolv, resolvConf());
        File tokenFile = new File(home, "token");
        byte[] raw = new byte[24];
        new SecureRandom().nextBytes(raw);
        StringBuilder hex = new StringBuilder();
        for (byte b : raw) hex.append(String.format("%02x", b));
        token = hex.toString();
        writeText(tokenFile, token + "\n");
        tokenFile.setReadable(false, false);
        tokenFile.setReadable(true, true);

        port = freePort();
        List<String> cmd = new ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("serve");
        cmd.add("--host"); cmd.add("127.0.0.1");
        cmd.add("--port"); cmd.add(String.valueOf(port));
        cmd.add("--token-file"); cmd.add(tokenFile.getAbsolutePath());
        cmd.add("-j"); cmd.add("1");
        cmd.add("--memory-mb"); cmd.add("768");
        cmd.add("--timeout-ms"); cmd.add("45000");
        cmd.add("--max-output"); cmd.add("33554432");
        cmd.add("--block-private-networks");
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(home);
        pb.redirectErrorStream(true);
        Map<String, String> env = pb.environment();
        env.put("HOME", home.getAbsolutePath());
        env.put("XDG_CACHE_HOME", cache.getAbsolutePath());
        env.put("XDG_DATA_HOME", home.getAbsolutePath());
        env.put("TMPDIR", cache.getAbsolutePath());
        env.put("FONTCONFIG_FILE", fontsConf.getAbsolutePath());
        // Read by the bundled libbbcompat.so shim (our own code) that maps the
        // Linux resolver/zoneinfo paths onto files the app can provide.
        env.put("BLOOD_ANDROID_RESOLV_CONF", resolv.getAbsolutePath());
        File shim = new File(ctx.getApplicationInfo().nativeLibraryDir, "libbbcompat.so");
        if (shim.exists()) env.put("LD_PRELOAD", shim.getAbsolutePath());
        env.put("NO_COLOR", "1");
        process = pb.start();
        final InputStream out = process.getInputStream();
        Thread t = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(out, StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    Log.i(TAG, line);
                    synchronized (EngineServer.this) {
                        log.append(line).append('\n');
                        if (log.length() > 20000) log.delete(0, log.length() - 10000);
                    }
                }
            } catch (Exception ignored) { }
        }, "engine-log");
        t.setDaemon(true);
        t.start();

        long deadline = System.currentTimeMillis() + 15000;
        while (System.currentTimeMillis() < deadline) {
            if (!isRunning()) throw new IllegalStateException("Engine exited (" + process.exitValue() + "):\n" + recentLog());
            if (healthy()) return;
            Thread.sleep(150);
        }
        throw new IllegalStateException("Engine did not answer /health in time:\n" + recentLog());
    }

    synchronized void stop() {
        if (process != null) {
            process.destroy();
            process = null;
        }
    }

    private boolean healthy() {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/health").openConnection();
            c.setConnectTimeout(500);
            c.setReadTimeout(1000);
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            return c.getResponseCode() == 200;
        } catch (Exception e) {
            return false;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** DNS servers of the active network, so the engine's own resolver works on Android. */
    private String resolvConf() {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network net = cm == null ? null : cm.getActiveNetwork();
            LinkProperties lp = net == null ? null : cm.getLinkProperties(net);
            if (lp != null) {
                for (InetAddress a : lp.getDnsServers()) {
                    String h = a.getHostAddress();
                    int pct = h.indexOf('%');
                    if (pct >= 0) h = h.substring(0, pct);
                    sb.append("nameserver ").append(h).append('\n');
                    if (++n >= 3) break;
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "No DNS servers from ConnectivityManager", e);
        }
        if (n == 0) {
            // Public resolvers as a last resort when the network reports none.
            sb.append("nameserver 1.1.1.1\nnameserver 8.8.8.8\n");
        }
        sb.append("options ndots:1\n");
        return sb.toString();
    }

    private static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return s.getLocalPort();
        }
    }

    private static void writeText(File f, String s) throws Exception {
        try (OutputStream o = new FileOutputStream(f)) { o.write(s.getBytes(StandardCharsets.UTF_8)); }
    }
}

package shop.payconfirm.app;

import android.content.Context;
import java.io.*;
import java.util.regex.*;

/** Runs the bundled cloudflared binary and reads the public link from its output. */
public final class Tunnel {
    private static final Pattern URL = Pattern.compile("https://[a-z0-9-]+\\.trycloudflare\\.com");
    private final Context ctx;
    private final Prefs prefs;
    private final int port;
    private volatile boolean running;
    private volatile Process proc;
    public volatile String url = "";
    public volatile String status = "Starting...";
    public volatile boolean connected;

    public Tunnel(Context ctx, Prefs prefs, int port) { this.ctx = ctx.getApplicationContext(); this.prefs = prefs; this.port = port; }

    public boolean tokenMode() { return !prefs.tunnelToken().isEmpty(); }

    public synchronized void start() {
        if (running) return;
        running = true;
        Thread t = new Thread(this::loop, "payconfirm-tunnel");
        t.setDaemon(true);
        t.start();
    }

    public synchronized void stop() {
        running = false;
        Process p = proc;
        if (p != null) p.destroy();
        url = "";
        connected = false;
        status = "Stopped";
    }

    private void loop() {
        File bin = new File(ctx.getApplicationInfo().nativeLibraryDir, "libcloudflared.so");
        if (!bin.exists()) {
            status = "cloudflared is missing from this build";
            Rt.log("cloudflared binary not found in the app. The server runs on this phone only.");
            return;
        }
        long delay = 3000;
        while (running) {
            long started = System.currentTimeMillis();
            try {
                runOnce(bin);
            } catch (Exception e) {
                Rt.log("Tunnel error: " + e.getMessage());
            }
            connected = false;
            if (!running) break;
            if (!tokenMode()) url = "";
            status = "Reconnecting...";
            if (System.currentTimeMillis() - started > 60000) delay = 3000;
            try { Thread.sleep(delay); } catch (InterruptedException e) { return; }
            delay = Math.min(30000, delay * 2);
        }
    }

    private void runOnce(File bin) throws Exception {
        java.util.List<String> cmd = new java.util.ArrayList<>();
        cmd.add(bin.getAbsolutePath());
        cmd.add("tunnel");
        cmd.add("--no-autoupdate");
        cmd.add("--protocol");
        cmd.add("http2");
        if (tokenMode()) {
            cmd.add("run");
            cmd.add("--token");
            cmd.add(prefs.tunnelToken());
            status = "Connecting your tunnel...";
        } else {
            cmd.add("--url");
            cmd.add("http://127.0.0.1:" + port);
            status = "Creating a new tunnel...";
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        pb.environment().put("HOME", ctx.getFilesDir().getAbsolutePath());
        pb.environment().put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
        pb.environment().put("SSL_CERT_DIR", "/system/etc/security/cacerts");
        pb.directory(ctx.getFilesDir());
        Process p = pb.start();
        proc = p;
        Rt.log("Tunnel process started");
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (!tokenMode()) {
                    Matcher m = URL.matcher(line);
                    if (m.find() && !m.group().equals(url) && !m.group().contains("api.trycloudflare")) {
                        url = m.group();
                        Rt.log("Tunnel link: " + url);
                        Relay.publish(url);
                    }
                }
                if (line.contains("Registered tunnel connection")) {
                    connected = true;
                    status = "Connected";
                } else if (line.contains(" ERR ") || line.contains("failed") || line.contains("error")) {
                    Rt.log("cloudflared: " + (line.length() > 160 ? line.substring(0, 160) : line));
                }
            }
        }
        int code = p.waitFor();
        Rt.log("Tunnel process ended (code " + code + ")");
    }
}

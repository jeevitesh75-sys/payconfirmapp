package shop.payconfirm.app;

import android.content.Context;
import java.io.File;
import java.util.ArrayDeque;
import java.util.Deque;
import shop.payconfirm.core.Engine;
import shop.payconfirm.core.HttpServer;

/** Holds the running pieces: engine, local server and tunnel. */
public final class Rt {
    public static final int PORT = 8080;
    private static final Deque<String> LOG = new ArrayDeque<>();
    private static Engine engine;
    private static HttpServer server;
    private static Tunnel tunnel;
    private static Prefs prefs;

    private Rt() {}

    public static synchronized void log(String s) {
        String t = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(new java.util.Date());
        LOG.addLast(t + "  " + s);
        while (LOG.size() > 120) LOG.removeFirst();
    }

    public static synchronized String logText() {
        StringBuilder b = new StringBuilder();
        for (String s : LOG) b.append(s).append('\n');
        return b.toString();
    }

    public static synchronized Tunnel tunnel() { return tunnel; }

    /** Settings, once the engine or server has been created (null before that). */
    public static synchronized Prefs prefs() { return prefs; }

    public static synchronized String publicUrl() {
        if (prefs != null && tunnel != null) {
            if (tunnel.tokenMode()) { String u = prefs.stableUrl(); if (!u.isEmpty()) return u; }
            else if (!tunnel.url.isEmpty()) return tunnel.url;
        }
        return "http://127.0.0.1:" + PORT;
    }

    private static Engine.Cfg cfgFor(final Prefs p) {
        return new Engine.Cfg() {
            public String vpa() { return p.vpa(); }
            public String name() { return p.shopName(); }
            public long holdMs() { return p.holdMs(); }
            public String last4() { return ""; }
            public String callbackUrl() { return p.callbackUrl(); }
            public String callbackSecret() { return p.callbackSecret(); }
            public String apiKey() { return p.apiKey(); }
            public String publicUrl() { return Rt.publicUrl(); }
            public String qrLink() { return p.get("qrLink", ""); }
            public boolean qrOnly() { return "1".equals(p.get("qrOnly", "0")); }
        };
    }

    public static File qrFile(Context c) { return new File(c.getFilesDir(), "qr.png"); }

    /** Creates the engine (loads saved payments) without starting the server. Used by the notification listener too. */
    public static synchronized Engine engine(Context c) {
        if (engine == null) {
            final Prefs p = new Prefs(c);
            prefs = p;
            engine = new Engine(cfgFor(p), new File(c.getFilesDir(), "payconfirm-data.json"), Rt::log);
        }
        return engine;
    }

    public static synchronized boolean isRunning() { return server != null; }

    public static synchronized void start(final Context c) throws Exception {
        if (server != null) { Relay.publishCurrent(); return; }  // already running: make sure the relay has the current link
        Context app = c.getApplicationContext();
        Prefs p = new Prefs(app);
        prefs = p;
        p.ensureKeys();
        Engine e = engine(app);
        final Context ac = app;
        HttpServer s = new HttpServer(e, cfgFor(p), name -> {
            try (java.io.InputStream in = ac.getAssets().open(name);
                 java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                return out.toString("UTF-8");
            }
        }, () -> {
            try {
                File f = qrFile(ac);
                if (!f.exists()) return null;
                return java.nio.file.Files.readAllBytes(f.toPath());
            } catch (Exception ex) { return null; }
        }, PORT);
        s.start();
        server = s;
        log("Server started on port " + PORT);
        tunnel = new Tunnel(app, p, PORT);
        tunnel.start();
    }

    public static synchronized void stop() {
        if (tunnel != null) { tunnel.stop(); tunnel = null; }
        if (server != null) { server.stop(); server = null; log("Server stopped"); }
    }
}

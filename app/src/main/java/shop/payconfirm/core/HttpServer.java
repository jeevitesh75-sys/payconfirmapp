package shop.payconfirm.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;

/** Minimal HTTP/1.1 server (loopback only) exposing the same routes as the old Node server. */
public final class HttpServer {
    public interface Assets { String read(String name) throws IOException; }

    private static final Pattern UUID_RE = Pattern.compile("[0-9a-f-]{36}");
    private final Engine engine;
    private final Engine.Cfg cfg;
    private final Assets assets;
    private final java.util.function.Supplier<byte[]> qr;
    private final int port;
    private ServerSocket server;
    private ExecutorService pool;
    private volatile boolean running;

    public HttpServer(Engine engine, Engine.Cfg cfg, Assets assets, java.util.function.Supplier<byte[]> qr, int port) {
        this.engine = engine; this.cfg = cfg; this.assets = assets; this.qr = qr; this.port = port;
    }

    public int port() { return server == null ? port : server.getLocalPort(); }

    public void start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), port));
        pool = Executors.newCachedThreadPool(r -> { Thread t = new Thread(r, "payconfirm-http"); t.setDaemon(true); return t; });
        running = true;
        Thread acc = new Thread(() -> {
            while (running) {
                try {
                    Socket s = server.accept();
                    pool.execute(() -> handle(s));
                } catch (IOException e) { if (!running) return; }
            }
        }, "payconfirm-accept");
        acc.setDaemon(true);
        acc.start();
    }

    public void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
        if (pool != null) pool.shutdownNow();
    }

    // ---------- request handling ----------
    private static final class Req { String method, path; Map<String, String> h = new HashMap<>(); String body = ""; }

    private void handle(Socket s) {
        try (Socket sock = s) {
            sock.setSoTimeout(10000);
            InputStream in = new BufferedInputStream(sock.getInputStream());
            OutputStream out = sock.getOutputStream();
            int code; String type = "application/json"; Object body;
            try {
                Req r = read(in);
                if (r == null) return;
                Object[] res = route(r);
                code = (Integer) res[0]; type = (String) res[1]; body = res[2];
            } catch (Engine.ApiError e) {
                code = e.code; body = Json.stringify(Collections.singletonMap("error", e.getMessage()));
            } catch (Exception e) {
                code = 500; body = "{\"error\":\"Server error\"}";
            }
            byte[] b = body instanceof byte[] ? (byte[]) body : ((String) body).getBytes(StandardCharsets.UTF_8);
            String head = "HTTP/1.1 " + code + " " + reason(code) + "\r\nContent-Type: " + type + (type.startsWith("application/json") ? "; charset=utf-8" : "")
                + "\r\nContent-Length: " + b.length + "\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.ISO_8859_1));
            out.write(b);
            out.flush();
        } catch (IOException ignored) {}
    }

    private static String reason(int c) {
        switch (c) {
            case 200: return "OK"; case 201: return "Created"; case 400: return "Bad Request"; case 401: return "Unauthorized";
            case 404: return "Not Found"; case 409: return "Conflict"; case 413: return "Payload Too Large"; case 503: return "Service Unavailable";
            default: return "Error";
        }
    }

    private static String line(InputStream in, int[] budget) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = in.read()) != -1) {
            if (--budget[0] < 0) throw new Engine.ApiError(413, "Request too large");
            if (c == '\n') break;
            if (c != '\r') b.append((char) c);
        }
        if (c == -1 && b.length() == 0) return null;
        return b.toString();
    }

    private Req read(InputStream in) throws IOException {
        int[] budget = {16384};
        String first = line(in, budget);
        if (first == null || first.isEmpty()) return null;
        String[] p = first.split(" ");
        if (p.length < 2) throw new Engine.ApiError(400, "Bad request");
        Req r = new Req();
        r.method = p[0];
        String path = p[1];
        int q = path.indexOf('?');
        r.path = q >= 0 ? path.substring(0, q) : path;
        String l;
        while ((l = line(in, budget)) != null && !l.isEmpty()) {
            int i = l.indexOf(':');
            if (i > 0) r.h.put(l.substring(0, i).trim().toLowerCase(Locale.ROOT), l.substring(i + 1).trim());
        }
        int len = 0;
        try { len = Integer.parseInt(r.h.getOrDefault("content-length", "0")); } catch (NumberFormatException ignored) {}
        if (len > 65536) throw new Engine.ApiError(413, "Body too large");
        if (len > 0) {
            byte[] buf = new byte[len];
            int off = 0;
            while (off < len) { int n = in.read(buf, off, len - off); if (n < 0) break; off += n; }
            r.body = new String(buf, 0, off, StandardCharsets.UTF_8);
        }
        return r;
    }

    private boolean authed(Req r) {
        String a = r.h.getOrDefault("authorization", "");
        if (a.startsWith("Bearer ")) a = a.substring(7);
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), cfg.apiKey().getBytes(StandardCharsets.UTF_8));
    }

    private Map<String, Object> json(Req r) {
        try { return Json.parseObject(r.body); } catch (Exception e) { throw new Engine.ApiError(400, "Invalid JSON"); }
    }

    private static Object[] ok(int code, Object json) { return new Object[]{code, "application/json", Json.stringify(json)}; }
    private static Object[] html(String s) { return new Object[]{200, "text/html; charset=utf-8", s}; }

    private Object[] route(Req r) throws IOException {
        String p = r.path, m = r.method;
        if (m.equals("GET") && p.equals("/health")) return ok(200, Collections.singletonMap("ok", true));
        if (m.equals("GET") && p.equals("/")) return new Object[]{200, "text/plain; charset=utf-8", "PayConfirm is running."};
        if (m.equals("GET") && p.equals("/admin")) return html(assets.read("admin.html"));
        if (m.equals("GET") && p.equals("/qr.png")) {
            byte[] img = qr == null ? null : qr.get();
            if (img == null) throw new Engine.ApiError(404, "No QR uploaded");
            return new Object[]{200, "image/png", img};
        }
        Matcher x;
        if (m.equals("GET") && (x = Pattern.compile("^/pay/(" + UUID_RE.pattern() + ")$").matcher(p)).matches())
            return html(assets.read("pay.html").replace("__PAYMENT_ID__", x.group(1)));
        if (m.equals("GET") && (x = Pattern.compile("^/api/payments/(" + UUID_RE.pattern() + ")$").matcher(p)).matches()) {
            Engine.Payment pay = engine.getPayment(x.group(1));
            if (pay == null) return ok(404, Collections.singletonMap("error", "Payment not found"));
            return ok(200, engine.view(pay));
        }
        if (m.equals("POST") && p.equals("/api/payments")) {
            if (!authed(r)) throw new Engine.ApiError(401, "Unauthorized");
            return ok(201, engine.view(engine.createPayment(json(r))));
        }
        if (p.startsWith("/api/admin/")) {
            if (!authed(r)) throw new Engine.ApiError(401, "Unauthorized");
            if (m.equals("GET") && p.equals("/api/admin/payments")) return ok(200, engine.adminPayments());
            if (m.equals("GET") && p.equals("/api/admin/incoming")) return ok(200, engine.adminIncoming());
            if (m.equals("POST") && (x = Pattern.compile("^/api/admin/payments/(" + UUID_RE.pattern() + ")/mark-paid$").matcher(p)).matches()) {
                Object u = json(r).get("utr");
                engine.markPaid(x.group(1), u == null ? null : u.toString());
                return ok(200, Collections.singletonMap("ok", true));
            }
        }
        throw new Engine.ApiError(404, "Not found");
    }
}

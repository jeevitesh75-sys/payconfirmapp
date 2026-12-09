package shop.payconfirm.core;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** PayConfirm core: payments, unique amounts, matching credits, signed webhooks. Port of server.js. */
public final class Engine {
    public interface Cfg {
        String vpa();
        String name();
        long holdMs();
        String last4();
        String callbackUrl();
        String callbackSecret();
        String apiKey();
        String publicUrl();
        /** The upi:// text read from the owner's QR image, or empty. */
        String qrLink();
        /** Owner says this is a business account: customers must scan the QR, no Pay button. */
        boolean qrOnly();
    }

    public interface Logger { void log(String line); }

    public static final class ApiError extends RuntimeException {
        public final int code;
        public ApiError(int code, String msg) { super(msg); this.code = code; }
    }

    public static final class Payment {
        public String id, orderId, status, utr, returnUrl, paidBy, payer, note, callbackState = "none";
        public long basePaise, amountPaise, createdAt, expiresAt, paidAt;
        public int callbackTries;
    }

    public static final class Incoming {
        public String id, utr, text, source, status, paymentId;
        public long amountPaise, createdAt;
    }

    private final Cfg cfg;
    private final Logger logger;
    private final File file;
    private final List<Payment> payments = new ArrayList<>();
    private final List<Incoming> incoming = new ArrayList<>();
    private final SecureRandom rnd = new SecureRandom();
    private final ScheduledExecutorService pool = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "payconfirm-bg");
        t.setDaemon(true);
        return t;
    });

    public Engine(Cfg cfg, File dataFile, Logger logger) {
        this.cfg = cfg;
        this.file = dataFile;
        this.logger = logger == null ? s -> {} : logger;
        load();
        pool.scheduleWithFixedDelay(() -> { try { synchronized (Engine.this) { if (expire()) save(); } } catch (Throwable ignored) {} }, 30, 30, TimeUnit.SECONDS);
        List<String> pend = new ArrayList<>();
        synchronized (this) { for (Payment p : payments) if ("pending".equals(p.callbackState)) pend.add(p.id); }
        for (String id : pend) pool.execute(() -> sendCallback(id));
    }

    public void shutdown() { pool.shutdownNow(); }

    private static long now() { return System.currentTimeMillis(); }

    // ---------- persistence ----------
    @SuppressWarnings("unchecked")
    private void load() {
        try {
            if (!file.exists()) return;
            Map<String, Object> root = Json.parseObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            for (Object o : (List<Object>) root.getOrDefault("payments", new ArrayList<>())) {
                Map<String, Object> m = (Map<String, Object>) o;
                Payment p = new Payment();
                p.id = s(m, "id"); p.orderId = s(m, "orderId"); p.status = s(m, "status"); p.utr = s(m, "utr");
                p.returnUrl = s(m, "returnUrl"); p.paidBy = s(m, "paidBy"); p.payer = s(m, "payer"); p.note = s(m, "note");
                p.callbackState = s(m, "callbackState") == null ? "none" : s(m, "callbackState");
                p.basePaise = l(m, "basePaise"); p.amountPaise = l(m, "amountPaise"); p.createdAt = l(m, "createdAt");
                p.expiresAt = l(m, "expiresAt"); p.paidAt = l(m, "paidAt"); p.callbackTries = (int) l(m, "callbackTries");
                payments.add(p);
            }
            for (Object o : (List<Object>) root.getOrDefault("incoming", new ArrayList<>())) {
                Map<String, Object> m = (Map<String, Object>) o;
                Incoming x = new Incoming();
                x.id = s(m, "id"); x.utr = s(m, "utr"); x.text = s(m, "text"); x.source = s(m, "source");
                x.status = s(m, "status"); x.paymentId = s(m, "paymentId");
                x.amountPaise = l(m, "amountPaise"); x.createdAt = l(m, "createdAt");
                incoming.add(x);
            }
        } catch (Exception e) {
            logger.log("Could not read saved data: " + e.getMessage());
        }
    }

    private static String s(Map<String, Object> m, String k) { Object v = m.get(k); return v == null ? null : v.toString(); }
    private static long l(Map<String, Object> m, String k) { Object v = m.get(k); return v instanceof Number ? ((Number) v).longValue() : 0L; }

    private void save() {
        try {
            while (payments.size() > 2000) { int idx = oldestDone(); if (idx < 0) break; payments.remove(idx); }
            while (incoming.size() > 2000) incoming.remove(0);
            List<Object> ps = new ArrayList<>();
            for (Payment p : payments) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", p.id); m.put("orderId", p.orderId); m.put("status", p.status); m.put("utr", p.utr);
                m.put("returnUrl", p.returnUrl); m.put("paidBy", p.paidBy); m.put("payer", p.payer); m.put("note", p.note);
                m.put("callbackState", p.callbackState); m.put("basePaise", p.basePaise); m.put("amountPaise", p.amountPaise);
                m.put("createdAt", p.createdAt); m.put("expiresAt", p.expiresAt); m.put("paidAt", p.paidAt);
                m.put("callbackTries", p.callbackTries);
                ps.add(m);
            }
            List<Object> is = new ArrayList<>();
            for (Incoming x : incoming) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", x.id); m.put("utr", x.utr); m.put("text", x.text); m.put("source", x.source);
                m.put("status", x.status); m.put("paymentId", x.paymentId); m.put("amountPaise", x.amountPaise);
                m.put("createdAt", x.createdAt);
                is.add(m);
            }
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("payments", ps);
            root.put("incoming", is);
            File parent = file.getAbsoluteFile().getParentFile();
            if (parent != null) parent.mkdirs();
            File tmp = new File(file.getPath() + ".tmp");
            Files.write(tmp.toPath(), Json.stringify(root).getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception e) {
            logger.log("Could not save data: " + e.getMessage());
        }
    }

    private int oldestDone() {
        for (int i = 0; i < payments.size(); i++) if (!"pending".equals(payments.get(i).status)) return i;
        return -1;
    }

    // ---------- helpers ----------
    private boolean expire() {
        boolean ch = false;
        long t = now();
        for (Payment p : payments) if ("pending".equals(p.status) && p.expiresAt <= t) { p.status = "expired"; ch = true; }
        return ch;
    }

    private static String money(long paise) { return String.format(Locale.US, "%d.%02d", paise / 100, paise % 100); }

    private static String urlEnc(String v) {
        try { return URLEncoder.encode(v, "UTF-8"); } catch (UnsupportedEncodingException e) { return v; }
    }

    private static String sha256(String text) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder();
            for (byte x : d) b.append(String.format("%02x", x));
            return b.toString();
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    private static String clip(String v, int n) {
        if (v == null) return null;
        v = v.trim();
        if (v.isEmpty()) return null;
        return v.length() > n ? v.substring(0, n) : v;
    }

    public Map<String, Object> view(Payment p) {
        String pub = cfg.publicUrl();
        String orderTag = p.orderId.length() > 20 ? p.orderId.substring(0, 20) : p.orderId;
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("paymentId", p.id);
        m.put("orderId", p.orderId);
        m.put("status", p.status);
        m.put("amount", money(p.amountPaise));
        m.put("amountPaise", p.amountPaise);
        m.put("expiresAt", p.expiresAt);
        m.put("paidAt", p.paidAt == 0 ? null : (Object) p.paidAt);
        m.put("utr", p.utr);
        m.put("returnUrl", p.returnUrl);
        m.put("upiLink", "upi://pay?pa=" + urlEnc(cfg.vpa()) + "&pn=" + urlEnc(cfg.name()) + "&am=" + money(p.amountPaise)
            + "&cu=INR&tn=" + urlEnc("Order " + orderTag));
        m.put("upiId", cfg.vpa());
        m.put("merchant", cfg.name());
        m.put("payLink", payLink());
        m.put("qrOnly", cfg.qrOnly() || isMerchant(cfg.vpa(), cfg.qrLink()));
        m.put("payUrl", pub + "/pay/" + p.id);
        return m;
    }

    /** upi:// link that opens the owner's payee with NO amount, so the customer types it. */
    public String payLink() {
        String q = cfg.qrLink();
        if (q != null && q.toLowerCase(Locale.ROOT).startsWith("upi://")) return stripAmount(q);
        return "upi://pay?pa=" + urlEnc(cfg.vpa()) + "&pn=" + urlEnc(cfg.name()) + "&cu=INR";
    }

    /** Business UPI IDs (like Q123456789@ybl, or a QR with a merchant code) cannot be paid through a link: the UPI app refuses. */
    public static boolean isMerchant(String vpa, String qrLink) {
        if (qrLink != null && qrLink.toLowerCase(Locale.ROOT).startsWith("upi://")) {
            int i = qrLink.indexOf('?');
            if (i >= 0) for (String kv : qrLink.substring(i + 1).split("&")) {
                if (kv.toLowerCase(Locale.ROOT).startsWith("mc=")) {
                    String v = kv.substring(3).trim();
                    if (!v.isEmpty() && !v.equals("0000")) return true;
                }
            }
        }
        return vpa != null && vpa.matches("(?i)^q\\d{6,}@.*");
    }

    public static String stripAmount(String upi) {
        int i = upi.indexOf('?');
        if (i < 0) return upi;
        StringBuilder b = new StringBuilder(upi.substring(0, i + 1));
        boolean first = true;
        for (String kv : upi.substring(i + 1).split("&")) {
            String k = kv.contains("=") ? kv.substring(0, kv.indexOf('=')) : kv;
            if (kv.isEmpty() || k.equalsIgnoreCase("am") || k.equalsIgnoreCase("mam") || k.equalsIgnoreCase("tn")
                || k.equalsIgnoreCase("tr") || k.equalsIgnoreCase("tid") || k.equalsIgnoreCase("url")) continue;
            if (!first) b.append('&');
            b.append(kv);
            first = false;
        }
        return b.toString();
    }

    // ---------- API ----------
    public synchronized Payment createPayment(Map<String, Object> b) {
        String orderId = b.get("orderId") == null ? "" : b.get("orderId").toString();
        if (orderId.length() > 100) orderId = orderId.substring(0, 100);
        if (orderId.isEmpty()) throw new ApiError(400, "orderId is required");
        double amount;
        try {
            Object a = b.get("amount");
            amount = a instanceof Number ? ((Number) a).doubleValue() : Double.parseDouble(String.valueOf(a).trim());
        } catch (Exception e) { amount = Double.NaN; }
        if (!(amount > 0 && amount <= 200000)) throw new ApiError(400, "amount must be between 0.01 and 200000 (rupees)");
        String ret = b.get("returnUrl") == null ? null : b.get("returnUrl").toString();
        if (ret != null && !ret.isEmpty() && !ret.toLowerCase(Locale.ROOT).matches("^https?://.*")) throw new ApiError(400, "returnUrl must start with http:// or https://");
        long base = Math.round(amount * 100);
        expire();
        for (Payment p : payments) if (p.orderId.equals(orderId) && "paid".equals(p.status)) throw new ApiError(409, "Order already paid");
        for (Payment p : payments) if (p.orderId.equals(orderId) && "pending".equals(p.status) && p.basePaise == base) return p;
        Set<Long> used = new HashSet<>();
        for (Payment p : payments) if ("pending".equals(p.status)) used.add(p.amountPaise);
        List<Integer> offs = new ArrayList<>();
        for (int i = 1; i <= 99; i++) offs.add(i);
        Collections.shuffle(offs, rnd);
        Integer k = null;
        for (int o : offs) if (!used.contains(base + o)) { k = o; break; }
        if (k == null) throw new ApiError(503, "Too many open UPI payments for this amount, try again shortly");
        Payment p = new Payment();
        p.id = UUID.randomUUID().toString();
        p.orderId = orderId;
        p.basePaise = base;
        p.amountPaise = base + k;
        p.status = "pending";
        p.returnUrl = (ret == null || ret.isEmpty()) ? null : ret;
        p.createdAt = now();
        p.expiresAt = p.createdAt + cfg.holdMs();
        p.payer = clip(b.get("payer") == null ? null : b.get("payer").toString(), 120);
        p.note = clip(b.get("note") == null ? null : b.get("note").toString(), 160);
        payments.add(p);
        save();
        return p;
    }

    public synchronized Payment getPayment(String id) {
        if (expire()) save();
        for (Payment p : payments) if (p.id.equals(id)) return p;
        return null;
    }

    public synchronized List<Map<String, Object>> adminPayments() {
        if (expire()) save();
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = payments.size() - 1; i >= 0 && out.size() < 100; i--) {
            Payment p = payments.get(i);
            Map<String, Object> m = view(p);
            m.put("createdAt", p.createdAt);
            m.put("paidBy", p.paidBy);
            m.put("payer", p.payer);
            m.put("note", p.note);
            out.add(m);
        }
        return out;
    }

    public synchronized List<Map<String, Object>> adminIncoming() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (int i = incoming.size() - 1; i >= 0 && out.size() < 100; i--) {
            Incoming x = incoming.get(i);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", x.id); m.put("utr", x.utr); m.put("amountPaise", x.amountPaise); m.put("text", x.text);
            m.put("source", x.source); m.put("status", x.status); m.put("paymentId", x.paymentId); m.put("createdAt", x.createdAt);
            out.add(m);
        }
        return out;
    }

    public void markPaid(String id, String utr) {
        synchronized (this) {
            Payment p = null;
            for (Payment x : payments) if (x.id.equals(id)) p = x;
            if (p == null || !("pending".equals(p.status) || "expired".equals(p.status))) throw new ApiError(404, "Payment not found or already paid");
            p.status = "paid";
            p.utr = (utr != null && utr.matches("\\d{12}")) ? utr : null;
            p.paidAt = now();
            p.paidBy = "admin";
            save();
        }
        startCallback(id);
    }

    /** Called with the text of a UPI-app notification. Returns a small result map like the old /api/sms. */
    public Map<String, Object> handleIncoming(String text, String receivedAt, String source) {
        Map<String, Object> res = new LinkedHashMap<>();
        String paymentId = null;
        synchronized (this) {
            expire();
            text = text == null ? "" : (text.length() > 1000 ? text.substring(0, 1000) : text);
            Parse.Credit c = Parse.parseCredit(text, "sms".equals(source) ? cfg.last4() : "");
            if (c == null) { res.put("ignored", true); return res; }
            String id = c.utr != null ? "u" + c.utr : "h" + sha256(text + "|" + receivedAt).substring(0, 32);
            for (Incoming x : incoming) if (x.id.equals(id)) { res.put("status", "duplicate"); return res; }
            long t = now();
            boolean dupe = false;
            for (Incoming x : incoming) if (x.amountPaise == c.amountPaise && "matched".equals(x.status) && x.createdAt > t - cfg.holdMs()) dupe = true;
            Incoming in = new Incoming();
            in.id = id; in.utr = c.utr; in.amountPaise = c.amountPaise; in.text = text;
            in.source = source == null ? "notification" : source; in.createdAt = t;
            if (dupe) {
                in.status = "duplicate";
                incoming.add(in);
                save();
                res.put("status", "duplicate");
                return res;
            }
            List<Payment> live = new ArrayList<>();
            for (Payment p : payments) if ("pending".equals(p.status) && p.amountPaise == c.amountPaise && p.expiresAt > t) live.add(p);
            String status = "unmatched";
            if (live.size() == 1) {
                Payment p = live.get(0);
                paymentId = p.id;
                status = "matched";
                p.status = "paid"; p.utr = c.utr; p.paidAt = t; p.paidBy = "auto";
            } else if (live.size() > 1) status = "ambiguous";
            in.status = status;
            in.paymentId = paymentId;
            incoming.add(in);
            save();
            res.put("status", status);
            res.put("paymentId", paymentId);
            logger.log("Credit ₹" + money(c.amountPaise) + " -> " + status);
        }
        if (paymentId != null) startCallback(paymentId);
        return res;
    }

    // ---------- signed webhook ----------
    private void startCallback(String id) {
        if (cfg.callbackUrl() == null || cfg.callbackUrl().isEmpty()) return;
        synchronized (this) {
            for (Payment p : payments) if (p.id.equals(id)) p.callbackState = "pending";
            save();
        }
        pool.execute(() -> sendCallback(id));
    }

    private void sendCallback(String id) {
        String url = cfg.callbackUrl();
        String secret = cfg.callbackSecret();
        String body;
        synchronized (this) {
            Payment p = null;
            for (Payment x : payments) if (x.id.equals(id)) p = x;
            if (p == null || !"pending".equals(p.callbackState) || url == null || url.isEmpty()) return;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("event", "payment.paid");
            m.put("paymentId", p.id);
            m.put("orderId", p.orderId);
            m.put("amount", money(p.amountPaise));
            m.put("amountPaise", p.amountPaise);
            m.put("utr", p.utr);
            m.put("paidAt", p.paidAt);
            body = Json.stringify(m);
        }
        String ts = String.valueOf(now());
        try {
            String sig = "sha256=" + hmacHex(secret, ts + "." + body);
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(10000);
            c.setReadTimeout(10000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("X-PayConfirm-Signature", sig);
            c.setRequestProperty("X-PayConfirm-Timestamp", ts);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream o = c.getOutputStream()) { o.write(bytes); }
            int code = c.getResponseCode();
            c.disconnect();
            if (code < 200 || code > 299) throw new IOException("HTTP " + code);
            synchronized (this) {
                for (Payment p : payments) if (p.id.equals(id)) p.callbackState = "done";
                save();
            }
            logger.log("Webhook sent for order " + id.substring(0, 8));
        } catch (Exception e) {
            int tries;
            synchronized (this) {
                Payment p = null;
                for (Payment x : payments) if (x.id.equals(id)) p = x;
                if (p == null) return;
                tries = ++p.callbackTries;
                if (tries >= 8) p.callbackState = "failed";
                save();
            }
            logger.log("Webhook failed (" + e.getMessage() + "), try " + tries);
            if (tries < 8) pool.schedule(() -> sendCallback(id), Math.min(3600000L, 5000L * (1L << tries)), TimeUnit.MILLISECONDS);
        }
    }

    public static String hmacHex(String key, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        StringBuilder b = new StringBuilder();
        for (byte x : mac.doFinal(data.getBytes(StandardCharsets.UTF_8))) b.append(String.format("%02x", x));
        return b.toString();
    }
}

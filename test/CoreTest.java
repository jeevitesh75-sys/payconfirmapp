import shop.payconfirm.core.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public class CoreTest {
    static final String KEY = "test-api-key-1234567890", CS = "callback-secret-123456";
    static int n = 0;
    static void ok(boolean c, String m) { if (!c) throw new RuntimeException("FAILED: " + m); System.out.println(" ok " + (++n) + " " + m); }

    static Object[] http(String method, String url, String body, String... hdr) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(method);
        for (int i = 0; i + 1 < hdr.length; i += 2) c.setRequestProperty(hdr[i], hdr[i + 1]);
        if (body != null) { c.setDoOutput(true); c.getOutputStream().write(body.getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String t = is == null ? "" : new String(is.readAllBytes(), StandardCharsets.UTF_8);
        return new Object[]{code, t};
    }

    public static void main(String[] a) throws Exception {
        // parser
        ok(Parse.parseCredit("Received ₹245.37 from Ravi", "") != null, "PhonePe received parsed");
        ok(Parse.parseCredit("Ravi sent ₹1.38 to you.", "").amountPaise == 138, "chat style sent to you");
        ok(Parse.parseCredit("You paid ₹100 to Shop", "") == null, "you paid ignored");
        ok(Parse.parseCredit("A/c X1 debited by Rs.50 Ref No 111111111111", "") == null, "debit ignored");
        ok(Parse.parseCredit("A/c X1234 credited by Rs.1,245.50 Ref No 333333333333", "1234").utr.equals("333333333333"), "utr + comma amount");
        ok(Parse.parseCredit("Rs.100 credited", "9999") == null, "last4 filter");
        ok(Parse.parseCredit("Ravi requested money ₹100", "") == null, "request ignored");

        File dir = Files.createTempDirectory("pc").toFile();
        List<String[]> calls = Collections.synchronizedList(new ArrayList<>());
        com.sun.net.httpserver.HttpServer cb = com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 18081), 0);
        cb.createContext("/cb", ex -> {
            String b = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            calls.add(new String[]{ex.getRequestHeaders().getFirst("X-PayConfirm-Timestamp"), ex.getRequestHeaders().getFirst("X-PayConfirm-Signature"), b});
            ex.sendResponseHeaders(200, 2); ex.getResponseBody().write("ok".getBytes()); ex.close();
        });
        cb.start();
        Engine.Cfg cfg = new Engine.Cfg() {
            public String vpa() { return "shop@sbi"; } public String name() { return "My Store"; }
            public long holdMs() { return 900000; } public String last4() { return ""; }
            public String callbackUrl() { return "http://127.0.0.1:18081/cb"; } public String callbackSecret() { return CS; }
            public String apiKey() { return KEY; } public String publicUrl() { return "https://x.trycloudflare.com"; }
            public boolean qrOnly() { return false; }
            public String qrLink() { return "upi://pay?pa=shop@sbi&pn=My%20Store&mc=0000&am=50&tn=hi&cu=INR"; }
        };
        Engine e = new Engine(cfg, new File(dir, "data.json"), s -> {});
        HttpServer srv = new HttpServer(e, cfg, name -> new String(Files.readAllBytes(Paths.get("app/src/main/assets/" + name)), StandardCharsets.UTF_8), () -> new byte[]{(byte)0x89,'P','N','G'}, 18080);
        srv.start();
        String B = "http://127.0.0.1:18080";
        ok((int) http("GET", B + "/health", null)[0] == 200, "health");
        ok((int) http("POST", B + "/api/payments", "{\"orderId\":\"A1\",\"amount\":245}", "Content-Type", "application/json")[0] == 401, "create needs API key");
        Object[] c = http("POST", B + "/api/payments", "{\"orderId\":\"A1\",\"amount\":245}", "Content-Type", "application/json", "Authorization", "Bearer " + KEY);
        ok((int) c[0] == 201, "create 201");
        Map<String, Object> cj = Json.parseObject((String) c[1]);
        long paise = ((Number) cj.get("amountPaise")).longValue() - 24500;
        ok(paise >= 1 && paise <= 99, "unique amount " + cj.get("amount"));
        ok(((String) cj.get("payUrl")).startsWith("https://x.trycloudflare.com/pay/"), "payUrl uses public tunnel url");
        ok(((String) cj.get("upiLink")).contains("pa=shop%40sbi"), "upi link");
        ok("upi://pay?pa=shop@sbi&pn=My%20Store&mc=0000&cu=INR".equals(cj.get("payLink")), "payLink has no amount: " + cj.get("payLink"));
        ok("My Store".equals(cj.get("merchant")), "merchant in reply");
        ok(Engine.stripAmount("upi://pay?pa=a@b&pn=X").equals("upi://pay?pa=a@b&pn=X"), "strip keeps plain link");
        Object[] qimg = http("GET", B + "/qr.png", null);
        ok((int) qimg[0] == 200, "qr.png served");
        ok(Boolean.FALSE.equals(cj.get("qrOnly")), "personal QR (mc=0000) keeps the Pay button");
        ok(Engine.isMerchant("Q877970490@ybl", ""), "business UPI ID detected");
        ok(Engine.isMerchant("a@b", "upi://pay?pa=a@b&mc=5411"), "merchant code detected");
        ok(!Engine.isMerchant("a@b", "upi://pay?pa=a@b&mc=0000") && !Engine.isMerchant("9494837377@axl", ""), "personal ids are not merchants");
        Map<String, Object> again = Json.parseObject((String) http("POST", B + "/api/payments", "{\"orderId\":\"A1\",\"amount\":245}", "Authorization", "Bearer " + KEY)[1]);
        ok(again.get("paymentId").equals(cj.get("paymentId")), "same order same payment");
        Map<String, Object> c2 = Json.parseObject((String) http("POST", B + "/api/payments", "{\"orderId\":\"A2\",\"amount\":245}", "Authorization", "Bearer " + KEY)[1]);
        ok(!c2.get("amountPaise").equals(cj.get("amountPaise")), "two orders get different amounts");
        ok(e.handleIncoming("A/c X1 debited by Rs." + cj.get("amount") + " Ref No 111111111111", "1", "notification").containsKey("ignored"), "debit ignored");
        Map<String, Object> m = e.handleIncoming("Received ₹" + cj.get("amount") + " from Ravi", "2", "notification");
        ok("matched".equals(m.get("status")) && cj.get("paymentId").equals(m.get("paymentId")), "notification matched the order");
        ok("paid".equals(Json.parseObject((String) http("GET", B + "/api/payments/" + cj.get("paymentId"), null)[1]).get("status")), "status paid");
        ok("duplicate".equals(e.handleIncoming("Received ₹" + cj.get("amount") + " from Ravi", "3", "notification").get("status")), "same credit twice not counted twice");
        Map<String, Object> m2 = e.handleIncoming("Sita sent ₹" + c2.get("amount") + " to you.", "4", "notification");
        ok(c2.get("paymentId").equals(m2.get("paymentId")), "chat-style notification matched");
        ok("unmatched".equals(e.handleIncoming("Received ₹999.00 from X", "5", "notification").get("status")), "unknown amount unmatched");
        Thread.sleep(800);
        ok(calls.size() >= 2, "callbacks delivered");
        String[] k = calls.stream().filter(x -> x[2].contains("\"orderId\":\"A1\"")).findFirst().get();
        ok(("sha256=" + Engine.hmacHex(CS, k[0] + "." + k[2])).equals(k[1]), "signature valid");
        ok(((List<?>) Json.parse((String) http("GET", B + "/api/admin/payments", null, "Authorization", "Bearer " + KEY)[1])).size() == 2, "admin list");
        ok((int) http("GET", B + "/api/admin/payments", null)[0] == 401, "admin needs key");
        String page = (String) http("GET", B + "/pay/" + cj.get("paymentId"), null)[1];
        ok(page.contains("const ID=\"" + cj.get("paymentId") + "\""), "pay page injected id");
        ok(((String) http("GET", B + "/admin", null)[1]).contains("PayConfirm Admin"), "admin page served");
        ok((int) http("POST", B + "/api/payments", "{bad", "Authorization", "Bearer " + KEY)[0] == 400, "bad json 400");
        // persistence
        Engine e2 = new Engine(cfg, new File(dir, "data.json"), s -> {});
        ok(e2.getPayment((String) cj.get("paymentId")) != null && "paid".equals(e2.getPayment((String) cj.get("paymentId")).status), "data survives restart");
        srv.stop(); cb.stop(0); e.shutdown(); e2.shutdown();
        System.out.println("\nALL TESTS PASSED"); System.exit(0);
    }
}

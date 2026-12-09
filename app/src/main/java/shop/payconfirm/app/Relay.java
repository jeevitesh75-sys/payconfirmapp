package shop.payconfirm.app;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import shop.payconfirm.core.Json;

/**
 * Link relay. The free tunnel link changes on every restart, so the app writes the current link into a small
 * JSON file in a PUBLIC GitHub repo: payconfirm-link.json = {"url":"https://xxxx.trycloudflare.com","ts":...}.
 * Websites read that file instead of a fixed env value.
 * HttpURLConnection has no PATCH, so we use the Contents API with GET (to learn the sha) and then PUT.
 * Everything runs on a background thread. The GitHub token is never logged.
 */
public final class Relay {
    public static final String FILE = "payconfirm-link.json";
    private static final int TRIES = 3;
    private static final Object LOCK = new Object();

    /** GitHub API address. Package-private so a test can point it at a fake server. */
    static String api = "https://api.github.com";
    /** Pause before the 2nd and 3rd try, in milliseconds. */
    static long[] delays = {3000, 8000};

    private static volatile String lastKey = "";  // "repo url" of the last successful publish
    private static volatile String wanted = "";   // newest link asked for, so an older queued publish never wins

    public interface Done { void done(boolean ok, String message); }

    private Relay() {}

    /** https://raw.githubusercontent.com/OWNER/REPO/BRANCH/payconfirm-link.json, or "" when the relay is not set up. */
    public static String rawUrl(Prefs p) {
        if (!p.relayOn()) return "";
        String b = p.relayBranch();
        return "https://raw.githubusercontent.com/" + p.relayRepo() + "/" + (b.isEmpty() ? "main" : b) + "/" + FILE;
    }

    /** Publish the given link in the background. Does nothing if it is not needed. Safe to call as often as you like. */
    public static void publish(String url) {
        Prefs p = Rt.prefs();
        if (p == null || url == null || url.isEmpty()) return;
        if (!p.relayOn() || !p.tunnelToken().isEmpty()) return;   // not set up, or a stable Cloudflare link is in use
        wanted = url;
        if ((p.relayRepo() + " " + url).equals(lastKey)) return;  // already published
        run(p, url, false, null);
    }

    /** Publish whatever link the running tunnel has now (used at start-up). */
    public static void publishCurrent() {
        Tunnel t = Rt.tunnel();
        if (t != null) publish(t.url);
    }

    /** Used by "Save and test": checks the repo and token, publishes the current link right away, reports the result. */
    public static void test(Prefs p, Done cb) {
        Tunnel t = Rt.tunnel();
        String url = t == null ? "" : t.url;
        if (!url.isEmpty()) wanted = url;
        run(p, url, true, cb);
    }

    private static void run(final Prefs p, final String url, final boolean force, final Done cb) {
        Thread t = new Thread(() -> {
            boolean ok;
            String msg;
            synchronized (LOCK) {
                String[] r = execute(p, url, force);
                ok = "1".equals(r[0]);
                msg = r[1];
            }
            if (cb != null) cb.done(ok, msg);
        }, "payconfirm-relay");
        t.setDaemon(true);
        t.start();
    }

    private static String[] res(boolean ok, String msg) { return new String[]{ok ? "1" : "0", msg}; }

    private static String[] execute(Prefs p, String url, boolean force) {
        if (!p.relayOn()) return res(false, "Enter the GitHub repo (owner/repo) and the token first");
        if (!p.tunnelToken().isEmpty()) return res(true, "Not needed: you use a stable Cloudflare link");
        String repo = p.relayRepo(), token = p.relayToken();
        boolean haveUrl = url != null && !url.isEmpty();
        if (!force) {
            if ((repo + " " + url).equals(lastKey)) return res(true, "Already published");
            if (!url.equals(wanted)) return res(true, "A newer link is waiting");
        }
        String last = "";
        for (int i = 1; i <= TRIES; i++) {
            try {
                String branch = defaultBranch(repo, token);
                p.put("relayBranch", branch);
                if (!haveUrl) {
                    Rt.log("Relay: GitHub accepted the repo and token (branch " + branch + ")");
                    return res(true, "GitHub accepted the repo and token. The link is published as soon as the tunnel is ready.");
                }
                String sha = fileSha(repo, token, branch);
                put(repo, token, branch, sha, url);
                lastKey = repo + " " + url;
                Rt.log("Relay: published " + url + " to " + repo + " (branch " + branch + ")");
                return res(true, "Link published");
            } catch (Fail f) {
                last = f.getMessage();
                Rt.log("Relay: failed (try " + i + "/" + TRIES + "): " + clean(last, token));
                if (f.permanent) break;
            } catch (IOException e) {
                last = "network error: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
                Rt.log("Relay: failed (try " + i + "/" + TRIES + "): " + clean(last, token));
            }
            if (i < TRIES) {
                try { Thread.sleep(delays[Math.min(i - 1, delays.length - 1)]); }
                catch (InterruptedException e) { return res(false, "Interrupted"); }
                if (!force && !url.equals(wanted)) return res(true, "A newer link is waiting");
            }
        }
        return res(false, clean(last, token));
    }

    // ---------- GitHub calls ----------
    private static String defaultBranch(String repo, String token) throws IOException {
        Resp r = http("GET", "/repos/" + repo, token, null);
        if (r.code != 200) throw fail(r, true);
        String b = str(r.body, "default_branch");
        if (b.isEmpty()) throw new Fail("GitHub did not tell the default branch", false);
        return b;
    }

    private static String fileSha(String repo, String token, String branch) throws IOException {
        Resp r = http("GET", "/repos/" + repo + "/contents/" + FILE + "?ref=" + URLEncoder.encode(branch, "UTF-8"), token, null);
        if (r.code == 404) return null;                       // the file does not exist yet
        if (r.code != 200) throw fail(r, false);
        String sha = str(r.body, "sha");
        return sha.isEmpty() ? null : sha;
    }

    private static void put(String repo, String token, String branch, String sha, String url) throws IOException {
        Map<String, Object> content = new LinkedHashMap<>();
        content.put("url", url);
        content.put("ts", System.currentTimeMillis());
        String b64 = Base64.getEncoder().encodeToString(Json.stringify(content).getBytes(StandardCharsets.UTF_8));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("message", "link update");
        body.put("content", b64);
        body.put("branch", branch);
        if (sha != null) body.put("sha", sha);
        Resp r = http("PUT", "/repos/" + repo + "/contents/" + FILE, token, Json.stringify(body));
        if (r.code != 200 && r.code != 201) throw fail(r, false);
    }

    // ---------- plumbing ----------
    private static final class Resp {
        final int code; final String body;
        Resp(int code, String body) { this.code = code; this.body = body; }
    }

    private static final class Fail extends IOException {
        final boolean permanent;   // retrying will not help (wrong token, wrong repo, no permission)
        Fail(String m, boolean permanent) { super(m); this.permanent = permanent; }
    }

    private static Fail fail(Resp r, boolean repoCall) {
        String m = str(r.body, "message");
        String hint = "";
        boolean permanent = false;
        if (r.code == 401) { hint = " - the token was rejected (wrong or expired)"; permanent = true; }
        else if (r.code == 403 && !m.toLowerCase().contains("rate limit")) { hint = " - the token needs Contents: read and write on this repo"; permanent = true; }
        else if (r.code == 404) { hint = repoCall ? " - repo not found, or the token has no access to it" : " - repo or branch not found"; permanent = true; }
        return new Fail("HTTP " + r.code + (m.isEmpty() ? "" : " " + m) + hint, permanent);
    }

    private static Resp http(String method, String path, String token, String body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(api + path).openConnection();
        try {
            c.setRequestMethod(method);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestProperty("Authorization", "Bearer " + token);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            c.setRequestProperty("X-GitHub-Api-Version", "2022-11-28");
            c.setRequestProperty("User-Agent", "PayConfirm-App");
            if (body != null) {
                byte[] b = body.getBytes(StandardCharsets.UTF_8);
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(b.length);
                try (OutputStream o = c.getOutputStream()) { o.write(b); }
            }
            int code = c.getResponseCode();
            InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
            return new Resp(code, in == null ? "" : readAll(in));
        } finally {
            c.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n, total = 0;
            while ((n = i.read(buf)) > 0 && total < 262144) { out.write(buf, 0, n); total += n; }
            return out.toString("UTF-8");
        }
    }

    private static String str(String json, String key) {
        try {
            Object v = Json.parseObject(json).get(key);
            return v == null ? "" : String.valueOf(v);
        } catch (RuntimeException e) { return ""; }
    }

    /** Short, single line, and never contains the token. */
    private static String clean(String s, String token) {
        if (s == null) return "";
        if (token != null && !token.isEmpty()) s = s.replace(token, "***");
        s = s.replace('\n', ' ').replace('\r', ' ');
        return s.length() > 160 ? s.substring(0, 160) : s;
    }
}

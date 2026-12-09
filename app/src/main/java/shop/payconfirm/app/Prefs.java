package shop.payconfirm.app;

import android.content.Context;
import android.content.SharedPreferences;
import java.security.SecureRandom;

/** All settings live here. Keys are generated once, on the first Run. */
public final class Prefs {
    private final SharedPreferences p;

    public Prefs(Context c) { p = c.getApplicationContext().getSharedPreferences("payconfirm", Context.MODE_PRIVATE); }

    public String get(String k, String d) { return p.getString(k, d); }
    public void put(String k, String v) { p.edit().putString(k, v == null ? "" : v.trim()).apply(); }

    public String vpa() { return get("vpa", ""); }
    public String shopName() { String s = get("shop", ""); return s.isEmpty() ? "Store" : s; }
    public String callbackUrl() { return get("callbackUrl", ""); }
    public String apps() { return get("apps", "phonepe,paisa,paytm,npci,sbi"); }
    public String tunnelToken() { return get("tunnelToken", ""); }
    public String stableUrl() { String s = get("stableUrl", ""); return s.endsWith("/") ? s.substring(0, s.length() - 1) : s; }
    public String apiKey() { return get("apiKey", ""); }
    public String callbackSecret() { return get("callbackSecret", ""); }

    // ----- link relay (publishes the tunnel link to a public GitHub repo) -----
    /** "owner/repo". Also accepts a pasted https://github.com/owner/repo(.git) address. */
    public String relayRepo() {
        String s = get("relayRepo", "").trim();
        s = s.replaceFirst("(?i)^https?://(www\\.)?github\\.com/", "");
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.toLowerCase().endsWith(".git")) s = s.substring(0, s.length() - 4);
        return s;
    }
    /** GitHub token with Contents: read and write on the relay repo. Never log this. */
    public String relayToken() { return get("relayToken", ""); }
    /** Default branch of the relay repo, learned from GitHub (empty until the first successful contact). */
    public String relayBranch() { return get("relayBranch", ""); }
    public boolean relayOn() { return relayRepo().matches("[\\w.-]+/[\\w.-]+") && !relayToken().isEmpty(); }
    public long holdMs() {
        try { long m = Long.parseLong(get("hold", "15")); return Math.max(2, Math.min(120, m)) * 60000L; }
        catch (NumberFormatException e) { return 15 * 60000L; }
    }

    public boolean running() { return p.getBoolean("running", false); }
    public void setRunning(boolean r) { p.edit().putBoolean("running", r).apply(); }

    /** Creates the admin keys the first time, and returns true if they were just created. */
    public boolean ensureKeys() {
        boolean made = false;
        if (apiKey().isEmpty()) { p.edit().putString("apiKey", "pc_" + random(40)).apply(); made = true; }
        if (callbackSecret().isEmpty()) { p.edit().putString("callbackSecret", random(40)).apply(); made = true; }
        return made;
    }

    public void newApiKey() { p.edit().putString("apiKey", "pc_" + random(40)).apply(); }

    private static String random(int n) {
        String a = "abcdefghijkmnopqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append(a.charAt(r.nextInt(a.length())));
        return b.toString();
    }
}

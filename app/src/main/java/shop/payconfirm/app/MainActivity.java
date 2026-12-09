package shop.payconfirm.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

public class MainActivity extends Activity {
    private static final int BG = Color.parseColor("#0b0f14"), CARD = Color.parseColor("#121923"), LINE = Color.parseColor("#1f2a38"),
        INK = Color.parseColor("#eaf0f7"), MUTE = Color.parseColor("#8da0b5"), GREEN = Color.parseColor("#2ee59d"),
        RED = Color.parseColor("#ff7b7b"), AMBER = Color.parseColor("#ffb84d");

    private Prefs prefs;
    private final Handler h = new Handler(Looper.getMainLooper());
    private TextView status, tunnelLine, keysText, logText;
    private Button runBtn;
    private LinearLayout checks;
    private EditText fVpa, fShop, fHook, fHold, fApps, fToken, fStable, fRelayRepo, fRelayToken;
    private TextView relayUrl;
    private View connectCard;
    private String lastUrl = "";
    private CheckBox cbMerchant;
    private ImageView qrPreview;
    private TextView qrStatus;
    private static final int PICK_QR = 77;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(20), dp(16), dp(40));
        sv.addView(root);
        setContentView(sv);

        TextView title = text("PayConfirm", 26, INK, true);
        root.addView(title);
        status = text("", 15, MUTE, false);
        root.addView(status);
        tunnelLine = text("", 13, MUTE, false);
        root.addView(tunnelLine);

        runBtn = new Button(this);
        runBtn.setAllCaps(false);
        runBtn.setTextSize(20);
        runBtn.setTypeface(Typeface.DEFAULT_BOLD);
        runBtn.setPadding(0, dp(18), 0, dp(18));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.topMargin = dp(14);
        rp.bottomMargin = dp(6);
        root.addView(runBtn, rp);
        runBtn.setOnClickListener(v -> onRunClicked());

        // setup checklist
        LinearLayout c1 = card(root, "Setup (do these once)");
        checks = new LinearLayout(this);
        checks.setOrientation(LinearLayout.VERTICAL);
        c1.addView(checks);

        // details
        LinearLayout c2 = card(root, "Your details");
        fVpa = field(c2, "Your UPI ID (example: name@sbi)", prefs.vpa(), false);
        fShop = field(c2, "Shop name shown in the customer's UPI app", prefs.get("shop", ""), false);
        fHook = field(c2, "Webhook URL on your website (optional)", prefs.callbackUrl(), false);
        fHold = field(c2, "Minutes a customer has to pay", prefs.get("hold", "15"), true);
        fApps = field(c2, "Apps to read (parts of the app name)", prefs.apps(), false);
        cbMerchant = new CheckBox(this);
        cbMerchant.setText("My UPI ID is a business / merchant account (customers must scan the QR, no Pay button)");
        cbMerchant.setTextColor(INK);
        cbMerchant.setTextSize(13);
        cbMerchant.setChecked("1".equals(prefs.get("qrOnly", "0")));
        c2.addView(cbMerchant);
        qrStatus = text("", 13, MUTE, false);
        qrStatus.setPadding(0, dp(10), 0, 0);
        c2.addView(qrStatus);
        qrPreview = new ImageView(this);
        qrPreview.setAdjustViewBounds(true);
        qrPreview.setBackgroundColor(Color.WHITE);
        qrPreview.setPadding(dp(6), dp(6), dp(6), dp(6));
        LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(dp(140), dp(140));
        qp.topMargin = dp(8);
        c2.addView(qrPreview, qp);
        Button upQr = btn(c2, "Upload my QR image", LINE, INK);
        upQr.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            startActivityForResult(Intent.createChooser(i, "Choose your UPI QR image"), PICK_QR);
        });
        Button save = btn(c2, "Save details", GREEN, Color.parseColor("#04130c"));
        save.setOnClickListener(v -> { saveFields(); toast("Saved"); });

        // connect
        LinearLayout c3 = card(root, "Connect your website");
        connectCard = c3;
        keysText = text("", 13, INK, false);
        keysText.setTypeface(Typeface.MONOSPACE);
        keysText.setTextIsSelectable(true);
        c3.addView(keysText);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        c3.addView(row);
        Button cu = small(row, "Copy link");
        cu.setOnClickListener(v -> copy("PayConfirm link", Rt.publicUrl()));
        Button ck = small(row, "Copy API key");
        ck.setOnClickListener(v -> copy("API key", prefs.apiKey()));
        Button ce = small(row, "Copy all");
        ce.setOnClickListener(v -> copy("PayConfirm env", envBlock()));
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        c3.addView(row2);
        Button oa = small(row2, "Open admin");
        oa.setOnClickListener(v -> startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("http://127.0.0.1:" + Rt.PORT + "/admin"))));
        Button nk = small(row2, "New API key");
        nk.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Make a new API key?")
            .setMessage("Your website will stop working until you paste the new key into its env.")
            .setPositiveButton("Make new key", (d, w) -> { prefs.newApiKey(); toast("New key made"); })
            .setNegativeButton("Cancel", null).show());

        // auto-update link (relay)
        LinearLayout cr = card(root, "Auto-update link (no env changes)");
        cr.addView(text("The free link changes when the app restarts. The app can write each new link into a small file in a PUBLIC GitHub repo, and your website reads it from there, so you never edit the env. Make a new public repo (not the one that holds this app) and a token with Contents: read and write on that repo only.", 13, MUTE, false));
        fRelayRepo = field(cr, "GitHub repo (owner/repo)", prefs.get("relayRepo", ""), false);
        fRelayToken = field(cr, "GitHub token", prefs.relayToken(), false);
        fRelayToken.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        Button rs = btn(cr, "Save and test", GREEN, Color.parseColor("#04130c"));
        rs.setOnClickListener(v -> saveRelay());
        relayUrl = text("", 12, INK, false);
        relayUrl.setTypeface(Typeface.MONOSPACE);
        relayUrl.setTextIsSelectable(true);
        relayUrl.setPadding(0, dp(10), 0, 0);
        cr.addView(relayUrl);
        Button rc = btn(cr, "Copy relay link", LINE, INK);
        rc.setOnClickListener(v -> {
            String u = Relay.rawUrl(prefs);
            if (u.isEmpty()) toast("Enter the repo and token, then tap Save and test");
            else copy("Relay link", u);
        });

        // advanced
        LinearLayout c4 = card(root, "Advanced: link that never changes (optional)");
        c4.addView(text("The free link changes every time the app restarts. To keep one link forever, make a free Cloudflare tunnel in your Cloudflare account, paste its token and its public address here.", 13, MUTE, false));
        fToken = field(c4, "Cloudflare tunnel token", prefs.tunnelToken(), false);
        fStable = field(c4, "Your public address (https://pay.yourdomain.com)", prefs.get("stableUrl", ""), false);
        Button sv2 = btn(c4, "Save and use this tunnel", LINE, INK);
        sv2.setOnClickListener(v -> {
            prefs.put("tunnelToken", fToken.getText().toString());
            prefs.put("stableUrl", fStable.getText().toString());
            toast("Saved. Stop and Run again to apply.");
        });

        // log
        LinearLayout c5 = card(root, "Log");
        logText = text("", 11, MUTE, false);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        c5.addView(logText);
        Button cl = btn(c5, "Copy log", LINE, INK);
        cl.setOnClickListener(v -> copy("PayConfirm log", Rt.logText()));

        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        if (Rt.isRunning()) Relay.publishCurrent();  // app opened while the tunnel link is already known: make sure the relay has it
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK_QR || res != RESULT_OK || data == null || data.getData() == null) return;
        try {
            Uri uri = data.getData();
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { BitmapFactory.decodeStream(in, null, o); }
            int sample = 1;
            while (Math.max(o.outWidth, o.outHeight) / sample > 2000) sample *= 2;
            o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            Bitmap bmp;
            try (java.io.InputStream in = getContentResolver().openInputStream(uri)) { bmp = BitmapFactory.decodeStream(in, null, o); }
            if (bmp == null) { toast("Could not open that image"); return; }
            String link = QrUtil.decode(bmp);
            Bitmap save = bmp;
            int mx = Math.max(bmp.getWidth(), bmp.getHeight());
            if (mx > 1000) { float f = 1000f / mx; save = Bitmap.createScaledBitmap(bmp, Math.round(bmp.getWidth() * f), Math.round(bmp.getHeight() * f), true); }
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(Rt.qrFile(this))) { save.compress(Bitmap.CompressFormat.PNG, 100, out); }
            if (link != null && link.toLowerCase().startsWith("upi://")) {
                prefs.put("qrLink", link);
                String pa = QrUtil.param(link, "pa"), pn = QrUtil.param(link, "pn");
                if (pa != null && !pa.isEmpty()) { prefs.put("vpa", pa); fVpa.setText(pa); }
                if (pn != null && !pn.isEmpty() && fShop.getText().toString().trim().isEmpty()) { prefs.put("shop", pn); fShop.setText(pn); }
                String mc = QrUtil.param(link, "mc");
                boolean biz = (mc != null && !mc.isEmpty() && !mc.equals("0000")) || (pa != null && pa.matches("(?i)^q\\d{6,}@.*"));
                if (biz) { cbMerchant.setChecked(true); prefs.put("qrOnly", "1"); }
                toast("QR saved. UPI ID read: " + pa + (biz ? ". Business account: customers will scan the QR." : ""));
            } else {
                prefs.put("qrLink", "");
                toast("QR image saved, but I could not read a UPI ID from it. Type your UPI ID above.");
            }
            showQr();
        } catch (Exception e) {
            toast("Could not use that image: " + e.getMessage());
        }
    }

    private void showQr() {
        java.io.File f = Rt.qrFile(this);
        if (f.exists()) {
            qrPreview.setImageBitmap(BitmapFactory.decodeFile(f.getAbsolutePath()));
            qrPreview.setVisibility(View.VISIBLE);
            qrStatus.setText(prefs.get("qrLink", "").isEmpty()
                ? "QR image uploaded (shown on the pay page). Pay button uses your typed UPI ID."
                : "QR uploaded. The Pay button on the pay page opens this QR's payee.");
        } else {
            qrPreview.setVisibility(View.GONE);
            qrStatus.setText("No QR uploaded. The pay page will show your UPI ID only.");
        }
    }

    @Override
    protected void onResume() { super.onResume(); showQr(); tick(); }

    @Override
    protected void onPause() { h.removeCallbacksAndMessages(null); super.onPause(); }

    private void tick() {
        refresh();
        h.postDelayed(this::tick, 1500);
    }

    // ---------- actions ----------
    private void saveFields() {
        prefs.put("vpa", fVpa.getText().toString());
        prefs.put("shop", fShop.getText().toString());
        prefs.put("callbackUrl", fHook.getText().toString());
        prefs.put("hold", fHold.getText().toString());
        prefs.put("apps", fApps.getText().toString());
        prefs.put("qrOnly", cbMerchant.isChecked() ? "1" : "0");
        String qr = prefs.get("qrLink", "");
        String pa = qr.isEmpty() ? null : QrUtil.param(qr, "pa");
        if (pa != null && !pa.equalsIgnoreCase(prefs.vpa())) prefs.put("qrLink", ""); // typed a different UPI ID: stop using the old QR's payee
    }

    private void saveRelay() {
        String repo = fRelayRepo.getText().toString().trim(), token = fRelayToken.getText().toString().trim();
        if (!repo.equals(prefs.get("relayRepo", "").trim())) prefs.put("relayBranch", "");  // a different repo: forget the old branch
        prefs.put("relayRepo", repo);
        prefs.put("relayToken", token);
        if (repo.isEmpty() && token.isEmpty()) { prefs.put("relayBranch", ""); toast("Auto-update is off"); return; }
        if (!prefs.relayRepo().matches("[\\w.-]+/[\\w.-]+")) { toast("The repo must look like owner/repo"); return; }
        if (token.isEmpty()) { toast("Paste the GitHub token"); return; }
        if (!prefs.tunnelToken().isEmpty()) { toast("Saved. Not needed while you use a stable Cloudflare link."); return; }
        toast("Testing...");
        Relay.test(prefs, (ok, msg) -> runOnUiThread(() -> toastLong(ok ? msg : "Failed: " + msg)));
    }

    private void onRunClicked() {
        if (Rt.isRunning()) { PayService.stop(this); refresh(); return; }
        saveFields();
        String vpa = prefs.vpa();
        if (!vpa.matches(".+@.+")) { toast("Enter your UPI ID first"); fVpa.requestFocus(); return; }
        String cb = prefs.callbackUrl();
        if (!cb.isEmpty() && !cb.toLowerCase().matches("^https?://.*")) { toast("Webhook URL must start with http:// or https://"); return; }
        boolean first = prefs.ensureKeys();
        PayService.start(this);
        if (first) {
            new AlertDialog.Builder(this).setTitle("Your admin keys are ready")
                .setMessage("API key:\n" + prefs.apiKey() + "\n\nThey are saved in this app under 'Connect your website'. Keep the API key secret: it lives only on your website's server.")
                .setPositiveButton("Copy API key", (d, w) -> copy("API key", prefs.apiKey()))
                .setNegativeButton("OK", null).show();
        }
        if (!listenerOn()) toast("Turn on Notification access in Setup so payments can be read");
        h.postDelayed(this::refresh, 600);
    }

    private boolean listenerOn() {
        String s = Settings.Secure.getString(getContentResolver(), "enabled_notification_listeners");
        return s != null && s.contains(getPackageName());
    }

    private boolean batteryOk() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        return pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private boolean notifOk() {
        return Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private String envBlock() {
        Tunnel t = Rt.tunnel();
        String url = Rt.publicUrl();
        StringBuilder b = new StringBuilder();
        b.append("PAYCONFIRM_URL=").append(url).append('\n');
        String relay = prefs.tunnelToken().isEmpty() ? Relay.rawUrl(prefs) : "";
        if (!relay.isEmpty()) b.append("PAYCONFIRM_LINK_URL=").append(relay).append('\n');
        b.append("PAYCONFIRM_API_KEY=").append(prefs.apiKey()).append('\n');
        if (!prefs.callbackUrl().isEmpty()) b.append("PAYCONFIRM_WEBHOOK_SECRET=").append(prefs.callbackSecret()).append('\n');
        return b.toString();
    }

    // ---------- UI refresh ----------
    private void refresh() {
        boolean on = Rt.isRunning();
        runBtn.setText(on ? "STOP" : "RUN");
        runBtn.setTextColor(on ? INK : Color.parseColor("#04130c"));
        runBtn.setBackground(round(on ? RED : GREEN, 16));
        Tunnel t = Rt.tunnel();
        status.setText(on ? "● Running" : "○ Stopped");
        status.setTextColor(on ? GREEN : MUTE);
        if (on && t != null) {
            String u = t.tokenMode() ? prefs.stableUrl() : t.url;
            tunnelLine.setText("Tunnel: " + t.status + (u.isEmpty() ? "" : "\n" + u));
            if (!t.tokenMode() && !u.isEmpty() && !lastUrl.isEmpty() && !u.equals(lastUrl)) toast("The tunnel link changed. Update your website env.");
            if (!u.isEmpty()) lastUrl = u;
        } else tunnelLine.setText(on ? "" : "Tap RUN to start. No Termux needed.");

        checks.removeAllViews();
        addCheck("Notification access (to read PhonePe / GPay alerts)", listenerOn(), "Turn on", () -> {
            try { startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); } catch (Exception e) { toast("Open Settings > Notifications > Notification access"); }
        });
        addCheck("Battery set to Unrestricted (so Android does not kill the app)", batteryOk(), "Allow", () -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        });
        addCheck("Show the 'running' notification", notifOk(), "Allow", () -> {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        });

        boolean hasKeys = !prefs.apiKey().isEmpty();
        connectCard.setVisibility(hasKeys ? View.VISIBLE : View.GONE);
        if (hasKeys) {
            keysText.setText(envBlock() + (t == null && !on ? "\n(Link appears after you tap RUN)" : ""));
        }
        String ru = Relay.rawUrl(prefs);
        String shown = ru.isEmpty() ? "(enter the repo and token, then tap Save and test)" : ru;
        if (!shown.contentEquals(relayUrl.getText())) relayUrl.setText(shown);
        logText.setText(Rt.logText().isEmpty() ? "Nothing yet." : lastLines(Rt.logText(), 30));
    }

    private static String lastLines(String s, int n) {
        String[] a = s.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, a.length - n); i < a.length; i++) b.append(a[i]).append('\n');
        return b.toString();
    }

    private void addCheck(String label, boolean ok, String fix, Runnable r) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));
        TextView t = text((ok ? "✓  " : "✗  ") + label, 14, ok ? GREEN : AMBER, false);
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!ok) {
            Button b = new Button(this);
            b.setText(fix);
            b.setAllCaps(false);
            b.setOnClickListener(v -> r.run());
            row.addView(b);
        }
        checks.addView(row);
    }

    // ---------- view helpers ----------
    private int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    private GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private LinearLayout card(LinearLayout parent, String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setPadding(dp(14), dp(12), dp(14), dp(14));
        GradientDrawable g = round(CARD, 14);
        g.setStroke(dp(1), LINE);
        c.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        parent.addView(c, lp);
        TextView t = text(title, 16, INK, true);
        t.setPadding(0, 0, 0, dp(6));
        c.addView(t);
        return c;
    }

    private EditText field(LinearLayout parent, String hint, String value, boolean number) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setTextColor(INK);
        e.setHintTextColor(MUTE);
        e.setTextSize(14);
        e.setSingleLine(true);
        e.setInputType(number ? InputType.TYPE_CLASS_NUMBER : (InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI));
        parent.addView(e, new LinearLayout.LayoutParams(-1, -2));
        return e;
    }

    private Button btn(LinearLayout parent, String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(fg);
        b.setBackground(round(bg, 12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        return b;
    }

    private Button small(LinearLayout row, String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(12);
        row.addView(b, new LinearLayout.LayoutParams(0, -2, 1f));
        return b;
    }

    private void copy(String label, String v) {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        cm.setPrimaryClip(ClipData.newPlainText(label, v));
        toast("Copied");
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private void toastLong(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}

package shop.payconfirm.app;

import android.app.Notification;
import android.content.ComponentName;
import android.os.Bundle;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import shop.payconfirm.core.Engine;

/** Reads notifications from UPI apps and hands credits to the engine. */
public class NotifListener extends NotificationListenerService {
    private static final ExecutorService EX = Executors.newSingleThreadExecutor();
    private final Set<String> seen = new HashSet<>();

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        try {
            final Prefs prefs = new Prefs(this);
            if (!prefs.running()) return;
            String pkg = sbn.getPackageName() == null ? "" : sbn.getPackageName().toLowerCase(Locale.ROOT);
            if (pkg.equals(getPackageName())) return;
            boolean allowed = false;
            for (String a : prefs.apps().toLowerCase(Locale.ROOT).split(",")) {
                a = a.trim();
                if (!a.isEmpty() && pkg.contains(a)) { allowed = true; break; }
            }
            if (!allowed) return;
            Notification n = sbn.getNotification();
            Bundle x = n.extras;
            CharSequence title = x.getCharSequence(Notification.EXTRA_TITLE);
            CharSequence text = x.getCharSequence(Notification.EXTRA_TEXT);
            CharSequence big = x.getCharSequence(Notification.EXTRA_BIG_TEXT);
            final String full = ((title == null ? "" : title) + " " + (big != null ? big : (text == null ? "" : text))).trim();
            if (full.isEmpty()) return;
            final String when = String.valueOf(sbn.getPostTime());
            String key = pkg + "|" + when + "|" + full;
            synchronized (seen) {
                if (!seen.add(key)) return;
                if (seen.size() > 500) seen.clear();
            }
            final String source = "notification";
            final String p = pkg;
            EX.execute(() -> {
                try {
                    Engine e = Rt.engine(getApplicationContext());
                    java.util.Map<String, Object> r = e.handleIncoming(full, when, source);
                    if (r.containsKey("ignored")) Rt.log("Not a credit (" + p + "): " + (full.length() > 70 ? full.substring(0, 70) : full));
                } catch (Throwable t) {
                    Rt.log("Notification error: " + t.getMessage());
                }
            });
        } catch (Throwable t) {
            Rt.log("Listener error: " + t.getMessage());
        }
    }

    @Override
    public void onListenerConnected() { Rt.log("Notification access is ON"); }

    @Override
    public void onListenerDisconnected() {
        Rt.log("Notification access was disconnected, reconnecting");
        try { NotificationListenerService.requestRebind(new ComponentName(this, NotifListener.class)); } catch (Throwable ignored) {}
    }
}

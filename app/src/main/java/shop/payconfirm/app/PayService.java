package shop.payconfirm.app;

import android.app.*;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.service.notification.NotificationListenerService;
import shop.payconfirm.R;

/** Foreground service: keeps the server, the tunnel and the notification reader alive. */
public class PayService extends Service {
    public static final String ACTION_STOP = "shop.payconfirm.STOP";
    private static final String CH = "payconfirm_running";
    private PowerManager.WakeLock lock;

    public static void start(Context c) {
        Intent i = new Intent(c, PayService.class);
        if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i); else c.startService(i);
    }

    public static void stop(Context c) {
        new Prefs(c).setRunning(false);
        Rt.stop();
        c.stopService(new Intent(c, PayService.class));
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            new Prefs(this).setRunning(false);
            Rt.stop();
            releaseLock();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "PayConfirm running", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent po = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent st = new Intent(this, PayService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 1, st, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(this, CH)
            .setContentTitle("PayConfirm is running")
            .setContentText("Watching UPI payment notifications")
            .setSmallIcon(R.drawable.ic_stat)
            .setContentIntent(po)
            .setOngoing(true)
            .addAction(new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_stat), "Stop", ps).build())
            .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        else startForeground(1, n);

        new Prefs(this).setRunning(true);
        if (lock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "payconfirm:run");
            lock.setReferenceCounted(false);
        }
        if (!lock.isHeld()) lock.acquire();
        try {
            Rt.start(this);
        } catch (Exception e) {
            Rt.log("Could not start: " + e.getMessage());
        }
        try { NotificationListenerService.requestRebind(new ComponentName(this, NotifListener.class)); } catch (Throwable ignored) {}
        return START_STICKY;
    }

    private void releaseLock() { if (lock != null && lock.isHeld()) lock.release(); }

    @Override
    public void onDestroy() { releaseLock(); super.onDestroy(); }
}

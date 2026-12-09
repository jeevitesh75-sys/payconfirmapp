package shop.payconfirm.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Starts PayConfirm again after the phone restarts, if it was running. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent i) {
        try { if (new Prefs(c).running()) PayService.start(c); } catch (Throwable ignored) {}
    }
}

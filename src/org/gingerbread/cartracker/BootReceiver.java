package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Restores the lightweight battery monitor service and any saved periodic AlarmManager
 * tracking schedule automatically after a device reboot or car power cycle.
 */
public class BootReceiver extends BroadcastReceiver {

    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !"android.intent.action.QUICKBOOT_POWERON".equals(action)
                && !"com.htc.intent.action.QUICKBOOT_POWERON".equals(action)) {
            return;
        }

        if (!TrackerConfig.isTrackerEnabled(context)) {
            Log.i(TrackerConfig.LOG_TAG, "Boot completed; tracker disabled.");
            return;
        }

        Log.i(TrackerConfig.LOG_TAG, "Boot completed; restoring monitor and periodic schedule.");
        AlarmScheduler.restoreIfNeeded(context);
        TrackerMonitorService.syncState(context);
    }
}

package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Receives exact AlarmManager.RTC_WAKEUP broadcasts for periodic GPS tracking.
 * Acquires the WakeLock before starting LocationFixService so the CPU stays awake
 * across the receiver-to-service handoff.
 */
public class AlarmReceiver extends BroadcastReceiver {

    public void onReceive(Context context, Intent intent) {
        if (!TrackerConfig.isTrackerEnabled(context)) {
            AlarmScheduler.cancelPeriodic(context);
            return;
        }

        int intervalMin = TrackerConfig.getPeriodicIntervalMinutes(context);
        if (intervalMin < CommandParser.MIN_INTERVAL_MINUTES
                || intervalMin > CommandParser.MAX_INTERVAL_MINUTES) {
            AlarmScheduler.cancelPeriodic(context);
            return;
        }

        long nextTriggerMs = System.currentTimeMillis() + (intervalMin * 60000L);
        TrackerConfig.setPeriodicSchedule(context, intervalMin, nextTriggerMs);

        Log.i(TrackerConfig.LOG_TAG,
                "Periodic RTC_WAKEUP alarm fired (interval=" + intervalMin + "m).");
        LocationFixService.requestFix(context, true, "PERIODIC " + intervalMin + "m");
    }
}

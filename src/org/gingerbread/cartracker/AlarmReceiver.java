package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.util.List;

/**
 * Receives exact AlarmManager.RTC_WAKEUP broadcasts for periodic GPS tracking.
 * Routes scheduled fixes to the persisted active periodic recipient (verifying it is still
 * authorized) and acquires the WakeLock before starting LocationFixService.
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

        String recipient = TrackerConfig.getPeriodicRecipient(context);
        List<String> authorizedNumbers = TrackerConfig.getAuthorizedNumbers(context);
        if (!PhoneNumberUtils.isAuthorizedAny(authorizedNumbers, recipient)) {
            Log.w(TrackerConfig.LOG_TAG,
                    "Periodic recipient is no longer authorized; cancelling periodic schedule.");
            AlarmScheduler.cancelPeriodic(context);
            TrackerMonitorService.syncState(context);
            return;
        }

        long nextTriggerMs = System.currentTimeMillis() + (intervalMin * 60000L);
        TrackerConfig.setPeriodicSchedule(context, intervalMin, nextTriggerMs, recipient);

        Log.i(TrackerConfig.LOG_TAG,
                "Periodic RTC_WAKEUP alarm fired (interval=" + intervalMin + "m).");
        LocationFixService.requestFix(context, true, recipient, "PERIODIC " + intervalMin + "m");
    }
}

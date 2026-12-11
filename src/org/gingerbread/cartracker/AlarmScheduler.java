package org.gingerbread.cartracker;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/**
 * Schedules and cancels exact periodic tracking alarms via AlarmManager.RTC_WAKEUP.
 * On Android 2.3 (API 9-10), setRepeating() delivers exact wakeups that survive deep CPU sleep.
 */
public final class AlarmScheduler {

    private static final int ALARM_REQUEST_CODE = 2309;

    private AlarmScheduler() {
    }

    public static void schedulePeriodic(Context context, int intervalMinutes) {
        if (intervalMinutes < CommandParser.MIN_INTERVAL_MINUTES
                || intervalMinutes > CommandParser.MAX_INTERVAL_MINUTES) {
            return;
        }
        Context appContext = context.getApplicationContext();
        AlarmManager alarmManager = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            Log.e(TrackerConfig.LOG_TAG, "AlarmManager unavailable.");
            return;
        }

        long intervalMs = intervalMinutes * 60000L;
        long firstTriggerAtMs = System.currentTimeMillis() + intervalMs;

        PendingIntent pi = buildAlarmPendingIntent(appContext);
        alarmManager.cancel(pi);
        alarmManager.setRepeating(AlarmManager.RTC_WAKEUP, firstTriggerAtMs, intervalMs, pi);

        TrackerConfig.setPeriodicSchedule(appContext, intervalMinutes, firstTriggerAtMs);
        Log.i(TrackerConfig.LOG_TAG,
                "Scheduled periodic RTC_WAKEUP alarm every " + intervalMinutes + " min.");
    }

    public static void cancelPeriodic(Context context) {
        Context appContext = context.getApplicationContext();
        AlarmManager alarmManager = (AlarmManager) appContext.getSystemService(Context.ALARM_SERVICE);
        PendingIntent pi = buildAlarmPendingIntent(appContext);
        if (alarmManager != null) {
            alarmManager.cancel(pi);
        }
        pi.cancel();

        TrackerConfig.setPeriodicSchedule(appContext, 0, 0L);
        Log.i(TrackerConfig.LOG_TAG, "Cancelled periodic tracking alarm.");
    }

    public static void restoreIfNeeded(Context context) {
        Context appContext = context.getApplicationContext();
        if (!TrackerConfig.isTrackerEnabled(appContext)) {
            return;
        }
        int savedInterval = TrackerConfig.getPeriodicIntervalMinutes(appContext);
        if (savedInterval >= CommandParser.MIN_INTERVAL_MINUTES
                && savedInterval <= CommandParser.MAX_INTERVAL_MINUTES) {
            schedulePeriodic(appContext, savedInterval);
        }
    }

    private static PendingIntent buildAlarmPendingIntent(Context appContext) {
        Intent intent = new Intent(appContext, AlarmReceiver.class);
        return PendingIntent.getBroadcast(
                appContext,
                ALARM_REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT);
    }
}

package org.gingerbread.cartracker;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

/**
 * Persistent SharedPreferences store for all tracker settings and live status fields.
 * Uses synchronous commit() writes so configuration and periodic schedules survive
 * sudden vehicle power loss on Android 2.3.
 */
public final class TrackerConfig {

    public static final String LOG_TAG = "GingerbreadTracker";

    /** Internal broadcast action sent whenever status, config, or last fix updates. */
    public static final String ACTION_STATUS_UPDATED =
            "org.gingerbread.cartracker.ACTION_STATUS_UPDATED";

    private static final String PREFS_NAME = "gingerbread_car_tracker_prefs";

    private static final String KEY_MASTER_NUMBER = "master_number";
    private static final String KEY_TRACKER_ENABLED = "tracker_enabled";
    private static final String KEY_MISSED_CALL_ENABLED = "missed_call_enabled";
    private static final String KEY_LOW_BATTERY_ENABLED = "low_battery_enabled";
    private static final String KEY_LOW_BATTERY_THRESHOLD = "low_battery_threshold";
    private static final String KEY_GPS_TIMEOUT_SECONDS = "gps_timeout_seconds";
    private static final String KEY_PERIODIC_INTERVAL_MIN = "periodic_interval_minutes";
    private static final String KEY_NEXT_ALARM_MS = "next_alarm_time_ms";
    private static final String KEY_LOW_BATTERY_ALERT_SENT = "low_battery_alert_sent";
    private static final String KEY_LAST_CALL_TRIGGER_MS = "last_call_trigger_ms";

    private static final String KEY_LAST_FIX_LAT = "last_fix_lat";
    private static final String KEY_LAST_FIX_LNG = "last_fix_lng";
    private static final String KEY_LAST_FIX_TIME_MS = "last_fix_time_ms";
    private static final String KEY_LAST_FIX_SOURCE = "last_fix_source";
    private static final String KEY_LAST_FIX_ACCURACY = "last_fix_accuracy";
    private static final String KEY_LAST_FIX_SMS = "last_fix_sms";
    private static final String KEY_LAST_STATUS_MSG = "last_status_msg";

    public static final int DEFAULT_LOW_BATTERY_THRESHOLD = 15;
    public static final int MIN_LOW_BATTERY_THRESHOLD = 5;
    public static final int MAX_LOW_BATTERY_THRESHOLD = 50;

    public static final int DEFAULT_GPS_TIMEOUT_SECONDS = 45;
    public static final int MIN_GPS_TIMEOUT_SECONDS = 10;
    public static final int MAX_GPS_TIMEOUT_SECONDS = 180;

    private TrackerConfig() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static String getMasterNumber(Context context) {
        return prefs(context).getString(KEY_MASTER_NUMBER, "");
    }

    public static boolean isTrackerEnabled(Context context) {
        return prefs(context).getBoolean(KEY_TRACKER_ENABLED, false);
    }

    public static boolean isMissedCallEnabled(Context context) {
        return prefs(context).getBoolean(KEY_MISSED_CALL_ENABLED, true);
    }

    public static boolean isLowBatteryEnabled(Context context) {
        return prefs(context).getBoolean(KEY_LOW_BATTERY_ENABLED, true);
    }

    public static int getLowBatteryThreshold(Context context) {
        int val = prefs(context).getInt(KEY_LOW_BATTERY_THRESHOLD, DEFAULT_LOW_BATTERY_THRESHOLD);
        return clamp(val, MIN_LOW_BATTERY_THRESHOLD, MAX_LOW_BATTERY_THRESHOLD);
    }

    public static int getGpsTimeoutSeconds(Context context) {
        int val = prefs(context).getInt(KEY_GPS_TIMEOUT_SECONDS, DEFAULT_GPS_TIMEOUT_SECONDS);
        return clamp(val, MIN_GPS_TIMEOUT_SECONDS, MAX_GPS_TIMEOUT_SECONDS);
    }

    public static void saveSettings(
            Context context,
            String masterNumber,
            boolean trackerEnabled,
            boolean missedCallEnabled,
            boolean lowBatteryEnabled,
            int lowBatteryThreshold,
            int gpsTimeoutSeconds) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putString(KEY_MASTER_NUMBER, masterNumber == null ? "" : masterNumber.trim());
        editor.putBoolean(KEY_TRACKER_ENABLED, trackerEnabled);
        editor.putBoolean(KEY_MISSED_CALL_ENABLED, missedCallEnabled);
        editor.putBoolean(KEY_LOW_BATTERY_ENABLED, lowBatteryEnabled);
        editor.putInt(KEY_LOW_BATTERY_THRESHOLD,
                clamp(lowBatteryThreshold, MIN_LOW_BATTERY_THRESHOLD, MAX_LOW_BATTERY_THRESHOLD));
        editor.putInt(KEY_GPS_TIMEOUT_SECONDS,
                clamp(gpsTimeoutSeconds, MIN_GPS_TIMEOUT_SECONDS, MAX_GPS_TIMEOUT_SECONDS));
        editor.commit();
        notifyStatusUpdated(context);
    }

    public static int getPeriodicIntervalMinutes(Context context) {
        return prefs(context).getInt(KEY_PERIODIC_INTERVAL_MIN, 0);
    }

    public static long getNextAlarmTimeMs(Context context) {
        return prefs(context).getLong(KEY_NEXT_ALARM_MS, 0L);
    }

    public static void setPeriodicSchedule(Context context, int intervalMinutes, long nextAlarmMs) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putInt(KEY_PERIODIC_INTERVAL_MIN, intervalMinutes);
        editor.putLong(KEY_NEXT_ALARM_MS, nextAlarmMs);
        editor.commit();
        notifyStatusUpdated(context);
    }

    public static boolean isLowBatteryAlertSent(Context context) {
        return prefs(context).getBoolean(KEY_LOW_BATTERY_ALERT_SENT, false);
    }

    public static void setLowBatteryAlertSent(Context context, boolean sent) {
        prefs(context).edit().putBoolean(KEY_LOW_BATTERY_ALERT_SENT, sent).commit();
    }

    public static long getLastCallTriggerTimeMs(Context context) {
        return prefs(context).getLong(KEY_LAST_CALL_TRIGGER_MS, 0L);
    }

    public static void setLastCallTriggerTimeMs(Context context, long timestampMs) {
        prefs(context).edit().putLong(KEY_LAST_CALL_TRIGGER_MS, timestampMs).commit();
    }

    public static void saveLastFix(
            Context context,
            double latitude,
            double longitude,
            long fixTimeMs,
            String source,
            float accuracyMeters,
            String formattedSms) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putString(KEY_LAST_FIX_LAT, String.valueOf(latitude));
        editor.putString(KEY_LAST_FIX_LNG, String.valueOf(longitude));
        editor.putLong(KEY_LAST_FIX_TIME_MS, fixTimeMs);
        editor.putString(KEY_LAST_FIX_SOURCE, source == null ? "" : source);
        editor.putFloat(KEY_LAST_FIX_ACCURACY, accuracyMeters);
        editor.putString(KEY_LAST_FIX_SMS, formattedSms == null ? "" : formattedSms);
        editor.commit();
        notifyStatusUpdated(context);
    }

    public static boolean hasLastFix(Context context) {
        SharedPreferences p = prefs(context);
        return p.getLong(KEY_LAST_FIX_TIME_MS, 0L) > 0L
                && p.getString(KEY_LAST_FIX_LAT, "").length() > 0
                && p.getString(KEY_LAST_FIX_LNG, "").length() > 0;
    }

    public static double getLastFixLat(Context context) {
        return parseDoubleSafe(prefs(context).getString(KEY_LAST_FIX_LAT, ""));
    }

    public static double getLastFixLng(Context context) {
        return parseDoubleSafe(prefs(context).getString(KEY_LAST_FIX_LNG, ""));
    }

    public static long getLastFixTimeMs(Context context) {
        return prefs(context).getLong(KEY_LAST_FIX_TIME_MS, 0L);
    }

    public static String getLastFixSource(Context context) {
        return prefs(context).getString(KEY_LAST_FIX_SOURCE, "");
    }

    public static float getLastFixAccuracy(Context context) {
        return prefs(context).getFloat(KEY_LAST_FIX_ACCURACY, -1.0f);
    }

    public static String getLastFixSms(Context context) {
        return prefs(context).getString(KEY_LAST_FIX_SMS, "");
    }

    public static String getLastStatusMessage(Context context) {
        return prefs(context).getString(KEY_LAST_STATUS_MSG, "Idle");
    }

    public static void setLastStatusMessage(Context context, String message) {
        prefs(context).edit().putString(KEY_LAST_STATUS_MSG, message == null ? "" : message).commit();
        notifyStatusUpdated(context);
    }

    public static void notifyStatusUpdated(Context context) {
        Intent intent = new Intent(ACTION_STATUS_UPDATED);
        context.getApplicationContext().sendBroadcast(intent);
    }

    private static int clamp(int value, int min, int max) {
        if (value < min) {
            return min;
        }
        if (value > max) {
            return max;
        }
        return value;
    }

    private static double parseDoubleSafe(String raw) {
        if (raw == null || raw.length() == 0) {
            return Double.NaN;
        }
        try {
            return Double.parseDouble(raw);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}

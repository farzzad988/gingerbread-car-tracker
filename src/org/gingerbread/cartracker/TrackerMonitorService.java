package org.gingerbread.cartracker;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.location.Location;
import android.location.LocationManager;
import android.os.IBinder;
import android.util.Log;

import java.util.List;

/**
 * Ultra-lightweight persistent monitor service (zero GPS, zero WakeLock) that stays alive
 * while the tracker is enabled so Android 2.3 delivers dynamic ACTION_BATTERY_CHANGED broadcasts
 * for low-battery alerting without being killed by the Low Memory Killer.
 *
 * Sends low-battery alerts to ALL saved authorized phone numbers.
 * Uses Android 2.3 (API 9-10) Notification.setLatestEventInfo() instead of API 11+ Notification.Builder.
 */
public class TrackerMonitorService extends Service {

    private static final int NOTIFICATION_ID = 1009;
    private static volatile boolean sRunning = false;

    private boolean mBatteryReceiverRegistered = false;

    private final BroadcastReceiver mBatteryReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            handleBatteryChanged(intent);
        }
    };

    public static boolean isRunning() {
        return sRunning;
    }

    /**
     * Synchronizes service lifecycle and notification with current TrackerConfig state.
     */
    public static void syncState(Context context) {
        Context appContext = context.getApplicationContext();
        Intent serviceIntent = new Intent(appContext, TrackerMonitorService.class);
        if (TrackerConfig.isTrackerEnabled(appContext)) {
            appContext.startService(serviceIntent);
        } else {
            appContext.stopService(serviceIntent);
        }
    }

    public void onCreate() {
        super.onCreate();
        sRunning = true;
        registerBatteryReceiver();
        TrackerConfig.notifyStatusUpdated(this);
        Log.i(TrackerConfig.LOG_TAG, "TrackerMonitorService created.");
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        if (!TrackerConfig.isTrackerEnabled(this)) {
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        registerBatteryReceiver();
        updateForegroundNotification();
        TrackerConfig.notifyStatusUpdated(this);
        return START_STICKY;
    }

    public void onDestroy() {
        unregisterBatteryReceiver();
        sRunning = false;
        TrackerConfig.notifyStatusUpdated(this);
        Log.i(TrackerConfig.LOG_TAG, "TrackerMonitorService destroyed.");
        super.onDestroy();
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    private void registerBatteryReceiver() {
        if (!mBatteryReceiverRegistered) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            registerReceiver(mBatteryReceiver, filter);
            mBatteryReceiverRegistered = true;
        }
    }

    private void unregisterBatteryReceiver() {
        if (mBatteryReceiverRegistered) {
            try {
                unregisterReceiver(mBatteryReceiver);
            } catch (Exception e) {
                Log.w(TrackerConfig.LOG_TAG, "Error unregistering battery receiver: " + e.getMessage());
            }
            mBatteryReceiverRegistered = false;
        }
    }

    @SuppressWarnings("deprecation")
    private void updateForegroundNotification() {
        int intervalMin = TrackerConfig.getPeriodicIntervalMinutes(this);
        String subtitle;
        if (intervalMin >= CommandParser.MIN_INTERVAL_MINUTES) {
            subtitle = "Active - Periodic every " + intervalMin + " min";
        } else {
            subtitle = "Active - On-Demand (GPS idle)";
        }

        Intent launchIntent = new Intent(this, MainActivity.class);
        launchIntent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                this, 0, launchIntent, PendingIntent.FLAG_UPDATE_CURRENT);

        Notification notification = new Notification(
                R.drawable.ic_launcher,
                getString(R.string.notif_ticker),
                System.currentTimeMillis());
        notification.flags |= Notification.FLAG_ONGOING_EVENT | Notification.FLAG_NO_CLEAR;
        notification.setLatestEventInfo(
                this,
                getString(R.string.notif_title),
                subtitle,
                contentIntent);

        startForeground(NOTIFICATION_ID, notification);
    }

    private void handleBatteryChanged(Intent intent) {
        if (!TrackerConfig.isTrackerEnabled(this) || !TrackerConfig.isLowBatteryEnabled(this)) {
            return;
        }

        BatteryUtils.BatteryState state = BatteryUtils.fromIntent(intent);
        int threshold = TrackerConfig.getLowBatteryThreshold(this);
        boolean alreadyAlerted = TrackerConfig.isLowBatteryAlertSent(this);

        BatteryAlertEvaluator.Evaluation eval = BatteryAlertEvaluator.evaluate(
                state.percent, state.isUnplugged(), threshold, alreadyAlerted);

        if (eval.nextAlertSentFlag != alreadyAlerted) {
            TrackerConfig.setLowBatteryAlertSent(this, eval.nextAlertSentFlag);
        }

        if (eval.shouldSendAlert) {
            List<String> authorizedNumbers = TrackerConfig.getAuthorizedNumbers(this);
            if (authorizedNumbers.isEmpty()) {
                return;
            }

            boolean hasCached = false;
            double cachedLat = Double.NaN;
            double cachedLng = Double.NaN;

            if (TrackerConfig.hasLastFix(this)) {
                cachedLat = TrackerConfig.getLastFixLat(this);
                cachedLng = TrackerConfig.getLastFixLng(this);
                hasCached = !Double.isNaN(cachedLat) && !Double.isNaN(cachedLng);
            } else {
                LocationManager lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
                Location cached = LocationFixService.getBestLastKnownLocation(lm);
                if (cached != null) {
                    cachedLat = cached.getLatitude();
                    cachedLng = cached.getLongitude();
                    hasCached = true;
                }
            }

            String alertMsg = SmsFormatter.formatLowBatteryAlert(
                    state.percent, state.isCharging, hasCached, cachedLat, cachedLng);

            int sentCount = 0;
            int total = authorizedNumbers.size();
            for (int i = 0; i < total; i++) {
                if (SmsSender.sendSms(authorizedNumbers.get(i), alertMsg)) {
                    sentCount++;
                }
            }

            Log.w(TrackerConfig.LOG_TAG,
                    "Low battery (" + state.percent + "% unplugged); alerts sent="
                            + sentCount + "/" + total);
            TrackerConfig.setLastStatusMessage(
                    this, "Low-battery alert sent " + sentCount + "/" + total
                            + " (" + state.percent + "%)");
        }
    }
}

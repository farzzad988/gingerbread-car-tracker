package org.gingerbread.cartracker;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;

/**
 * Short-lived on-demand location acquisition service.
 * Never keeps GPS active between triggers: wakes under a bounded PARTIAL_WAKE_LOCK,
 * listens to GPS_PROVIDER (with NETWORK_PROVIDER fallback), finishes early as soon as
 * a fresh GPS fix with accuracy <= 35m arrives, or falls back at timeout to best GPS /
 * fresh NET / last-known CACHED location, dispatches the single ASCII SMS to the requesting
 * authorized recipient(s) (unless local test mode), unregisters listeners, releases the
 * WakeLock, and stops itself.
 */
public class LocationFixService extends Service {

    public static final String ACTION_REQUEST_FIX =
            "org.gingerbread.cartracker.ACTION_REQUEST_FIX";
    public static final String EXTRA_SEND_SMS = "send_sms";
    public static final String EXTRA_RECIPIENT = "recipient";
    public static final String EXTRA_TRIGGER_REASON = "trigger_reason";

    /** Fresh GPS accuracy threshold for immediate early completion (meters). */
    public static final float TARGET_GPS_ACCURACY_METERS = 35.0f;

    private LocationManager mLocationManager;
    private Handler mHandler;

    private boolean mFixInProgress;
    private final List<String> mPendingRecipients = new ArrayList<String>();
    private String mActiveReason;

    private boolean mGpsRegistered;
    private boolean mNetRegistered;

    private Location mBestGpsFix;
    private Location mBestNetFix;

    /**
     * Entry point for receivers and UI. Acquires the WakeLock before startService()
     * so the CPU cannot sleep during the BroadcastReceiver -> Service handoff.
     * Pass sendSms=false and recipient=null for local-only GPS testing.
     */
    public static void requestFix(Context context, boolean sendSms, String recipient, String reason) {
        Context appContext = context.getApplicationContext();
        WakeLockManager.acquireForFix(appContext);
        Intent intent = new Intent(appContext, LocationFixService.class);
        intent.setAction(ACTION_REQUEST_FIX);
        intent.putExtra(EXTRA_SEND_SMS, sendSms);
        if (recipient != null) {
            intent.putExtra(EXTRA_RECIPIENT, recipient);
        }
        intent.putExtra(EXTRA_TRIGGER_REASON, reason == null ? "TRIGGER" : reason);
        appContext.startService(intent);
    }

    private final Runnable mTimeoutRunnable = new Runnable() {
        public void run() {
            Log.i(TrackerConfig.LOG_TAG, "GPS fix timeout reached; finalizing best available fix.");
            finalizeFix();
        }
    };

    private final LocationListener mGpsListener = new LocationListener() {
        public void onLocationChanged(Location location) {
            if (!mFixInProgress || location == null) {
                return;
            }
            // Do not reject fixes based on location.getTime() because many 2010-2011
            // Gingerbread GPS chipsets exhibit the 1024-week GPS rollover timestamp offset.
            if (isBetterLocation(location, mBestGpsFix)) {
                mBestGpsFix = location;
            }
            if (location.hasAccuracy() && location.getAccuracy() <= TARGET_GPS_ACCURACY_METERS) {
                Log.i(TrackerConfig.LOG_TAG,
                        "Fresh GPS fix achieved (acc=" + Math.round(location.getAccuracy()) + "m).");
                finalizeFix();
            }
        }

        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        public void onProviderEnabled(String provider) {
        }

        public void onProviderDisabled(String provider) {
        }
    };

    private final LocationListener mNetListener = new LocationListener() {
        public void onLocationChanged(Location location) {
            if (!mFixInProgress || location == null) {
                return;
            }
            if (isBetterLocation(location, mBestNetFix)) {
                mBestNetFix = location;
            }
            // If GPS provider is disabled/unavailable, complete right away on fresh network fix.
            if (!mGpsRegistered) {
                Log.i(TrackerConfig.LOG_TAG, "GPS unavailable; completing on fresh NET fix.");
                finalizeFix();
            }
        }

        public void onStatusChanged(String provider, int status, Bundle extras) {
        }

        public void onProviderEnabled(String provider) {
        }

        public void onProviderDisabled(String provider) {
        }
    };

    public void onCreate() {
        super.onCreate();
        mLocationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        mHandler = new Handler(Looper.getMainLooper());
    }

    public int onStartCommand(Intent intent, int flags, int startId) {
        WakeLockManager.acquireForFix(this);

        if (intent == null) {
            if (!mFixInProgress) {
                cleanupAndStop();
            }
            return START_NOT_STICKY;
        }

        boolean sendSms = intent.getBooleanExtra(EXTRA_SEND_SMS, false);
        String recipient = intent.getStringExtra(EXTRA_RECIPIENT);
        String reason = intent.getStringExtra(EXTRA_TRIGGER_REASON);
        if (reason == null || reason.length() == 0) {
            reason = "TRIGGER";
        }

        if (mFixInProgress) {
            // Coalesce concurrent requests cleanly without dropping replies to other numbers.
            if (sendSms) {
                addRecipientIfValid(recipient);
                mActiveReason = reason;
            }
            Log.d(TrackerConfig.LOG_TAG,
                    "Fix already in progress; coalesced trigger (" + reason + ").");
            return START_NOT_STICKY;
        }

        startFixSession(sendSms, recipient, reason);
        return START_NOT_STICKY;
    }

    private void addRecipientIfValid(String rawRecipient) {
        String sanitized = PhoneNumberUtils.sanitizeForSms(rawRecipient);
        if (!PhoneNumberUtils.isValidMasterNumber(sanitized)) {
            return;
        }
        if (!PhoneNumberUtils.containsEquivalentNumber(mPendingRecipients, sanitized)) {
            mPendingRecipients.add(sanitized);
        }
    }

    private void startFixSession(boolean sendSms, String recipient, String reason) {
        mFixInProgress = true;
        mPendingRecipients.clear();
        if (sendSms) {
            addRecipientIfValid(recipient);
        }
        mActiveReason = reason;
        mBestGpsFix = null;
        mBestNetFix = null;
        mGpsRegistered = false;
        mNetRegistered = false;

        TrackerConfig.setLastStatusMessage(this, "Acquiring GPS (" + reason + ")...");

        if (mLocationManager == null) {
            Log.e(TrackerConfig.LOG_TAG, "LocationManager unavailable.");
            finalizeFix();
            return;
        }

        List providers = null;
        try {
            providers = mLocationManager.getAllProviders();
        } catch (Exception e) {
            Log.w(TrackerConfig.LOG_TAG, "getAllProviders() failed: " + e.getMessage());
        }

        if (providers != null && providers.contains(LocationManager.GPS_PROVIDER)) {
            try {
                if (mLocationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                    mLocationManager.requestLocationUpdates(
                            LocationManager.GPS_PROVIDER, 1000L, 0.0f, mGpsListener);
                    mGpsRegistered = true;
                }
            } catch (Exception e) {
                Log.w(TrackerConfig.LOG_TAG, "Unable to register GPS listener: " + e.getMessage());
            }
        }

        if (providers != null && providers.contains(LocationManager.NETWORK_PROVIDER)) {
            try {
                if (mLocationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                    mLocationManager.requestLocationUpdates(
                            LocationManager.NETWORK_PROVIDER, 1000L, 0.0f, mNetListener);
                    mNetRegistered = true;
                }
            } catch (Exception e) {
                Log.w(TrackerConfig.LOG_TAG, "Unable to register NET listener: " + e.getMessage());
            }
        }

        if (!mGpsRegistered && !mNetRegistered) {
            Log.w(TrackerConfig.LOG_TAG, "Both GPS and Network providers are disabled; using cache.");
            finalizeFix();
            return;
        }

        int timeoutSec = TrackerConfig.getGpsTimeoutSeconds(this);
        Log.i(TrackerConfig.LOG_TAG,
                "Listening for location (" + reason + "), gps=" + mGpsRegistered
                        + ", net=" + mNetRegistered + ", timeout=" + timeoutSec + "s");
        mHandler.postDelayed(mTimeoutRunnable, timeoutSec * 1000L);
    }

    private void finalizeFix() {
        if (!mFixInProgress) {
            return;
        }
        mFixInProgress = false;

        unregisterListeners();

        Location chosen = null;
        String sourceTag = null;

        if (mBestGpsFix != null) {
            chosen = mBestGpsFix;
            sourceTag = SmsFormatter.SOURCE_GPS;
        } else if (mBestNetFix != null) {
            chosen = mBestNetFix;
            sourceTag = SmsFormatter.SOURCE_NET;
        } else {
            chosen = getBestLastKnownLocation(mLocationManager);
            if (chosen != null) {
                sourceTag = SmsFormatter.SOURCE_CACHED;
            }
        }

        BatteryUtils.BatteryState battery = BatteryUtils.readCurrentState(this);
        String smsText;
        long nowMs = System.currentTimeMillis();

        if (chosen != null) {
            smsText = SmsFormatter.formatLocationSms(
                    chosen.getLatitude(),
                    chosen.getLongitude(),
                    battery.percent,
                    battery.isCharging,
                    chosen.getSpeed(),
                    chosen.hasSpeed(),
                    chosen.getAccuracy(),
                    chosen.hasAccuracy(),
                    sourceTag);

            float acc = chosen.hasAccuracy() ? chosen.getAccuracy() : -1.0f;
            TrackerConfig.saveLastFix(
                    this,
                    chosen.getLatitude(),
                    chosen.getLongitude(),
                    nowMs,
                    sourceTag,
                    acc,
                    smsText);
        } else {
            smsText = SmsFormatter.formatNoFixSms(battery.percent, battery.isCharging);
        }

        if (!mPendingRecipients.isEmpty()) {
            int sentCount = 0;
            int total = mPendingRecipients.size();
            for (int i = 0; i < total; i++) {
                if (SmsSender.sendSms(mPendingRecipients.get(i), smsText)) {
                    sentCount++;
                }
            }
            String tag = sourceTag != null ? sourceTag : "NOFIX";
            if (sentCount > 0) {
                TrackerConfig.setLastStatusMessage(
                        this, "Sent [" + tag + "] (" + mActiveReason + ")");
            } else {
                TrackerConfig.setLastStatusMessage(
                        this, "SMS failed [" + tag + "] (" + mActiveReason + ")");
            }
        } else {
            if (chosen != null) {
                TrackerConfig.setLastStatusMessage(
                        this, "Local test OK [" + sourceTag + "] (no SMS sent)");
            } else {
                TrackerConfig.setLastStatusMessage(
                        this, "Local test: No GPS/NET/cached fix available");
            }
        }

        mPendingRecipients.clear();
        cleanupAndStop();
    }

    private void unregisterListeners() {
        if (mHandler != null) {
            mHandler.removeCallbacks(mTimeoutRunnable);
        }
        if (mLocationManager != null) {
            if (mGpsRegistered) {
                try {
                    mLocationManager.removeUpdates(mGpsListener);
                } catch (Exception e) {
                    Log.w(TrackerConfig.LOG_TAG, "Error removing GPS listener: " + e.getMessage());
                }
                mGpsRegistered = false;
            }
            if (mNetRegistered) {
                try {
                    mLocationManager.removeUpdates(mNetListener);
                } catch (Exception e) {
                    Log.w(TrackerConfig.LOG_TAG, "Error removing NET listener: " + e.getMessage());
                }
                mNetRegistered = false;
            }
        }
    }

    private void cleanupAndStop() {
        unregisterListeners();
        WakeLockManager.release();
        stopSelf();
    }

    public void onDestroy() {
        unregisterListeners();
        WakeLockManager.release();
        super.onDestroy();
    }

    public IBinder onBind(Intent intent) {
        return null;
    }

    private static boolean isBetterLocation(Location candidate, Location currentBest) {
        if (currentBest == null) {
            return true;
        }
        if (candidate.hasAccuracy() && !currentBest.hasAccuracy()) {
            return true;
        }
        if (candidate.hasAccuracy() && currentBest.hasAccuracy()) {
            return candidate.getAccuracy() <= currentBest.getAccuracy();
        }
        return true;
    }

    public static Location getBestLastKnownLocation(LocationManager lm) {
        if (lm == null) {
            return null;
        }
        Location gps = null;
        Location net = null;
        try {
            gps = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        } catch (Exception e) {
            // Provider missing or disabled
        }
        try {
            net = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER);
        } catch (Exception e) {
            // Provider missing or disabled
        }

        if (gps != null && net != null) {
            return gps.getTime() >= net.getTime() ? gps : net;
        }
        return gps != null ? gps : net;
    }
}

package org.gingerbread.cartracker;

import android.content.Context;
import android.os.PowerManager;
import android.util.Log;

/**
 * Manages a single non-reference-counted PARTIAL_WAKE_LOCK with a mandatory hard timeout
 * safety release so the device CPU wakes reliably across BroadcastReceiver -> Service handoff
 * and can never stay permanently awake if an error occurs.
 */
public final class WakeLockManager {

    private static final String WAKE_LOCK_TAG = "GingerbreadCarTracker:GpsWakeLock";
    private static final long SAFETY_BUFFER_MS = 20000L;

    private static final Object LOCK = new Object();
    private static PowerManager.WakeLock sWakeLock;

    private WakeLockManager() {
    }

    /**
     * Acquires (or refreshes) the partial wake lock with a hard kernel safety timeout
     * derived from the configured GPS fix timeout plus a safety buffer.
     */
    public static void acquireForFix(Context context) {
        int timeoutSec = TrackerConfig.getGpsTimeoutSeconds(context);
        long hardTimeoutMs = (timeoutSec * 1000L) + SAFETY_BUFFER_MS;
        acquire(context, hardTimeoutMs);
    }

    public static void acquire(Context context, long hardTimeoutMs) {
        if (hardTimeoutMs < 5000L) {
            hardTimeoutMs = 5000L;
        }
        synchronized (LOCK) {
            try {
                if (sWakeLock == null) {
                    PowerManager pm = (PowerManager) context.getApplicationContext()
                            .getSystemService(Context.POWER_SERVICE);
                    if (pm == null) {
                        return;
                    }
                    sWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG);
                    sWakeLock.setReferenceCounted(false);
                }
                sWakeLock.acquire(hardTimeoutMs);
                Log.d(TrackerConfig.LOG_TAG, "WakeLock acquired (timeout " + hardTimeoutMs + " ms).");
            } catch (Exception e) {
                Log.e(TrackerConfig.LOG_TAG, "Failed to acquire WakeLock: " + e.getMessage(), e);
            }
        }
    }

    public static void release() {
        synchronized (LOCK) {
            if (sWakeLock != null) {
                try {
                    if (sWakeLock.isHeld()) {
                        sWakeLock.release();
                        Log.d(TrackerConfig.LOG_TAG, "WakeLock released.");
                    }
                } catch (Exception e) {
                    Log.e(TrackerConfig.LOG_TAG, "Failed to release WakeLock: " + e.getMessage(), e);
                }
            }
        }
    }
}

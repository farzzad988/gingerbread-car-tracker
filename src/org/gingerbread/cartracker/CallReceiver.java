package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;

/**
 * Listens for android.intent.action.PHONE_STATE RINGING events from the Authorized Master Number.
 * Triggers a single location SMS reply with a 60-second cooldown to prevent duplicate bursts.
 * Never answers or modifies the call state.
 */
public class CallReceiver extends BroadcastReceiver {

    private static long sLastTriggerElapsedMs = 0L;

    public void onReceive(Context context, Intent intent) {
        if (intent == null
                || !TelephonyManager.ACTION_PHONE_STATE_CHANGED.equals(intent.getAction())) {
            return;
        }
        if (!TrackerConfig.isTrackerEnabled(context)
                || !TrackerConfig.isMissedCallEnabled(context)) {
            return;
        }

        String state = intent.getStringExtra(TelephonyManager.EXTRA_STATE);
        if (!TelephonyManager.EXTRA_STATE_RINGING.equals(state)) {
            return;
        }

        String incomingNumber = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER);
        String masterNumber = TrackerConfig.getMasterNumber(context);
        if (!PhoneNumberUtils.isAuthorizedMatch(masterNumber, incomingNumber)) {
            return;
        }

        long nowElapsed = SystemClock.elapsedRealtime();
        long nowWall = System.currentTimeMillis();
        long savedWall = TrackerConfig.getLastCallTriggerTimeMs(context);

        if (CooldownGuard.isWithinCooldown(nowElapsed, sLastTriggerElapsedMs,
                CooldownGuard.CALL_COOLDOWN_MS)
                || CooldownGuard.isWithinCooldown(nowWall, savedWall,
                CooldownGuard.CALL_COOLDOWN_MS)) {
            Log.d(TrackerConfig.LOG_TAG, "Authorized ring ignored (within 60s cooldown).");
            return;
        }

        sLastTriggerElapsedMs = nowElapsed;
        TrackerConfig.setLastCallTriggerTimeMs(context, nowWall);

        Log.i(TrackerConfig.LOG_TAG, "Authorized incoming ring detected; triggering single GPS fix.");
        LocationFixService.requestFix(context, true, "CALL");
    }
}

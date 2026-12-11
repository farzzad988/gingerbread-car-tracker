package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.telephony.TelephonyManager;
import android.util.Log;

import java.util.List;

/**
 * Listens for android.intent.action.PHONE_STATE RINGING events from any Authorized Number.
 * Triggers a single location SMS reply directly to the calling authorized number with a
 * 60-second cooldown to prevent duplicate bursts. Never answers or modifies the call state.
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
        List<String> authorizedNumbers = TrackerConfig.getAuthorizedNumbers(context);
        String matchedSaved = PhoneNumberUtils.findMatchingAuthorizedNumber(
                authorizedNumbers, incomingNumber);
        if (matchedSaved == null) {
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

        String replyDestination = PhoneNumberUtils.resolveReplyDestination(
                incomingNumber, matchedSaved);
        Log.i(TrackerConfig.LOG_TAG, "Authorized incoming ring detected; triggering single GPS fix.");
        LocationFixService.requestFix(context, true, replyDestination, "CALL");
    }
}

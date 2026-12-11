package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.telephony.SmsMessage;
import android.util.Log;

import java.util.List;

/**
 * High-priority (2147483647) SMS BroadcastReceiver optimized for Android 2.3.
 * Authorizes any sender matching the last 10 digits of any saved authorized number.
 * Recognized commands call abortBroadcast() so they never enter the stock Messaging inbox:
 * - g1           : one-shot GPS fix to sender (does NOT start or stop periodic tracking)
 * - g2..g1440    : immediate GPS fix to sender AND schedule periodic tracking every N min to sender
 * - g0           : stop periodic tracking and reply "Auto tracking stopped" to sender (no GPS fix)
 */
public class SmsReceiver extends BroadcastReceiver {

    private static final String ACTION_SMS_RECEIVED =
            "android.provider.Telephony.SMS_RECEIVED";

    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_SMS_RECEIVED.equals(intent.getAction())) {
            return;
        }
        if (!TrackerConfig.isTrackerEnabled(context)) {
            return;
        }

        List<String> authorizedNumbers = TrackerConfig.getAuthorizedNumbers(context);
        if (authorizedNumbers.isEmpty()) {
            return;
        }

        Bundle extras = intent.getExtras();
        if (extras == null) {
            return;
        }

        Object[] pdus = (Object[]) extras.get("pdus");
        if (pdus == null || pdus.length == 0) {
            return;
        }

        String sender = null;
        StringBuilder bodyBuilder = new StringBuilder();
        for (int i = 0; i < pdus.length; i++) {
            if (!(pdus[i] instanceof byte[])) {
                continue;
            }
            // Use the API 4 single-argument createFromPdu(byte[]) method for Gingerbread.
            SmsMessage sms = SmsMessage.createFromPdu((byte[]) pdus[i]);
            if (sms == null) {
                continue;
            }
            if (sender == null) {
                sender = sms.getOriginatingAddress();
            }
            String part = sms.getMessageBody();
            if (part != null) {
                bodyBuilder.append(part);
            }
        }

        if (sender == null) {
            return;
        }

        String matchedSaved = PhoneNumberUtils.findMatchingAuthorizedNumber(authorizedNumbers, sender);
        if (matchedSaved == null) {
            // Unauthorized sender: ignore completely and let normal SMS delivery continue.
            return;
        }

        String fullBody = bodyBuilder.toString();
        CommandParser.ParsedCommand command = CommandParser.parse(fullBody);
        if (!command.isRecognized()) {
            // Non-command SMS from authorized user: allow normal inbox delivery.
            return;
        }

        // Valid authorized command: abort broadcast to prevent Messaging inbox storage bloat.
        try {
            abortBroadcast();
        } catch (Exception e) {
            Log.w(TrackerConfig.LOG_TAG, "abortBroadcast() failed: " + e.getMessage());
        }

        String replyDestination = PhoneNumberUtils.resolveReplyDestination(sender, matchedSaved);

        if (command.type == CommandParser.TYPE_SINGLE_FIX) {
            Log.i(TrackerConfig.LOG_TAG,
                    "Authorized SMS command: g1 (one-shot fix; periodic schedule unchanged)");
            LocationFixService.requestFix(context, true, replyDestination, "SMS g1");
        } else if (command.type == CommandParser.TYPE_PERIODIC) {
            int minutes = command.intervalMinutes;
            Log.i(TrackerConfig.LOG_TAG,
                    "Authorized SMS command: g" + minutes + " (immediate fix + periodic)");
            AlarmScheduler.schedulePeriodic(context, minutes, replyDestination);
            TrackerMonitorService.syncState(context);
            LocationFixService.requestFix(context, true, replyDestination, "SMS g" + minutes);
        } else if (command.type == CommandParser.TYPE_STOP) {
            Log.i(TrackerConfig.LOG_TAG, "Authorized SMS command: g0 (stop auto tracking)");
            AlarmScheduler.cancelPeriodic(context);
            TrackerMonitorService.syncState(context);
            TrackerConfig.setLastStatusMessage(context, "Auto tracking stopped via SMS (g0)");
            SmsSender.sendSms(replyDestination, SmsFormatter.formatStopConfirmation());
        }
    }
}

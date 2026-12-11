package org.gingerbread.cartracker;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.telephony.SmsMessage;
import android.util.Log;

/**
 * High-priority (2147483647) SMS BroadcastReceiver optimized for Android 2.3.
 * Validates the sender against the configured Authorized Master Phone Number (last 10 digits).
 * When a recognized command (g0, g1..g1440, stop, off) arrives from the authorized number,
 * calls abortBroadcast() so the SMS never enters the stock Messaging inbox.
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

        String masterNumber = TrackerConfig.getMasterNumber(context);
        if (!PhoneNumberUtils.isValidMasterNumber(masterNumber)) {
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

        if (sender == null || !PhoneNumberUtils.isAuthorizedMatch(masterNumber, sender)) {
            // Unauthorized sender: ignore completely and let normal SMS delivery continue.
            return;
        }

        String fullBody = bodyBuilder.toString();
        CommandParser.ParsedCommand command = CommandParser.parse(fullBody);
        if (!command.isRecognized()) {
            // Non-command SMS from owner: allow normal inbox delivery.
            return;
        }

        // Valid authorized command: abort broadcast to prevent Messaging inbox storage bloat.
        try {
            abortBroadcast();
        } catch (Exception e) {
            Log.w(TrackerConfig.LOG_TAG, "abortBroadcast() failed: " + e.getMessage());
        }

        if (command.type == CommandParser.TYPE_SINGLE_FIX) {
            Log.i(TrackerConfig.LOG_TAG, "Authorized SMS command: g0 (single fix + stop periodic)");
            AlarmScheduler.cancelPeriodic(context);
            TrackerMonitorService.syncState(context);
            LocationFixService.requestFix(context, true, "SMS g0");
        } else if (command.type == CommandParser.TYPE_PERIODIC) {
            int minutes = command.intervalMinutes;
            Log.i(TrackerConfig.LOG_TAG,
                    "Authorized SMS command: g" + minutes + " (immediate fix + periodic)");
            AlarmScheduler.schedulePeriodic(context, minutes);
            TrackerMonitorService.syncState(context);
            LocationFixService.requestFix(context, true, "SMS g" + minutes);
        } else if (command.type == CommandParser.TYPE_STOP) {
            Log.i(TrackerConfig.LOG_TAG, "Authorized SMS command: stop/off");
            AlarmScheduler.cancelPeriodic(context);
            TrackerMonitorService.syncState(context);
            TrackerConfig.setLastStatusMessage(context, "Tracking stopped via SMS");
            SmsSender.sendSms(masterNumber, SmsFormatter.formatStopConfirmation());
        }
    }
}

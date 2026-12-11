package org.gingerbread.cartracker;

import android.telephony.SmsManager;
import android.util.Log;

/**
 * Sends compact single-segment ASCII SMS replies via android.telephony.SmsManager.
 * On Android 2.3, sendTextMessage() transmits directly through the telephony stack
 * without cluttering the stock Messaging app's Sent folder.
 */
public final class SmsSender {

    private SmsSender() {
    }

    public static boolean sendSms(String rawDestination, String message) {
        String destination = PhoneNumberUtils.sanitizeForSms(rawDestination);
        if (destination.length() == 0 || message == null || message.length() == 0) {
            Log.w(TrackerConfig.LOG_TAG, "Cannot send SMS: empty destination or message.");
            return false;
        }
        if (message.length() > SmsFormatter.MAX_SINGLE_SMS_LENGTH) {
            message = message.substring(0, SmsFormatter.MAX_SINGLE_SMS_LENGTH);
        }
        try {
            SmsManager smsManager = SmsManager.getDefault();
            smsManager.sendTextMessage(destination, null, message, null, null);
            Log.i(TrackerConfig.LOG_TAG, "SMS sent (" + message.length() + " chars).");
            return true;
        } catch (Exception e) {
            Log.e(TrackerConfig.LOG_TAG, "Failed to send SMS: " + e.getMessage(), e);
            return false;
        }
    }
}

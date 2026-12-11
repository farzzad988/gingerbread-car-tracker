package org.gingerbread.cartracker;

import java.util.Locale;

/**
 * Formats outgoing SMS replies as pure 7-bit ASCII strings strictly under 160 characters
 * (single GSM SMS segment) using Neshan's official deep-link format:
 *
 * https://nshn.ir/?lat=<lat_6dec>&lng=<lng_6dec> Bat:<pct>%(<Chg|Dis>) Spd:<kmh> Acc:<acc>m [<GPS|NET|CACHED>]
 */
public final class SmsFormatter {

    public static final String SOURCE_GPS = "GPS";
    public static final String SOURCE_NET = "NET";
    public static final String SOURCE_CACHED = "CACHED";

    public static final int MAX_SINGLE_SMS_LENGTH = 160;

    private SmsFormatter() {
    }

    public static String formatLocationSms(
            double latitude,
            double longitude,
            int batteryPct,
            boolean isCharging,
            float speedMetersPerSec,
            boolean hasSpeed,
            float accuracyMeters,
            boolean hasAccuracy,
            String sourceTag) {

        String latStr = formatCoord(latitude);
        String lngStr = formatCoord(longitude);
        String batStr = formatBatteryPercent(batteryPct);
        String chgStr = isCharging ? "Chg" : "Dis";
        int speedKmh = 0;
        if (hasSpeed && !Float.isNaN(speedMetersPerSec) && !Float.isInfinite(speedMetersPerSec)
                && speedMetersPerSec >= 0.0f) {
            speedKmh = Math.round(speedMetersPerSec * 3.6f);
        }
        String accStr = "?";
        if (hasAccuracy && !Float.isNaN(accuracyMeters) && !Float.isInfinite(accuracyMeters)
                && accuracyMeters >= 0.0f) {
            accStr = String.valueOf(Math.round(accuracyMeters));
        }

        String safeSource = sanitizeSource(sourceTag);

        String message = "https://nshn.ir/?lat=" + latStr
                + "&lng=" + lngStr
                + " Bat:" + batStr + "%(" + chgStr + ")"
                + " Spd:" + speedKmh
                + " Acc:" + accStr + "m"
                + " [" + safeSource + "]";

        return enforceSingleAsciiSms(message);
    }

    public static String formatNoFixSms(int batteryPct, boolean isCharging) {
        String batStr = formatBatteryPercent(batteryPct);
        String chgStr = isCharging ? "Chg" : "Dis";
        String message = "No location fix Bat:" + batStr + "%(" + chgStr + ") [NOFIX]";
        return enforceSingleAsciiSms(message);
    }

    public static String formatStopConfirmation() {
        return "Auto tracking stopped";
    }

    public static String formatLowBatteryAlert(
            int batteryPct,
            boolean isCharging,
            boolean hasCachedLocation,
            double cachedLat,
            double cachedLng) {
        String batStr = formatBatteryPercent(batteryPct);
        String chgStr = isCharging ? "Chg" : "Dis";
        String message;
        if (hasCachedLocation && isValidCoord(cachedLat, cachedLng)) {
            message = "LOW BATTERY Bat:" + batStr + "%(" + chgStr + ") "
                    + "https://nshn.ir/?lat=" + formatCoord(cachedLat)
                    + "&lng=" + formatCoord(cachedLng)
                    + " [CACHED]";
        } else {
            message = "LOW BATTERY Bat:" + batStr + "%(" + chgStr + ") Tracker needs power";
        }
        return enforceSingleAsciiSms(message);
    }

    public static boolean isPurePrintableAscii(String text) {
        if (text == null) {
            return false;
        }
        int len = text.length();
        for (int i = 0; i < len; i++) {
            char c = text.charAt(i);
            if (c < 0x20 || c > 0x7E) {
                return false;
            }
        }
        return true;
    }

    private static String formatCoord(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return "0.000000";
        }
        return String.format(Locale.US, "%.6f", Double.valueOf(value));
    }

    private static boolean isValidCoord(double lat, double lng) {
        return !Double.isNaN(lat) && !Double.isInfinite(lat)
                && !Double.isNaN(lng) && !Double.isInfinite(lng)
                && lat >= -90.0 && lat <= 90.0
                && lng >= -180.0 && lng <= 180.0;
    }

    private static String formatBatteryPercent(int batteryPct) {
        if (batteryPct < 0 || batteryPct > 100) {
            return "?";
        }
        return String.valueOf(batteryPct);
    }

    private static String sanitizeSource(String sourceTag) {
        if (SOURCE_GPS.equals(sourceTag)) {
            return SOURCE_GPS;
        }
        if (SOURCE_NET.equals(sourceTag)) {
            return SOURCE_NET;
        }
        if (SOURCE_CACHED.equals(sourceTag)) {
            return SOURCE_CACHED;
        }
        return SOURCE_CACHED;
    }

    private static String enforceSingleAsciiSms(String input) {
        StringBuilder sb = new StringBuilder(Math.min(input.length(), MAX_SINGLE_SMS_LENGTH));
        int len = input.length();
        for (int i = 0; i < len && sb.length() < MAX_SINGLE_SMS_LENGTH; i++) {
            char c = input.charAt(i);
            if (c >= 0x20 && c <= 0x7E) {
                sb.append(c);
            } else {
                sb.append('?');
            }
        }
        return sb.toString();
    }
}

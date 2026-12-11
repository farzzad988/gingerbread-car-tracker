package org.gingerbread.cartracker;

/**
 * Pure-Java phone number normalization and authorization matching utility.
 * Compares the trailing 10 digits so international (+98912...) and local (0912...)
 * representations of the same subscriber number match reliably.
 */
public final class PhoneNumberUtils {

    /** Number of trailing digits compared for standard mobile numbers. */
    public static final int COMPARE_DIGITS = 10;

    /** Minimum digit length required for a valid authorized number (fail-closed). */
    public static final int MIN_VALID_DIGITS = 7;

    private PhoneNumberUtils() {
    }

    /**
     * Extracts all decimal digits from a phone number string.
     * Also normalizes Persian (U+06F0..U+06F9) and Arabic-Indic (U+0660..U+0669)
     * digits to ASCII '0'..'9' in case a localized keyboard was used.
     */
    public static String extractDigits(String rawNumber) {
        if (rawNumber == null || rawNumber.length() == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(rawNumber.length());
        int len = rawNumber.length();
        for (int i = 0; i < len; i++) {
            char c = rawNumber.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(c);
            } else if (c >= '\u06F0' && c <= '\u06F9') {
                sb.append((char) ('0' + (c - '\u06F0')));
            } else if (c >= '\u0660' && c <= '\u0669') {
                sb.append((char) ('0' + (c - '\u0660')));
            }
        }
        return sb.toString();
    }

    /**
     * Normalizes a phone number by keeping at most the trailing 10 decimal digits.
     */
    public static String normalizeLast10(String rawNumber) {
        String digits = extractDigits(rawNumber);
        if (digits.length() > COMPARE_DIGITS) {
            return digits.substring(digits.length() - COMPARE_DIGITS);
        }
        return digits;
    }

    /**
     * Returns true if the configured master number has enough digits to be trusted.
     */
    public static boolean isValidMasterNumber(String rawNumber) {
        return extractDigits(rawNumber).length() >= MIN_VALID_DIGITS;
    }

    /**
     * Checks whether an incoming sender or caller matches the authorized master number.
     * Fails closed if either number is empty or shorter than MIN_VALID_DIGITS.
     */
    public static boolean isAuthorizedMatch(String authorizedMaster, String incomingNumber) {
        String masterDigits = extractDigits(authorizedMaster);
        String incomingDigits = extractDigits(incomingNumber);

        if (masterDigits.length() < MIN_VALID_DIGITS || incomingDigits.length() < MIN_VALID_DIGITS) {
            return false;
        }

        if (masterDigits.length() >= COMPARE_DIGITS && incomingDigits.length() >= COMPARE_DIGITS) {
            String masterTail = masterDigits.substring(masterDigits.length() - COMPARE_DIGITS);
            String incomingTail = incomingDigits.substring(incomingDigits.length() - COMPARE_DIGITS);
            return masterTail.equals(incomingTail);
        }

        // For short local numbers (7-9 digits), require exact full digit equality.
        return masterDigits.equals(incomingDigits);
    }

    /**
     * Sanitizes a stored phone number for SmsManager while preserving a leading '+' if present.
     */
    public static String sanitizeForSms(String rawNumber) {
        if (rawNumber == null) {
            return "";
        }
        String trimmed = rawNumber.trim();
        if (trimmed.length() == 0) {
            return "";
        }
        String digits = extractDigits(trimmed);
        if (digits.length() == 0) {
            return "";
        }
        if (trimmed.charAt(0) == '+') {
            return "+" + digits;
        }
        return digits;
    }
}

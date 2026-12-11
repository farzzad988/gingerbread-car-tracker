package org.gingerbread.cartracker;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure-Java phone number normalization, multi-number authorization matching,
 * and newline-delimited SharedPreferences serialization/migration helpers.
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
     * Returns true if the phone number has enough digits to be trusted as an authorized number.
     */
    public static boolean isValidMasterNumber(String rawNumber) {
        return extractDigits(rawNumber).length() >= MIN_VALID_DIGITS;
    }

    /**
     * Checks whether an incoming sender or caller matches a single authorized number.
     * Fails closed if either number is empty or shorter than MIN_VALID_DIGITS.
     */
    public static boolean isAuthorizedMatch(String authorizedNumber, String incomingNumber) {
        String authDigits = extractDigits(authorizedNumber);
        String incomingDigits = extractDigits(incomingNumber);

        if (authDigits.length() < MIN_VALID_DIGITS || incomingDigits.length() < MIN_VALID_DIGITS) {
            return false;
        }

        if (authDigits.length() >= COMPARE_DIGITS && incomingDigits.length() >= COMPARE_DIGITS) {
            String authTail = authDigits.substring(authDigits.length() - COMPARE_DIGITS);
            String incomingTail = incomingDigits.substring(incomingDigits.length() - COMPARE_DIGITS);
            return authTail.equals(incomingTail);
        }

        // For short local numbers (7-9 digits), require exact full digit equality.
        return authDigits.equals(incomingDigits);
    }

    /**
     * Returns true if incomingNumber matches ANY entry in authorizedNumbers (last-10-digits rule).
     * Fails closed if the list is null/empty or incomingNumber is invalid.
     */
    public static boolean isAuthorizedAny(List<String> authorizedNumbers, String incomingNumber) {
        return findMatchingAuthorizedNumber(authorizedNumbers, incomingNumber) != null;
    }

    /**
     * Returns the first saved authorized number matching incomingNumber, or null if unauthorized.
     */
    public static String findMatchingAuthorizedNumber(
            List<String> authorizedNumbers, String incomingNumber) {
        if (authorizedNumbers == null || authorizedNumbers.isEmpty()) {
            return null;
        }
        int count = authorizedNumbers.size();
        for (int i = 0; i < count; i++) {
            String candidate = authorizedNumbers.get(i);
            if (isAuthorizedMatch(candidate, incomingNumber)) {
                return candidate;
            }
        }
        return null;
    }

    /**
     * Checks whether an equivalent number (same last 10 digits) already exists in the list.
     */
    public static boolean containsEquivalentNumber(List<String> numbers, String candidate) {
        return findMatchingAuthorizedNumber(numbers, candidate) != null;
    }

    /**
     * Sanitizes a phone number for SmsManager while preserving a leading '+' if present.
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

    /**
     * Resolves the reply destination for an incoming authorized SMS or call:
     * prefers the sanitized requesting/calling number, falling back to the matched saved entry.
     */
    public static String resolveReplyDestination(String incomingNumber, String matchedSavedNumber) {
        String sanitizedIncoming = sanitizeForSms(incomingNumber);
        if (isValidMasterNumber(sanitizedIncoming)) {
            return sanitizedIncoming;
        }
        return sanitizeForSms(matchedSavedNumber);
    }

    /**
     * Serializes a list of authorized numbers into a newline-delimited string safe for
     * Android 2.3 SharedPreferences (API 9-10 lacks putStringSet).
     */
    public static String serializeNumberList(List<String> numbers) {
        if (numbers == null || numbers.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        int count = numbers.size();
        for (int i = 0; i < count; i++) {
            String sanitized = sanitizeForSms(numbers.get(i));
            if (!isValidMasterNumber(sanitized)) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(sanitized);
        }
        return sb.toString();
    }

    /**
     * Deserializes a newline-delimited authorized number string into a deduplicated list.
     */
    public static List<String> deserializeNumberList(String serialized) {
        List<String> result = new ArrayList<String>();
        if (serialized == null || serialized.length() == 0) {
            return result;
        }
        int start = 0;
        int len = serialized.length();
        while (start <= len) {
            int nl = serialized.indexOf('\n', start);
            String token = (nl < 0) ? serialized.substring(start) : serialized.substring(start, nl);
            String sanitized = sanitizeForSms(token);
            if (isValidMasterNumber(sanitized) && !containsEquivalentNumber(result, sanitized)) {
                result.add(sanitized);
            }
            if (nl < 0) {
                break;
            }
            start = nl + 1;
        }
        return result;
    }

    /**
     * Loads the authorized numbers list, automatically migrating a legacy v1.0.0 single
     * master number when the new multi-number preference key does not yet exist.
     */
    public static List<String> migrateOrDeserializeNumbers(
            boolean hasListKey, String serializedList, String legacyMasterNumber) {
        if (hasListKey) {
            return deserializeNumberList(serializedList);
        }
        List<String> migrated = new ArrayList<String>();
        String sanitizedLegacy = sanitizeForSms(legacyMasterNumber);
        if (isValidMasterNumber(sanitizedLegacy)) {
            migrated.add(sanitizedLegacy);
        }
        return migrated;
    }
}

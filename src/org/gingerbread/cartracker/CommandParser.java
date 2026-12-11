package org.gingerbread.cartracker;

import java.util.Locale;

/**
 * Parses authorized incoming SMS commands (case-insensitive, trimmed):
 * - g0            : stop/disable automatic periodic tracking and confirm without starting GPS
 * - g1            : one-shot GPS location fix only (does not start or cancel periodic tracking)
 * - g<N> (2..1440): immediate GPS location fix AND schedule periodic tracking every N minutes
 */
public final class CommandParser {

    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_SINGLE_FIX = 1;
    public static final int TYPE_PERIODIC = 2;
    public static final int TYPE_STOP = 3;

    public static final int MIN_INTERVAL_MINUTES = 2;
    public static final int MAX_INTERVAL_MINUTES = 1440;

    private CommandParser() {
    }

    public static final class ParsedCommand {
        public final int type;
        public final int intervalMinutes;

        public ParsedCommand(int type, int intervalMinutes) {
            this.type = type;
            this.intervalMinutes = intervalMinutes;
        }

        public boolean isRecognized() {
            return type != TYPE_UNKNOWN;
        }
    }

    private static final ParsedCommand UNKNOWN = new ParsedCommand(TYPE_UNKNOWN, 0);
    private static final ParsedCommand SINGLE_FIX = new ParsedCommand(TYPE_SINGLE_FIX, 0);
    private static final ParsedCommand STOP = new ParsedCommand(TYPE_STOP, 0);

    public static ParsedCommand parse(String rawMessage) {
        if (rawMessage == null) {
            return UNKNOWN;
        }
        String normalized = rawMessage.trim().toLowerCase(Locale.US);
        int len = normalized.length();
        if (len < 2 || len > 5 || normalized.charAt(0) != 'g') {
            return UNKNOWN;
        }

        for (int i = 1; i < len; i++) {
            char c = normalized.charAt(i);
            if (c < '0' || c > '9') {
                return UNKNOWN;
            }
        }

        if ("g0".equals(normalized)) {
            return STOP;
        }
        if ("g1".equals(normalized)) {
            return SINGLE_FIX;
        }

        // Reject ambiguous multi-digit leading-zero inputs like g00, g01, g05.
        if (normalized.charAt(1) == '0') {
            return UNKNOWN;
        }

        int minutes;
        try {
            minutes = Integer.parseInt(normalized.substring(1));
        } catch (NumberFormatException e) {
            return UNKNOWN;
        }

        if (minutes >= MIN_INTERVAL_MINUTES && minutes <= MAX_INTERVAL_MINUTES) {
            return new ParsedCommand(TYPE_PERIODIC, minutes);
        }

        return UNKNOWN;
    }
}

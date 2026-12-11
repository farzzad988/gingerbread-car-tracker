package org.gingerbread.cartracker;

import java.util.Locale;

/**
 * Parses authorized incoming SMS commands:
 * - g0            : stop periodic timer and send one fresh GPS fix
 * - g<N> (1..1440): send one fresh GPS fix immediately and schedule periodic tracking every N min
 * - stop / off    : stop periodic tracking and send short confirmation
 */
public final class CommandParser {

    public static final int TYPE_UNKNOWN = 0;
    public static final int TYPE_SINGLE_FIX = 1;
    public static final int TYPE_PERIODIC = 2;
    public static final int TYPE_STOP = 3;

    public static final int MIN_INTERVAL_MINUTES = 1;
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
        if (len == 0) {
            return UNKNOWN;
        }

        if ("stop".equals(normalized) || "off".equals(normalized)) {
            return STOP;
        }

        if (normalized.charAt(0) == 'g' && len >= 2 && len <= 5) {
            for (int i = 1; i < len; i++) {
                char c = normalized.charAt(i);
                if (c < '0' || c > '9') {
                    return UNKNOWN;
                }
            }
            if ("g0".equals(normalized)) {
                return SINGLE_FIX;
            }
            // Reject ambiguous multi-zero forms like "g00" while parsing g1..g1440 cleanly.
            int minutes;
            try {
                minutes = Integer.parseInt(normalized.substring(1));
            } catch (NumberFormatException e) {
                return UNKNOWN;
            }
            if (minutes >= MIN_INTERVAL_MINUTES && minutes <= MAX_INTERVAL_MINUTES) {
                return new ParsedCommand(TYPE_PERIODIC, minutes);
            }
        }

        return UNKNOWN;
    }
}

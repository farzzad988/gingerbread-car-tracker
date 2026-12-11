package org.gingerbread.cartracker;

/**
 * Pure-Java cooldown check for missed-call / incoming ring deduplication.
 * Prevents duplicate SMS bursts during multi-ring or rapid repeated ring callbacks.
 */
public final class CooldownGuard {

    public static final long CALL_COOLDOWN_MS = 60000L;

    private CooldownGuard() {
    }

    /**
     * Returns true if a previous trigger occurred less than cooldownMs ago.
     * Tolerates backwards clock adjustments safely.
     */
    public static boolean isWithinCooldown(long nowMs, long lastTriggerMs, long cooldownMs) {
        if (lastTriggerMs <= 0L || cooldownMs <= 0L) {
            return false;
        }
        long elapsed = nowMs - lastTriggerMs;
        return elapsed >= 0L && elapsed < cooldownMs;
    }
}

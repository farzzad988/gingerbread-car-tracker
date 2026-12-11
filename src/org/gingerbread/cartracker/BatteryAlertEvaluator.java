package org.gingerbread.cartracker;

/**
 * Pure-Java hysteresis state machine for low-battery alerting.
 * Triggers once when battery drops to <= lowThresholdPct while unplugged,
 * and resets the alert latch only after battery rises above resetThresholdPct
 * (25% for default 15% threshold).
 */
public final class BatteryAlertEvaluator {

    public static final int DEFAULT_LOW_THRESHOLD = 15;
    public static final int DEFAULT_RESET_THRESHOLD = 25;

    private BatteryAlertEvaluator() {
    }

    public static final class Evaluation {
        public final boolean shouldSendAlert;
        public final boolean nextAlertSentFlag;

        public Evaluation(boolean shouldSendAlert, boolean nextAlertSentFlag) {
            this.shouldSendAlert = shouldSendAlert;
            this.nextAlertSentFlag = nextAlertSentFlag;
        }
    }

    public static int computeResetThreshold(int lowThresholdPct) {
        int candidate = lowThresholdPct + 10;
        if (candidate < DEFAULT_RESET_THRESHOLD) {
            candidate = DEFAULT_RESET_THRESHOLD;
        }
        if (candidate > 95) {
            candidate = 95;
        }
        return candidate;
    }

    public static Evaluation evaluate(
            int batteryPct,
            boolean isUnplugged,
            int lowThresholdPct,
            boolean alreadyAlerted) {

        if (batteryPct < 0 || batteryPct > 100) {
            return new Evaluation(false, alreadyAlerted);
        }

        int resetThreshold = computeResetThreshold(lowThresholdPct);

        if (alreadyAlerted) {
            if (batteryPct > resetThreshold) {
                return new Evaluation(false, false);
            }
            return new Evaluation(false, true);
        }

        if (isUnplugged && batteryPct <= lowThresholdPct) {
            return new Evaluation(true, true);
        }

        return new Evaluation(false, false);
    }
}

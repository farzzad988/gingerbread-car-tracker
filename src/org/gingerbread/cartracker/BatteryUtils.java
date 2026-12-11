package org.gingerbread.cartracker;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;

/**
 * Reads battery percentage and charging/unplugged state from sticky ACTION_BATTERY_CHANGED intents.
 * Uses Android API Level 5+ BatteryManager constants only.
 */
public final class BatteryUtils {

    private BatteryUtils() {
    }

    public static final class BatteryState {
        public final int percent;
        public final boolean isCharging;

        public BatteryState(int percent, boolean isCharging) {
            this.percent = percent;
            this.isCharging = isCharging;
        }

        public boolean isUnplugged() {
            return !isCharging;
        }
    }

    public static BatteryState readCurrentState(Context context) {
        Intent batteryIntent = null;
        try {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            batteryIntent = context.getApplicationContext().registerReceiver(null, filter);
        } catch (Exception e) {
            // Fall through to unknown battery state
        }
        return fromIntent(batteryIntent);
    }

    public static BatteryState fromIntent(Intent intent) {
        if (intent == null) {
            return new BatteryState(-1, false);
        }
        int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        int plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0);
        int status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);

        int pct = -1;
        if (level >= 0 && scale > 0) {
            pct = (level * 100) / scale;
            if (pct > 100) {
                pct = 100;
            }
        }

        boolean charging = (plugged != 0)
                || (status == BatteryManager.BATTERY_STATUS_CHARGING)
                || (status == BatteryManager.BATTERY_STATUS_FULL);

        return new BatteryState(pct, charging);
    }
}

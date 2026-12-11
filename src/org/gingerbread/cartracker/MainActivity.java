package org.gingerbread.cartracker;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Simple Android 2.3 (API 9-10) configuration and live status Activity.
 * Uses classic View widgets only (zero AndroidX, Support Library, or API 11+ APIs).
 */
public class MainActivity extends Activity {

    private TextView mTvServiceState;
    private TextView mTvPeriodicState;
    private TextView mTvActivityStatus;
    private TextView mTvLastFix;
    private TextView mTvLastSmsPreview;

    private EditText mEtMasterNumber;
    private CheckBox mCbEnableTracker;
    private CheckBox mCbEnableMissedCall;
    private CheckBox mCbEnableLowBattery;
    private EditText mEtLowBatteryThreshold;
    private EditText mEtGpsTimeout;

    private Button mBtnTestGps;
    private Button mBtnStopPeriodic;
    private Button mBtnSaveSettings;

    private final SimpleDateFormat mDateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);
    private final SimpleDateFormat mTimeFormat =
            new SimpleDateFormat("HH:mm:ss", Locale.US);

    private boolean mStatusReceiverRegistered = false;

    private final BroadcastReceiver mStatusReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            refreshStatusDisplay();
        }
    };

    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mTvServiceState = (TextView) findViewById(R.id.tvServiceState);
        mTvPeriodicState = (TextView) findViewById(R.id.tvPeriodicState);
        mTvActivityStatus = (TextView) findViewById(R.id.tvActivityStatus);
        mTvLastFix = (TextView) findViewById(R.id.tvLastFix);
        mTvLastSmsPreview = (TextView) findViewById(R.id.tvLastSmsPreview);

        mEtMasterNumber = (EditText) findViewById(R.id.etMasterNumber);
        mCbEnableTracker = (CheckBox) findViewById(R.id.cbEnableTracker);
        mCbEnableMissedCall = (CheckBox) findViewById(R.id.cbEnableMissedCall);
        mCbEnableLowBattery = (CheckBox) findViewById(R.id.cbEnableLowBattery);
        mEtLowBatteryThreshold = (EditText) findViewById(R.id.etLowBatteryThreshold);
        mEtGpsTimeout = (EditText) findViewById(R.id.etGpsTimeout);

        mBtnTestGps = (Button) findViewById(R.id.btnTestGps);
        mBtnStopPeriodic = (Button) findViewById(R.id.btnStopPeriodic);
        mBtnSaveSettings = (Button) findViewById(R.id.btnSaveSettings);

        loadConfigIntoInputs();

        mBtnSaveSettings.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onSaveClicked();
            }
        });

        mBtnTestGps.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                Toast.makeText(MainActivity.this,
                        "Testing GPS fix locally (no SMS will be sent)...",
                        Toast.LENGTH_SHORT).show();
                LocationFixService.requestFix(MainActivity.this, false, "TEST");
                refreshStatusDisplay();
            }
        });

        mBtnStopPeriodic.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AlarmScheduler.cancelPeriodic(MainActivity.this);
                TrackerMonitorService.syncState(MainActivity.this);
                TrackerConfig.setLastStatusMessage(
                        MainActivity.this, "Periodic tracking stopped locally");
                Toast.makeText(MainActivity.this,
                        "Periodic tracking stopped.",
                        Toast.LENGTH_SHORT).show();
                refreshStatusDisplay();
            }
        });

        // Ensure background monitor matches persisted enabled state when app opens.
        if (TrackerConfig.isTrackerEnabled(this) && !TrackerMonitorService.isRunning()) {
            TrackerMonitorService.syncState(this);
        }
    }

    protected void onResume() {
        super.onResume();
        if (!mStatusReceiverRegistered) {
            registerReceiver(mStatusReceiver, new IntentFilter(TrackerConfig.ACTION_STATUS_UPDATED));
            mStatusReceiverRegistered = true;
        }
        refreshStatusDisplay();
    }

    protected void onPause() {
        if (mStatusReceiverRegistered) {
            try {
                unregisterReceiver(mStatusReceiver);
            } catch (Exception e) {
                // Ignore if already unregistered
            }
            mStatusReceiverRegistered = false;
        }
        super.onPause();
    }

    private void loadConfigIntoInputs() {
        mEtMasterNumber.setText(TrackerConfig.getMasterNumber(this));
        mCbEnableTracker.setChecked(TrackerConfig.isTrackerEnabled(this));
        mCbEnableMissedCall.setChecked(TrackerConfig.isMissedCallEnabled(this));
        mCbEnableLowBattery.setChecked(TrackerConfig.isLowBatteryEnabled(this));
        mEtLowBatteryThreshold.setText(String.valueOf(TrackerConfig.getLowBatteryThreshold(this)));
        mEtGpsTimeout.setText(String.valueOf(TrackerConfig.getGpsTimeoutSeconds(this)));
    }

    private void onSaveClicked() {
        String masterNumber = mEtMasterNumber.getText().toString().trim();
        boolean enableTracker = mCbEnableTracker.isChecked();
        boolean enableMissedCall = mCbEnableMissedCall.isChecked();
        boolean enableLowBattery = mCbEnableLowBattery.isChecked();

        if (enableTracker && !PhoneNumberUtils.isValidMasterNumber(masterNumber)) {
            Toast.makeText(this,
                    "Enter a valid Authorized Master Phone Number (at least 7 digits) before enabling.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        int lowBatteryPct = parseIntOrDefault(
                mEtLowBatteryThreshold.getText().toString().trim(),
                TrackerConfig.DEFAULT_LOW_BATTERY_THRESHOLD);
        if (lowBatteryPct < TrackerConfig.MIN_LOW_BATTERY_THRESHOLD
                || lowBatteryPct > TrackerConfig.MAX_LOW_BATTERY_THRESHOLD) {
            Toast.makeText(this,
                    "Low-battery threshold must be between "
                            + TrackerConfig.MIN_LOW_BATTERY_THRESHOLD + "% and "
                            + TrackerConfig.MAX_LOW_BATTERY_THRESHOLD + "%.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        int gpsTimeoutSec = parseIntOrDefault(
                mEtGpsTimeout.getText().toString().trim(),
                TrackerConfig.DEFAULT_GPS_TIMEOUT_SECONDS);
        if (gpsTimeoutSec < TrackerConfig.MIN_GPS_TIMEOUT_SECONDS
                || gpsTimeoutSec > TrackerConfig.MAX_GPS_TIMEOUT_SECONDS) {
            Toast.makeText(this,
                    "GPS timeout must be between "
                            + TrackerConfig.MIN_GPS_TIMEOUT_SECONDS + " and "
                            + TrackerConfig.MAX_GPS_TIMEOUT_SECONDS + " seconds.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        TrackerConfig.saveSettings(
                this,
                masterNumber,
                enableTracker,
                enableMissedCall,
                enableLowBattery,
                lowBatteryPct,
                gpsTimeoutSec);

        if (enableTracker) {
            TrackerMonitorService.syncState(this);
            TrackerConfig.setLastStatusMessage(this, "Settings saved (Tracker enabled)");
            Toast.makeText(this, "Settings saved. Tracker enabled.", Toast.LENGTH_SHORT).show();
        } else {
            AlarmScheduler.cancelPeriodic(this);
            TrackerMonitorService.syncState(this);
            TrackerConfig.setLastStatusMessage(this, "Tracker disabled");
            Toast.makeText(this, "Settings saved. Tracker disabled.", Toast.LENGTH_SHORT).show();
        }

        loadConfigIntoInputs();
        refreshStatusDisplay();
    }

    private void refreshStatusDisplay() {
        boolean enabled = TrackerConfig.isTrackerEnabled(this);
        boolean monitorRunning = TrackerMonitorService.isRunning();
        if (enabled) {
            mTvServiceState.setText(monitorRunning
                    ? "Service: ENABLED (Monitor Running)"
                    : "Service: ENABLED (Starting Monitor...)");
            mTvServiceState.setTextColor(0xFF66FF66);
        } else {
            mTvServiceState.setText("Service: DISABLED (Stopped)");
            mTvServiceState.setTextColor(0xFFFF8888);
        }

        int intervalMin = TrackerConfig.getPeriodicIntervalMinutes(this);
        if (intervalMin > 0 && enabled) {
            long nextMs = TrackerConfig.getNextAlarmTimeMs(this);
            String nextText = nextMs > 0L
                    ? " (next: " + mTimeFormat.format(new Date(nextMs)) + ")"
                    : "";
            mTvPeriodicState.setText("Periodic: Every " + intervalMin + " min" + nextText);
            mBtnStopPeriodic.setEnabled(true);
        } else {
            mTvPeriodicState.setText("Periodic: Inactive (On-Demand)");
            mBtnStopPeriodic.setEnabled(false);
        }

        mTvActivityStatus.setText("Status: " + TrackerConfig.getLastStatusMessage(this));

        if (TrackerConfig.hasLastFix(this)) {
            double lat = TrackerConfig.getLastFixLat(this);
            double lng = TrackerConfig.getLastFixLng(this);
            long fixTime = TrackerConfig.getLastFixTimeMs(this);
            String source = TrackerConfig.getLastFixSource(this);
            float acc = TrackerConfig.getLastFixAccuracy(this);
            String accStr = acc >= 0.0f ? (Math.round(acc) + "m") : "?";
            String coordStr = String.format(Locale.US, "%.6f, %.6f",
                    Double.valueOf(lat), Double.valueOf(lng));

            mTvLastFix.setText("Last Fix: " + coordStr
                    + " [" + source + ", Acc " + accStr + "]\n"
                    + "Fix Time: " + mDateFormat.format(new Date(fixTime)));

            String smsPreview = TrackerConfig.getLastFixSms(this);
            if (smsPreview.length() > 0) {
                mTvLastSmsPreview.setVisibility(View.VISIBLE);
                mTvLastSmsPreview.setText("SMS Format: " + smsPreview);
            } else {
                mTvLastSmsPreview.setVisibility(View.GONE);
            }
        } else {
            mTvLastFix.setText("Last Fix: None yet");
            mTvLastSmsPreview.setVisibility(View.GONE);
        }
    }

    private static int parseIntOrDefault(String text, int fallback) {
        if (text == null || text.length() == 0) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return -1;
        }
    }
}

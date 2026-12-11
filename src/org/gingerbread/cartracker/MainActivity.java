package org.gingerbread.cartracker;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Simple Android 2.3 (API 9-10) configuration and live status Activity.
 * Supports unlimited authorized phone numbers via an Add input and a vertical
 * LinearLayout inside the root ScrollView (never nesting a ListView in ScrollView).
 */
public class MainActivity extends Activity {

    private TextView mTvServiceState;
    private TextView mTvPeriodicState;
    private TextView mTvActivityStatus;
    private TextView mTvLastFix;
    private TextView mTvLastSmsPreview;

    private EditText mEtNewNumber;
    private Button mBtnAddNumber;
    private LinearLayout mLlAuthorizedNumbers;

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
            refreshAuthorizedNumbersList();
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

        mEtNewNumber = (EditText) findViewById(R.id.etNewNumber);
        mBtnAddNumber = (Button) findViewById(R.id.btnAddNumber);
        mLlAuthorizedNumbers = (LinearLayout) findViewById(R.id.llAuthorizedNumbers);

        mCbEnableTracker = (CheckBox) findViewById(R.id.cbEnableTracker);
        mCbEnableMissedCall = (CheckBox) findViewById(R.id.cbEnableMissedCall);
        mCbEnableLowBattery = (CheckBox) findViewById(R.id.cbEnableLowBattery);
        mEtLowBatteryThreshold = (EditText) findViewById(R.id.etLowBatteryThreshold);
        mEtGpsTimeout = (EditText) findViewById(R.id.etGpsTimeout);

        mBtnTestGps = (Button) findViewById(R.id.btnTestGps);
        mBtnStopPeriodic = (Button) findViewById(R.id.btnStopPeriodic);
        mBtnSaveSettings = (Button) findViewById(R.id.btnSaveSettings);

        loadConfigIntoInputs();

        mBtnAddNumber.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onAddNumberClicked();
            }
        });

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
                LocationFixService.requestFix(MainActivity.this, false, null, "TEST");
                refreshStatusDisplay();
            }
        });

        mBtnStopPeriodic.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                AlarmScheduler.cancelPeriodic(MainActivity.this);
                TrackerMonitorService.syncState(MainActivity.this);
                TrackerConfig.setLastStatusMessage(
                        MainActivity.this, "Auto tracking stopped locally");
                Toast.makeText(MainActivity.this,
                        "Auto tracking stopped.",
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
        refreshAuthorizedNumbersList();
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
        mCbEnableTracker.setChecked(TrackerConfig.isTrackerEnabled(this));
        mCbEnableMissedCall.setChecked(TrackerConfig.isMissedCallEnabled(this));
        mCbEnableLowBattery.setChecked(TrackerConfig.isLowBatteryEnabled(this));
        mEtLowBatteryThreshold.setText(String.valueOf(TrackerConfig.getLowBatteryThreshold(this)));
        mEtGpsTimeout.setText(String.valueOf(TrackerConfig.getGpsTimeoutSeconds(this)));
        refreshAuthorizedNumbersList();
    }

    private void onAddNumberClicked() {
        String raw = mEtNewNumber.getText().toString().trim();
        if (!PhoneNumberUtils.isValidMasterNumber(raw)) {
            Toast.makeText(this,
                    "Enter a valid phone number (at least 7 digits).",
                    Toast.LENGTH_LONG).show();
            return;
        }
        List<String> existing = TrackerConfig.getAuthorizedNumbers(this);
        if (PhoneNumberUtils.containsEquivalentNumber(existing, raw)) {
            Toast.makeText(this,
                    "That phone number is already in the authorized list.",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        if (TrackerConfig.addAuthorizedNumber(this, raw)) {
            mEtNewNumber.setText("");
            refreshAuthorizedNumbersList();
            refreshStatusDisplay();
            Toast.makeText(this, "Authorized number added.", Toast.LENGTH_SHORT).show();
        }
    }

    private void onRemoveNumberClicked(String number) {
        String activePeriodicRecipient = TrackerConfig.getPeriodicRecipient(this);
        int activeInterval = TrackerConfig.getPeriodicIntervalMinutes(this);

        if (!TrackerConfig.removeAuthorizedNumber(this, number)) {
            return;
        }

        // Security: never keep sending periodic updates to a removed number.
        if (activeInterval > 0 && PhoneNumberUtils.isAuthorizedMatch(activePeriodicRecipient, number)) {
            AlarmScheduler.cancelPeriodic(this);
        }

        if (!TrackerConfig.hasAuthorizedNumbers(this) && TrackerConfig.isTrackerEnabled(this)) {
            AlarmScheduler.cancelPeriodic(this);
            TrackerConfig.setTrackerEnabled(this, false);
            TrackerMonitorService.syncState(this);
            mCbEnableTracker.setChecked(false);
            TrackerConfig.setLastStatusMessage(this, "Tracker disabled (no authorized numbers)");
            Toast.makeText(this,
                    "Removed last number. Tracker disabled.",
                    Toast.LENGTH_LONG).show();
        } else {
            TrackerMonitorService.syncState(this);
            Toast.makeText(this, "Removed " + number, Toast.LENGTH_SHORT).show();
        }

        refreshAuthorizedNumbersList();
        refreshStatusDisplay();
    }

    private void refreshAuthorizedNumbersList() {
        mLlAuthorizedNumbers.removeAllViews();
        List<String> numbers = TrackerConfig.getAuthorizedNumbers(this);

        if (numbers.isEmpty()) {
            TextView emptyView = new TextView(this);
            emptyView.setText(R.string.empty_authorized_numbers);
            emptyView.setTextSize(12.0f);
            emptyView.setTextColor(0xFF999999);
            int pad = dpToPx(6);
            emptyView.setPadding(pad, pad, pad, pad);
            mLlAuthorizedNumbers.addView(emptyView);
            return;
        }

        int padH = dpToPx(8);
        int padV = dpToPx(4);
        int rowGap = dpToPx(4);
        int count = numbers.size();

        for (int i = 0; i < count; i++) {
            final String number = numbers.get(i);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setBackgroundColor(0xFF1E1E1E);
            row.setPadding(padH, padV, padH, padV);

            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.FILL_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            if (i > 0) {
                rowParams.topMargin = rowGap;
            }
            row.setLayoutParams(rowParams);

            TextView tvNum = new TextView(this);
            tvNum.setText(number);
            tvNum.setTextSize(14.0f);
            tvNum.setTextColor(0xFFFFFFFF);
            LinearLayout.LayoutParams tvParams = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f);
            tvNum.setLayoutParams(tvParams);

            Button btnRemove = new Button(this);
            btnRemove.setText(R.string.button_remove);
            btnRemove.setTextSize(12.0f);
            btnRemove.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    onRemoveNumberClicked(number);
                }
            });

            row.addView(tvNum);
            row.addView(btnRemove);
            mLlAuthorizedNumbers.addView(row);
        }
    }

    private void onSaveClicked() {
        // If the user typed a valid number into the input box and forgot to tap Add, add it now.
        String pendingRaw = mEtNewNumber.getText().toString().trim();
        if (pendingRaw.length() > 0) {
            if (!PhoneNumberUtils.isValidMasterNumber(pendingRaw)) {
                Toast.makeText(this,
                        "Pending phone number is invalid (need at least 7 digits).",
                        Toast.LENGTH_LONG).show();
                return;
            }
            if (TrackerConfig.addAuthorizedNumber(this, pendingRaw)) {
                mEtNewNumber.setText("");
            }
        }

        boolean enableTracker = mCbEnableTracker.isChecked();
        boolean enableMissedCall = mCbEnableMissedCall.isChecked();
        boolean enableLowBattery = mCbEnableLowBattery.isChecked();

        if (enableTracker && !TrackerConfig.hasAuthorizedNumbers(this)) {
            Toast.makeText(this,
                    "Add at least one Authorized Phone Number before enabling the tracker.",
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
        int numCount = TrackerConfig.getAuthorizedNumbers(this).size();
        String countSuffix = " | " + numCount + (numCount == 1 ? " number" : " numbers");

        if (enabled) {
            mTvServiceState.setText((monitorRunning
                    ? "Service: ENABLED (Monitor Running)"
                    : "Service: ENABLED (Starting Monitor...)") + countSuffix);
            mTvServiceState.setTextColor(0xFF66FF66);
        } else {
            mTvServiceState.setText("Service: DISABLED (Stopped)" + countSuffix);
            mTvServiceState.setTextColor(0xFFFF8888);
        }

        int intervalMin = TrackerConfig.getPeriodicIntervalMinutes(this);
        if (intervalMin >= CommandParser.MIN_INTERVAL_MINUTES && enabled) {
            long nextMs = TrackerConfig.getNextAlarmTimeMs(this);
            String recipient = TrackerConfig.getPeriodicRecipient(this);
            String targetText = recipient.length() > 0 ? (" -> " + recipient) : "";
            String nextText = nextMs > 0L
                    ? " (next: " + mTimeFormat.format(new Date(nextMs)) + ")"
                    : "";
            mTvPeriodicState.setText("Periodic: Every " + intervalMin + " min" + targetText + nextText);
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

    private int dpToPx(int dp) {
        float density = getResources().getDisplayMetrics().density;
        return (int) (dp * density + 0.5f);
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

package com.dogtale.agent;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import com.dogtale.agent.listeners.NotificationMonitor;
import com.dogtale.agent.workers.MissedCallWorker;

import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final int REQUEST_READ_CALL_LOG = 41;
    private static final String MISSED_CALL_WORK = "dogtale_missed_call_scan";
    private TextView statusView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(40, 48, 40, 40);

        TextView title = new TextView(this);
        title.setText("Dogtale v1.0");
        title.setTextSize(26);
        layout.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(16);
        statusView.setPadding(0, 24, 0, 24);
        layout.addView(statusView);

        Button notificationButton = new Button(this);
        notificationButton.setText("Enable notification access");
        notificationButton.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        layout.addView(notificationButton);

        Button missedCallsButton = new Button(this);
        missedCallsButton.setText("Enable missed-call detection");
        missedCallsButton.setOnClickListener(v -> requestMissedCallAccess());
        layout.addView(missedCallsButton);

        setContentView(layout);
        refreshStatus();
        if (hasCallLogPermission()) {
            scheduleMissedCallDetection();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void requestMissedCallAccess() {
        if (hasCallLogPermission()) {
            scheduleMissedCallDetection();
            refreshStatus();
        } else {
            requestPermissions(
                    new String[]{Manifest.permission.READ_CALL_LOG},
                    REQUEST_READ_CALL_LOG);
        }
    }

    private boolean hasCallLogPermission() {
        return checkSelfPermission(Manifest.permission.READ_CALL_LOG)
                == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_READ_CALL_LOG) {
            if (grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                scheduleMissedCallDetection();
            }
            refreshStatus();
        }
    }

    private void scheduleMissedCallDetection() {
        // Start the baseline now so old call history is not imported as new events.
        getSharedPreferences("dogtale_call_scan", MODE_PRIVATE)
                .edit()
                .putLong("last_scan", getSharedPreferences(
                        "dogtale_call_scan", MODE_PRIVATE)
                        .getLong("last_scan", System.currentTimeMillis()))
                .apply();

        PeriodicWorkRequest periodicWork =
                new PeriodicWorkRequest.Builder(
                        MissedCallWorker.class, 15, TimeUnit.MINUTES)
                        .build();

        WorkManager.getInstance(this).enqueueUniquePeriodicWork(
                MISSED_CALL_WORK,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicWork);

        OneTimeWorkRequest immediateWork =
                new OneTimeWorkRequest.Builder(MissedCallWorker.class).build();
        WorkManager.getInstance(this).enqueue(immediateWork);
    }

    private void refreshStatus() {
        boolean notificationEnabled = isNotificationAccessEnabled();
        boolean callLogEnabled = hasCallLogPermission();

        String notificationStatus = notificationEnabled
                ? "WhatsApp notification access: enabled"
                : "WhatsApp notification access: not enabled";

        String callStatus = callLogEnabled
                ? "Missed-call access: enabled (background checks about every 15 minutes)"
                : "Missed-call access: not enabled";

        statusView.setText(notificationStatus + "\n" + callStatus);
    }

    private boolean isNotificationAccessEnabled() {
        String listeners = Settings.Secure.getString(
                getContentResolver(), "enabled_notification_listeners");
        if (TextUtils.isEmpty(listeners)) return false;

        String expected = new android.content.ComponentName(
                this, NotificationMonitor.class).flattenToString();
        for (String item : listeners.split(":")) {
            if (expected.equalsIgnoreCase(item)) return true;
        }
        return false;
    }
}
package com.dogtale.agent;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import com.dogtale.agent.listeners.NotificationMonitor;
import com.dogtale.agent.storage.Event;
import com.dogtale.agent.storage.EventRepository;
import com.dogtale.agent.storage.LocalDatabase;
import com.dogtale.agent.workers.MissedCallWorker;

import java.text.DateFormat;
import java.util.Date;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final int REQUEST_READ_CALL_LOG = 41;
    private static final String MISSED_CALL_WORK = "dogtale_missed_call_scan";
    private TextView statusView;
    private LinearLayout eventsContainer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(32, 32, 32, 24);

        TextView title = new TextView(this);
        title.setText("Dogtale");
        title.setTextSize(28);
        title.setPadding(0, 0, 0, 12);
        layout.addView(title);

        statusView = new TextView(this);
        statusView.setTextSize(14);
        statusView.setPadding(0, 0, 0, 16);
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

        Button refreshButton = new Button(this);
        refreshButton.setText("Refresh event history");
        refreshButton.setOnClickListener(v -> refreshEvents());
        layout.addView(refreshButton);

        TextView eventsTitle = new TextView(this);
        eventsTitle.setText("Recent events");
        eventsTitle.setTextSize(20);
        eventsTitle.setPadding(0, 16, 0, 8);
        layout.addView(eventsTitle);

        ScrollView scrollView = new ScrollView(this);
        eventsContainer = new LinearLayout(this);
        eventsContainer.setOrientation(LinearLayout.VERTICAL);
        scrollView.addView(eventsContainer);
        layout.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(layout);
        refreshStatus();
        refreshEvents();

        if (hasCallLogPermission()) {
            scheduleMissedCallDetection();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshEvents();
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
                ? "Notification access: enabled"
                : "Notification access: not enabled";

        String callStatus = callLogEnabled
                ? "Missed-call access: enabled (background checks about every 15 minutes)"
                : "Missed-call access: not enabled";

        statusView.setText(notificationStatus + "\n" + callStatus);
    }

    private void refreshEvents() {
        if (eventsContainer == null) return;
        eventsContainer.removeAllViews();

        java.util.List<Event> events =
                new EventRepository(LocalDatabase.getInstance(this)).getRecentEvents(100);
        int count = 0;

        for (Event event : events) {
                count++;
                String eventType = event.getType().getLabel();
                String source = event.getSource();
                String sourcePackage = event.getSourcePackage();
                String eventTitle = event.getTitle();
                String details = event.getDetails();
                long eventTime = event.getTimestamp();

                TextView eventView = new TextView(this);
                String heading = eventTitle == null || eventTitle.trim().isEmpty()
                        ? eventType : eventTitle;
                StringBuilder text = new StringBuilder();
                text.append(heading).append("\n");
                text.append(eventType).append(" • ")
                        .append(DateFormat.getDateTimeInstance().format(new Date(eventTime)));
                if (details != null && !details.trim().isEmpty()
                        && !details.equals(heading)) {
                    text.append("\n").append(details);
                }
                if (sourcePackage != null && !sourcePackage.isEmpty()) {
                    text.append("\nSource: ").append(sourcePackage);
                }
                if (event.getContactIdentifier() != null
                        && !event.getContactIdentifier().isEmpty()) {
                    text.append("\nContact: ").append(event.getContactIdentifier());
                }

                eventView.setText(text.toString());
                eventView.setTextSize(14);
                eventView.setPadding(16, 14, 16, 14);
                eventsContainer.addView(eventView);

                View divider = new View(this);
                divider.setBackgroundColor(0xFFE0E0E0);
                eventsContainer.addView(divider, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, 1));
        }

        if (count == 0) {
            TextView empty = new TextView(this);
            empty.setText("No events captured yet.");
            empty.setTextSize(14);
            empty.setPadding(8, 16, 8, 16);
            eventsContainer.addView(empty);
        }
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

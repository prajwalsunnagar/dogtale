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
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;

import com.dogtale.agent.listeners.NotificationMonitor;
import com.dogtale.agent.storage.Event;
import com.dogtale.agent.storage.EventRepository;
import com.dogtale.agent.storage.ContextBuilder;
import com.dogtale.agent.storage.LocalDatabase;
import com.dogtale.agent.storage.QueryInterpreter;
import com.dogtale.agent.rag.SemanticIndex;
import com.dogtale.agent.workers.MissedCallWorker;
import com.dogtale.agent.llm.LlamaNative;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class MainActivity extends Activity {
    private static final int REQUEST_READ_CALL_LOG = 41;
    private static final String MISSED_CALL_WORK = "dogtale_missed_call_scan";
    private TextView statusView;
    private LinearLayout eventsContainer;
    private EditText searchInput;
    private EventRepository eventRepository;
    private TextView retrievalSummary;
    private TextView contextPreview;
    private final ExecutorService searchExecutor = Executors.newSingleThreadExecutor();
    private int activeSearchId = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        eventRepository = new EventRepository(LocalDatabase.getInstance(this));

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

        Button seedButton = new Button(this);
        seedButton.setText("Insert sample test events");
        seedButton.setOnClickListener(v -> insertSampleEvents());
        layout.addView(seedButton);

        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("Search events (name, app, message...)");
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button searchButton = new Button(this);
        searchButton.setText("Search");
        searchButton.setOnClickListener(v -> searchEvents());
        searchRow.addView(searchButton);
        layout.addView(searchRow);

        Button refreshButton = new Button(this);
        refreshButton.setText("Show all recent events");
        refreshButton.setOnClickListener(v -> {
            searchInput.setText("");
            refreshEvents();
        });
        layout.addView(refreshButton);

        TextView eventsTitle = new TextView(this);
        eventsTitle.setText("Event history");
        eventsTitle.setTextSize(20);
        eventsTitle.setPadding(0, 12, 0, 4);
        layout.addView(eventsTitle);

        retrievalSummary = new TextView(this);
        retrievalSummary.setTextSize(12);
        retrievalSummary.setPadding(0, 0, 0, 8);
        layout.addView(retrievalSummary);

        TextView contextTitle = new TextView(this);
        contextTitle.setText("Prepared context preview");
        contextTitle.setTextSize(16);
        contextTitle.setPadding(0, 4, 0, 2);
        layout.addView(contextTitle);

        contextPreview = new TextView(this);
        contextPreview.setTextSize(12);
        contextPreview.setPadding(8, 4, 8, 8);
        contextPreview.setMaxLines(8);
        contextPreview.setText("Search for events to prepare context.");
        layout.addView(contextPreview);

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
        if (searchInput == null || searchInput.getText().toString().trim().isEmpty()) {
            refreshEvents();
        } else {
            searchEvents();
        }
    }

    // Temporary V1.3 test helper. Every inserted record is clearly marked as test data.
    private void insertSampleEvents() {
        LocalDatabase database = LocalDatabase.getInstance(this);
        long now = System.currentTimeMillis();

        database.saveNotification("com.whatsapp", "[TEST] Rahul",
                "Rahul: Please send the project report tomorrow.", now - 60_000);
        database.saveNotification("com.google.android.gm", "[TEST] Internship update",
                "Your application status has been updated.", now - 120_000);
        database.saveNotification("com.android.chrome", "[TEST] GitHub",
                "Dogtale pull request and repository activity.", now - 180_000);
        database.saveNotification("com.slack", "[TEST] Team meeting",
                "Reminder: project demo at 3 PM.", now - 240_000);

        // Negative IDs keep these sample rows distinct from real Android call-log IDs.
        database.saveMissedCall(-now, "9876543210", "Rahul Sharma",
                now - 300_000, 0);
        database.saveMissedCall(-now - 1, "9123456780", "Unknown caller",
                now - 360_000, 0);

        refreshEvents();
        Toast.makeText(this, "Inserted 4 test notifications and 2 test missed calls",
                Toast.LENGTH_LONG).show();
    }

    private void searchEvents() {
        QueryInterpreter.ParsedQuery parsed =
                QueryInterpreter.parse(searchInput.getText().toString());
        String query = parsed.getKeyword();

        if (query == null || query.trim().isEmpty()) {
            List<Event> filteredEvents = eventRepository.retrieveEvents(
                    "", parsed.getType(), 100);
            retrievalSummary.setText(parsed.getDescription() + " • "
                    + filteredEvents.size() + " event(s) retrieved");
            contextPreview.setText(ContextBuilder.build(filteredEvents, 20, 6000));
            displayEvents(filteredEvents, "No events captured yet.");
            return;
        }

        final int requestId = ++activeSearchId;
        retrievalSummary.setText("Preparing local semantic search...");
        contextPreview.setText(
                "Dogtale is searching your stored events on this device. " +
                "The first search downloads the approximately 23 MB embedding model.");

        searchExecutor.execute(() -> {
            List<Event> events;
            String searchStatus;
            try {
                SemanticIndex semanticIndex = new SemanticIndex(
                        getApplicationContext(), LocalDatabase.getInstance(getApplicationContext()));
                List<Event> semantic = semanticIndex.retrieve(query, parsed.getType(), 50);
                List<Event> keyword = eventRepository.retrieveEvents(
                        query, parsed.getType(), 100);

                // Prioritize exact matches, then add semantically related events.
                events = new ArrayList<>();
                Set<String> includedIds = new HashSet<>();
                for (Event event : keyword) {
                    if (includedIds.add(event.getEventId())) events.add(event);
                }
                for (Event event : semantic) {
                    if (includedIds.add(event.getEventId())) events.add(event);
                }
                searchStatus = "Offline semantic search • " + semantic.size()
                        + " semantic match(es) • " + events.size() + " total";
            } catch (Exception error) {
                // Keep the existing contextual text search available if model setup fails.
                events = eventRepository.retrieveEvents(query, parsed.getType(), 100);
                searchStatus = "Semantic search unavailable; using text search ("
                        + error.getClass().getSimpleName() + ") • "
                        + events.size() + " event(s)";
            }

            final List<Event> results = events;
            final String finalStatus = parsed.getDescription() + " • " + searchStatus;
            runOnUiThread(() -> {
                if (requestId != activeSearchId || isFinishing()) return;
                retrievalSummary.setText(finalStatus);
                contextPreview.setText(ContextBuilder.build(results, 20, 6000));
                displayEvents(results, "No matching events found.");
            });
        });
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

        String nativeStatus;
        try {
            nativeStatus = "Local AI engine: ready (" + LlamaNative.getBackendInfo() + ")";
        } catch (UnsatisfiedLinkError error) {
            nativeStatus = "Local AI engine: native library unavailable";
        } catch (RuntimeException error) {
            nativeStatus = "Local AI engine: initialization failed";
        }

        statusView.setText(notificationStatus + "\n" + callStatus + "\n" + nativeStatus);
    }

    private void refreshEvents() {
        if (eventRepository == null) return;
        if (retrievalSummary != null) retrievalSummary.setText("Showing recent events");
        List<Event> events = eventRepository.getRecentEvents(100);
        if (contextPreview != null) {
            contextPreview.setText(ContextBuilder.build(events, 20, 6000));
        }
        displayEvents(events, "No events captured yet.");
    }

    private void displayEvents(List<Event> events, String emptyMessage) {
        if (eventsContainer == null) return;
        eventsContainer.removeAllViews();

        for (Event event : events) {
            String eventType = event.getType().getLabel();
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
            if (event.getSourcePackage() != null && !event.getSourcePackage().isEmpty()) {
                text.append("\nSource: ").append(event.getSourcePackage());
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

        if (events.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(emptyMessage);
            empty.setTextSize(14);
            empty.setPadding(8, 16, 8, 16);
            eventsContainer.addView(empty);
        }
    }


    @Override
    protected void onDestroy() {
        searchExecutor.shutdown();
        super.onDestroy();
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

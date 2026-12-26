package com.dogtale.agent;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.net.Uri;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.database.Cursor;
import android.os.Build;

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

import java.io.File;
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
    private TextView modelStatusView;
    private TextView modelOutputView;
    private EditText assistantQuestionInput;
    private TextView assistantAnswerView;
    private long modelDownloadId = -1L;
    private final BroadcastReceiver modelDownloadReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!DownloadManager.ACTION_DOWNLOAD_COMPLETE.equals(intent.getAction())) return;
            long completedId = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L);
            if (completedId != modelDownloadId) return;
            DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
            DownloadManager.Query query = new DownloadManager.Query().setFilterById(completedId);
            try (Cursor cursor = manager.query(query)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS));
                    if (status == DownloadManager.STATUS_SUCCESSFUL) {
                        modelStatusView.setText(LocalModelConfig.DISPLAY_NAME + " downloaded. Run the local AI test when ready.");
                    } else {
                        int reason = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON));
                        modelStatusView.setText("Model download failed (code " + reason + "). Tap download to retry.");
                    }
                }
            }
        }
    };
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

        ScrollView page = new ScrollView(this);
        page.setFillViewport(true);
        page.setBackgroundColor(0xFFF4F6FA);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(20), dp(24), dp(20), dp(28));
        page.addView(layout);

        TextView title = new TextView(this);
        title.setText("Dogtale");
        title.setTextSize(30);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setTextColor(0xFF172033);
        layout.addView(title);

        TextView subtitle = new TextView(this);
        subtitle.setText("Your private, on-device communication assistant");
        subtitle.setTextSize(14);
        subtitle.setTextColor(0xFF687386);
        subtitle.setPadding(0, dp(3), 0, dp(18));
        layout.addView(subtitle);

        LinearLayout statusSection = createSection(layout, "Device connection",
                "Permissions and local services");
        statusView = new TextView(this);
        statusView.setTextSize(13);
        statusView.setTextColor(0xFF465267);
        statusView.setLineSpacing(dp(4), 1f);
        statusSection.addView(statusView);

        LinearLayout askSection = createSection(layout, "Ask Dogtale",
                "Search your locally stored notifications and call events");
        assistantQuestionInput = new EditText(this);
        assistantQuestionInput.setSingleLine(false);
        assistantQuestionInput.setMinLines(2);
        assistantQuestionInput.setMaxLines(4);
        assistantQuestionInput.setHint("e.g. Who discussed the meeting?");
        askSection.addView(assistantQuestionInput, matchWrap());
        Button askAssistantButton = createButton("Ask Dogtale");
        askAssistantButton.setOnClickListener(v -> askDogtale());
        askSection.addView(askAssistantButton, matchWrap());
        assistantAnswerView = new TextView(this);
        assistantAnswerView.setTextSize(14);
        assistantAnswerView.setTextColor(0xFF263247);
        assistantAnswerView.setText("Your answers will appear here.");
        assistantAnswerView.setPadding(0, dp(12), 0, dp(4));
        assistantAnswerView.setTextIsSelectable(true);
        askSection.addView(assistantAnswerView);

        LinearLayout modelSection = createSection(layout, "Local AI model",
                "Qwen is the current default, not a permanent model choice");
        modelStatusView = new TextView(this);
        modelStatusView.setTextSize(13);
        modelStatusView.setTextColor(0xFF687386);
        modelSection.addView(modelStatusView);
        Button downloadModelButton = createButton("Download " + LocalModelConfig.DISPLAY_NAME);
        downloadModelButton.setOnClickListener(v -> downloadLocalModel());
        modelSection.addView(downloadModelButton, matchWrap());
        Button testModelButton = createButton("Test local AI");
        testModelButton.setOnClickListener(v -> runLocalAiTest());
        modelSection.addView(testModelButton, matchWrap());
        modelOutputView = new TextView(this);
        modelOutputView.setTextSize(12);
        modelOutputView.setTextColor(0xFF687386);
        modelOutputView.setText("Model diagnostics will appear here.");
        modelOutputView.setPadding(0, dp(8), 0, 0);
        modelSection.addView(modelOutputView);

        LinearLayout accessSection = createSection(layout, "Permissions",
                "Enable the data sources Dogtale can access");
        Button notificationButton = createButton("Enable notification access");
        notificationButton.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)));
        accessSection.addView(notificationButton, matchWrap());
        Button missedCallsButton = createButton("Enable missed-call detection");
        missedCallsButton.setOnClickListener(v -> requestMissedCallAccess());
        accessSection.addView(missedCallsButton, matchWrap());

        LinearLayout searchSection = createSection(layout, "Event history",
                "Browse and search events stored on this device");
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setOrientation(LinearLayout.HORIZONTAL);
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setHint("Search name, app or message");
        searchRow.addView(searchInput, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button searchButton = createButton("Search");
        searchButton.setOnClickListener(v -> searchEvents());
        searchRow.addView(searchButton);
        searchSection.addView(searchRow, matchWrap());
        Button refreshButton = createButton("Show recent events");
        refreshButton.setOnClickListener(v -> {
            searchInput.setText("");
            refreshEvents();
        });
        searchSection.addView(refreshButton, matchWrap());
        retrievalSummary = new TextView(this);
        retrievalSummary.setTextSize(12);
        retrievalSummary.setTextColor(0xFF687386);
        retrievalSummary.setPadding(0, dp(8), 0, dp(4));
        searchSection.addView(retrievalSummary);
        contextPreview = new TextView(this);
        contextPreview.setTextSize(12);
        contextPreview.setTextColor(0xFF687386);
        contextPreview.setMaxLines(5);
        contextPreview.setText("Search for events to prepare context.");
        searchSection.addView(contextPreview);
        eventsContainer = new LinearLayout(this);
        eventsContainer.setOrientation(LinearLayout.VERTICAL);
        searchSection.addView(eventsContainer);

        LinearLayout developerSection = createSection(layout, "Developer tools",
                "Tap this section to show test-data utilities");
        LinearLayout developerContent = new LinearLayout(this);
        developerContent.setOrientation(LinearLayout.VERTICAL);
        Button seedButton = createButton("Insert 1,000 test messages");
        seedButton.setOnClickListener(v -> insertSampleEvents());
        developerContent.addView(seedButton, matchWrap());
        developerSection.addView(developerContent);
        developerContent.setVisibility(View.GONE);
        developerSection.setOnClickListener(v -> developerContent.setVisibility(
                developerContent.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE));

        setContentView(page);
        IntentFilter downloadFilter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(modelDownloadReceiver, downloadFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(modelDownloadReceiver, downloadFilter);
        }
        refreshModelStatus();
        refreshStatus();
        refreshEvents();
        if (hasCallLogPermission()) scheduleMissedCallDetection();
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private Button createButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(14);
        return button;
    }

    private LinearLayout createSection(LinearLayout parent, String heading, String description) {
        LinearLayout section = new LinearLayout(this);
        section.setOrientation(LinearLayout.VERTICAL);
        section.setPadding(dp(16), dp(14), dp(16), dp(14));
        android.graphics.drawable.GradientDrawable background =
                new android.graphics.drawable.GradientDrawable();
        background.setColor(0xFFFFFFFF);
        background.setCornerRadius(dp(16));
        background.setStroke(dp(1), 0xFFE6EAF0);
        section.setBackground(background);
        LinearLayout.LayoutParams sectionParams = matchWrap();
        sectionParams.bottomMargin = dp(14);
        parent.addView(section, sectionParams);

        TextView titleView = new TextView(this);
        titleView.setText(heading);
        titleView.setTextSize(17);
        titleView.setTypeface(null, android.graphics.Typeface.BOLD);
        titleView.setTextColor(0xFF172033);
        section.addView(titleView);
        TextView descriptionView = new TextView(this);
        descriptionView.setText(description);
        descriptionView.setTextSize(12);
        descriptionView.setTextColor(0xFF7A8494);
        descriptionView.setPadding(0, dp(3), 0, dp(10));
        section.addView(descriptionView);
        return section;
    }

    // Deterministic local stress dataset. Every generated record is clearly marked [TEST].
    private void insertSampleEvents() {
        Toast.makeText(this, "Generating 1,000 local test messages...", Toast.LENGTH_SHORT).show();
        searchExecutor.execute(() -> {
        LocalDatabase database = LocalDatabase.getInstance(getApplicationContext());
        String[] names = {
                "Rahul", "Priya", "Amit", "Sneha", "Arjun", "Neha", "Karan", "Ananya",
                "Vikram", "Meera", "Rohan", "Isha", "Dev", "Pooja", "Sanjay", "Aisha",
                "Kabir", "Nisha", "Aditya", "Kavya", "Manoj", "Diya", "Varun", "Tara",
                "Riya", "Nikhil", "Sana", "Harsh", "Maya", "Ibrahim"
        };
        String[] messages = {
                "Please send the project report tomorrow.",
                "Can you call the client by Friday?",
                "Please review the presentation today.",
                "Don't forget to submit the expense form tomorrow.",
                "Please prepare the meeting notes by Monday.",
                "Can you share the latest design this evening?",
                "Please confirm the venue for the team meeting.",
                "Reminder: our project sync is on Tuesday.",
                "Are you available for lunch next week?",
                "The document has been updated. Please check it.",
                "Thanks, I received the files.",
                "Can we move our discussion to tomorrow?",
                "Please upload the signed agreement by Wednesday.",
                "Please pay the internet bill today.",
                "Join the customer call at 3 PM.",
                "The build is ready for testing.",
                "Please book a cab for the airport tomorrow.",
                "Could you email the revised proposal by Thursday?",
                "Happy birthday! Hope you have a great day.",
                "Please collect the parcel before 6 PM.",
                "The meeting is cancelled. I will share a new time.",
                "Please finish the dashboard update by Friday.",
                "What time should we meet?",
                "Please reply to the vendor before Monday.",
                "FYI: the office will be closed on Sunday."
        };

        long now = System.currentTimeMillis();
        database.clearTestNotifications();
        for (int i = 0; i < 1000; i++) {
            String sender = names[i % names.length];
            String message = messages[(i * 7 + i / names.length) % messages.length];
            // Spread records across the last 45 days, with varied times of day.
            long ageMinutes = ((long) i * 97L) % (45L * 24L * 60L);
            long postedAt = now - ageMinutes * 60_000L;
            String title = "[TEST] " + sender;
            String body = sender + ": " + message;
            database.saveNotification("com.whatsapp", title, body, postedAt);
        }

        runOnUiThread(() -> {
            refreshEvents();
            Toast.makeText(this,
                    "Inserted 1,000 varied test messages from 30 senders across 45 days",
                    Toast.LENGTH_LONG).show();
        });
        });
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

    private File getModelFile() {
        File directory = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        if (directory == null) directory = getFilesDir();
        if (!directory.exists()) directory.mkdirs();
        return new File(directory, LocalModelConfig.FILE_NAME);
    }

    private void downloadLocalModel() {
        File modelFile = getModelFile();
        if (modelFile.exists() && modelFile.length() >= LocalModelConfig.MIN_FILE_BYTES) {
            refreshModelStatus();
            Toast.makeText(this, LocalModelConfig.DISPLAY_NAME + " is already downloaded", Toast.LENGTH_SHORT).show();
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(LocalModelConfig.DOWNLOAD_URL));
        request.setTitle("Dogtale " + LocalModelConfig.DISPLAY_NAME);
        request.setDescription("Downloading the selected model for offline AI");
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setAllowedOverMetered(true);
        request.setAllowedOverRoaming(false);
        request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, LocalModelConfig.FILE_NAME);
        modelDownloadId = manager.enqueue(request);
        modelStatusView.setText("Downloading " + LocalModelConfig.DISPLAY_NAME + ". Android will show progress in notifications.");
    }

    private void refreshModelStatus() {
        File modelFile = getModelFile();
        if (modelFile.exists() && modelFile.length() >= LocalModelConfig.MIN_FILE_BYTES) {
            modelStatusView.setText(LlamaNative.isModelLoaded()
                    ? LocalModelConfig.DISPLAY_NAME + " downloaded and loaded."
                    : LocalModelConfig.DISPLAY_NAME + " downloaded. Run the local AI test to load it.");
        } else {
            modelStatusView.setText(LocalModelConfig.DISPLAY_NAME + " is not downloaded yet.");
        }
    }

    private void runLocalAiTest() {
        File modelFile = getModelFile();
        if (!modelFile.exists() || modelFile.length() < LocalModelConfig.MIN_FILE_BYTES) {
            Toast.makeText(this, "Download " + LocalModelConfig.DISPLAY_NAME + " first", Toast.LENGTH_LONG).show();
            return;
        }
        modelStatusView.setText("Loading " + LocalModelConfig.DISPLAY_NAME + " and preparing local inference...");
        modelOutputView.setText("Running offline test...");
        searchExecutor.execute(() -> {
            long totalStart = System.nanoTime();
            long loadStart = totalStart;
            long loadMs = 0L;
            long inferenceMs = 0L;
            boolean wasLoaded = LlamaNative.isModelLoaded();
            String result;
            try {
                boolean loaded = wasLoaded || LlamaNative.loadModel(modelFile.getAbsolutePath());
                loadMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - loadStart);
                if (!loaded) {
                    result = "Could not load model. Check available device memory.";
                } else {
                    String prompt = LocalModelConfig.formatPrompt(
                            "You are Dogtale, a concise personal assistant.",
                            "Reply with exactly: Dogtale local AI is working.");
                    long inferenceStart = System.nanoTime();
                    result = LlamaNative.generate(prompt, LocalModelConfig.TEST_MAX_TOKENS);
                    inferenceMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inferenceStart);
                }
            } catch (Throwable error) {
                result = "Local AI test failed: " + error.getClass().getSimpleName()
                        + " — " + error.getMessage();
                loadMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - loadStart);
            }
            long totalMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - totalStart);
            final String output = result;
            final String report = "\n\nPERFORMANCE\nModel load: " + (wasLoaded ? "already loaded" : loadMs + " ms")
                    + "\nPrompt + generation: " + inferenceMs + " ms"
                    + "\nTotal test: " + totalMs + " ms";
            runOnUiThread(() -> {
                modelStatusView.setText(LlamaNative.isModelLoaded()
                        ? LocalModelConfig.DISPLAY_NAME + " loaded. Local inference available."
                        : LocalModelConfig.DISPLAY_NAME + " is not loaded.");
                modelOutputView.setText("AI test result:\n" + output + report);
            });
        });
    }

    private void askDogtale() {
        String question = assistantQuestionInput.getText().toString().trim();
        if (question.isEmpty()) {
            Toast.makeText(this, "Enter a question first", Toast.LENGTH_SHORT).show();
            return;
        }
        assistantAnswerView.setText("Starting local search...");
        searchExecutor.execute(() -> {
            String answer;
            try {
                RagAssistant assistant = new RagAssistant(
                        getApplicationContext(), LocalDatabase.getInstance(getApplicationContext()));
                answer = assistant.answer(question, stage ->
                        runOnUiThread(() -> {
                            if (!isFinishing()) assistantAnswerView.setText(stage);
                        }));
            } catch (Throwable error) {
                answer = "Dogtale could not answer: " + error.getClass().getSimpleName()
                        + " — " + error.getMessage();
            }
            final String result = answer;
            runOnUiThread(() -> {
                if (!isFinishing()) assistantAnswerView.setText(result);
            });
        });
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
        if (modelStatusView != null) refreshModelStatus();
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
        try {
            unregisterReceiver(modelDownloadReceiver);
        } catch (IllegalArgumentException ignored) {
        }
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

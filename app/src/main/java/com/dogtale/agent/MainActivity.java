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
    private static final String MODEL_FILE = "qwen2.5-0.5b-instruct-q4_k_m.gguf";
    private static final String MODEL_URL =
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf?download=true";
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
                        modelStatusView.setText("Qwen model downloaded. Tap RUN LOCAL AI TEST.");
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
        statusView.setPadding(0, 0, 0, 8);
        layout.addView(statusView);

        modelStatusView = new TextView(this);
        modelStatusView.setTextSize(13);
        modelStatusView.setPadding(0, 0, 0, 4);
        layout.addView(modelStatusView);

        Button downloadModelButton = new Button(this);
        downloadModelButton.setText("DOWNLOAD QWEN MODEL (~491 MB)");
        downloadModelButton.setOnClickListener(v -> downloadLocalModel());
        layout.addView(downloadModelButton);

        Button testModelButton = new Button(this);
        testModelButton.setText("RUN LOCAL AI TEST");
        testModelButton.setOnClickListener(v -> runLocalAiTest());
        layout.addView(testModelButton);

        modelOutputView = new TextView(this);
        modelOutputView.setTextSize(13);
        modelOutputView.setPadding(8, 4, 8, 12);
        modelOutputView.setText("AI test output will appear here.");
        layout.addView(modelOutputView);

        TextView assistantTitle = new TextView(this);
        assistantTitle.setText("Ask Dogtale (local RAG)");
        assistantTitle.setTextSize(18);
        assistantTitle.setPadding(0, 12, 0, 4);
        layout.addView(assistantTitle);

        assistantQuestionInput = new EditText(this);
        assistantQuestionInput.setSingleLine(false);
        assistantQuestionInput.setMinLines(2);
        assistantQuestionInput.setHint("Ask about your notifications or calls...");
        layout.addView(assistantQuestionInput);

        Button askAssistantButton = new Button(this);
        askAssistantButton.setText("ASK DOGTALE");
        askAssistantButton.setOnClickListener(v -> askDogtale());
        layout.addView(askAssistantButton);

        assistantAnswerView = new TextView(this);
        assistantAnswerView.setTextSize(14);
        assistantAnswerView.setPadding(8, 8, 8, 12);
        assistantAnswerView.setText("Answers use locally retrieved events and the on-device Qwen model.");
        layout.addView(assistantAnswerView);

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
        seedButton.setText("INSERT 1,000 TEST MESSAGES");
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
        IntentFilter downloadFilter = new IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(modelDownloadReceiver, downloadFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(modelDownloadReceiver, downloadFilter);
        }
        refreshModelStatus();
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
        return new File(directory, MODEL_FILE);
    }

    private void downloadLocalModel() {
        File modelFile = getModelFile();
        if (modelFile.exists() && modelFile.length() > 400_000_000L) {
            refreshModelStatus();
            Toast.makeText(this, "Qwen model is already downloaded", Toast.LENGTH_SHORT).show();
            return;
        }
        DownloadManager manager = (DownloadManager) getSystemService(DOWNLOAD_SERVICE);
        DownloadManager.Request request = new DownloadManager.Request(Uri.parse(MODEL_URL));
        request.setTitle("Dogtale Qwen AI model");
        request.setDescription("Downloading the 491 MB model for offline AI");
        request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
        request.setAllowedOverMetered(true);
        request.setAllowedOverRoaming(false);
        request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, MODEL_FILE);
        modelDownloadId = manager.enqueue(request);
        modelStatusView.setText("Downloading Qwen model. Android will show download progress in notifications.");
    }

    private void refreshModelStatus() {
        File modelFile = getModelFile();
        if (modelFile.exists() && modelFile.length() > 400_000_000L) {
            modelStatusView.setText(LlamaNative.isModelLoaded()
                    ? "Qwen model downloaded and loaded."
                    : "Qwen model downloaded. Tap RUN LOCAL AI TEST to load it.");
        } else {
            modelStatusView.setText("Qwen model not downloaded yet.");
        }
    }

    private void runLocalAiTest() {
        File modelFile = getModelFile();
        if (!modelFile.exists() || modelFile.length() < 400_000_000L) {
            Toast.makeText(this, "Download the Qwen model first", Toast.LENGTH_LONG).show();
            return;
        }
        modelStatusView.setText("Loading Qwen model and preparing local inference...");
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
                    String prompt = "<|im_start|>system\nYou are Dogtale, a concise personal assistant.\n<|im_end|>\n"
                            + "<|im_start|>user\nReply with exactly: Dogtale local AI is working.\n<|im_end|>\n"
                            + "<|im_start|>assistant\n";
                    long inferenceStart = System.nanoTime();
                    result = LlamaNative.generate(prompt, 48);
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
                        ? "Qwen model loaded. Local inference available."
                        : "Qwen model is not loaded.");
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

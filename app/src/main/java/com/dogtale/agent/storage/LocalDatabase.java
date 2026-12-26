package com.dogtale.agent.storage;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public final class LocalDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "dogtale.db";
    private static final int DATABASE_VERSION = 4;
    private static volatile LocalDatabase instance;

    public static LocalDatabase getInstance(Context context) {
        if (instance == null) {
            synchronized (LocalDatabase.class) {
                if (instance == null) {
                    instance = new LocalDatabase(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private LocalDatabase(Context context) {
        super(context, DATABASE_NAME, null, DATABASE_VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        createNotificationTable(db);
        createMissedCallTable(db);
        createEmbeddingTable(db);
        createActionTable(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            createMissedCallTable(db);
        }
        if (oldVersion < 3) {
            createEmbeddingTable(db);
        }
        if (oldVersion < 4) {
            createActionTable(db);
        }
    }

    private void createNotificationTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS notification_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "package_name TEXT NOT NULL, " +
                "title TEXT, " +
                "message TEXT, " +
                "posted_at INTEGER NOT NULL)");
    }

    private void createMissedCallTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS missed_call_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "call_log_id INTEGER NOT NULL UNIQUE, " +
                "phone_number TEXT, " +
                "caller_name TEXT, " +
                "called_at INTEGER NOT NULL, " +
                "duration_seconds INTEGER NOT NULL)");
    }

    public synchronized android.database.Cursor getRecentEvents(int limit) {
        return queryEvents("", null, limit);
    }

    /** Search events, optionally restricting results to one event type. */
    public synchronized android.database.Cursor searchEvents(
            String query, String eventType, int limit) {
        return queryEvents(query, eventType, limit);
    }

    private android.database.Cursor queryEvents(String query, String eventType, int limit) {
        String sql =
                "SELECT event_type, event_id, source, source_package, contact_identifier, " +
                "title, details, event_time FROM (" +
                "SELECT 'Notification' AS event_type, " +
                "'notification:' || id AS event_id, package_name AS source, " +
                "package_name AS source_package, '' AS contact_identifier, " +
                "COALESCE(title, '') AS title, COALESCE(message, '') AS details, " +
                "posted_at AS event_time FROM notification_events " +
                "UNION ALL " +
                "SELECT 'Missed call' AS event_type, " +
                "'call:' || id AS event_id, phone_number AS source, " +
                "'android.call_log' AS source_package, " +
                "COALESCE(phone_number, '') AS contact_identifier, " +
                "CASE WHEN caller_name IS NULL OR caller_name = '' " +
                "THEN phone_number ELSE caller_name END AS title, " +
                "'Missed call' AS details, called_at AS event_time " +
                "FROM missed_call_events" +
                ") WHERE (? = '' OR (" +
                "(title LIKE ? OR details LIKE ? OR source LIKE ? OR source_package LIKE ?) " +
                "AND (title LIKE ? OR details LIKE ? OR source LIKE ? OR source_package LIKE ?))) " +
                "AND (? = '' OR event_type = ?) " +
                "ORDER BY event_time DESC LIMIT ?";

        // Match every meaningful word, while allowing each word to appear in a
        // different event field (for example, contact in title and topic in message).
        String normalized = query == null ? "" : query.trim().replaceAll("\\s+", " ");
        String[] terms = normalized.isEmpty() ? new String[0] : normalized.split(" ");
        StringBuilder expandedSql = new StringBuilder(sql);
        StringBuilder termConditions = new StringBuilder();
        java.util.ArrayList<String> args = new java.util.ArrayList<>();
        args.add(normalized);

        // The base query has two term slots; add one OR-group per additional term.
        if (terms.length > 0) {
            for (int i = 0; i < terms.length; i++) {
                if (i > 0) termConditions.append(" AND ");
                termConditions.append("(title LIKE ? OR details LIKE ? OR source LIKE ? OR source_package LIKE ?)");
                String pattern = "%" + terms[i] + "%";
                for (int field = 0; field < 4; field++) args.add(pattern);
            }
        }

        // Replace the fixed two-term predicate with the dynamically sized predicate.
        int predicateStart = expandedSql.indexOf("(? = '' OR (");
        int predicateEnd = expandedSql.indexOf(")) AND (? = ''", predicateStart);
        if (predicateStart >= 0 && predicateEnd >= 0) {
            String predicate = terms.length == 0 ? "(? = '')"
                    : "(? = '' OR (" + termConditions + "))";
            expandedSql.replace(predicateStart, predicateEnd + 2, predicate);
        }

        String typeFilter = eventType == null ? "" : eventType;
        args.add(typeFilter);
        args.add(typeFilter);
        args.add(String.valueOf(Math.max(1, limit)));
        return getReadableDatabase().rawQuery(
                expandedSql.toString(), args.toArray(new String[0]));
    }


    private void createActionTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS action_items (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "notification_id INTEGER NOT NULL UNIQUE, " +
                "sender TEXT NOT NULL, " +
                "task TEXT NOT NULL, " +
                "due_at INTEGER, " +
                "source_time INTEGER NOT NULL, " +
                "category TEXT NOT NULL, " +
                "status TEXT NOT NULL DEFAULT 'PENDING', " +
                "raw_message TEXT NOT NULL)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_action_due ON action_items(due_at)");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_action_sender ON action_items(sender)");
    }

    private void createEmbeddingTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS event_embeddings (" +
                "event_id TEXT PRIMARY KEY NOT NULL, " +
                "embedding BLOB NOT NULL, " +
                "updated_at INTEGER NOT NULL)");
    }

    /** Store one normalized 384-value sentence embedding for an event. */
    public synchronized void saveEventEmbedding(String eventId, byte[] embedding) {
        ContentValues values = new ContentValues();
        values.put("event_id", eventId);
        values.put("embedding", embedding);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(
                "event_embeddings", null, values, SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** Read locally stored vectors for semantic similarity retrieval. */
    public synchronized android.database.Cursor getEventEmbeddings() {
        return getReadableDatabase().query(
                "event_embeddings",
                new String[]{"event_id", "embedding"},
                null, null, null, null, "updated_at DESC");
    }

    public synchronized android.database.Cursor searchActionItems(\n            String sender, long dueStart, long dueEnd, int limit) {\n        StringBuilder selection = new StringBuilder("status = ?");\n        java.util.ArrayList<String> args = new java.util.ArrayList<>();\n        args.add("PENDING");\n        if (sender != null && !sender.trim().isEmpty()) {\n            selection.append(" AND sender LIKE ?");\n            args.add("%" + sender.trim() + "%");\n        }\n        if (dueStart > 0L && dueEnd > dueStart) {\n            selection.append(" AND due_at BETWEEN ? AND ?");\n            args.add(String.valueOf(dueStart));\n            args.add(String.valueOf(dueEnd));\n        }\n        args.add(String.valueOf(Math.max(1, limit)));\n        return getReadableDatabase().rawQuery(\n                "SELECT sender, task, due_at, source_time, category FROM action_items WHERE "\n                        + selection + " ORDER BY COALESCE(due_at, source_time) ASC LIMIT ?",\n                args.toArray(new String[0]));\n    }\n\n    public synchronized void clearTestNotifications() {
        SQLiteDatabase writable = getWritableDatabase();
        writable.delete("action_items", "notification_id IN (SELECT id FROM notification_events WHERE title LIKE '%[TEST]%')", null);
        writable.delete("notification_events", "title LIKE '%[TEST]%'", null);
    }

    public synchronized long saveNotification(
            String packageName, String title, String message, long postedAt) {
        ContentValues values = new ContentValues();
        values.put("package_name", packageName);
        values.put("title", title);
        values.put("message", message);
        values.put("posted_at", postedAt);
        long notificationId = getWritableDatabase().insert("notification_events", null, values);
        if (notificationId > 0) {
            ActionExtractor.Action action = ActionExtractor.extract(title, message, postedAt);
            if (action != null) {
                ContentValues task = new ContentValues();
                task.put("notification_id", notificationId);
                task.put("sender", action.sender);
                task.put("task", action.task);
                if (action.dueAt > 0) task.put("due_at", action.dueAt);
                task.put("source_time", postedAt);
                task.put("category", action.category);
                task.put("raw_message", message == null ? "" : message);
                getWritableDatabase().insertWithOnConflict(
                        "action_items", null, task, SQLiteDatabase.CONFLICT_REPLACE);
            }
        }
        return notificationId;
    }

    public synchronized long saveMissedCall(
            long callLogId, String phoneNumber, String callerName,
            long calledAt, long durationSeconds) {
        ContentValues values = new ContentValues();
        values.put("call_log_id", callLogId);
        values.put("phone_number", phoneNumber);
        values.put("caller_name", callerName);
        values.put("called_at", calledAt);
        values.put("duration_seconds", durationSeconds);
        return getWritableDatabase().insertWithOnConflict(
                "missed_call_events", null, values, SQLiteDatabase.CONFLICT_IGNORE);
    }
}
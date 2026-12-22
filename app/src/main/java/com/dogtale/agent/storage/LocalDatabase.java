package com.dogtale.agent.storage;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public final class LocalDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "dogtale.db";
    private static final int DATABASE_VERSION = 2;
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
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            createMissedCallTable(db);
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
                ") ORDER BY event_time DESC LIMIT ?";
        return getReadableDatabase().rawQuery(sql, new String[]{String.valueOf(limit)});
    }

    /** Returns recent events whose text or source metadata matches the keyword. */
    public synchronized android.database.Cursor searchEvents(String query, int limit) {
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
                ") WHERE title LIKE ? OR details LIKE ? OR source LIKE ? " +
                "OR source_package LIKE ? ORDER BY event_time DESC LIMIT ?";
        String pattern = "%" + query + "%";
        return getReadableDatabase().rawQuery(sql, new String[]{
                pattern, pattern, pattern, pattern, String.valueOf(Math.max(1, limit))});
    }

    public synchronized long saveNotification(
            String packageName, String title, String message, long postedAt) {
        ContentValues values = new ContentValues();
        values.put("package_name", packageName);
        values.put("title", title);
        values.put("message", message);
        values.put("posted_at", postedAt);
        return getWritableDatabase().insert("notification_events", null, values);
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
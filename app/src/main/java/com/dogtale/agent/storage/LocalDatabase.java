package com.dogtale.agent.storage;

import android.content.ContentValues;
import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

public final class LocalDatabase extends SQLiteOpenHelper {
    private static final String DATABASE_NAME = "dogtale.db";
    private static final int DATABASE_VERSION = 1;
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
        db.execSQL("CREATE TABLE notification_events (" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, " +
                "package_name TEXT NOT NULL, " +
                "title TEXT, " +
                "message TEXT, " +
                "posted_at INTEGER NOT NULL)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // Add explicit migrations here when the schema changes.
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
}

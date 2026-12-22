package com.dogtale.agent.storage;

import android.database.Cursor;

import java.util.ArrayList;
import java.util.List;

/**
 * Converts SQLite event rows into normalized Event objects.
 * UI and future retrieval/context code should use this instead of raw cursors.
 */
public final class EventRepository {
    private final LocalDatabase database;

    public EventRepository(LocalDatabase database) {
        this.database = database;
    }

    public List<Event> getRecentEvents(int limit) {
        List<Event> events = new ArrayList<>();
        if (limit <= 0) return events;

        try (Cursor cursor = database.getRecentEvents(limit)) {
            while (cursor.moveToNext()) {
                events.add(new Event(
                        Event.Type.fromStorageValue(cursor.getString(0)),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getLong(4)));
            }
        }
        return events;
    }
}

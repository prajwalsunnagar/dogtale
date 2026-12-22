package com.dogtale.agent.storage;

import android.database.Cursor;

import java.util.ArrayList;
import java.util.List;

/** Converts database rows into normalized Event objects. */
public final class EventRepository {
    private final LocalDatabase database;

    public EventRepository(LocalDatabase database) {
        this.database = database;
    }

    public List<Event> getRecentEvents(int limit) {
        return readEvents(database.getRecentEvents(limit));
    }

    /** Searches stored event text and source metadata using a case-insensitive SQLite LIKE query. */
    public List<Event> searchEvents(String query, int limit) {
        if (query == null || query.trim().isEmpty()) {
            return getRecentEvents(limit);
        }
        return readEvents(database.searchEvents(query.trim(), limit));
    }

    private List<Event> readEvents(Cursor cursor) {
        List<Event> events = new ArrayList<>();
        if (cursor == null) return events;
        try (Cursor result = cursor) {
            while (result.moveToNext()) {
                events.add(new Event(
                        Event.Type.fromStorageValue(result.getString(0)),
                        result.getString(1),
                        result.getString(2),
                        result.getString(3),
                        result.getString(4),
                        result.getString(5),
                        result.getString(6),
                        result.getLong(7)));
            }
        }
        return events;
    }
}

package com.dogtale.agent.storage;

import android.database.Cursor;

import java.util.ArrayList;
import java.util.List;

/** Retrieves normalized events from local storage. */
public final class EventRepository {
    private final LocalDatabase database;

    public EventRepository(LocalDatabase database) {
        this.database = database;
    }

    public List<Event> getRecentEvents(int limit) {
        return readEvents(database.getRecentEvents(limit));
    }

    public List<Event> searchEvents(String query, int limit) {
        return retrieveEvents(query, null, limit);
    }

    /** Retrieves events using an optional text query and event-type filter. */
    public List<Event> retrieveEvents(String query, Event.Type type, int limit) {
        String typeLabel = type == null ? "" : type.getLabel();
        return readEvents(database.searchEvents(
                query == null ? "" : query.trim(), typeLabel, limit));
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

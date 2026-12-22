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
        List<Event> events = new ArrayList<>();
        if (limit <= 0) return events;

        try (Cursor cursor = database.getRecentEvents(limit)) {
            while (cursor.moveToNext()) {
                events.add(new Event(
                        Event.Type.fromStorageValue(cursor.getString(0)),
                        cursor.getString(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getString(5),
                        cursor.getString(6),
                        cursor.getLong(7)));
            }
        }
        return events;
    }
}

package com.dogtale.agent.storage;

/**
 * Normalized event shared by notification, call-log, UI and future context layers.
 * Metadata is kept separate from the human-readable event content.
 */
public final class Event {
    public enum Type {
        NOTIFICATION("Notification"),
        MISSED_CALL("Missed call");

        private final String label;

        Type(String label) { this.label = label; }
        public String getLabel() { return label; }

        public static Type fromStorageValue(String value) {
            return "Missed call".equalsIgnoreCase(value)
                    ? MISSED_CALL : NOTIFICATION;
        }
    }

    private final Type type;
    private final String eventId;
    private final String source;
    private final String sourcePackage;
    private final String contactIdentifier;
    private final String title;
    private final String details;
    private final long timestamp;

    public Event(Type type, String eventId, String source, String sourcePackage,
                 String contactIdentifier, String title, String details, long timestamp) {
        this.type = type;
        this.eventId = safe(eventId);
        this.source = safe(source);
        this.sourcePackage = safe(sourcePackage);
        this.contactIdentifier = safe(contactIdentifier);
        this.title = safe(title);
        this.details = safe(details);
        this.timestamp = timestamp;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    public Type getType() { return type; }
    public String getEventId() { return eventId; }
    public String getSource() { return source; }
    public String getSourcePackage() { return sourcePackage; }
    public String getContactIdentifier() { return contactIdentifier; }
    public String getTitle() { return title; }
    public String getDetails() { return details; }
    public long getTimestamp() { return timestamp; }
}

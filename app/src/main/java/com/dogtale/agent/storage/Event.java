package com.dogtale.agent.storage;

/** Common read-only representation of an event captured by Dogtale. */
public final class Event {
    public enum Type {
        NOTIFICATION("Notification"),
        MISSED_CALL("Missed call");

        private final String label;

        Type(String label) {
            this.label = label;
        }

        public String getLabel() {
            return label;
        }

        public static Type fromStorageValue(String value) {
            return "Missed call".equalsIgnoreCase(value)
                    ? MISSED_CALL : NOTIFICATION;
        }
    }

    private final Type type;
    private final String source;
    private final String title;
    private final String details;
    private final long timestamp;

    public Event(Type type, String source, String title,
                 String details, long timestamp) {
        this.type = type;
        this.source = source == null ? "" : source;
        this.title = title == null ? "" : title;
        this.details = details == null ? "" : details;
        this.timestamp = timestamp;
    }

    public Type getType() { return type; }
    public String getSource() { return source; }
    public String getTitle() { return title; }
    public String getDetails() { return details; }
    public long getTimestamp() { return timestamp; }
}

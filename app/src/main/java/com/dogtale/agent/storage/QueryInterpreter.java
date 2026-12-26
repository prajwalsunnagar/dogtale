package com.dogtale.agent.storage;

import java.util.Locale;

/**
 * Converts a small set of natural-language event queries into local search criteria.
 * This is deterministic rule-based parsing, not an AI language model.
 */
public final class QueryInterpreter {
    private QueryInterpreter() {}

    public static ParsedQuery parse(String rawQuery) {
        String original = rawQuery == null ? "" : rawQuery.trim();
        String lower = original.toLowerCase(Locale.ROOT);

        Event.Type type = null;
        if (lower.matches(".*\\b(missed calls?|call log|who called)\\b.*")) {
            type = Event.Type.MISSED_CALL;
        } else if (lower.matches(".*\\b(notifications?|messages?)\\b.*")) {
            type = Event.Type.NOTIFICATION;
        }

        String keyword = lower
                .replaceAll("\\b(what did|what has|what|who|when|where|why|how|show me|show|find|search for|search|look for|tell me|anything about|any update on|updates? on|recent|latest|my|me|please|did|ask|to|do|i|have|received|from|the|a|an|about|can|could|would|should|all|talked|talk|speaking|mentioned|mention|discussed|discuss|said|say|people|person|names?|name|give|just|only|list|messages?|notifications?|missed calls?|calls?|call log|who called|contain(?:s|ed)?|include(?:s|d)?|show(?:s|ed)?)\\b", " ")
                .replaceAll("[?.,!]", " ")
                .replaceAll("\\s+", " ")
                .trim();

        return new ParsedQuery(original, keyword, type);
    }

    public static final class ParsedQuery {
        private final String original;
        private final String keyword;
        private final Event.Type type;

        ParsedQuery(String original, String keyword, Event.Type type) {
            this.original = original;
            this.keyword = keyword;
            this.type = type;
        }

        public String getOriginal() { return original; }
        public String getKeyword() { return keyword; }
        public Event.Type getType() { return type; }

        public String getDescription() {
            if (type == Event.Type.MISSED_CALL) {
                return keyword.isEmpty() ? "Showing recent missed calls"
                        : "Searching missed calls for: " + keyword;
            }
            if (type == Event.Type.NOTIFICATION) {
                return keyword.isEmpty() ? "Showing recent notifications"
                        : "Searching notifications for: " + keyword;
            }
            return keyword.isEmpty() ? "Showing recent events"
                    : "Searching all events for: " + keyword;
        }
    }
}

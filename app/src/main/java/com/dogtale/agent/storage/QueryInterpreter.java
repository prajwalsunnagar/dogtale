package com.dogtale.agent.storage;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lightweight natural-language parser for local event queries. */
public final class QueryInterpreter {
    private QueryInterpreter() {}

    public enum Intent {
        ANSWER_FROM_CONTEXT, LIST_MESSAGES, LIST_SENDERS,
        COUNT_MESSAGES, COUNT_SENDERS, RANK_SENDERS, FIND_PERSON_MESSAGE
    }

    public static ParsedQuery parse(String rawQuery) {
        String original = rawQuery == null ? "" : rawQuery.trim();
        String lower = original.toLowerCase(Locale.ROOT);

        Event.Type type = null;
        if (lower.matches("(?s).*\\b(missed calls?|call log|who called)\\b.*")) {
            type = Event.Type.MISSED_CALL;
        } else if (lower.matches("(?s).*\\b(notifications?|messages?|whatsapp)\\b.*")) {
            type = Event.Type.NOTIFICATION;
        }

        Intent intent = detectIntent(lower);
        String sender = extractSender(original, intent);
        String keyword = lower
                .replaceAll("(?i)\\b(what did|what has|what|who|when|where|why|how many|how much|how|show me|show|find|search for|search|look for|tell me|anything about|any update on|updates? on|recent|latest|my|me|please|did|ask|to|do|i|have|received|from|the|a|an|about|can|could|would|should|all|talked|talk|speaking|mentioned|mention|discussed|discuss|said|say|people|person|persons|many|names?|name|give|just|only|list|messages?|notifications?|missed calls?|calls?|call log|who called|contain(?:s|ed)?|include(?:s|d)?|show(?:s|ed)?|most|often|frequently|times|time|count|number|everyone|everybody|it|this|that|them|these|those)\\b", " ")
                .replaceAll("[?.,!]", " ")
                .replaceAll("\\s+", " ")
                .trim();
        if (sender != null && !sender.isEmpty()) {
            keyword = keyword.replaceAll("(?i)\\b" + Pattern.quote(sender) + "\\b", " ")
                    .replaceAll("\\s+", " ").trim();
        }
        return new ParsedQuery(original, keyword, type, intent, sender);
    }

    private static Intent detectIntent(String lower) {
        if (lower.matches("(?s).*\\bwho\\b.*\\b(most|often|frequently)\\b.*")
                || lower.matches("(?s).*\\b(which person|which sender)\\b.*\\b(most|often)\\b.*")) {
            return Intent.RANK_SENDERS;
        }
        if (lower.matches("(?s).*\\bhow many\\b.*\\b(people|persons|senders|contacts)\\b.*")
                || lower.matches("(?s).*\\bnumber of\\b.*\\b(people|persons|senders|contacts)\\b.*")) {
            return Intent.COUNT_SENDERS;
        }
        if (lower.matches("(?s).*\\bhow many\\b.*\\b(messages?|notifications?)\\b.*")
                || lower.matches("(?s).*\\b(count|number of)\\b.*\\b(messages?|notifications?)\\b.*")) {
            return Intent.COUNT_MESSAGES;
        }
        if (lower.matches("(?s).*\\bwho\\b.*\\b(talked|talk|mentioned|mention|discussed|discuss|said)\\b.*")
                || lower.matches("(?s).*\\b(which people|which persons)\\b.*")) {
            return Intent.LIST_SENDERS;
        }
        if (lower.matches("(?s).*\\b(messages?|notifications?)\\b.*\\b(mention|mentions|contain|contains|include|includes|about)\\b.*")
                || lower.matches("(?s).*\\b(show|list|find)\\b.*\\b(messages?|notifications?)\\b.*")) {
            return Intent.LIST_MESSAGES;
        }
        if (Pattern.compile("(?is)^(?:what did|what has)\\s+(.+?)\\s+(?:say|said|mention|mentioned|discuss|discussed)\\b.*")
                .matcher(lower).matches()) {
            return Intent.FIND_PERSON_MESSAGE;
        }
        return Intent.ANSWER_FROM_CONTEXT;
    }

    private static String extractSender(String original, Intent intent) {
        if (intent != Intent.FIND_PERSON_MESSAGE) return null;
        Matcher matcher = Pattern.compile(
                "(?i)^(?:what did|what has)\\s+(.+?)\\s+(?:say|said|mention|mentioned|discuss|discussed)\\b")
                .matcher(original.trim());
        return matcher.find() ? matcher.group(1).trim() : null;
    }

    public static final class ParsedQuery {
        private final String original;
        private final String keyword;
        private final Event.Type type;
        private final Intent intent;
        private final String sender;

        ParsedQuery(String original, String keyword, Event.Type type, Intent intent, String sender) {
            this.original = original;
            this.keyword = keyword;
            this.type = type;
            this.intent = intent;
            this.sender = sender;
        }
        public String getOriginal() { return original; }
        public String getKeyword() { return keyword; }
        public Event.Type getType() { return type; }
        public Intent getIntent() { return intent; }
        public String getSender() { return sender; }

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

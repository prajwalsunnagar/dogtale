package com.dogtale.agent.storage;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Deterministic operations over locally retrieved event records. */
public final class ResultsEngine {
    private ResultsEngine() {}

    public static Result execute(List<Event> events, QueryInterpreter.ParsedQuery query) {
        if (events == null || query == null) return null;
        QueryInterpreter.Intent intent = query.getIntent();
        if (intent == QueryInterpreter.Intent.ANSWER_FROM_CONTEXT) return null;

        List<Event> matching = new ArrayList<>();
        for (Event event : events) {
            if (event == null || event.getType() != Event.Type.NOTIFICATION) continue;
            String title = cleanSender(event.getTitle());
            String senderFilter = query.getSender();
            if (senderFilter == null || title.equalsIgnoreCase(senderFilter)
                    || title.toLowerCase(Locale.ROOT).contains(senderFilter.toLowerCase(Locale.ROOT))) {
                matching.add(event);
            }
        }
        if (matching.isEmpty()) {
            return new Result("No locally stored WhatsApp messages matched that topic.", 0);
        }
        if (intent == QueryInterpreter.Intent.COUNT_MESSAGES) {
            return new Result("Found " + matching.size()
                    + " matching message(s) in the locally retrieved results.", matching.size());
        }

        Map<String, Integer> senderCounts = new LinkedHashMap<>();
        for (Event event : matching) {
            String sender = cleanSender(event.getTitle());
            if (!sender.isEmpty() && !sender.equalsIgnoreCase("WhatsApp")) {
                Integer count = senderCounts.get(sender);
                senderCounts.put(sender, count == null ? 1 : count + 1);
            }
        }
        if (intent == QueryInterpreter.Intent.COUNT_SENDERS) {
            return new Result(senderCounts.size()
                    + " unique sender(s) discussed that topic.", matching.size());
        }
        if (intent == QueryInterpreter.Intent.LIST_SENDERS) {
            return new Result(joinSenders(senderCounts), matching.size());
        }
        if (intent == QueryInterpreter.Intent.RANK_SENDERS) {
            List<Map.Entry<String, Integer>> ranked = new ArrayList<>(senderCounts.entrySet());
            ranked.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            StringBuilder output = new StringBuilder();
            int rank = 1;
            for (Map.Entry<String, Integer> entry : ranked) {
                if (output.length() > 0) output.append("\n");
                output.append(rank++).append(". ").append(entry.getKey())
                        .append(" — ").append(entry.getValue()).append(" message(s)");
            }
            return new Result(output.toString(), matching.size());
        }
        if (intent == QueryInterpreter.Intent.FIND_PERSON_MESSAGE
                || intent == QueryInterpreter.Intent.LIST_MESSAGES) {
            StringBuilder output = new StringBuilder();
            int shown = 0;
            for (Event event : matching) {
                if (shown >= 30) break;
                if (output.length() > 0) output.append("\n");
                String sender = cleanSender(event.getTitle());
                String timestamp = DateFormat.getDateTimeInstance(
                        DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
                        .format(new Date(event.getTimestamp()));
                output.append("• ").append(sender.isEmpty() ? "WhatsApp" : sender)
                        .append(": ").append(event.getDetails())
                        .append("\n  Received: ").append(timestamp);
                shown++;
            }
            return new Result(output.toString(), matching.size());
        }
        return null;
    }

    private static String joinSenders(Map<String, Integer> senders) {
        if (senders.isEmpty()) return "No identifiable senders in the matching messages.";
        StringBuilder output = new StringBuilder();
        for (String sender : senders.keySet()) {
            if (output.length() > 0) output.append(", ");
            output.append(sender);
        }
        return output.toString();
    }

    private static String cleanSender(String title) {
        if (title == null) return "";
        return title.replaceFirst("(?i)^\\[TEST\\]\\s*", "").trim();
    }

    public static final class Result {
        private final String text;
        private final int matchedRecords;
        Result(String text, int matchedRecords) {
            this.text = text;
            this.matchedRecords = matchedRecords;
        }
        public String getText() { return text; }
        public int getMatchedRecords() { return matchedRecords; }
    }
}

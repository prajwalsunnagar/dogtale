package com.dogtale.agent.storage;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/**
 * Converts retrieved events into bounded, readable context for a future LLM.
 * This class only formats data; it does not call or depend on an AI model.
 */
public final class ContextBuilder {
    private ContextBuilder() { }

    public static String build(List<Event> events, int maxEvents, int maxCharacters) {
        if (events == null || events.isEmpty() || maxEvents <= 0 || maxCharacters <= 0) {
            return "No relevant events found.";
        }

        StringBuilder context = new StringBuilder("DOGTALE RETRIEVED CONTEXT\n");
        DateFormat dateFormat = DateFormat.getDateTimeInstance(
                DateFormat.MEDIUM, DateFormat.SHORT);
        int added = 0;

        for (Event event : events) {
            if (event == null || added >= maxEvents) break;

            StringBuilder block = new StringBuilder();
            block.append("\nEvent ").append(added + 1).append("\n");
            appendField(block, "Type", event.getType() == null
                    ? "" : event.getType().getLabel());
            appendField(block, "Source app", event.getSourcePackage());
            appendField(block, "Contact", event.getContactIdentifier());
            appendField(block, "Title", event.getTitle());
            appendField(block, "Details", event.getDetails());
            appendField(block, "Time", dateFormat.format(new Date(event.getTimestamp())));

            if (context.length() + block.length() > maxCharacters) {
                int remaining = maxCharacters - context.length();
                if (remaining > 0) {
                    context.append(block, 0, Math.min(remaining, block.length()));
                }
                context.append("\n[Context truncated]");
                break;
            }

            context.append(block);
            added++;
        }

        if (added == 0) return "No relevant events found.";
        if (added < events.size() && context.length() < maxCharacters) {
            context.append("\n[Additional events omitted]");
        }
        return context.toString();
    }

    private static void appendField(StringBuilder target, String label, String value) {
        if (value != null && !value.trim().isEmpty()) {
            target.append(label).append(": ").append(value.trim()).append("\n");
        }
    }
}

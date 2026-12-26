package com.dogtale.agent.storage;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight, on-device first-pass action extraction.
 * It deliberately uses conservative phrase rules rather than an LLM so
 * notification ingestion stays fast and works offline.
 */
public final class ActionExtractor {
    private static final Pattern ACTION = Pattern.compile(
            "(?i)\\b(?:please\\s+)?(?:don't forget to\\s+|remember to\\s+|need you to\\s+|can you\\s+|could you\\s+|kindly\\s+)?"
            + "(send|share|call|review|prepare|submit|finish|complete|upload|download|transfer|pay|book|schedule|email|message|reply|check|confirm|attend|join|bring|pick up|collect|print| sign|update|create|安排)\\s+(.+?)(?:[.!?]|$)");
    private static final Pattern DEADLINE = Pattern.compile(
            "(?i)\\b(tomorrow|today|tonight|this evening|next week|on monday|on tuesday|on wednesday|on thursday|on friday|on saturday|on sunday|by monday|by tuesday|by wednesday|by thursday|by friday|by saturday|by sunday)\\b");

    private ActionExtractor() { }

    public static final class Action {
        public final String sender;
        public final String task;
        public final long dueAt;
        public final String category;

        Action(String sender, String task, long dueAt, String category) {
            this.sender = sender;
            this.task = task;
            this.dueAt = dueAt;
            this.category = category;
        }
    }

    public static Action extract(String title, String message, long receivedAt) {
        if (message == null || message.trim().isEmpty()) return null;
        String normalizedMessage = message.trim().replaceFirst("(?i)^[^:]{1,40}:\\\\s*", "");\n        Matcher matcher = ACTION.matcher(normalizedMessage);
        if (!matcher.find()) return null;

        String sender = title == null ? "" : title.trim();
        sender = sender.replaceFirst("(?i)^\\[TEST\\]\\s*", "");
        sender = sender.replaceFirst("(?i)^.*?:\\s*", "");
        if (sender.isEmpty()) sender = "Unknown sender";

        String verb = matcher.group(1).toLowerCase(Locale.ROOT);
        String object = matcher.group(2).trim().replaceAll("\\s+", " ");
        if (object.isEmpty()) return null;
        String task = Character.toUpperCase(verb.charAt(0)) + verb.substring(1) + " " + object;
        String lower = message.toLowerCase(Locale.ROOT);
        String category = lower.contains("meeting") || lower.contains("attend") || lower.contains("join")
                ? "MEETING" : lower.contains("call") ? "CALL" : "TASK";
        return new Action(sender, task, findDueAt(message, receivedAt), category);
    }

    private static long findDueAt(String message, long receivedAt) {
        Matcher matcher = DEADLINE.matcher(message);
        if (!matcher.find()) return 0L;
        String due = matcher.group(1).toLowerCase(Locale.ROOT);
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.setTimeInMillis(receivedAt);
        calendar.set(java.util.Calendar.HOUR_OF_DAY, 23);
        calendar.set(java.util.Calendar.MINUTE, 59);
        calendar.set(java.util.Calendar.SECOND, 0);
        calendar.set(java.util.Calendar.MILLISECOND, 0);
        if (due.equals("tomorrow")) {
            calendar.add(java.util.Calendar.DAY_OF_YEAR, 1);
        } else if (due.equals("next week")) {
            calendar.add(java.util.Calendar.DAY_OF_YEAR, 7);
        } else if (due.equals("today") || due.equals("tonight") || due.equals("this evening")) {
            // Keep the received date.
        } else {
            String day = due.replace("by ", "").replace("on ", "");
            int target = dayOfWeek(day);
            if (target < 0) return 0L;
            int delta = (target - calendar.get(java.util.Calendar.DAY_OF_WEEK) + 7) % 7;
            if (delta == 0) delta = 7;
            calendar.add(java.util.Calendar.DAY_OF_YEAR, delta);
        }
        return calendar.getTimeInMillis();
    }

    private static int dayOfWeek(String day) {
        switch (day) {
            case "sunday": return java.util.Calendar.SUNDAY;
            case "monday": return java.util.Calendar.MONDAY;
            case "tuesday": return java.util.Calendar.TUESDAY;
            case "wednesday": return java.util.Calendar.WEDNESDAY;
            case "thursday": return java.util.Calendar.THURSDAY;
            case "friday": return java.util.Calendar.FRIDAY;
            case "saturday": return java.util.Calendar.SATURDAY;
            default: return -1;
        }
    }
}

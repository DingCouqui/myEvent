package dev.myevent.command;

import dev.myevent.domain.EventCode;

import java.util.Locale;

/** Expand only the event slot. The original handlers still validate every other argument. */
final class EventArguments {
    private EventArguments() {}

    static String[] expand(String action, String[] args, EventCode selected) {
        if (selected == null) return args;
        boolean point = action.equals("point");
        if (point && args.length < 2) return args;
        int slot = point ? 2 : 1;
        String key = point ? "point " + args[1].toLowerCase(Locale.ROOT) : action;
        int count = args.length - slot;
        String first = count > 0 ? args[slot] : "";
        boolean placeholder = first.equals(".");
        boolean insert;
        switch (key) {
            case "info", "copy", "book", "share", "launch", "close", "pause", "resume", "cancel",
                    "end", "start", "status", "stock", "point list" -> insert = count == 0;
            case "join" -> insert = count == 0 || first.equalsIgnoreCase("confirm");
            case "delete" -> insert = count == 1 && first.equalsIgnoreCase("confirm");
            case "invite", "result" -> insert = count == 1;
            case "deposit", "withdraw" -> insert = count == 2;
            case "rank" -> insert = count == 1 || count == 2 && !isCode(first);
            case "source" -> insert = count == 0 || first.equalsIgnoreCase("run") || count == 1 && !isCode(first);
            case "rename", "point box", "point remove" -> insert = count == 1 || !isCode(first);
            case "point sphere" -> insert = count == 2 || !isCode(first);
            // Some lowercase keywords are also valid Crockford codes. Reserve their
            // exact lowercase spelling for options and keep canonical codes explicit.
            case "edit", "publish", "rule", "point test" -> insert = !isCode(first) || switch (first) {
                case "sphere", "strict", "invite", "shared", "finish", "places" -> true;
                default -> false;
            };
            default -> { return args; }
        }
        if (!insert && !placeholder) return args;
        String[] expanded = java.util.Arrays.copyOf(args, args.length + (placeholder ? 0 : 1));
        if (!placeholder) System.arraycopy(args, slot, expanded, slot + 1, count);
        expanded[slot] = selected.value();
        return expanded;
    }

    private static boolean isCode(String value) {
        try {
            EventCode.parse(value);
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}

package dev.myevent.command;

import dev.myevent.domain.Goal;
import dev.myevent.domain.PositionGroups;
import dev.myevent.domain.RulePlan;
import dev.myevent.domain.Run.Mode;
import dev.myevent.domain.Run.Rules;
import dev.myevent.domain.Run.Shape;
import dev.myevent.domain.collection.Layout;

import java.util.HashSet;
import java.util.Locale;

final class PublishOptions {
    private PublishOptions() {}

    static Rules parse(String[] args) {
        int index = 2;
        Layout layout = null;
        if (index < args.length && args[index].equalsIgnoreCase("grid")) {
            layout = Layout.GRID;
            index++;
        } else if (index < args.length && args[index].equalsIgnoreCase("list")) {
            if (++index >= args.length) throw new IllegalArgumentException();
            layout = Layout.list(Integer.parseInt(args[index++]));
        }
        Mode mode = layout == null ? Mode.ALL : Mode.STANDARD;
        Goal goal = Goal.NONE;
        Shape shape = Shape.ALL;
        boolean strict = false, invite = false, late = true;
        int capacity = 100;
        long duration = 0, personal = 0;
        var seen = new HashSet<String>();
        while (index < args.length) {
            String key = args[index++].toLowerCase(Locale.ROOT);
            if (!seen.add(key)) throw new IllegalArgumentException();
            switch (key) {
                case "sphere", "box" -> {
                    if (shape != Shape.ALL) throw new IllegalArgumentException();
                    shape = Shape.valueOf(key.toUpperCase(Locale.ROOT));
                }
                case "shared", "individual" -> {
                    if (mode != Mode.STANDARD) throw new IllegalArgumentException();
                    mode = Mode.valueOf(key.toUpperCase(Locale.ROOT));
                }
                case "set", "pattern" -> {
                    if (index >= args.length || !(goal instanceof Goal.None)) throw new IllegalArgumentException();
                    String value = args[index++].toLowerCase(Locale.ROOT);
                    goal = key.equals("set") ? new Goal.Count(Integer.parseInt(value)) : PositionGroups.expand(layout, value);
                }
                case "invite" -> invite = true;
                case "strict" -> strict = true;
                case "early" -> late = false;
                case "capacity", "duration", "personal" -> {
                    if (index >= args.length) throw new IllegalArgumentException();
                    int value = Integer.parseInt(args[index++]);
                    if (value <= 0) throw new IllegalArgumentException();
                    if (key.equals("capacity")) capacity = value;
                    else if (key.equals("duration")) duration = value * 1000L;
                    else personal = value * 1000L;
                }
                default -> throw new IllegalArgumentException();
            }
        }
        return new Rules(layout, mode, shape, strict, invite, late, capacity, duration, personal, RulePlan.v1(goal));
    }
}

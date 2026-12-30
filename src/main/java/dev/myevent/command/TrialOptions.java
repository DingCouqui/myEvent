package dev.myevent.command;

import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.collection.Layout;

import java.util.Locale;
import java.util.Optional;

/** Grammar after the code: [list <count> | grid] [sphere | box] [strict]. */
record TrialOptions(Optional<Layout> layout, Shape shape, boolean strict) {
    enum Shape { ALL, SPHERE, BOX }

    static TrialOptions parse(String[] args) {
        int next = 3;
        Optional<Layout> layout = Optional.empty();
        if (next < args.length && args[next].equalsIgnoreCase("grid")) {
            layout = Optional.of(Layout.GRID);
            next++;
        } else if (next < args.length && args[next].equalsIgnoreCase("list")) {
            if (++next == args.length) throw new IllegalArgumentException("Missing list size");
            layout = Optional.of(Layout.list(Integer.parseInt(args[next++])));
        }
        Shape shape = Shape.ALL;
        if (next < args.length && !args[next].equalsIgnoreCase("strict")) {
            shape = switch (args[next++].toLowerCase(Locale.ROOT)) {
                case "sphere" -> Shape.SPHERE;
                case "box" -> Shape.BOX;
                default -> throw new IllegalArgumentException("Unknown checkpoint filter");
            };
        }
        boolean strict = next < args.length && args[next].equalsIgnoreCase("strict");
        if (strict) next++;
        if (next != args.length) throw new IllegalArgumentException("Unexpected trial arguments");
        return new TrialOptions(layout, shape, strict);
    }

    boolean accepts(Checkpoint point) {
        return switch (shape) {
            case ALL -> true;
            case SPHERE -> point.region().radius() > 0;
            case BOX -> point.region().radius() == 0;
        };
    }
}

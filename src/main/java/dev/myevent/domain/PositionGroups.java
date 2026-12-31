package dev.myevent.domain;

import dev.myevent.domain.collection.Layout;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.function.IntUnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Position selection helpers. Saved groups contain only explicit one-based slots. */
public final class PositionGroups {
    private PositionGroups() {}

    public static Goal.Pattern expand(Layout layout, String expression) {
        var groups = new ArrayList<Set<Integer>>();
        for (String part : expression.split("[+]", -1)) {
            switch (part) {
                case "rows", "columns" -> {
                    requireGrid(layout);
                    boolean rows = part.equals("rows");
                    int count = rows ? layout.rows() : layout.columns();
                    if (count > Goal.Pattern.MAX_GROUPS || layout.size() > Goal.Pattern.MAX_SLOTS) {
                        throw new IllegalArgumentException("Grid too large");
                    }
                    for (int i = 1; i <= count; i++) {
                        int fixed = i;
                        groups.add(rows ? line(layout.columns(), c -> layout.position(fixed, c))
                                : line(layout.rows(), r -> layout.position(r, fixed)));
                    }
                }
                case "main", "anti", "diagonals" -> {
                    requireGrid(layout);
                    int n = layout.rows();
                    if (n != layout.columns() || n > Goal.Pattern.MAX_SLOTS) {
                        throw new IllegalArgumentException("Expected a square grid");
                    }
                    if (!part.equals("anti")) groups.add(line(n, i -> layout.position(i, i)));
                    if (!part.equals("main")) groups.add(line(n, i -> layout.position(i, n + 1 - i)));
                }
                default -> groups.add(parseGroup(part));
            }
            if (groups.size() > Goal.Pattern.MAX_GROUPS) throw new IllegalArgumentException("Too many groups");
        }
        return new Goal.Pattern(groups);
    }

    private static void requireGrid(Layout layout) {
        if (layout == null || layout.columns() == 1) throw new IllegalArgumentException("Grid required");
    }

    private static Set<Integer> line(int length, IntUnaryOperator slot) {
        return IntStream.rangeClosed(1, length).map(slot).boxed().collect(Collectors.toSet());
    }

    private static Set<Integer> parseGroup(String text) {
        var group = new HashSet<Integer>();
        for (String token : text.split(",", -1)) {
            if (!group.add(Integer.parseInt(token))) throw new IllegalArgumentException("Duplicate slot");
        }
        return group;
    }

    public static String encode(Goal.Pattern pattern) {
        return pattern.groups().stream().map(group -> group.stream().sorted().map(String::valueOf)
                .collect(Collectors.joining(","))).collect(Collectors.joining("+"));
    }

    public static Goal.Pattern decode(String text) {
        return new Goal.Pattern(Arrays.stream(text.split("[+]", -1)).map(PositionGroups::parseGroup).toList());
    }
}

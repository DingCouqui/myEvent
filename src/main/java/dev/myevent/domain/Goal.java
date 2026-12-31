package dev.myevent.domain;

import dev.myevent.domain.collection.Layout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Each assigned slot represents one distinct target. Groups are numbered in declaration order. */
public sealed interface Goal {
    Goal NONE = new None();

    void validate(Layout layout);
    Match evaluate(Set<Integer> reached);

    record Match(boolean satisfied, List<Integer> groups) {
        static final Match MISS = new Match(false, List.of());

        public Match {
            groups = List.copyOf(groups);
        }
    }

    record None() implements Goal {
        public void validate(Layout layout) {}
        public Match evaluate(Set<Integer> reached) { return Match.MISS; }
    }

    record Timer(String from, String to) implements Goal {
        public Timer {
            if (!from.matches("[A-Za-z][A-Za-z0-9_]{0,31}") || !to.matches("[A-Za-z][A-Za-z0-9_]{0,31}")
                    || from.equalsIgnoreCase(to)) throw new IllegalArgumentException();
        }

        public void validate(Layout layout) {
            if (layout.size() < 2) throw new IllegalArgumentException();
        }

        public Match evaluate(Set<Integer> reached) {
            return new Match(reached.contains(1) && reached.contains(2), List.of());
        }
    }

    record Count(int minimum) implements Goal {
        public Count {
            if (minimum < 1) throw new IllegalArgumentException("Expected a positive threshold");
        }

        public void validate(Layout layout) {
            if (minimum > layout.size()) throw new IllegalArgumentException("Unreachable threshold");
        }

        public Match evaluate(Set<Integer> reached) {
            return new Match(reached.size() >= minimum, List.of());
        }
    }

    record Pattern(List<Set<Integer>> groups) implements Goal {
        public static final int MAX_GROUPS = 64;
        public static final int MAX_SLOTS = 1024;

        public Pattern {
            if (groups.isEmpty() || groups.size() > MAX_GROUPS) throw new IllegalArgumentException("Group count");
            int remaining = MAX_SLOTS;
            var seen = new HashSet<Set<Integer>>();
            var copy = new ArrayList<Set<Integer>>();
            for (var group : groups) {
                if (group.isEmpty() || group.size() > remaining) throw new IllegalArgumentException("Group size");
                remaining -= group.size();
                var slots = Collections.unmodifiableSortedSet(new TreeSet<>(group));
                if (slots.stream().anyMatch(i -> i < 1) || !seen.add(slots)) {
                    throw new IllegalArgumentException("Invalid slot or duplicate group");
                }
                copy.add(slots);
            }
            groups = List.copyOf(copy);
        }

        public void validate(Layout layout) {
            for (var group : groups) {
                for (int slot : group) {
                    if (slot > layout.size()) throw new IllegalArgumentException("Slot outside layout");
                }
            }
        }

        public Match evaluate(Set<Integer> reached) {
            var matches = new ArrayList<Integer>();
            for (int i = 0; i < groups.size(); i++) {
                if (reached.containsAll(groups.get(i))) matches.add(i + 1);
            }
            return new Match(!matches.isEmpty(), matches);
        }
    }
}

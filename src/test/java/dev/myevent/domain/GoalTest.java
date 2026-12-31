package dev.myevent.domain;

import dev.myevent.domain.collection.Layout;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class GoalTest {
    @Test
    void allTwelveGroupsRequireEverySlotAndShareTheCenter() {
        var rule = PositionGroups.expand(Layout.GRID, "rows+columns+diagonals");
        assertEquals(12, rule.groups().size());
        assertEquals(Set.of(1, 7, 13, 19, 25), rule.groups().get(10));
        assertEquals(Set.of(5, 9, 13, 17, 21), rule.groups().get(11));
        for (int i = 0; i < 12; i++) {
            var line = rule.groups().get(i);
            assertEquals(5, line.size());
            for (int slot : line) {
                var reached = new HashSet<>(line);
                reached.remove(slot);
                assertFalse(rule.evaluate(reached).satisfied());
                reached.add(slot);
                assertEquals(List.of(i + 1), rule.evaluate(reached).groups());
            }
        }
        var both = new HashSet<>(Set.of(1, 7, 19, 25, 5, 9, 17, 21));
        assertFalse(rule.evaluate(both).satisfied());
        both.add(13);
        assertEquals(List.of(11, 12), rule.evaluate(both).groups());
        assertEquals(rule, PositionGroups.decode(PositionGroups.encode(rule)));
    }

    @Test
    void arbitraryGroupsAndDifferentLayoutsAreIndependentOfGameNames() {
        var rule = PositionGroups.expand(Layout.list(8), "1,2,6+3,5,8");
        assertFalse(rule.evaluate(Set.of(1, 2, 3, 5)).satisfied());
        assertEquals(List.of(2), rule.evaluate(Set.of(3, 5, 8)).groups());
        assertEquals(List.of(1), rule.evaluate(Set.of(6, 2, 1, 4)).groups());
        var rectangle = PositionGroups.expand(new Layout(2, 3), "rows+columns");
        assertEquals(List.of(Set.of(1, 2, 3), Set.of(4, 5, 6), Set.of(1, 4), Set.of(2, 5), Set.of(3, 6)),
                rectangle.groups());
        var slots = new HashSet<>(Set.of(2, 3));
        var input = new ArrayList<Set<Integer>>(List.of(slots));
        var copy = new Goal.Pattern(input);
        input.clear();
        slots.clear();
        assertTrue(copy.evaluate(Set.of(2, 3)).satisfied());
    }

    @Test
    void setCountsDistinctTargetsOnlyAndNoGoalNeverFinishes() {
        var goal = new Goal.Count(3);
        goal.validate(Layout.list(8));
        var reached = new HashSet<>(List.of(2, 2, 5));
        assertFalse(goal.evaluate(reached).satisfied());
        reached.add(8);
        assertTrue(goal.evaluate(reached).satisfied());
        reached.add(1);
        assertTrue(goal.evaluate(reached).satisfied());
        assertFalse(Goal.NONE.evaluate(reached).satisfied());
    }

    @Test
    void invalidOrExcessiveRulesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Goal.Count(0));
        assertThrows(IllegalArgumentException.class, () -> new Goal.Count(4).validate(Layout.list(3)));
        for (String invalid : List.of("", "1+", "1,,4", "1,1", "1,0", "-2", "2,3+3,2", "rows+rows",
                "main+diagonals", "1+26", "1,foo", "2147483648")) {
            assertThrows(IllegalArgumentException.class,
                    () -> PositionGroups.expand(Layout.GRID, invalid).validate(Layout.GRID), invalid);
        }
        assertThrows(IllegalArgumentException.class, () -> PositionGroups.expand(null, "columns"));
        assertThrows(IllegalArgumentException.class, () -> PositionGroups.expand(Layout.list(8), "rows"));
        assertThrows(IllegalArgumentException.class, () -> PositionGroups.expand(new Layout(2, 3), "anti"));
        assertThrows(IllegalArgumentException.class, () -> new Goal.Pattern(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Goal.Pattern(List.of(Set.of())));
        assertThrows(IllegalArgumentException.class, () -> new Goal.Pattern(
                IntStream.rangeClosed(1, 65).mapToObj(Set::of).toList()));
        assertThrows(IllegalArgumentException.class, () -> PositionGroups.expand(new Layout(32, 32), "rows+columns"));
    }
}

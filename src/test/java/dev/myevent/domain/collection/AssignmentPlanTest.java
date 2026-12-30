package dev.myevent.domain.collection;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalInt;
import java.util.Random;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.IntStream;

import static dev.myevent.domain.collection.AssignmentPlan.Scope.*;
import static org.junit.jupiter.api.Assertions.*;

class AssignmentPlanTest {
    private static final RandomGenerator UNUSED = () -> {
        throw new AssertionError("This stage must not consume randomness");
    };
    private static final List<Integer> IDS = IntStream.rangeClosed(1, 40).boxed().toList();

    @Test
    void firstOccurrenceDefinesIdentityBeforeFiltering() {
        record Candidate(String id, boolean enabled) {}
        var input = List.of(new Candidate("B", true), new Candidate("A", false),
                new Candidate("B", false), new Candidate("C", true), new Candidate("A", true));
        var pool = TargetPool.collect(input, Candidate::id, Candidate::enabled);
        assertEquals(List.of("B", "C"), pool.ids());
        assertThrows(NullPointerException.class, () -> TargetPool.collect(input, ignored -> null, item -> true));
        assertThrows(NullPointerException.class, () -> TargetPool.of(Collections.singletonList(null)));
    }

    @Test
    void filteredDistinctCountsControlGridCapacity() {
        var input = new ArrayList<>(IDS);
        input.addAll(IDS);
        var plan = AssignmentPlan.standard(Layout.GRID);
        for (int count : List.of(0, 24, 25, 40)) {
            var pool = TargetPool.collect(input, Function.identity(), id -> id <= count);
            assertEquals(count, pool.ids().size());
            if (count < 25) {
                assertThrows(IllegalArgumentException.class, () -> plan.prepare(pool, UNUSED));
            } else {
                var group = plan.prepare(pool, new Random(17));
                var assignment = group.newAssignment(new Random(23));
                assertEquals(25, assignment.ids().size());
                assertEquals(25, new HashSet<>(assignment.ids()).size());
                assertTrue(pool.ids().containsAll(assignment.ids()));
                if (count == 25) assertTrue(assignment.ids().containsAll(pool.ids()));
            }
        }
    }

    @Test
    void allTargetsCanBeAssignedWithoutSamplingOrShuffle() {
        var list = Layout.list(8);
        var pool = TargetPool.of(IDS.subList(0, 8));
        var assignment = new AssignmentPlan(list, NONE, NONE).prepare(pool, UNUSED).newAssignment(UNUSED);
        assertEquals(pool.ids(), assignment.ids());
        assertEquals(8, assignment.targetAt(list.position(8, 1)));
        assertEquals(OptionalInt.empty(), assignment.positionOf(9));
        assertThrows(IllegalArgumentException.class,
                () -> new AssignmentPlan(list, NONE, NONE).prepare(TargetPool.of(IDS), UNUSED));
        assertEquals(List.of("one"), TargetPool.of(List.of("one")).select(1, UNUSED).ids());
    }

    @Test
    void selectionKeepsInputOrderAndShufflingPreservesMembership() {
        var source = new ArrayList<>(IDS.reversed());
        var pool = TargetPool.of(source);
        source.clear();
        for (int seed = 0; seed < 100; seed++) {
            int count = 1 + seed % 40;
            var subset = pool.select(count, new Random(seed));
            assertEquals(count, subset.ids().size());
            assertEquals(pool.ids().stream().filter(subset.ids()::contains).toList(), subset.ids());
            var shuffled = subset.shuffle(new Random(seed));
            assertEquals(count, shuffled.ids().size());
            assertEquals(new HashSet<>(subset.ids()), new HashSet<>(shuffled.ids()));
            assertEquals(shuffled.ids(), pool.select(count, new Random(seed)).shuffle(new Random(seed)).ids());
        }
        assertEquals(IDS.reversed(), pool.ids());
        assertThrows(UnsupportedOperationException.class, () -> pool.ids().clear());
    }

    @Test
    void standardSharesTheSampleButShufflesEachCopyIndependently() {
        var prepared = AssignmentPlan.standard(Layout.GRID).prepare(TargetPool.of(IDS), new Random(45));
        var shared = List.copyOf(prepared.base().ids());
        var first = prepared.newAssignment(new EdgeRandom(false));
        var second = prepared.newAssignment(new EdgeRandom(true));
        assertEquals(shared, second.ids());
        assertNotEquals(second.ids(), first.ids());
        assertEquals(new HashSet<>(first.ids()), new HashSet<>(second.ids()));
        assertEquals(shared, prepared.base().ids());
        assertEquals(first.ids(), prepared.newAssignment(new EdgeRandom(false)).ids());
    }

    @Test
    void sharedOrderNeverDrawsAgainAndIndividualSampleCanVary() {
        var pool = TargetPool.of(IDS);
        var shared = new AssignmentPlan(Layout.GRID, SHARED, SHARED).prepare(pool, new Random(71));
        assertEquals(shared.base().ids(), shared.newAssignment(UNUSED).ids());
        assertEquals(shared.newAssignment(UNUSED).ids(), shared.newAssignment(UNUSED).ids());
        var individual = new AssignmentPlan(Layout.list(3), INDIVIDUAL, INDIVIDUAL).prepare(pool, UNUSED);
        assertEquals(IDS, individual.base().ids());
        assertEquals(List.of(38, 39, 40), individual.newAssignment(new EdgeRandom(true)).ids());
        var first = individual.newAssignment(new EdgeRandom(false));
        assertEquals(java.util.Set.of(1, 2, 3), new HashSet<>(first.ids()));
        assertNotEquals(List.of(1, 2, 3), first.ids());
    }

    @Test
    void assignmentCanBeRestoredFromOrderedIdsWithoutSeed() {
        var original = AssignmentPlan.standard(Layout.GRID)
                .prepare(TargetPool.of(IDS), new Random(2)).newAssignment(new Random(3));
        var saved = new ArrayList<>(original.ids());
        var restored = new Assignment<>(Layout.GRID, saved);
        saved.clear();
        assertEquals(original.ids(), restored.ids());
        assertEquals(13, Layout.GRID.position(3, 3));
        for (int pos = 1; pos <= 25; pos++) {
            assertEquals(OptionalInt.of(pos), restored.positionOf(original.targetAt(pos)));
        }
        assertThrows(UnsupportedOperationException.class, () -> restored.ids().clear());
        assertThrows(IndexOutOfBoundsException.class, () -> restored.targetAt(0));
        assertThrows(IndexOutOfBoundsException.class, () -> restored.targetAt(26));
        assertThrows(IndexOutOfBoundsException.class, () -> Layout.GRID.position(1, 6));
        assertThrows(IndexOutOfBoundsException.class, () -> Layout.GRID.position(0, 1));
    }

    @Test
    void rejectsInvalidSizesLayoutsDuplicateIdsAndIncompatibleScopes() {
        var pool = TargetPool.of(IDS);
        for (int count : List.of(-1, 0, 41, Integer.MAX_VALUE)) {
            assertThrows(IllegalArgumentException.class, () -> pool.select(count, UNUSED));
        }
        assertThrows(IllegalArgumentException.class, () -> Layout.list(0));
        assertThrows(IllegalArgumentException.class, () -> new Layout(1, -2));
        assertThrows(IllegalArgumentException.class, () -> new Layout(Integer.MAX_VALUE, 2));
        assertThrows(IllegalArgumentException.class, () -> new Assignment<>(Layout.list(2), List.of(1, 1)));
        assertThrows(IllegalArgumentException.class, () -> new Assignment<>(Layout.list(2), List.of(1)));
        assertThrows(IllegalArgumentException.class, () -> new Assignment<>(Layout.GRID, IDS));
        assertThrows(IllegalArgumentException.class, () -> new AssignmentPlan(Layout.GRID, INDIVIDUAL, SHARED));
    }

    /** Exercise extreme valid choices without relying on two random permutations differing. */
    private record EdgeRandom(boolean high) implements RandomGenerator {
        @Override public int nextInt(int bound) { return high ? bound - 1 : 0; }
        @Override public long nextLong() { throw new AssertionError("Unexpected unbounded draw"); }
    }
}

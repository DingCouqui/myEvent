package dev.myevent.domain;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RegionTest {
    private final UUID world = UUID.randomUUID();
    private final Position origin = new Position(0, 0, 0);

    private static Position p(double x) {
        return new Position(x, 0.5, 0.5);
    }

    @Test
    void closedBoxHandlesReverseCornersParallelSegmentsAndSameBlockEntry() {
        var box = Region.blocks(world, new Position(2, 1, 1), origin);
        assertTrue(box.entered(p(-10), p(6)));
        assertTrue(box.entered(p(4), p(3)));
        assertFalse(box.entered(p(1), p(-1)));
        assertFalse(box.entered(p(0), p(0)));
        assertFalse(box.entered(new Position(-10, 3, 1), new Position(20, 3, 1)));
        assertTrue(box.entered(new Position(1, -2, 1), new Position(1, 5, 1)));
        var sphere = Region.sphere(world, p(0.5), 0.25);
        assertTrue(sphere.entered(p(0.1), p(0.4)));
        assertTrue(sphere.entered(p(-20), p(20)));
        assertFalse(sphere.entered(p(0.5), p(2)));
        assertTrue(sphere.entered(new Position(0, 0.75, 0.5), new Position(1, 0.75, 0.5)));
        assertFalse(sphere.entered(new Position(0, 0.76, 0.5), new Position(1, 0.76, 0.5)));
    }

    @Test
    void overlapUsesShapeAndWorldAndRejectsUnsafeExtents() {
        var box = Region.blocks(world, origin, origin);
        assertTrue(box.overlaps(Region.blocks(world, p(1), p(1))));
        assertTrue(box.overlaps(Region.sphere(world, p(-1), 1)));
        assertFalse(Region.sphere(world, new Position(-1, -1, -1), 1).overlaps(box));
        assertFalse(Region.sphere(UUID.randomUUID(), origin, 1).overlaps(box));
        assertTrue(Region.sphere(world, p(1), 1).overlaps(Region.sphere(world, p(3), 1)));
        for (double radius : new double[]{0, -1, Double.NaN, Double.POSITIVE_INFINITY, 129}) {
            assertThrows(IllegalArgumentException.class, () -> Region.sphere(world, origin, radius));
        }
        assertThrows(IllegalArgumentException.class, () -> Region.blocks(world, origin, p(10000)));
    }

    @Test
    void indexMatchesBruteForceAcrossNegativeAndPositiveChunkBoundaries() {
        var random = new Random(42);
        var points = new ArrayList<Checkpoint>();
        for (int i = 0; i < 100; i++) {
            var a = new Position(random.nextInt(-100, 100), 0, random.nextInt(-100, 100));
            points.add(new Checkpoint("P" + i, i % 2 == 0 ? Region.sphere(world, a, 9) : Region.blocks(world, a, a)));
        }
        var index = new RegionIndex(points);
        for (int i = 0; i < 500; i++) {
            var from = new Position(random.nextInt(-150, 151), 0, random.nextInt(-150, 151));
            var to = new Position(random.nextInt(-150, 151), 0, random.nextInt(-150, 151));
            var candidates = index.candidates(world, from, to);
            for (var point : points) {
                if (point.region().entered(from, to)) assertTrue(candidates.contains(point));
            }
        }
    }

    @Test
    void trialsAreIndependentAndOnlyFirstHitAndViolationCount() {
        var points = List.of(new Checkpoint("A", Region.sphere(world, p(-16), 3)),
                new Checkpoint("B", Region.blocks(world, p(32), p(34))));
        var trial = new Trial(points, true);
        var other = new Trial(points, false);
        List<String> hits = new ArrayList<>();
        trial.move(UUID.randomUUID(), p(-40), p(50), hit -> fail());
        trial.move(world, p(-10000), p(50), hit -> fail());
        assertEquals(1, trial.skipped());
        assertTrue(trial.teleport("COMMAND"));
        assertFalse(trial.teleport("PLUGIN"));
        assertEquals("COMMAND", trial.violation());
        assertFalse(other.teleport("COMMAND"));
        trial.move(world, p(-40), p(50), hit -> hits.add(hit.name()));
        trial.move(world, p(50), p(-40), hit -> fail());
        assertEquals(List.of("A", "B"), hits);
        assertEquals(0, other.count());
    }
}

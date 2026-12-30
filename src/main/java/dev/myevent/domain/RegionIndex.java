package dev.myevent.domain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static dev.myevent.domain.Region.chunk;

/** Immutable after construction. Traverse chunk columns, clipping the Z range to each column. */
public final class RegionIndex {
    private final Map<UUID, Map<Long, List<Checkpoint>>> worlds = new HashMap<>();

    public RegionIndex(List<Checkpoint> points) {
        for (var point : points) {
            Region r = point.region();
            var grid = worlds.computeIfAbsent(r.world(), ignored -> new HashMap<>());
            for (int x = chunk(r.a().x() - r.radius()); x <= chunk(r.b().x() + r.radius()); x++) {
                for (int z = chunk(r.a().z() - r.radius()); z <= chunk(r.b().z() + r.radius()); z++) {
                    grid.computeIfAbsent(key(x, z), ignored -> new ArrayList<>()).add(point);
                }
            }
        }
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    public Set<Checkpoint> candidates(UUID world, Position from, Position to) {
        var grid = worlds.get(world);
        if (grid == null) return Set.of();
        Position left = from.x() <= to.x() ? from : to;
        Position right = left == from ? to : from;
        int start = chunk(left.x()), end = chunk(right.x());
        if (end - start + Math.abs(chunk(right.z()) - chunk(left.z())) > 64) {
            throw new IllegalArgumentException("Movement spans too many chunks");
        }
        double dx = right.x() - left.x(), dz = right.z() - left.z();
        Set<Checkpoint> result = null;
        double z0 = left.z();
        for (int x = start; x <= end; x++) {
            double z1 = x == end ? right.z() : left.z() + dz * ((x + 1) * 16.0 - left.x()) / dx;
            for (int z = chunk(Math.min(z0, z1)); z <= chunk(Math.max(z0, z1)); z++) {
                var bucket = grid.get(key(x, z));
                if (bucket == null) continue;
                if (result == null) result = new LinkedHashSet<>();
                result.addAll(bucket);
            }
            z0 = z1;
        }
        return result == null ? Set.of() : result;
    }
}

package dev.myevent.domain;

import java.util.Objects;
import java.util.UUID;

/** Closed sphere (a = b = center) or closed box (a = minimum, b = maximum, radius = 0). */
public record Region(UUID world, Position a, Position b, double radius) {
    public Region {
        Objects.requireNonNull(world);
        if (radius == 0) {
            if (a.x() >= b.x() || a.y() >= b.y() || a.z() >= b.z()) throw new IllegalArgumentException("Box");
        } else if (!(radius > 0 && radius <= 128) || !a.equals(b)) {
            throw new IllegalArgumentException("Radius");
        }
        long columns = chunk(b.x() + radius) - chunk(a.x() - radius) + 1L;
        long rows = chunk(b.z() + radius) - chunk(a.z() - radius) + 1L;
        if (columns * rows > 324) throw new IllegalArgumentException("Region covers too many chunks");
    }

    public static Region blocks(UUID world, Position first, Position second) {
        return new Region(world, new Position(Math.min(first.x(), second.x()), Math.min(first.y(), second.y()),
                Math.min(first.z(), second.z())), new Position(Math.max(first.x(), second.x()) + 1,
                Math.max(first.y(), second.y()) + 1, Math.max(first.z(), second.z()) + 1), 0);
    }

    public static Region sphere(UUID world, Position center, double radius) {
        return new Region(world, center, center, radius);
    }

    static int chunk(double coordinate) {
        return (int) Math.floor(coordinate / 16);
    }

    public boolean overlaps(Region other) {
        if (!world.equals(other.world)) return false;
        if (radius > 0 && other.radius > 0) {
            double r = radius + other.radius;
            return a.distanceSquared(other.a) <= r * r;
        }
        if (radius > 0) return other.overlaps(this);
        if (other.radius > 0) {
            Position p = other.a;
            return Position.squared(p.x() - Math.clamp(p.x(), a.x(), b.x()),
                    p.y() - Math.clamp(p.y(), a.y(), b.y()),
                    p.z() - Math.clamp(p.z(), a.z(), b.z())) <= other.radius * other.radius;
        }
        return a.x() <= other.b.x() && b.x() >= other.a.x()
                && a.y() <= other.b.y() && b.y() >= other.a.y()
                && a.z() <= other.b.z() && b.z() >= other.a.z();
    }

    public boolean contains(Position point) {
        if (radius > 0) return a.distanceSquared(point) <= radius * radius;
        return point.x() >= a.x() && point.x() <= b.x()
                && point.y() >= a.y() && point.y() <= b.y()
                && point.z() >= a.z() && point.z() <= b.z();
    }

    public boolean entered(Position from, Position to) {
        if (contains(from) || from.equals(to)) return false;
        if (contains(to)) return true;
        double dx = to.x() - from.x(), dy = to.y() - from.y(), dz = to.z() - from.z();
        if (radius > 0) {
            double x = a.x() - from.x(), y = a.y() - from.y(), z = a.z() - from.z();
            double t = Math.clamp((x * dx + y * dy + z * dz) / Position.squared(dx, dy, dz), 0, 1);
            return Position.squared(x - t * dx, y - t * dy, z - t * dz) <= radius * radius;
        }
        // Clip the movement segment against each pair of parallel faces.
        double[] interval = {0, 1};
        return clip(interval, from.x(), dx, a.x(), b.x())
                && clip(interval, from.y(), dy, a.y(), b.y())
                && clip(interval, from.z(), dz, a.z(), b.z());
    }

    private static boolean clip(double[] interval, double start, double delta, double low, double high) {
        if (delta == 0) return start >= low && start <= high;
        double enter = (low - start) / delta;
        double exit = (high - start) / delta;
        interval[0] = Math.max(interval[0], Math.min(enter, exit));
        interval[1] = Math.min(interval[1], Math.max(enter, exit));
        return interval[0] <= interval[1];
    }
}

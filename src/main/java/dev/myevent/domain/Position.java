package dev.myevent.domain;

public record Position(double x, double y, double z) {
    public Position {
        if (!(Math.abs(x) <= 31_000_000 && Math.abs(z) <= 31_000_000 && Math.abs(y) <= 31_000_000)) {
            throw new IllegalArgumentException("Invalid position");
        }
    }

    double distanceSquared(Position p) {
        return squared(x - p.x, y - p.y, z - p.z);
    }

    static double squared(double x, double y, double z) {
        return x * x + y * y + z * z;
    }
}

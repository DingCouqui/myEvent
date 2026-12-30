package dev.myevent.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** A private, transient run of a draft snapshot. No scores or rewards. */
public final class Trial {
    private final RegionIndex index;
    private final Set<String> completed = new HashSet<>();
    private final boolean strict;
    private String violation;
    private int skipped;

    public Trial(List<Checkpoint> points, boolean strict) {
        this.index = new RegionIndex(points);
        this.strict = strict;
    }

    public void move(UUID world, Position from, Position to, Consumer<Checkpoint> onHit) {
        if (from.equals(to)) return;
        Set<Checkpoint> candidates;
        try {
            candidates = index.candidates(world, from, to);
        } catch (IllegalArgumentException excessiveSpan) {
            skipped++;
            return;
        }
        for (var point : candidates) {
            if (!completed.contains(point.name()) && point.region().entered(from, to)) {
                completed.add(point.name());
                onHit.accept(point);
            }
        }
    }

    public boolean teleport(String cause) {
        if (!strict || violation != null) return false;
        violation = cause;
        return true;
    }

    public String violation() { return violation; }
    public int count() { return completed.size(); }
    public int skipped() { return skipped; }
}

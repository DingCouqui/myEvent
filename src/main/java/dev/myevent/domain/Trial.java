package dev.myevent.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/** Transient movement detector. Formal progress is committed separately by Participation. */
public final class Trial {
    private final RegionIndex index;
    private final Set<String> completed = new HashSet<>();
    private final boolean strict;
    private String violation;
    private int skipped;

    public Trial(List<Checkpoint> points, boolean strict) {
        this(new RegionIndex(points), strict);
    }

    public Trial(RegionIndex index, boolean strict) {
        this.index = index;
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

    public enum Crossing { NONE, START, FINISH, BOTH }

    public Crossing timedMove(UUID world, Position from, Position to, Goal.Timer timer, boolean armed) {
        if (from.equals(to) || completed.contains(timer.to())) return Crossing.NONE;
        boolean waiting = armed && !completed.contains(timer.from());
        boolean leave = false;
        boolean enter = false;
        try {
            for (var point : index.candidates(world, from, to)) {
                var region = point.region();
                if (point.name().equals(timer.from())) leave = region.contains(from) && !region.contains(to);
                if (point.name().equals(timer.to())) enter = region.entered(from, to);
            }
        } catch (IllegalArgumentException excessiveSpan) {
            skipped++;
            return Crossing.NONE;
        }
        if (waiting && !leave) return Crossing.NONE;
        if (waiting) completed.add(timer.from());
        if (enter) completed.add(timer.to());
        if (waiting) return enter ? Crossing.BOTH : Crossing.START;
        return enter ? Crossing.FINISH : Crossing.NONE;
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

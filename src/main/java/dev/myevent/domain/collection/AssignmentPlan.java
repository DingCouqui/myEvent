package dev.myevent.domain.collection;

import java.util.Objects;
import java.util.random.RandomGenerator;

/** Determines when each operation runs. No player state or random generator is retained. */
public record AssignmentPlan(Layout layout, Scope selection, Scope shuffle) {
    public enum Scope { NONE, SHARED, INDIVIDUAL }

    public AssignmentPlan {
        Objects.requireNonNull(layout);
        Objects.requireNonNull(selection);
        Objects.requireNonNull(shuffle);
        if (selection == Scope.INDIVIDUAL && shuffle == Scope.SHARED) {
            throw new IllegalArgumentException("Cannot share an order before selecting individual targets");
        }
    }

    public static AssignmentPlan standard(Layout layout) {
        return new AssignmentPlan(layout, Scope.SHARED, Scope.INDIVIDUAL);
    }

    /** Validate before consuming randomness, then prepare once per group of participants. */
    public <T> Prepared<T> prepare(TargetPool<T> pool, RandomGenerator random) {
        int available = pool.ids().size();
        if (available < layout.size() || (selection == Scope.NONE && available != layout.size())) {
            throw new IllegalArgumentException("Candidate count incompatible with layout");
        }
        if (selection == Scope.SHARED) pool = pool.select(layout.size(), random);
        if (shuffle == Scope.SHARED) pool = pool.shuffle(random);
        return new Prepared<>(this, pool);
    }

    public static final class Prepared<T> {
        private final AssignmentPlan plan;
        private final TargetPool<T> base;

        private Prepared(AssignmentPlan plan, TargetPool<T> base) {
            this.plan = plan;
            this.base = base;
        }

        public TargetPool<T> base() {
            return base;
        }

        /** Call once for a new allocation. Rejoining players must reuse the saved Assignment. */
        public Assignment<T> newAssignment(RandomGenerator random) {
            TargetPool<T> targets = base;
            if (plan.selection == Scope.INDIVIDUAL) targets = targets.select(plan.layout.size(), random);
            if (plan.shuffle == Scope.INDIVIDUAL) targets = targets.shuffle(random);
            return new Assignment<>(plan.layout, targets.ids());
        }
    }
}

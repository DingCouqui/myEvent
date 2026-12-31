package dev.myevent.domain;

import dev.myevent.domain.collection.Assignment;
import dev.myevent.domain.collection.AssignmentPlan;
import dev.myevent.domain.collection.Layout;
import dev.myevent.domain.collection.TargetPool;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import static dev.myevent.domain.collection.AssignmentPlan.Scope.*;

/** A published version and its effective time at the instant of a database operation. */
public record Run(long id, Draft draft, String host, State state, int epoch, Rules rules, long elapsed, String description) {
    public Run(long id, Draft draft, String host, State state, int epoch, Rules rules, long elapsed) {
        this(id, draft, host, state, epoch, rules, elapsed, "");
    }

    public enum State { PUBLISHED, RUNNING, PAUSED, COMPLETED, CANCELLED }
    public enum Mode { ALL, STANDARD, SHARED, INDIVIDUAL }
    public enum Shape {
        ALL, SPHERE, BOX;
        public boolean accepts(Checkpoint point) {
            return this == ALL || (this == SPHERE) == (point.region().radius() > 0);
        }
    }

    public record Rules(Layout layout, Mode mode, Shape shape, boolean strict, boolean inviteOnly,
                        boolean late, int capacity, long duration, long personal, RulePlan plan, Prizes prizes) {
        public Rules(Layout layout, Mode mode, Shape shape, boolean strict, boolean inviteOnly,
                     boolean late, int capacity, long duration, long personal, RulePlan plan) {
            this(layout, mode, shape, strict, inviteOnly, late, capacity, duration, personal, plan, Prizes.NONE);
        }

        public Rules(Layout layout, Mode mode, Shape shape, boolean strict, boolean inviteOnly,
                     boolean late, int capacity, long duration, long personal, Goal goal) {
            this(layout, mode, shape, strict, inviteOnly, late, capacity, duration, personal, RulePlan.forGoal(goal));
        }

        public Goal goal() { return plan.goal(); }

        public Rules bind(Layout resolved, RulePlan selected) {
            if (selected.goal() instanceof Goal.Timer) {
                if (mode != Mode.ALL) throw new IllegalArgumentException();
                resolved = Layout.list(2);
            }
            return new Rules(resolved, mode, shape, strict, inviteOnly, late, capacity, duration, personal,
                    selected.checked(resolved), prizes);
        }

        public Rules(Layout layout, Mode mode, Shape shape, boolean strict, boolean inviteOnly,
                     boolean late, int capacity, long duration, long personal) {
            this(layout, mode, shape, strict, inviteOnly, late, capacity, duration, personal, Goal.NONE);
        }

        public Rules {
            java.util.Objects.requireNonNull(plan);
            prizes.required(capacity);
            if (capacity < 1 || duration < 0 || personal < 0) throw new IllegalArgumentException();
        }

        public TargetPool<String> prepare(List<Checkpoint> points, RandomGenerator random) {
            var pool = TargetPool.collect(points, Checkpoint::name, shape::accepts);
            if (goal() instanceof Goal.Timer timer) {
                var endpoints = List.of(timer.from(), timer.to());
                if (!pool.ids().containsAll(endpoints)) throw new IllegalArgumentException();
                return TargetPool.of(endpoints);
            }
            var plan = switch (mode) {
                case ALL -> new AssignmentPlan(layout, NONE, NONE);
                case STANDARD -> AssignmentPlan.standard(layout);
                case SHARED -> new AssignmentPlan(layout, SHARED, SHARED);
                case INDIVIDUAL -> new AssignmentPlan(layout, INDIVIDUAL, INDIVIDUAL);
            };
            return plan.prepare(pool, random).base();
        }

        /** Shared operations have already run. Only apply the remaining personal steps. */
        public Assignment<String> allocate(List<String> saved, RandomGenerator random) {
            var plan = new AssignmentPlan(layout, mode == Mode.INDIVIDUAL ? INDIVIDUAL : NONE,
                    mode == Mode.STANDARD || mode == Mode.INDIVIDUAL ? INDIVIDUAL : NONE);
            return plan.prepare(TargetPool.of(saved), random).newAssignment(random);
        }
    }

    public boolean expired() {
        return rules.duration > 0 && elapsed >= rules.duration;
    }

    /** Armed but no departure yet. Never stored as a negative database timestamp. */
    public static final long WAITING = -1;

    public boolean timedOut(long started) {
        return started != WAITING && rules.personal > 0 && elapsed - started >= rules.personal;
    }

    public record Finish(long sequence, long finished, long elapsed, String target, String matchedGroups) {}

    public record Progress(Run run, UUID player, long started, Assignment<String> assignment,
                           Set<String> completed, String violation, Finish finish) {
        public long elapsed() {
            if (started == WAITING) return 0;
            return finish == null ? run.elapsed() - started : finish.elapsed();
        }
    }

    public record Active(Progress progress, RegionIndex remaining) {}
}

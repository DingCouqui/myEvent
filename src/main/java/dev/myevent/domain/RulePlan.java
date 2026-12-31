package dev.myevent.domain;

import dev.myevent.domain.collection.Layout;

import java.util.Objects;
import java.util.Set;

/** Frozen execution semantics. No source, event handles, random state or delivery capabilities. */
public record RulePlan(int modelVersion, Trigger trigger, Progress progress, Goal goal, Outcome outcome) {
    public enum Trigger { FIRST_ASSIGNED_ENTER, LEAVE_THEN_ENTER }
    public enum Progress { DISTINCT_TARGETS_PER_PLAYER_RUN }
    public enum Outcome { PROGRESS_ONLY, FIRST_FINISH }

    public RulePlan {
        if (modelVersion != (goal instanceof Goal.Timer ? 2 : 1) || trigger != triggerFor(goal)
                || progress != Progress.DISTINCT_TARGETS_PER_PLAYER_RUN
                || goal == null || outcome != outcomeFor(goal)) {
            throw new IllegalArgumentException("Invalid or unsupported rule plan");
        }
    }

    private static Trigger triggerFor(Goal goal) {
        return goal instanceof Goal.Timer ? Trigger.LEAVE_THEN_ENTER : Trigger.FIRST_ASSIGNED_ENTER;
    }

    private static Outcome outcomeFor(Goal goal) {
        return goal instanceof Goal.None ? Outcome.PROGRESS_ONLY : Outcome.FIRST_FINISH;
    }

    public static RulePlan forGoal(Goal goal) {
        if (goal instanceof Goal.Timer) {
            return new RulePlan(2, Trigger.LEAVE_THEN_ENTER, Progress.DISTINCT_TARGETS_PER_PLAYER_RUN,
                    goal, Outcome.FIRST_FINISH);
        }
        return v1(goal);
    }

    public static RulePlan v1(Goal goal) {
        return new RulePlan(1, triggerFor(goal), Progress.DISTINCT_TARGETS_PER_PLAYER_RUN,
                goal, outcomeFor(goal));
    }

    public RulePlan checked(Layout layout) {
        goal.validate(Objects.requireNonNull(layout));
        return this;
    }

    public Goal.Match evaluate(Set<Integer> reached) {
        return goal.evaluate(reached);
    }
}

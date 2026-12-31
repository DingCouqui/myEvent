package dev.myevent.repository;

import dev.myevent.domain.EventCode;
import dev.myevent.domain.Goal;
import dev.myevent.domain.PositionGroups;
import dev.myevent.domain.RulePlan;
import dev.myevent.domain.Run;
import dev.myevent.domain.Run.Finish;
import dev.myevent.domain.collection.Layout;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Only the transaction that changed an assignment may create a finish. */
final class FinishStore {
    private final RunStore store;

    FinishStore(RunStore store) {
        this.store = store;
    }

    void savePlan(long run, RulePlan plan) throws SQLException {
        switch (plan.goal()) {
            case Goal.None ignored -> {}
            case Goal.Timer ignored -> store.update("INSERT INTO run_conditions(run_id,threshold) VALUES(?,2)", run);
            case Goal.Count count -> store.update("INSERT INTO run_conditions(run_id,threshold) VALUES(?,?)",
                    run, count.minimum());
            case Goal.Pattern pattern -> store.update("INSERT INTO run_conditions(run_id,position_groups) VALUES(?,?)",
                    run, PositionGroups.encode(pattern));
        }
    }

    static RulePlan readPlan(ResultSet row, Layout layout) throws SQLException {
        // V4 stores only canonical Goal data. Never reinterpret it as source.
        Goal goal = Goal.NONE;
        if ("LEAVE_THEN_ENTER".equals(row.getString("trigger_kind"))) {
            if (layout.size() != 2 || row.getLong("threshold") != 2 || row.getString("position_groups") != null
                    || !"ALL".equals(row.getString("mode"))) throw new IllegalArgumentException("Invalid timed route");
            goal = EditorStore.decode(row.getString("goal"));
        } else if (row.getObject("condition_id") != null) {
            String groups = row.getString("position_groups");
            if (row.getObject("threshold") != null && groups == null) {
                goal = new Goal.Count(Math.toIntExact(row.getLong("threshold")));
            } else if (row.getObject("threshold") == null && groups != null
                    && groups.length() <= 11 * Goal.Pattern.MAX_SLOTS) {
                var pattern = PositionGroups.decode(groups);
                if (!groups.equals(PositionGroups.encode(pattern))) throw new IllegalArgumentException("Invalid V4 slots");
                goal = pattern;
            } else {
                throw new IllegalArgumentException("Invalid V4 condition");
            }
        }
        return RulePlan.forGoal(goal).checked(layout);
    }

    Finish evaluate(Run run, UUID player, long started, String target) throws SQLException {
        RulePlan plan = run.rules().plan();
        if (plan.outcome() == RulePlan.Outcome.PROGRESS_ONLY) return null;
        var slots = store.query("""
                SELECT slot FROM assignments WHERE run_id=? AND player=? AND reached_ms IS NOT NULL
                """, row -> row.getInt(1), run.id(), player);
        var match = plan.evaluate(Set.copyOf(slots));
        if (!match.satisfied()) return null;

        long sequence = store.count("SELECT COALESCE(MAX(sequence),0)+1 FROM finishes WHERE run_id=?", run.id());
        String groups = match.groups().stream().map(String::valueOf).collect(Collectors.joining(","));
        long elapsed = run.elapsed() - started;
        store.update("""
                INSERT INTO finishes(run_id,player,sequence,finished_ms,elapsed_ms,target,matched_groups)
                VALUES(?,?,?,?,?,?,?)
                """, run.id(), player, sequence, run.elapsed(), elapsed, target, groups);
        return new Finish(sequence, run.elapsed(), elapsed, target, groups);
    }

    static Finish read(ResultSet row) throws SQLException {
        if (row.getObject("sequence") == null) return null;
        return new Finish(row.getLong("sequence"), row.getLong("finished_ms"), row.getLong("elapsed_ms"),
                row.getString("target"), row.getString("matched_groups"));
    }

    Finish result(UUID player, EventCode code, long runId) throws SQLException {
        return store.query("""
                SELECT f.* FROM finishes f JOIN runs r ON r.id=f.run_id JOIN events e ON e.id=r.event_id
                WHERE e.code=? AND f.run_id=? AND f.player=?
                """, FinishStore::read, code.value(), runId, player)
                .stream().findFirst().orElseThrow(() -> new RunRepository.Rejected("noFinish"));
    }
}

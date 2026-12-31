package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Goal;
import dev.myevent.domain.RegionIndex;
import dev.myevent.domain.Run;
import dev.myevent.domain.Run.*;
import dev.myevent.domain.collection.Assignment;
import dev.myevent.repository.RunRepository.Rejected;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

public final class Participation {
    public record Status(Run run, boolean joined, Progress progress) {}
    public record Update(boolean saved, Finish finish) {
        private static final Update IGNORED = new Update(false, null);
    }
    private record Member(Long started, String violation, Finish finish) {}

    private final RunRepository runs;
    private final RunStore store;
    private final RandomGenerator random;
    private final CheckpointStore checkpoints;

    Participation(RunRepository runs, RandomGenerator random) {
        this.runs = runs;
        this.store = runs.store;
        this.random = random;
        this.checkpoints = new CheckpointStore(store.db);
    }

    private Member member(Run run, UUID player) throws SQLException {
        return store.query("""
                SELECT CASE WHEN p.started_ms IS NOT NULL AND ?=1 THEN
                    COALESCE((SELECT reached_ms FROM assignments a WHERE a.run_id=p.run_id
                        AND a.player=p.player AND a.slot=1), -1)
                    ELSE p.started_ms END,p.violation,f.sequence,f.finished_ms,f.elapsed_ms,f.target,f.matched_groups
                FROM participants p LEFT JOIN finishes f ON p.run_id=f.run_id AND p.player=f.player
                WHERE p.run_id=? AND p.player=?
                """, row -> new Member(row.getObject(1) == null ? null : row.getLong(1),
                row.getString(2), FinishStore.read(row)), run.rules().goal() instanceof Goal.Timer ? 1 : 0, run.id(), player)
                .stream().findFirst().orElse(null);
    }

    private void authorize(Run run, UUID player) throws SQLException {
        if (run.rules().inviteOnly() && !run.draft().owner().equals(player)
                && store.count("SELECT count(*) FROM invitations WHERE run_id=? AND player=?", run.id(), player) == 0) {
            throw new Rejected("inviteRequired");
        }
    }

    public Run preview(UUID player, EventCode code) throws SQLException {
        Run run = runs.current(code, runs.clock.now());
        authorize(run, player);
        if (member(run, player) != null) throw new Rejected("alreadyJoined");
        if (run.state() == State.PAUSED || (run.state() == State.RUNNING && !run.rules().late())) {
            throw new Rejected("registrationClosed");
        }
        if (store.count("SELECT count(*) FROM participants WHERE run_id=?", run.id()) >= run.rules().capacity()) {
            throw new Rejected("runFull");
        }
        return run;
    }

    public Run join(UUID player, EventCode code, long expected) throws SQLException {
        return join(player, code, expected, null);
    }

    public Run join(UUID player, EventCode code, long expected, String name) throws SQLException {
        return Database.transaction(store.db, () -> {
            Run run = preview(player, code);
            if (run.id() != expected) throw new Rejected("stalePreview");
            var base = store.query("SELECT target FROM run_targets WHERE run_id=? ORDER BY slot",
                    row -> row.getString(1), run.id());
            var assignment = run.rules().allocate(base, random);
            store.update("INSERT INTO participants(run_id,player,joined_at,display_name) VALUES(?,?,?,?)",
                    run.id(), player, System.currentTimeMillis(), name);
            store.saveTargets(run.id(), player, assignment.ids());
            return run;
        });
    }

    public Finish result(UUID player, EventCode code, long runId) throws SQLException {
        return runs.finishes.result(player, code, runId);
    }

    public Status status(UUID player, EventCode code) throws SQLException {
        Run run = runs.current(code, runs.clock.now());
        authorize(run, player);
        var member = member(run, player);
        var progress = member == null || member.started == null ? null : progress(run, player, member);
        return new Status(run, member != null, progress);
    }

    public Active start(UUID player, EventCode code) throws SQLException {
        return Database.transaction(store.db, () -> {
            long tick = runs.clock.now();
            Run run = runs.current(code, tick);
            if (run.state() != State.RUNNING) throw new Rejected("runState");
            var member = member(run, player);
            if (member == null) throw new Rejected("notJoined");
            if (member.started != null) throw new Rejected("alreadyStarted");
            store.update("UPDATE participants SET started_ms=? WHERE run_id=? AND player=?",
                    run.elapsed(), run.id(), player);
            saveClock(run, tick);
            return active(progress(run, player, member(run, player)));
        });
    }

    private record Assigned(long slot, String target) {}

    private RunRepository.InvalidRun invalidAssignment(Run run) {
        return new RunRepository.InvalidRun(run.id(), new IllegalArgumentException("Invalid frozen assignment"));
    }

    private Progress progress(Run run, UUID player, Member member) throws SQLException {
        var reached = new HashSet<String>();
        var ids = store.query("""
                SELECT target,reached_ms,slot FROM assignments WHERE run_id=? AND player=? ORDER BY slot
                """, row -> {
            String target = row.getString(1);
            if (row.getObject(2) != null) reached.add(target);
            return new Assigned(row.getLong(3), target);
        }, run.id(), player);
        if (ids.size() != run.rules().layout().size()) throw invalidAssignment(run);
        for (int i = 0; i < ids.size(); i++) {
            if (ids.get(i).slot() != i + 1) throw invalidAssignment(run);
        }
        if (run.rules().goal() instanceof Goal.Timer timer
                && (!ids.stream().map(Assigned::target).toList().equals(List.of(timer.from(), timer.to()))
                || (reached.contains(timer.to()) && !reached.contains(timer.from())))) throw invalidAssignment(run);
        return new Progress(run, player, member.started, new Assignment<>(run.rules().layout(),
                ids.stream().map(Assigned::target).toList()),
                Set.copyOf(reached), member.violation, member.finish);
    }

    private Active active(Progress progress) throws SQLException {
        return active(progress, checkpoints.load(progress.run().draft()));
    }

    private Active active(Progress progress, List<Checkpoint> frozen) throws SQLException {
        var points = frozen.stream()
                .filter(point -> progress.assignment().positionOf(point.name()).isPresent())
                .filter(point -> !progress.completed().contains(point.name())).toList();
        if (points.size() + progress.completed().size() != progress.assignment().ids().size()) {
            throw invalidAssignment(progress.run());
        }
        return new Active(progress, new RegionIndex(points));
    }

    public List<Active> restore(UUID player) throws SQLException {
        var result = new ArrayList<Active>();
        for (Run run : runs.running(player)) {
            var member = member(run, player);
            if (member.finish == null && !run.expired() && !run.timedOut(member.started)) {
                try {
                    result.add(active(progress(run, player, member)));
                } catch (RunRepository.InvalidRun invalid) {
                    System.getLogger("myEvent").log(System.Logger.Level.ERROR, invalid.getMessage(), invalid);
                }
            }
        }
        return List.copyOf(result);
    }

    List<Active> resumed(Run run, Set<UUID> online) throws SQLException {
        var result = new ArrayList<Active>();
        var frozen = checkpoints.load(run.draft());
        for (UUID player : online) {
            var member = member(run, player);
            if (member != null && member.started != null && member.finish == null && !run.timedOut(member.started)) {
                result.add(active(progress(run, player, member), frozen));
            }
        }
        return List.copyOf(result);
    }

    private void saveClock(Run run, long tick) throws SQLException {
        store.update("UPDATE runs SET elapsed_ms=?,anchor_ms=?,checkpoint_at=? WHERE id=?",
                run.elapsed(), tick, System.currentTimeMillis(), run.id());
    }

    /** The command, pause and movement queues share one ordering. Reject an old epoch even after resume. */
    public Update record(Progress source, String target, String cause) throws SQLException {
        return record(source, target, cause, false);
    }

    public Update crossBoth(Progress source) throws SQLException {
        var timer = (Goal.Timer) source.run().rules().goal();
        return record(source, timer.to(), null, true);
    }

    private Update record(Progress source, String target, String cause, boolean both) throws SQLException {
        if ((target == null) == (cause == null)) throw new IllegalArgumentException();
        return Database.transaction(store.db, () -> {
            long tick = runs.clock.now();
            Run run;
            try {
                run = runs.current(source.run().draft().code(), tick);
            } catch (Rejected closed) {
                return Update.IGNORED;
            }
            if (run.id() != source.run().id() || run.epoch() != source.run().epoch() || run.state() != State.RUNNING) {
                return Update.IGNORED;
            }
            var member = member(run, source.player());
            if (member == null || member.started == null || member.finish != null || run.timedOut(member.started)) {
                return Update.IGNORED;
            }
            long started = member.started;
            if (target != null && run.rules().goal() instanceof Goal.Timer timer) {
                if (both) {
                    if (!source.assignment().ids().equals(List.of(timer.from(), timer.to()))) return Update.IGNORED;
                    if (started != Run.WAITING || store.update("""
                            UPDATE assignments SET reached_ms=? WHERE run_id=? AND player=?
                            AND slot=1 AND target=? AND reached_ms IS NULL
                            """, run.elapsed(), run.id(), source.player(), timer.from()) != 1) return Update.IGNORED;
                    started = run.elapsed();
                }
                if (!target.equals(started == Run.WAITING ? timer.from() : timer.to())) return Update.IGNORED;
            }
            int changed;
            if (target != null) {
                var position = source.assignment().positionOf(target);
                if (position.isEmpty()) return Update.IGNORED;
                changed = store.update("""
                        UPDATE assignments SET reached_ms=?
                        WHERE run_id=? AND player=? AND target=? AND slot=? AND reached_ms IS NULL
                        """, run.elapsed(), run.id(), source.player(), target, position.getAsInt());
            } else {
                if (!run.rules().strict()) return Update.IGNORED;
                changed = store.update("""
                        UPDATE participants SET violation=? WHERE run_id=? AND player=? AND violation IS NULL
                        """, cause, run.id(), source.player());
            }
            if (changed == 0) {
                if (both) throw invalidAssignment(run);
                return Update.IGNORED;
            }
            Finish finish = target == null || started == Run.WAITING ? null
                    : runs.finishes.evaluate(run, source.player(), started, target);
            saveClock(run, tick);
            if (finish != null && !run.rules().prizes().items().isEmpty()) {
                runs.settlement.finish(run.id(), source.player());
            }
            return new Update(true, finish);
        });
    }
}

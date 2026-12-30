package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.EventCode;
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
    private record Member(Long started, String violation) {}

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

    private Member member(long id, UUID player) throws SQLException {
        return store.query("SELECT started_ms,violation FROM participants WHERE run_id=? AND player=?",
                row -> new Member(row.getObject(1) == null ? null : row.getLong(1), row.getString(2)), id, player)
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
        if (member(run.id(), player) != null) throw new Rejected("alreadyJoined");
        if (run.state() == State.PAUSED || (run.state() == State.RUNNING && !run.rules().late())) {
            throw new Rejected("registrationClosed");
        }
        if (store.count("SELECT count(*) FROM participants WHERE run_id=?", run.id()) >= run.rules().capacity()) {
            throw new Rejected("runFull");
        }
        return run;
    }

    public Run join(UUID player, EventCode code, long expected) throws SQLException {
        return Database.transaction(store.db, () -> {
            Run run = preview(player, code);
            if (run.id() != expected) throw new Rejected("stalePreview");
            var base = store.query("SELECT target FROM run_targets WHERE run_id=? ORDER BY slot",
                    row -> row.getString(1), run.id());
            var assignment = run.rules().allocate(base, random);
            store.update("INSERT INTO participants(run_id,player,joined_at) VALUES(?,?,?)",
                    run.id(), player, System.currentTimeMillis());
            store.saveTargets(run.id(), player, assignment.ids());
            return run;
        });
    }

    public Status status(UUID player, EventCode code) throws SQLException {
        Run run = runs.current(code, runs.clock.now());
        authorize(run, player);
        var member = member(run.id(), player);
        var progress = member == null || member.started == null ? null : progress(run, player, member);
        return new Status(run, member != null, progress);
    }

    public Active start(UUID player, EventCode code) throws SQLException {
        return Database.transaction(store.db, () -> {
            long tick = runs.clock.now();
            Run run = runs.current(code, tick);
            if (run.state() != State.RUNNING) throw new Rejected("runState");
            var member = member(run.id(), player);
            if (member == null) throw new Rejected("notJoined");
            if (member.started != null) throw new Rejected("alreadyStarted");
            store.update("UPDATE participants SET started_ms=? WHERE run_id=? AND player=?",
                    run.elapsed(), run.id(), player);
            saveClock(run, tick);
            return active(progress(run, player, new Member(run.elapsed(), null)));
        });
    }

    private Progress progress(Run run, UUID player, Member member) throws SQLException {
        var reached = new HashSet<String>();
        var ids = store.query("""
                SELECT target,reached_ms FROM assignments WHERE run_id=? AND player=? ORDER BY slot
                """, row -> {
            String target = row.getString(1);
            if (row.getObject(2) != null) reached.add(target);
            return target;
        }, run.id(), player);
        return new Progress(run, player, member.started, new Assignment<>(run.rules().layout(), ids),
                Set.copyOf(reached), member.violation);
    }

    private Active active(Progress progress) throws SQLException {
        return active(progress, checkpoints.load(progress.run().draft()));
    }

    private Active active(Progress progress, List<Checkpoint> frozen) throws SQLException {
        var points = frozen.stream()
                .filter(point -> progress.assignment().positionOf(point.name()).isPresent())
                .filter(point -> !progress.completed().contains(point.name())).toList();
        if (points.size() + progress.completed().size() != progress.assignment().ids().size()) {
            throw new SQLException("Assignment refers to missing checkpoints");
        }
        return new Active(progress, new RegionIndex(points));
    }

    public List<Active> restore(UUID player) throws SQLException {
        var result = new ArrayList<Active>();
        for (Run run : runs.running(player)) {
            var member = member(run.id(), player);
            if (!run.expired() && !run.timedOut(member.started)) result.add(active(progress(run, player, member)));
        }
        return List.copyOf(result);
    }

    List<Active> resumed(Run run, Set<UUID> online) throws SQLException {
        var result = new ArrayList<Active>();
        var frozen = checkpoints.load(run.draft());
        for (UUID player : online) {
            var member = member(run.id(), player);
            if (member != null && member.started != null && !run.timedOut(member.started)) {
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
    public boolean record(Progress source, String target, String cause) throws SQLException {
        if ((target == null) == (cause == null)) throw new IllegalArgumentException();
        return Database.transaction(store.db, () -> {
            long tick = runs.clock.now();
            Run run;
            try {
                run = runs.current(source.run().draft().code(), tick);
            } catch (Rejected closed) {
                return false;
            }
            if (run.id() != source.run().id() || run.epoch() != source.run().epoch() || run.state() != State.RUNNING) {
                return false;
            }
            var member = member(run.id(), source.player());
            if (member == null || member.started == null || run.timedOut(member.started)) return false;
            int changed;
            if (target != null) {
                changed = store.update("""
                        UPDATE assignments SET reached_ms=?
                        WHERE run_id=? AND player=? AND target=? AND reached_ms IS NULL
                        """, run.elapsed(), run.id(), source.player(), target);
            } else {
                if (!run.rules().strict()) return false;
                changed = store.update("""
                        UPDATE participants SET violation=? WHERE run_id=? AND player=? AND violation IS NULL
                        """, cause, run.id(), source.player());
            }
            if (changed == 0) return false;
            saveClock(run, tick);
            return true;
        });
    }
}

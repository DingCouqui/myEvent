package dev.myevent.database;

import dev.myevent.config.Settings;
import dev.myevent.domain.*;
import dev.myevent.domain.Run.*;
import dev.myevent.domain.collection.Layout;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.RunRepository;
import dev.myevent.repository.RunRepository.Rejected;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class RunRepositoryTest {
    @TempDir Path dir;
    private final UUID host = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
    private final AtomicLong tick = new AtomicLong(1000);
    private final EventCode code = new EventCode("0K7M2Q");
    private DraftRepository drafts;

    private Path file() { return dir.resolve("runs.db"); }

    private RunRepository open(Connection db) throws SQLException {
        drafts = new DraftRepository(db, 5, EventCode::random);
        if (drafts.find(host, code).isEmpty()) {
            new DraftRepository(db, 5, () -> code).create(host, "Title");
            UUID world = UUID.randomUUID();
            for (int i = 1; i <= 6; i++) {
                var region = Region.sphere(world, new Position(i * 5, 64, 0), 1);
                drafts.addPoint(host, code, new Checkpoint("P" + i, region), 100);
            }
        }
        return new RunRepository(db, drafts, 1, 100, new Random(3), tick::get);
    }

    private Rules rules(Mode mode) {
        return new Rules(Layout.list(3), mode, Shape.SPHERE, true, false, true, 2, 0, 0);
    }

    @Test
    void sharedAndPersonalAssignmentsFreezeVersionUntilNextRun() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var players = repo.players;
            for (var mode : Mode.values()) {
                Run run = repo.publish(host, "Owner", code, rules(mode));
                assertThrows(Rejected.class, () -> repo.publish(host, "Owner", code, rules(mode)));
                assertThrows(DraftRepository.MissingDraft.class, () -> drafts.delete(host, code));
                assertThrows(Rejected.class, () -> repo.change(a, code, "launch"));
                assertThrows(Rejected.class, () -> players.start(a, code));
                players.join(a, code, run.id());
                assertNull(players.status(a, code).progress());
                repo.change(host, code, "launch");
                players.join(b, code, run.id());
                var first = players.start(a, code).progress();
                var second = players.start(b, code).progress();
                var ids = first.assignment().ids();
                assertEquals(mode == Mode.ALL ? 6 : 3, ids.size());
                if (mode == Mode.SHARED || mode == Mode.ALL) assertEquals(ids, second.assignment().ids());
                if (mode != Mode.INDIVIDUAL) assertEquals(Set.copyOf(ids), Set.copyOf(second.assignment().ids()));
                assertThrows(Rejected.class, () -> players.start(a, code));
                assertThrows(Rejected.class, () -> players.join(a, code, run.id()));
                assertEquals(ids, players.restore(a).getFirst().progress().assignment().ids());
                assertTrue(players.record(first, ids.getFirst(), null));
                assertFalse(players.record(first, ids.getFirst(), null));
                assertTrue(players.status(b, code).progress().completed().isEmpty());
                assertThrows(Rejected.class, () -> repo.change(host, code, "cancel"));
                repo.change(host, code, "end");
                assertTrue(players.restore(a).isEmpty());
                assertFalse(players.record(first, ids.getLast(), null));
            }
        }
    }

    @Test
    void restartRetainsPausedClockAndOrderedProgressWithoutRedraw() throws Exception {
        Progress first;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            Run run = repo.publish(host, "Owner", code, rules(Mode.STANDARD));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            tick.addAndGet(800);
            first = repo.players.start(a, code).progress();
            assertEquals(800, first.started());
            drafts.rename(host, code, "New");
            drafts.removePoint(host, code, first.assignment().ids().getLast());
            tick.addAndGet(20_000);
            assertTrue(repo.players.record(first, first.assignment().ids().getFirst(), null));
            assertTrue(repo.players.record(first, null, "COMMAND"));
            assertFalse(repo.players.record(first, null, "PLUGIN"));
            tick.addAndGet(10_000);
            repo.change(host, code, "pause");
            assertThrows(Rejected.class, () -> repo.change(host, code, "pause"));
            assertThrows(Rejected.class, () -> repo.players.join(b, code, run.id()));
            assertThrows(Rejected.class, () -> repo.players.start(b, code));
            assertFalse(repo.players.record(first, first.assignment().ids().getLast(), null));
            repo.clock.checkpoint(true);
        }
        tick.addAndGet(30_000);
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            assertEquals(0, repo.clock.recover());
            var status = repo.players.status(a, code);
            assertEquals(State.PAUSED, status.run().state());
            assertEquals("Title", status.run().draft().name());
            assertEquals("COMMAND", status.progress().violation());
            assertEquals(30_800, status.run().elapsed());
            assertTrue(repo.players.restore(a).isEmpty());
            var resumed = repo.change(host, code, "resume", Set.of(host, a));
            assertThrows(Rejected.class, () -> repo.change(host, code, "resume"));
            var current = resumed.resumed().getFirst();
            assertEquals(1, current.progress().completed().size());
            assertEquals(first.assignment().ids(), current.progress().assignment().ids());
            assertFalse(repo.players.record(first, first.assignment().ids().getLast(), null));
            tick.addAndGet(10_000);
            assertTrue(repo.players.record(current.progress(), first.assignment().ids().getLast(), null));
            assertEquals(40_000, repo.owned(host, code).elapsed() - first.started());
            repo.clock.checkpoint(true);
        }
        tick.addAndGet(60_000);
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            assertEquals(0, repo.clock.recover());
            var restored = repo.players.restore(a).getFirst().progress();
            assertEquals(40_000, restored.run().elapsed() - restored.started());
            assertEquals(2, restored.completed().size());
            assertEquals(first.assignment().ids(), restored.assignment().ids());
            repo.change(host, code, "end");
            var next = repo.publish(host, "Owner", code, rules(Mode.INDIVIDUAL));
            assertNotEquals(first.run().id(), next.id());
            assertEquals("New", next.draft().name());
            assertFalse(repo.players.status(a, code).joined());
        }
    }

    @Test
    void pausedRunsConsumeHostQuotaAndClosingRegistrationKeepsStartedPlayers() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var second = drafts.copy(host, code).orElseThrow();
            var run = repo.publish(host, "Owner", code, rules(Mode.STANDARD));
            repo.publish(host, "Owner", second.code(), rules(Mode.STANDARD));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            var started = repo.players.start(a, code).progress();
            repo.change(host, code, "close");
            assertThrows(Rejected.class, () -> repo.players.join(b, code, run.id()));
            assertTrue(repo.players.record(started, started.assignment().targetAt(1), null));
            repo.change(host, code, "pause");
            assertThrows(Rejected.class, () -> repo.change(host, second.code(), "launch"));
            assertEquals(State.COMPLETED, repo.change(host, code, "end").state());
            assertEquals(State.RUNNING, repo.change(host, second.code(), "launch").state());
        }
    }

    @Test
    void invitationsAndConfirmationAreScopedToRun() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var rules = new Rules(Layout.list(2), Mode.SHARED, Shape.ALL, false, true, false, 2, 0, 0);
            var old = repo.publish(host, "Host", code, rules);
            assertThrows(Rejected.class, () -> repo.players.preview(a, code));
            assertThrows(Rejected.class, () -> repo.invite(a, code, b));
            repo.invite(host, code, a);
            assertEquals(old, repo.players.preview(a, code));
            assertThrows(Rejected.class, () -> repo.players.join(b, code, old.id()));
            repo.change(host, code, "cancel");
            var next = repo.publish(host, "Host", code, rules);
            assertThrows(Rejected.class, () -> repo.players.preview(a, code));
            repo.invite(host, code, a);
            assertThrows(Rejected.class, () -> repo.players.join(a, code, old.id()));
            repo.change(host, code, "launch");
            assertThrows(Rejected.class, () -> repo.players.join(a, code, next.id()));
        }
    }

    @Test
    void queueSerializesLastSeatAndRollsBackPartialAllocation() throws Exception {
        long id;
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            id = repo.publish(host, "Host", code, rules(Mode.STANDARD)).id();
            repo.players.join(host, code, id);
            sql.executeUpdate("""
                    CREATE TRIGGER fail BEFORE INSERT ON assignments WHEN NEW.slot=2
                    BEGIN SELECT RAISE(ABORT, 'test failure'); END
                    """);
            assertThrows(SQLException.class, () -> repo.players.join(a, code, id));
            assertFalse(repo.players.status(a, code).joined());
            sql.executeUpdate("DROP TRIGGER fail");
        }
        try (var worker = new DraftWorker(file(), new Settings(5, 500, "zh_CN", true, 100, 1))) {
            worker.ready().join();
            var one = worker.submitRun(r -> r.players.join(a, code, id));
            var two = worker.submitRun(r -> r.players.join(b, code, id));
            assertEquals(id, one.join().id());
            assertEquals("runFull", assertThrows(CompletionException.class, two::join).getCause().getMessage());
        }
    }

    @Test
    void timeLimitsAndUncleanShutdownKeepEvidence() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var rules = new Rules(Layout.list(2), Mode.STANDARD, Shape.ALL, false, false, true, 2, 9000, 3000);
            long id = repo.publish(host, "Host", code, rules).id();
            repo.change(host, code, "launch");
            repo.players.join(a, code, id);
            var progress = repo.players.start(a, code).progress();
            tick.addAndGet(3000);
            assertFalse(repo.players.record(progress, progress.assignment().targetAt(1), null));
            assertTrue(repo.players.restore(a).isEmpty());
            repo.clock.checkpoint(false);
            tick.addAndGet(2000);
        }
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            assertEquals(1, repo.clock.recover());
            assertEquals(3000, repo.owned(host, code).elapsed());
            try (var rows = sql.executeQuery("SELECT previous_checkpoint FROM run_history WHERE action='UNCLEAN_RECOVERY'")) {
                assertTrue(rows.next());
                assertTrue(rows.getLong(1) > 0);
            }
            tick.addAndGet(6000);
            assertThrows(Rejected.class, () -> repo.players.preview(b, code));
            assertEquals(1, repo.clock.checkpoint(false).size());
            assertTrue(repo.clock.checkpoint(false).isEmpty());
        }
    }

    @Test
    void migrationFromV2IsAtomicAndPreservesLocations() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            open(db);
            for (String table : List.of("assignments", "participants", "invitations", "run_targets", "run_history", "runs")) {
                sql.executeUpdate("DROP TABLE " + table);
            }
            sql.executeUpdate("PRAGMA user_version=2");
            sql.executeUpdate("CREATE TABLE assignments(existing TEXT)");
        }
        assertThrows(SQLException.class, () -> Database.open(file(), 500));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file()); var sql = db.createStatement()) {
            try (var version = sql.executeQuery("PRAGMA user_version")) {
                assertTrue(version.next());
                assertEquals(2, version.getInt(1));
            }
            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT * FROM runs"));
            sql.executeUpdate("DROP TABLE assignments");
        }
        try (var db = Database.open(file(), 500)) {
            assertEquals(6, new DraftRepository(db, 5, EventCode::random).snapshot(host, code).points().size());
        }
    }
}

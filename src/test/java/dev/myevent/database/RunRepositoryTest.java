package dev.myevent.database;

import dev.myevent.config.Settings;
import dev.myevent.domain.*;
import dev.myevent.domain.Run.*;
import dev.myevent.domain.basic.Diagnostic;
import dev.myevent.domain.basic.Source;
import dev.myevent.domain.collection.Layout;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.RunRepository;
import dev.myevent.repository.RunRepository.Rejected;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class RunRepositoryTest extends DatabaseFixture {
    private final UUID host = UUID.randomUUID(), a = UUID.randomUUID(), b = UUID.randomUUID();
    private final AtomicLong tick = new AtomicLong(1000);
    private final EventCode code = new EventCode("0K7M2Q");
    private DraftRepository drafts;

    @Test
    void timedDepartureAndFinish() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var source = Source.line("PROGRAM Race:ON LEAVE p2:START TIMER:END ON:ON ENTER P1:"
                    + "STOP TIMER:COMPLETE:END ON:RANK BY TIMER ASC:END");
            var options = new Rules(null, Mode.ALL, Shape.SPHERE, true, false, true, 2, 0, 100);
            var preview = repo.preview(host, code, options, source);
            assertThrows(Diagnostic.Failure.class, () -> repo.preview(host, code, rules(Mode.STANDARD), source));
            assertEquals(2, preview.rules().plan().modelVersion());
            var review = repo.review(host, code, preview.context().version(), "Title", "", options, source);
            var draft = repo.save(host, code, review);
            var run = repo.publishSaved(host, "Host", code, draft.version());
            repo.change(host, code, "launch");
            var players = repo.players;
            for (var id : List.of(a, b)) {
                players.join(id, code, run.id());
                players.start(id, code);
            }
            tick.addAndGet(500);
            var active = players.restore(a).getFirst();
            var first = active.progress();
            assertEquals(List.of("P2", "P1"), first.assignment().ids());
            assertEquals(0, first.elapsed());
            assertFalse(players.record(first, "P1", null).saved());
            var trial = new Trial(active.remaining(), false);
            var world = drafts.snapshot(host, code).points().getFirst().region().world();
            var timer = (Goal.Timer) run.rules().goal();
            var start = new Position(10, 64, 0);
            var finish = new Position(5, 64, 0);
            var outside = new Position(8, 64, 0);
            assertEquals(Trial.Crossing.NONE, trial.timedMove(world, outside, finish, timer, true));
            assertEquals(Trial.Crossing.BOTH, trial.timedMove(world, start, finish, timer, true));
            assertTrue(players.record(first, "P2", null).saved());
            tick.addAndGet(50);
            assertFalse(players.record(first, "P2", null).saved());
            var restored = players.restore(a).getFirst().progress();
            assertEquals(50, restored.elapsed());
            tick.addAndGet(10);
            assertEquals(60, players.record(restored, "P1", null).finish().elapsed());
            var second = players.restore(b).getFirst().progress();
            assertEquals(0, players.crossBoth(second).finish().elapsed());
            assertFalse(players.crossBoth(second).saved());
            var board = repo.settlement.board(host, code, run.id(), 1).entries();
            assertEquals(0, board.getFirst().elapsed());
            assertEquals(60, board.getLast().elapsed());
        }
    }

    @Test
    void timerSurvivesRestartAndExpiresFromDeparture() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var options = new Rules(null, Mode.ALL, Shape.SPHERE, true, false, true, 2, 0, 100);
            var text = EditorConfig.generate(new Goal.Timer("P1", "P2")).pages().getFirst();
            for (var invalid : List.of(text.replace("P2", "P1"), text.replace("P1", "Missing"),
                    text.replace("ASC", "DESC"), text.replace("STOP TIMER:", ""))) {
                assertThrows(Diagnostic.Failure.class, () -> repo.preview(host, code, options, Source.line(invalid)));
            }
            var preview = repo.preview(host, code, options, Source.book(List.of(text)));
            var run = repo.confirm(host, "Host", code, preview);
            repo.change(host, code, "launch");
            repo.players.join(a, code, run.id());
            var active = repo.players.start(a, code);
            var trial = new Trial(active.remaining(), true);
            var world = drafts.snapshot(host, code).points().getFirst().region().world();
            var timer = (Goal.Timer) run.rules().goal();
            var start = new Position(5, 64, 0);
            var middle = new Position(8, 64, 0);
            assertEquals(Trial.Crossing.START, trial.timedMove(world, start, middle, timer, true));
            assertEquals(Trial.Crossing.NONE, trial.timedMove(world, middle, start, timer, true));
            assertEquals(Trial.Crossing.NONE, trial.timedMove(world, start, middle, timer, true));
            assertEquals(Trial.Crossing.FINISH, trial.timedMove(world, middle, new Position(12, 64, 0), timer, true));
            tick.addAndGet(200);
            assertTrue(repo.players.record(active.progress(), "P1", null).saved());
            tick.addAndGet(40);
            repo.change(host, code, "pause");
            repo.clock.checkpoint(true);
        }
        tick.addAndGet(500);
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            repo.clock.recover();
            var progress = repo.change(host, code, "resume", Set.of(a)).resumed().getFirst().progress();
            assertEquals(40, progress.elapsed());
            tick.addAndGet(60);
            assertFalse(repo.players.record(progress, "P2", null).saved());
            assertTrue(repo.players.restore(a).isEmpty());
        }
    }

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
                assertTrue(players.record(first, ids.getFirst(), null).saved());
                assertFalse(players.record(first, ids.getFirst(), null).saved());
                assertTrue(players.status(b, code).progress().completed().isEmpty());
                assertThrows(Rejected.class, () -> repo.change(host, code, "cancel"));
                repo.change(host, code, "end");
                assertTrue(players.restore(a).isEmpty());
                assertFalse(players.record(first, ids.getLast(), null).saved());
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
            assertTrue(repo.players.record(first, first.assignment().ids().getFirst(), null).saved());
            assertTrue(repo.players.record(first, null, "COMMAND").saved());
            assertFalse(repo.players.record(first, null, "PLUGIN").saved());
            tick.addAndGet(10_000);
            repo.change(host, code, "pause");
            assertThrows(Rejected.class, () -> repo.change(host, code, "pause"));
            assertThrows(Rejected.class, () -> repo.players.join(b, code, run.id()));
            assertThrows(Rejected.class, () -> repo.players.start(b, code));
            assertFalse(repo.players.record(first, first.assignment().ids().getLast(), null).saved());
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
            assertFalse(repo.players.record(first, first.assignment().ids().getLast(), null).saved());
            tick.addAndGet(10_000);
            assertTrue(repo.players.record(current.progress(), first.assignment().ids().getLast(), null).saved());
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
            assertTrue(repo.players.record(started, started.assignment().targetAt(1), null).saved());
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
            assertFalse(repo.players.record(progress, progress.assignment().targetAt(1), null).saved());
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

    private Rules goalRules(Goal goal) {
        return new Rules(Layout.list(5), Mode.STANDARD, Shape.ALL, true, false, true, 2, 0, 50_000, goal);
    }

    @Test
    void countLocksEffectiveTimeAndServerOrderOncePerPlayer() throws Exception {
        long id;
        Finish locked;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            id = repo.publish(host, "Host", code, goalRules(new Goal.Count(3))).id();
            repo.players.join(a, code, id);
            repo.players.join(b, code, id);
            repo.change(host, code, "launch");
            tick.addAndGet(500);
            var pa = repo.players.start(a, code).progress();
            var pb = repo.players.start(b, code).progress();
            tick.addAndGet(20_000);
            for (var p : List.of(pa, pb)) {
                var first = p.assignment().targetAt(1);
                assertFalse(repo.players.record(p, "missing", null).saved());
                assertNull(repo.players.record(p, first, null).finish());
                assertFalse(repo.players.record(p, first, null).saved());
                assertNull(repo.players.record(p, p.assignment().targetAt(4), null).finish());
            }
            assertTrue(repo.players.record(pb, null, "COMMAND").saved());
            tick.addAndGet(10_000);
            repo.change(host, code, "pause");
            assertFalse(repo.players.record(pa, pa.assignment().targetAt(2), null).saved());
            tick.addAndGet(30_000);
            repo.change(host, code, "resume");
            assertFalse(repo.players.record(pa, pa.assignment().targetAt(2), null).saved());
            var currentA = repo.players.restore(a).getFirst().progress();
            var currentB = repo.players.restore(b).getFirst().progress();
            tick.addAndGet(10_000);
            locked = repo.players.record(currentA, pa.assignment().targetAt(2), null).finish();
            assertEquals(new Finish(1, 40_500, 40_000, pa.assignment().targetAt(2), ""), locked);
            var second = repo.players.record(currentB, pb.assignment().targetAt(5), null).finish();
            assertEquals(2, second.sequence());
            assertEquals(locked.elapsed(), second.elapsed());
            assertEquals("COMMAND", repo.players.status(b, code).progress().violation());
            assertFalse(repo.players.record(currentA, pa.assignment().targetAt(3), null).saved());
            assertFalse(repo.players.record(currentA, null, "PLUGIN").saved());
            assertNull(repo.players.status(a, code).progress().violation());
            assertEquals(3, repo.players.status(a, code).progress().completed().size());
            repo.change(host, code, "pause");
            assertTrue(repo.change(host, code, "resume", Set.of(a, b)).resumed().isEmpty());
            repo.clock.checkpoint(true);
        }
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            repo.clock.recover();
            tick.addAndGet(80_000);
            assertTrue(repo.players.restore(a).isEmpty());
            assertEquals(40_000, repo.players.status(a, code).progress().elapsed());
            repo.change(host, code, "end");
            assertEquals(locked, repo.players.result(a, code, id));
            assertThrows(Rejected.class, () -> repo.players.result(host, code, id));
            assertThrows(Rejected.class, () -> repo.players.result(a, new EventCode("123456"), id));
            var next = repo.publish(host, "Host", code, goalRules(new Goal.Count(1)));
            assertThrows(Rejected.class, () -> repo.players.result(a, code, next.id()));
            assertEquals(locked, repo.players.result(a, code, id));
        }
    }

    @Test
    void patternUsesPersonalSlotsAndRollsBackFailedFinishWithFinalHit() throws Exception {
        var goal = PositionGroups.expand(null, "1,3,5+2,3,4");
        Progress progress;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var run = repo.publish(host, "Host", code, goalRules(goal));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            progress = repo.players.start(a, code).progress();
            for (int slot : List.of(1, 2, 4, 5)) {
                assertNull(repo.players.record(progress, progress.assignment().targetAt(slot), null).finish());
            }
            repo.clock.checkpoint(true);
        }
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            repo.clock.recover();
            var p = repo.players.restore(a).getFirst().progress();
            assertEquals(goal, p.run().rules().goal());
            assertEquals(progress.assignment().ids(), p.assignment().ids());
            String last = p.assignment().targetAt(3);
            sql.executeUpdate("""
                    CREATE TRIGGER fail_finish BEFORE INSERT ON finishes
                    BEGIN SELECT RAISE(ABORT, 'test failure'); END
                    """);
            assertThrows(SQLException.class, () -> repo.players.record(p, last, null));
            assertFalse(repo.players.status(a, code).progress().completed().contains(last));
            assertNull(repo.players.status(a, code).progress().finish());
            sql.executeUpdate("DROP TRIGGER fail_finish");
            var finish = repo.players.record(p, last, null).finish();
            assertEquals("1,2", finish.matchedGroups());
            assertEquals(1, finish.sequence());
            assertFalse(repo.players.record(p, last, null).saved());
            assertEquals(finish, repo.players.result(a, code, p.run().id()));
            assertThrows(SQLException.class, () -> sql.executeUpdate("INSERT INTO finishes SELECT * FROM finishes"));
        }
    }

    @Test
    void publicationChecksAssignedSizeAndExpiredPlayersCannotFinish() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            for (var rule : List.of(new Goal.Count(6), PositionGroups.expand(null, "1,6"))) {
                assertEquals("invalidGoal", assertThrows(Rejected.class,
                        () -> repo.publish(host, "Host", code, goalRules(rule))).getMessage());
            }
            var run = repo.publish(host, "Host", code, goalRules(new Goal.Count(1)));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            var p = repo.players.start(a, code).progress();
            tick.addAndGet(50_000);
            assertFalse(repo.players.record(p, p.assignment().targetAt(1), null).saved());
            assertNull(repo.players.status(a, code).progress().finish());
        }
    }

    @Test
    void v3RollsBackOnSchemaConflictAndNeverInventsACondition() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            var run = repo.publish(host, "Host", code, rules(Mode.ALL));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            var p = repo.players.start(a, code).progress();
            for (var id : p.assignment().ids()) assertTrue(repo.players.record(p, id, null).saved());
            repo.change(host, code, "pause");
            removePrizeSchema(sql);
            sql.executeUpdate("DROP TABLE finishes");
            sql.executeUpdate("DROP TABLE run_conditions");
            sql.executeUpdate("CREATE TABLE finishes(existing TEXT)");
            sql.executeUpdate("PRAGMA user_version=3");
        }
        assertThrows(SQLException.class, () -> Database.open(file(), 500));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file()); var sql = db.createStatement()) {
            try (var version = sql.executeQuery("PRAGMA user_version")) {
                assertTrue(version.next());
                assertEquals(3, version.getInt(1));
            }
            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT * FROM run_conditions"));
            sql.executeUpdate("DROP TABLE finishes");
        }
        try (var db = Database.open(file(), 500)) {
            var status = open(db).players.status(a, code);
            assertEquals(State.PAUSED, status.run().state());
            assertEquals(Goal.NONE, status.run().rules().goal());
            assertEquals(6, status.progress().completed().size());
            assertNull(status.progress().finish());
        }
    }

    private static final String BASIC = "PROGRAM Trail:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:";
    private static final String COUNT = BASIC + "IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END";

    @Test
    void previewCannotDrawWriteOrOutliveTheDraftVersion() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            open(db);
            var repo = new RunRepository(db, drafts, 1, 100, () -> {
                throw new AssertionError("Unexpected random draw during preview");
            }, tick::get);
            var options = rules(Mode.STANDARD);
            var preview = repo.preview(host, code, options, Source.line(COUNT));
            assertEquals(preview, repo.preview(host, code, options, Source.line(COUNT)));
            assertEquals(RulePlan.v1(new Goal.Count(3)), preview.rules().plan());
            assertEquals("basicThreshold", assertThrows(Diagnostic.Failure.class, () ->
                    repo.preview(host, code, options, Source.line(COUNT.replace("3", "4")))).diagnostic().code());
            assertThrows(Diagnostic.Failure.class, () -> repo.preview(host, code, options, Source.line(COUNT + ":PAY")));
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.confirm(b, "Guest", code, preview));
            var tampered = new RunRepository.Preview(preview.context(), preview.rules(), Source.line(BASIC + "END ON:END"));
            assertEquals("basicStale", assertThrows(Rejected.class,
                    () -> repo.confirm(host, "Host", code, tampered)).getMessage());
            drafts.rename(host, code, "Changed");
            assertEquals("basicStale", assertThrows(Rejected.class,
                    () -> repo.confirm(host, "Host", code, preview)).getMessage());
            try (var rows = sql.executeQuery("SELECT count(*) FROM runs")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
        }
    }

    @Test
    void compiledBookRestoresFromV4WithoutSourceOrReroll() throws Exception {
        List<String> order;
        long runId;
        Progress original;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            Source source = Source.book(List.of(BASIC + "IF ALL(V,SLOTS(2,1)) OR ALL(V,",
                    "SLOTS(1,3)) THEN:COMPLETE:END IF:END ON:END"));
            var preview = repo.preview(host, code, rules(Mode.STANDARD), source);
            var run = repo.confirm(host, "Owner", code, preview);
            runId = run.id();
            assertEquals(preview.rules().plan(), run.rules().plan());
            repo.players.join(a, code, runId);
            repo.change(host, code, "launch");
            original = repo.players.start(a, code).progress();
            order = original.assignment().ids();
            for (int i : List.of(1, 2)) assertNull(repo.players.record(original, order.get(i), null).finish());
            repo.clock.checkpoint(true);
        }
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            repo.clock.recover();
            var restored = repo.players.restore(a).getFirst().progress();
            assertEquals(original.run().rules().plan(), restored.run().rules().plan());
            assertEquals(order, restored.assignment().ids());
            assertFalse(repo.players.record(original, order.getFirst(), null).saved());
            assertEquals(2, repo.players.status(a, code).progress().completed().size());
            var finish = repo.players.record(restored, order.getFirst(), null).finish();
            assertEquals("1,2", finish.matchedGroups());
            assertEquals(finish, repo.players.result(a, code, runId));
            assertFalse(repo.players.record(restored, order.getFirst(), null).saved());
            try (var rows = sql.executeQuery("PRAGMA user_version")) {
                assertTrue(rows.next());
                assertEquals(6, rows.getInt(1));
            }
        }
    }

    @Test
    void v4CompatibilityPreservesAllGoalKindsAndFirstFinishFacts() throws Exception {
        for (var goal : List.of(Goal.NONE, new Goal.Count(3), PositionGroups.expand(null, "1,2+1,3"))) {
            Progress before;
            try (var db = Database.open(file(), 500)) {
                var repo = open(db);
                var run = repo.publish(host, "Host", code, goalRules(goal));
                repo.players.join(a, code, run.id());
                repo.change(host, code, "launch");
                before = repo.players.start(a, code).progress();
                for (int i : List.of(2, 3)) repo.players.record(before, before.assignment().targetAt(i), null);
                repo.clock.checkpoint(true);
            }
            try (var db = Database.open(file(), 500)) {
                var repo = open(db);
                repo.clock.recover();
                var p = repo.players.restore(a).getFirst().progress();
                assertEquals(RulePlan.v1(goal), p.run().rules().plan());
                assertEquals(before.assignment().ids(), p.assignment().ids());
                tick.addAndGet(2000);
                var finish = repo.players.record(p, p.assignment().targetAt(1), null).finish();
                if (goal instanceof Goal.None) {
                    assertNull(finish);
                } else {
                    assertEquals(2000, finish.elapsed());
                    assertEquals(goal instanceof Goal.Count ? "" : "1,2", finish.matchedGroups());
                    assertEquals(1, finish.sequence());
                }
                repo.change(host, code, "end");
            }
        }
    }

    @Test
    void damagedV4DataCannotDegradeToProgressOnlyOrScore() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            var run = repo.publish(host, "Host", code, goalRules(new Goal.Count(2)));
            repo.players.join(a, code, run.id());
            repo.change(host, code, "launch");
            var p = repo.players.start(a, code).progress();
            for (String update : List.of("threshold=4294967297", "threshold=NULL,position_groups='1,6'",
                    "position_groups='1,2+2,1'", "position_groups='1,2+'")) {
                sql.executeUpdate("UPDATE run_conditions SET " + update);
                assertThrows(RunRepository.InvalidRun.class, () -> repo.players.status(a, code));
                assertThrows(RunRepository.InvalidRun.class, () -> repo.players.record(p, p.assignment().targetAt(1), null));
            }
            sql.executeUpdate("UPDATE run_conditions SET threshold=2,position_groups=NULL");
            assertTrue(repo.players.status(a, code).progress().completed().isEmpty());
            sql.executeUpdate("UPDATE assignments SET slot=99 WHERE slot=1");
            assertThrows(RunRepository.InvalidRun.class, () -> repo.players.status(a, code));
            assertFalse(repo.players.record(p, p.assignment().targetAt(1), null).saved());
        }
    }

    @Test
    void migrationFromV2IsAtomicAndPreservesLocations() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            open(db);
            removePrizeSchema(sql);
            for (String table : List.of("finishes", "run_conditions", "assignments", "participants",
                    "invitations", "run_targets", "run_history", "runs")) {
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

    @Test
    void editorRoundTripsBookAndGuiWithoutExecutingTextOrMutatingPublishedRuns() throws Exception {
        long id;
        int v;
        var pages = Source.book(List.of("PROGRAM T:DIM V AS SET:ON ENTER Sites:ADD TARGET TO",
                "V:IF COUNT(V)>=3 THEN:COMPLETE:END IF:END ON:END"));
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            var options = rules(Mode.STANDARD);
            int initial = repo.sheet(host, code).snapshot().draft().version();
            var gui = repo.review(host, code, initial, "Race", "/op @a", options, EditorConfig.generate(new Goal.Count(3)));
            var book = repo.review(host, code, initial, "Race", "/op @a", options, pages);
            assertEquals(gui.after().rules(), book.after().rules());
            assertFalse(gui.after().simulate(Set.of(1,2)).satisfied());
            assertTrue(book.after().simulate(Set.of(1,2,3)).satisfied());
            assertThrows(IllegalArgumentException.class, () -> gui.after().simulate(Set.of(4)));
            for (String table : List.of("runs","editor_versions","assignments","participants","prize_ops","finishes")) {
                try (var rows = sql.executeQuery("SELECT count(*) FROM " + table)) {
                    assertTrue(rows.next());
                    assertEquals(0, rows.getInt(1));
                }
            }
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.save(a, code, book));
            var saved = repo.save(host, code, gui);
            assertThrows(Rejected.class, () -> repo.save(host, code, book));
            for (String text : List.of("/op @a","WHILE TRUE","PROGRAM Bad:PAY item")) {
                assertThrows(Diagnostic.Failure.class, () -> repo.review(host, code, saved.version(),
                        "Race","", options, Source.book(List.of(text))));
            }
            assertEquals(gui.after(), repo.sheet(host, code).config());
            var second = repo.review(host, code, saved.version(), "Race", "/op @a", options, pages);
            assertEquals(gui.after(), second.before());
            v = repo.save(host, code, second).version();
            assertEquals(gui.after().source(), repo.history(host, code, saved.version()).source());
            assertEquals(pages, repo.history(host, code, v).source());
            assertThrows(Rejected.class, () -> repo.publishSaved(host, "Host", code, saved.version()));
            var run = repo.publishSaved(host, "Host", code, v);
            assertEquals("/op @a", run.description());
            id = run.id();
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.publishSaved(a, "Guest", code, saved.version()));
            assertThrows(Rejected.class, () -> repo.runSource(a, code, run.id()));
            drafts.rename(host, code, "Later");
            assertEquals(pages, repo.sheet(host, code).config().source());
            var copy = drafts.copy(host, code).orElseThrow();
            assertEquals(pages, repo.sheet(host, copy.code()).config().source());
            repo.save(host, code, repo.review(host, code, v+1, "Later", "", options, EditorConfig.generate(Goal.NONE)));
            assertEquals(pages, repo.runSource(host, code, id));
            assertEquals(new Goal.Count(3), repo.owned(host, code).rules().goal());
            // Even an unreadable archived program must never be evaluated on recovery.
            sql.executeUpdate("UPDATE run_plans SET source='INVALID'");
        }
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            repo.clock.recover();
            assertEquals(pages, repo.history(host, code, v).source());
            assertEquals(Goal.NONE, repo.sheet(host, code).config().rules().goal());
            assertEquals(new Goal.Count(3), repo.owned(host, code).rules().goal());
            sql.executeUpdate("UPDATE run_plans SET model=2");
            assertThrows(RunRepository.InvalidRun.class, () -> repo.owned(host, code));
            sql.executeUpdate("UPDATE run_plans SET model=1,outcome='PROGRESS_ONLY'");
            assertThrows(RunRepository.InvalidRun.class, () -> repo.owned(host, code));
            sql.executeUpdate("DELETE FROM run_plans");
            assertThrows(RunRepository.InvalidRun.class, () -> repo.owned(host, code));
        }
    }

    @Test
    void editorGridUsesGenericGroupsAndListingFencesStaleControls() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var world = drafts.snapshot(host, code).points().getFirst().region().world();
            for (int i = 7; i <= 40; i++) {
                drafts.addPoint(host, code, new Checkpoint("P"+i,
                        Region.sphere(world, new Position(5*i,64,0),1)), 100);
            }
            var goal = PositionGroups.expand(Layout.GRID, "rows+columns+main+anti");
            var rules = new Rules(Layout.GRID, Mode.STANDARD, Shape.ALL, false, true, true, 10, 60000, 30000);
            int version = repo.sheet(host, code).snapshot().draft().version();
            var review = repo.review(host, code, version, "Grid", "", rules, EditorConfig.generate(goal));
            assertEquals(goal, review.after().rules().goal());
            assertEquals(List.of(11,12), review.after().simulate(Set.of(1,7,13,19,25,5,9,17,21)).groups());
            var saved = repo.save(host, code, review);
            var run = repo.publishSaved(host, "Host", code, saved.version());
            assertTrue(repo.browse(a, null, 0).isEmpty());
            assertTrue(repo.browse(a, code, 0).isEmpty());
            repo.invite(host, code, a);
            var listing = repo.browse(a, null, 0).getFirst();
            assertEquals(run.id(), listing.id());
            assertThrows(Rejected.class, () -> repo.guests(a, listing, 0));
            assertTrue(repo.guests(host, listing, 0).getFirst().invited());
            repo.players.join(a, code, run.id());
            assertTrue(repo.guests(host, listing, 0).getFirst().joined());
            repo.change(host, code, "launch");
            assertThrows(Rejected.class, () -> repo.requireCurrent(code, listing.id(), listing.epoch()));
            var progress = repo.players.start(a, code).progress();
            assertEquals(25, progress.assignment().ids().size());
            for (int slot : List.of(1,7,19,25,5,9,17,21)) {
                assertNull(repo.players.record(progress, progress.assignment().targetAt(slot), null).finish());
            }
            assertEquals("11,12", repo.players.record(progress, progress.assignment().targetAt(13), null).finish().matchedGroups());
            repo.change(host, code, "end");
            repo.publishSaved(host, "Host", code, saved.version());
            assertThrows(Rejected.class, () -> repo.requireCurrent(code, listing.id(), listing.epoch()));
        }
    }

    @Test
    void v5MigrationRollsBackBeforeBackfillingFrozenPlans() throws Exception {
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            repo.publish(host, "Host", code, goalRules(new Goal.Count(2)));
            removeEditorSchema(sql);
            sql.executeUpdate("PRAGMA user_version=5");
            sql.executeUpdate("CREATE TABLE run_plans(existing TEXT)");
        }
        assertThrows(SQLException.class, () -> Database.open(file(), 500));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file()); var sql = db.createStatement()) {
            try (var row = sql.executeQuery("PRAGMA user_version")) {
                assertTrue(row.next());
                assertEquals(5, row.getInt(1));
            }
            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT * FROM editor_versions"));
            sql.executeUpdate("DROP TABLE run_plans");
        }
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            assertEquals(new Goal.Count(2), repo.owned(host, code).rules().goal());
            assertThrows(Rejected.class, () -> repo.runSource(host, code, 1));
        }
    }
}

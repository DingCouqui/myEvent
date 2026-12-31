package dev.myevent.database;

import dev.myevent.domain.*;
import dev.myevent.domain.Run.*;
import dev.myevent.domain.basic.Source;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.PrizeLedger.*;
import dev.myevent.repository.RunRepository;
import dev.myevent.repository.RunRepository.Rejected;
import dev.myevent.repository.Settlement.Entry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class PrizeTest extends DatabaseFixture {
    private final UUID host = UUID.randomUUID(), runner = UUID.randomUUID();
    private final EventCode code = new EventCode("0K7M2Q");
    private final AtomicLong tick = new AtomicLong();
    private final Prizes.Item diamond = new Prizes.Item(0, "DIAMOND", 2);
    private final Prizes.Item gold = new Prizes.Item(1, "GOLD_INGOT", 3);

    private Path file() { return dir.resolve("prizes.db"); }

    private RunRepository open(Connection db) throws Exception {
        var drafts = new DraftRepository(db, 5, () -> code);
        if (drafts.find(host, code).isEmpty()) {
            drafts.create(host, "Race");
            drafts.addPoint(host, code, new Checkpoint("Gate",
                    Region.sphere(UUID.randomUUID(), new Position(0, 64, 0), 1)), 10);
        }
        return new RunRepository(db, drafts, 1, 10, new Random(5), tick::get);
    }

    private Rules rules(int capacity, long duration, Prizes.Item... items) {
        return new Rules(null, Mode.ALL, Shape.ALL, true, false, true, capacity, duration, 0,
                RulePlan.v1(new Goal.Count(1)), new Prizes(List.of(items)));
    }

    private void deposit(RunRepository repo, String material, int amount) throws Exception {
        var op = repo.prizes.deposit(host, code, material, amount);
        assertTrue(op.deposit());
        repo.prizes.complete(op.id(), Result.DONE, "saved");
        assertThrows(Rejected.class, () -> repo.prizes.complete(op.id(), Result.DONE, "repeat"));
    }

    private Progress start(RunRepository repo, long run, UUID player) throws SQLException {
        repo.players.join(player, code, run);
        return repo.players.start(player, code).progress();
    }

    private void finish(RunRepository repo, Progress progress, long elapsed) throws SQLException {
        tick.addAndGet(elapsed);
        var result = repo.players.record(progress, "Gate", null);
        assertEquals(elapsed, result.finish().elapsed());
        assertFalse(repo.players.record(progress, "Gate", null).saved());
    }

    private long number(Connection db, String sql) throws SQLException {
        try (var statement = db.createStatement(); var row = statement.executeQuery(sql)) {
            assertTrue(row.next());
            return row.getLong(1);
        }
    }

    @Test
    void twelveFinishersTwentySeatsCompetitionRanksAndFinitePrizes() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            String ingot = "NETHERITE_INGOT";
            var options = rules(20, 0, diamond, new Prizes.Item(1, ingot, 3),
                    new Prizes.Item(2, ingot, 2), new Prizes.Item(3, ingot, 1));
            deposit(repo, "DIAMOND", 40);
            deposit(repo, ingot, 5);
            assertThrows(Rejected.class, () -> repo.publish(host, "Host", code, options));
            assertEquals(45, number(db, "SELECT sum(amount) FROM prize_stock"));
            assertEquals(0, number(db, "SELECT count(*) FROM runs"));
            deposit(repo, ingot, 1);
            long run = repo.publish(host, "Host", code, options).id();
            assertEquals(options.prizes(), repo.players.preview(runner, code).rules().prizes());
            assertTrue(repo.prizes.stock(host, code).isEmpty());
            assertThrows(Rejected.class, () -> repo.prizes.withdraw(host, code, ingot, 1));
            repo.change(host, code, "launch");
            var players = new ArrayList<UUID>();
            for (long time : List.of(800, 501, 500, 501, 600, 700, 801, 802, 803, 804, 805, 806)) {
                var player = UUID.randomUUID();
                players.add(player);
                finish(repo, start(repo, run, player), time);
                assertEquals(2, repo.prizes.pending(player, 0).getFirst().remaining());
            }
            var board = repo.settlement.board(host, code, run, 1).entries();
            assertEquals(List.of(1L, 2L, 2L, 4L), board.stream().limit(4).map(Entry::rank).toList());
            assertEquals(2, repo.settlement.board(players.getFirst(), code, run, 2).entries().size());
            assertThrows(Rejected.class, () -> repo.settlement.board(runner, code, run, 1));
            assertThrows(Rejected.class, () -> repo.settlement.board(host, new EventCode("ABCDEF"), run, 1));
            assertEquals(0, number(db, "SELECT count(*) FROM prize_grants WHERE tier>0"));
            repo.change(host, code, "pause");
            repo.change(host, code, "end");
            assertThrows(Rejected.class, () -> repo.change(host, code, "end"));
            assertEquals(24, number(db, "SELECT sum(amount) FROM prize_grants WHERE tier=0"));
            assertEquals(6, number(db, "SELECT sum(amount) FROM prize_grants WHERE tier>0"));
            assertEquals(16, repo.prizes.pending(host, 0).getFirst().remaining());
            assertEquals(3, repo.prizes.pending(players.get(2), 0).getLast().remaining());
            assertEquals(2, repo.prizes.pending(players.get(1), 0).getLast().remaining());
            assertEquals(1, repo.prizes.pending(players.get(3), 0).getLast().remaining());
            assertEquals(1, repo.prizes.pending(players.get(4), 0).size());
        }
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            repo.clock.recover();
            repo.clock.checkpoint(false);
            assertEquals(16, number(db, "SELECT count(*) FROM prize_grants"));
            assertEquals(46, number(db, "SELECT sum(remaining) FROM prize_grants"));
        }
    }

    @Test
    void hostAndViolationDoNotConsumePlacesAndExpiryRefundsUnusedSlots() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            deposit(repo, "DIAMOND", 9);
            long run = repo.publish(host, "Host", code, rules(4, 1000, diamond,
                    new Prizes.Item(1, "DIAMOND", 1))).id();
            repo.change(host, code, "launch");
            var bad = start(repo, run, UUID.randomUUID());
            assertTrue(repo.players.record(bad, null, "COMMAND").saved());
            finish(repo, bad, 5);
            finish(repo, start(repo, run, host), 10);
            finish(repo, start(repo, run, runner), 20);
            var late = start(repo, run, UUID.randomUUID());
            tick.set(1000);
            assertFalse(repo.players.record(late, "Gate", null).saved());
            assertEquals(List.of(run), repo.clock.checkpoint(false));
            assertTrue(repo.clock.checkpoint(false).isEmpty());
            var board = repo.settlement.board(host, code, run, 1);
            assertEquals("COMPLETED", board.state());
            assertEquals(2, board.entries().size());
            assertTrue(board.entries().getFirst().host());
            assertEquals(List.of(0), repo.prizes.pending(bad.player(), 0).stream().map(Grant::tier).toList());
            assertEquals(List.of(0, 1), repo.prizes.pending(runner, 0).stream().map(Grant::tier).toList());
            assertEquals(1, repo.prizes.pending(host, 0).size());
            var refund = repo.prizes.pending(host, 0).getFirst();
            assertEquals(-1, refund.tier());
            assertEquals(4, refund.remaining());
        }
    }

    @Test
    void interruptedOperationsRemainLockedUntilAuditedAndPartialClaimsNeverRepeat() throws Exception {
        long grant;
        long deposit;
        long claim;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            var ledger = repo.prizes;
            assertThrows(DraftRepository.MissingDraft.class, () -> ledger.deposit(runner, code, "DIAMOND", 1));
            deposit(repo, "DIAMOND", 5);
            var drafts = new DraftRepository(db, 5, EventCode::random);
            assertThrows(DraftRepository.MissingDraft.class, () -> drafts.delete(host, code));
            grant = ledger.withdraw(host, code, "DIAMOND", 5).id();
            deposit = ledger.deposit(host, code, "DIAMOND", 2).id();
            assertThrows(DraftRepository.MissingDraft.class, () -> drafts.delete(host, code));
            assertThrows(Rejected.class, () -> ledger.begin(runner, grant, 1));
            assertThrows(Rejected.class, () -> ledger.begin(host, grant, 6));
            claim = ledger.begin(host, grant, 3).id();
            assertThrows(Rejected.class, () -> ledger.begin(host, grant, 1));
            assertThrows(Rejected.class, () -> ledger.review(claim, true, "still in flight"));
        }
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            repo.clock.recover();
            var ledger = repo.prizes;
            assertEquals(2, number(db, "SELECT count(*) FROM prize_ops WHERE state='REVIEW'"));
            assertTrue(ledger.stock(host, code).isEmpty());
            assertThrows(Rejected.class, () -> ledger.deposit(host, code, "DIAMOND", 2));
            assertThrows(Rejected.class, () -> ledger.complete(claim, Result.DONE, "late"));
            assertThrows(Rejected.class, () -> ledger.begin(host, grant, 1));
            assertEquals(claim, ledger.get(host, grant).blocked());
            assertEquals(List.of(deposit, claim), ledger.reviews().stream().map(Review::id).toList());
            ledger.review(deposit, false, "inventory untouched");
            ledger.review(claim, true, "confirmed three delivered");
            assertThrows(Rejected.class, () -> ledger.review(claim, true, "duplicate"));
            assertEquals(2, ledger.get(host, grant).remaining());
            var aborted = ledger.begin(host, grant, 2);
            ledger.complete(aborted.id(), Result.VOID, "offline");
            assertEquals(2, ledger.get(host, grant).remaining());
            var unknown = ledger.begin(host, grant, 2);
            ledger.complete(unknown.id(), Result.REVIEW, "storage exception");
            assertThrows(Rejected.class, () -> ledger.begin(host, grant, 2));
            ledger.review(unknown.id(), false, "verified unchanged");
            new DraftRepository(db, 5, EventCode::random).delete(host, code);
            ledger.complete(ledger.begin(host, grant, 2).id(), Result.DONE, "saved");
            assertThrows(Rejected.class, () -> ledger.begin(host, grant, 1));
            assertTrue(ledger.pending(host, 0).isEmpty());
            assertEquals(5, number(db, "SELECT sum(amount) FROM prize_ops WHERE grant_id IS NOT NULL AND state='DONE'"));
        }
    }

    @Test
    void compiledFinishAndSettlementRollBackAtomicallyAndRecoverWithoutNotification() throws Exception {
        long id;
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            deposit(repo, "DIAMOND", 2);
            deposit(repo, "GOLD_INGOT", 3);
            var options = rules(1, 0, diamond, gold).bind(
                    dev.myevent.domain.collection.Layout.list(1), RulePlan.v1(Goal.NONE));
            String source = "PROGRAM A:DIM V AS SET:ON ENTER Sites:ADD TARGET TO V:";
            assertThrows(Rejected.class, () -> repo.preview(host, code, options, Source.line(source + "END ON:END")));
            var preview = repo.preview(host, code, options,
                    Source.line(source + "IF COUNT(V)>=1 THEN:COMPLETE:END IF:END ON:END"));
            assertEquals(5, number(db, "SELECT sum(amount) FROM prize_stock"));
            id = repo.confirm(host, "Host", code, preview).id();
            repo.change(host, code, "launch");
            var p = start(repo, id, runner);
            sql.executeUpdate("""
                    CREATE TRIGGER fail BEFORE INSERT ON prize_grants
                    BEGIN SELECT RAISE(ABORT,'simulated'); END
                    """);
            assertThrows(SQLException.class, () -> repo.players.record(p, "Gate", null));
            assertEquals(0, number(db, "SELECT count(*) FROM finishes"));
            assertEquals(0, number(db, "SELECT count(reached_ms) FROM assignments"));
            assertTrue(repo.prizes.pending(runner, 0).isEmpty());
            sql.executeUpdate("DROP TRIGGER fail");
            finish(repo, p, 500);
            // No main-thread notification or inventory callback. Leave the active clock unclean.
        }
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            assertEquals(1, repo.clock.recover());
            assertEquals(500, repo.players.result(runner, code, id).elapsed());
            assertEquals(1, repo.prizes.pending(runner, 0).size());
            repo.change(host, code, "end");
            assertTrue(repo.settlement.board(host, code, id, 1).held());
            assertTrue(repo.prizes.issued(id, null).isEmpty());
            sql.executeUpdate("""
                    CREATE TRIGGER fail BEFORE INSERT ON prize_grants WHEN new.tier>0
                    BEGIN SELECT RAISE(ABORT,'simulated'); END
                    """);
            assertThrows(SQLException.class, () -> repo.settlement.checkClock(id));
            assertTrue(repo.settlement.board(host, code, id, 1).held());
            sql.executeUpdate("DROP TRIGGER fail");
            repo.settlement.checkClock(id);
            assertThrows(Rejected.class, () -> repo.settlement.checkClock(id));
            assertEquals(2, repo.prizes.pending(runner, 0).size());
            assertEquals(1, repo.prizes.issued(id, null).size());
            assertEquals(1, number(db, "SELECT count(*) FROM run_history WHERE action='SETTLED'"));
        }
    }

    @Test
    void timingIncludesDisconnectAndExcludesPauseAndDowntimeBeforeRanking() throws Exception {
        long run;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            run = repo.publish(host, "Host", code, rules(2, 0)).id();
            repo.change(host, code, "launch");
            start(repo, run, runner);
            tick.addAndGet(20_000);
            repo.clock.checkpoint(false);
            tick.addAndGet(10_000);
            var restored = repo.players.restore(runner).getFirst().progress();
            repo.change(host, code, "pause");
            assertThrows(Rejected.class, () -> repo.change(host, code, "pause"));
            assertFalse(repo.players.record(restored, "Gate", null).saved());
            assertThrows(Rejected.class, () -> repo.players.join(host, code, run));
            assertThrows(Rejected.class, () -> repo.players.start(host, code));
            tick.addAndGet(30_000);
            repo.clock.checkpoint(true);
        }
        tick.addAndGet(60_000);
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            assertEquals(0, repo.clock.recover());
            assertEquals(State.PAUSED, repo.owned(host, code).state());
            var progress = repo.change(host, code, "resume", Set.of(runner)).resumed().getFirst().progress();
            tick.addAndGet(10_000);
            assertEquals(40_000, repo.players.record(progress, "Gate", null).finish().elapsed());
            repo.change(host, code, "end");
            assertEquals(40_000, repo.settlement.board(host, code, run, 1).entries().getFirst().elapsed());
            assertEquals(40_000, number(db, "SELECT finished_ms-started_ms FROM finishes JOIN participants USING(run_id,player)"));
        }
    }

    @Test
    void cancellationRefundsAllAndReissueDoesNotReuseFundsOrClaims() throws Exception {
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            deposit(repo, "DIAMOND", 5);
            var rules = rules(2, 0, diamond);
            var first = repo.publish(host, "Host", code, rules);
            repo.change(host, code, "cancel");
            var refund = repo.prizes.issued(first.id(), null).getFirst();
            assertEquals(4, refund.remaining());
            assertThrows(Rejected.class, () -> repo.publish(host, "Host", code, rules));
            deposit(repo, "DIAMOND", 3);
            var next = repo.publish(host, "Host", code, rules);
            assertNotEquals(first.id(), next.id());
            assertEquals(refund, repo.prizes.get(host, refund.id()));
            assertTrue(repo.prizes.issued(next.id(), null).isEmpty());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"cancel", "end", "pause", "expire", "free"})
    void repeatedBootsPreserveTerminalResultsAndRefunds(String scenario) throws Exception {
        boolean free = scenario.equals("free");
        boolean cancel = scenario.equals("cancel");
        boolean expire = scenario.equals("expire");
        long run;
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            if (!free) {
                deposit(repo, "DIAMOND", 4);
                deposit(repo, "GOLD_INGOT", 3);
            }
            run = repo.publish(host, "Host", code, free ? rules(2, 0) : rules(2, 1000, diamond, gold)).id();
            if (cancel) {
                repo.change(host, code, "cancel");
            } else {
                repo.change(host, code, "launch");
                finish(repo, start(repo, run, runner), 20);
                start(repo, run, UUID.randomUUID());
                if (expire) {
                    tick.set(1000);
                    assertEquals(List.of(run), repo.clock.checkpoint(false));
                } else {
                    if (scenario.equals("pause")) repo.change(host, code, "pause");
                    repo.change(host, code, "end");
                }
            }
            repo.clock.checkpoint(true);
        }
        for (int boot = 0; boot < 2; boot++) {
            try (var db = Database.open(file(), 500)) {
                var repo = open(db);
                assertEquals(0, repo.clock.recover());
                assertThrows(Rejected.class, () -> repo.change(host, code, "end"));
                assertTrue(repo.clock.checkpoint(false).isEmpty());
                var board = repo.settlement.board(host, code, run, 1);
                assertEquals(cancel ? "CANCELLED" : "COMPLETED", board.state());
                assertEquals(cancel ? 0 : 1, board.entries().size());
                if (!cancel) assertEquals(20, board.entries().getFirst().elapsed());
                assertEquals(free ? 0 : 1, number(db, "SELECT count(*) FROM run_history WHERE action='SETTLED'"));
                assertEquals(free ? 0 : cancel ? 2 : 3, number(db, "SELECT count(*) FROM prize_grants"));
                assertEquals(free ? 0 : cancel ? 7 : 2,
                        number(db, "SELECT coalesce(sum(remaining),0) FROM prize_grants WHERE tier=-1"));
                assertEquals(free || cancel ? 0 : 2, repo.prizes.pending(runner, 0).size());
                assertEquals(0, number(db, "SELECT count(*) FROM prize_ops WHERE grant_id IS NOT NULL"));
            }
        }
    }

    @Test
    void v4MigrationRollsBackAndOldFinishesRankWithoutRetroactiveRewards() throws Exception {
        long id;
        try (var db = Database.open(file(), 500); var sql = db.createStatement()) {
            var repo = open(db);
            id = repo.publish(host, "Host", code, rules(2, 0)).id();
            repo.change(host, code, "launch");
            finish(repo, start(repo, id, runner), 375);
            repo.change(host, code, "end");
            removePrizeSchema(sql);
            sql.executeUpdate("PRAGMA user_version=4");
            sql.executeUpdate("CREATE TABLE prize_ops(existing TEXT)");
        }
        assertThrows(SQLException.class, () -> Database.open(file(), 500));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file()); var sql = db.createStatement()) {
            assertEquals(4, number(db, "PRAGMA user_version"));
            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT display_name FROM participants"));
            assertThrows(SQLException.class, () -> sql.executeQuery("SELECT * FROM prize_grants"));
            sql.executeUpdate("DROP TABLE prize_ops");
        }
        try (var db = Database.open(file(), 500)) {
            var repo = open(db);
            repo.clock.recover();
            assertEquals(6, number(db, "PRAGMA user_version"));
            var winner = repo.settlement.board(host, code, id, 1).entries().getFirst();
            assertEquals(375, winner.elapsed());
            assertEquals(runner.toString(), winner.name());
            assertTrue(repo.prizes.pending(runner, 0).isEmpty());
            assertEquals(0, number(db, "SELECT count(*) FROM pragma_foreign_key_check"));
        }
    }
}

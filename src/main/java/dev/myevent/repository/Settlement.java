package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Goal;
import dev.myevent.domain.Prizes;
import dev.myevent.domain.Run;
import dev.myevent.repository.RunRepository.Rejected;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Only committed finishes and the frozen run policy determine payout order. No inventory access. */
public final class Settlement {
    private final RunStore store;

    Settlement(RunStore store) {
        this.store = store;
    }

    public record Entry(long rank, String name, long elapsed, long sequence, boolean host) {}
    public record Board(String state, boolean held, List<Entry> entries) {}

    // Same eligibility and order for display and awards. Hosts compete but never consume a prize slot.
    private static final String SCORES = """
            SELECT f.player,coalesce(p.display_name,f.player) AS name,f.elapsed_ms,f.sequence,
                   e.owner_uuid=f.player AS host
            FROM finishes f JOIN participants p USING(run_id,player)
            JOIN runs r ON r.id=f.run_id JOIN events e ON e.id=r.event_id
            WHERE f.run_id=? AND (r.strict=0 OR p.violation IS NULL)
            """;

    public Board board(UUID viewer, EventCode code, long run, int page) throws SQLException {
        if (page < 1) throw new Rejected("prizeUsage");
        String state = store.query("""
                SELECT r.state FROM runs r JOIN events e ON e.id=r.event_id
                WHERE r.id=? AND e.code=? AND (e.owner_uuid=? OR EXISTS
                  (SELECT 1 FROM participants WHERE run_id=r.id AND player=?))
                """, r -> r.getString(1), run, code.value(), viewer, viewer)
                .stream().findFirst().orElseThrow(() -> new Rejected("denied"));
        var entries = store.query("WITH scores AS (" + SCORES + """
                ) SELECT rank() OVER (ORDER BY elapsed_ms),name,elapsed_ms,sequence,host
                FROM scores ORDER BY elapsed_ms,sequence LIMIT 10 OFFSET ?
                """, r -> new Entry(r.getLong(1), r.getString(2), r.getLong(3), r.getLong(4), r.getBoolean(5)),
                run, (page - 1L) * 10);
        return new Board(state, held(run), entries);
    }

    Prizes read(long id) throws SQLException {
        return new Prizes(store.query("SELECT tier,item,amount FROM prize_rules WHERE run_id=? ORDER BY tier",
                r -> new Prizes.Item(r.getInt(1), r.getString(2), r.getInt(3)), id));
    }

    void freeze(long run, Draft draft, Run.Rules rules) throws SQLException {
        if (rules.prizes().items().isEmpty()) return;
        if (rules.goal() instanceof Goal.None) throw new Rejected("prizeGoal");
        for (var cost : rules.prizes().required(rules.capacity()).entrySet()) {
            PrizeLedger.debit(store, draft.id(), cost.getKey(), cost.getValue());
        }
        for (var item : rules.prizes().items()) {
            store.update("INSERT INTO prize_rules(run_id,tier,item,amount) VALUES(?,?,?,?)",
                    run, item.tier(), item.material(), item.amount());
        }
    }

    /** Called inside the finish transaction for one player, or during reconciliation for the entire run. */
    void finish(long run, UUID player) throws SQLException {
        store.update("""
                INSERT INTO prize_grants(event_id,run_id,player,item,tier,amount,remaining,created_at)
                SELECT r.event_id,f.run_id,f.player,q.item,0,q.amount,q.amount,?
                FROM prize_rules q JOIN finishes f USING(run_id)
                JOIN runs r ON r.id=q.run_id JOIN events e ON e.id=r.event_id
                WHERE q.run_id=? AND q.tier=0 AND f.player<>e.owner_uuid %s
                ON CONFLICT(run_id,player,tier,item) DO NOTHING
                """.formatted(player == null ? "" : "AND f.player=?"),
                player == null ? new Object[]{System.currentTimeMillis(), run}
                        : new Object[]{System.currentTimeMillis(), run, player});
    }

    private boolean held(long id) throws SQLException {
        return store.count("""
                SELECT EXISTS(SELECT 1 FROM run_history WHERE run_id=? AND action='UNCLEAN_RECOVERY'
                  AND id>coalesce((SELECT max(id) FROM run_history WHERE run_id=? AND action='CLOCK_CHECKED'),0))
                """, id, id) != 0;
    }

    /** Console-only release after verifying timing evidence. Never change finishes or manually specify a winner. */
    public void checkClock(long id) throws SQLException {
        Database.transaction(store.db, () -> {
            if (!held(id)) throw new Rejected("runState");
            store.update("""
                    INSERT INTO run_history(run_id,action,at,elapsed_ms)
                    SELECT id,'CLOCK_CHECKED',?,elapsed_ms FROM runs WHERE id=?
                    """, System.currentTimeMillis(), id);
            settle(id);
            return null;
        });
    }

    // Runs in the same transaction as end, expiry, cancellation or recovery.
    void settle(long id) throws SQLException {
        if (store.count("SELECT count(*) FROM prize_rules WHERE run_id=?", id) == 0
                || store.count("SELECT count(*) FROM run_history WHERE run_id=? AND action='SETTLED'", id) != 0) return;
        var run = store.query("""
                SELECT r.state,r.capacity,r.event_id,e.owner_uuid FROM runs r JOIN events e ON e.id=r.event_id WHERE r.id=?
                """, r -> new Frozen(r.getString(1), r.getInt(2), r.getString(3), r.getString(4)), id).getFirst();
        var prizes = read(id);
        if (!run.state.equals("CANCELLED")) {
            finish(id, null);
            if (!run.state.equals("COMPLETED")) return;
            if (prizes.items().stream().anyMatch(item -> item.tier() > 0) && held(id)) return;
            store.update("WITH scores AS (" + SCORES + """
                    ), winners AS (
                        SELECT player,row_number() OVER (ORDER BY elapsed_ms,sequence) AS place FROM scores WHERE host=0
                    )
                    INSERT INTO prize_grants(event_id,run_id,player,item,tier,amount,remaining,created_at)
                    SELECT ?,q.run_id,w.player,q.item,q.tier,q.amount,q.amount,?
                    FROM winners w JOIN prize_rules q ON q.tier=w.place WHERE q.run_id=?
                    ON CONFLICT(run_id,player,tier,item) DO NOTHING
                    """, id, run.event, System.currentTimeMillis(), id);
        }
        for (var cost : prizes.required(run.capacity).entrySet()) {
            long assigned = store.count("""
                    SELECT coalesce(sum(amount),0) FROM prize_grants WHERE run_id=? AND item=? AND tier>=0
                    """, id, cost.getKey());
            long refund = cost.getValue() - assigned;
            if (refund < 0) throw new SQLException("Overallocated run " + id);
            if (refund > 0) {
                store.update("""
                        INSERT INTO prize_grants(event_id,run_id,player,item,tier,amount,remaining,created_at)
                        VALUES(?,?,?,?,-1,?,?,?)
                        """, run.event, id, run.owner, cost.getKey(), refund, refund, System.currentTimeMillis());
            }
        }
        store.update("""
                INSERT INTO run_history(run_id,action,at,elapsed_ms)
                SELECT id,'SETTLED',?,elapsed_ms FROM runs WHERE id=?
                """, System.currentTimeMillis(), id);
    }

    void recover() throws SQLException {
        int frozen = store.update("""
                UPDATE prize_ops SET state='REVIEW',updated_at=?,evidence=evidence||' / INTERRUPTED'
                WHERE state='INTENT'
                """, System.currentTimeMillis());
        if (frozen != 0) System.getLogger("myEvent").log(System.Logger.Level.WARNING,
                "Interrupted prize operations require review: " + frozen);
        for (long run : store.query("""
                SELECT DISTINCT run_id FROM prize_rules q WHERE NOT EXISTS
                  (SELECT 1 FROM run_history h WHERE h.run_id=q.run_id AND h.action='SETTLED')
                """, r -> r.getLong(1))) settle(run);
    }

    private record Frozen(String state, int capacity, String event, String owner) {}
}

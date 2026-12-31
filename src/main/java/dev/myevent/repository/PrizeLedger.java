package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.EventCode;
import dev.myevent.repository.RunRepository.Rejected;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** No inventory mutation is authorized until the corresponding INTENT transaction has committed. */
public final class PrizeLedger {
    private final RunStore store;
    private final DraftRepository drafts;

    PrizeLedger(RunStore store, DraftRepository drafts) {
        this.store = store;
        this.drafts = drafts;
    }

    public record Stock(String item, long amount) {}
    public record Grant(long id, String code, long run, UUID player, String item, int tier, long remaining, long blocked) {}
    public record Operation(long id, UUID player, long grant, String item, int amount) {
        public boolean deposit() { return grant == 0; }
    }
    public enum Result { DONE, VOID, REVIEW }

    public record Review(long id, String code, String player, String item, int amount, long grant,
                         String state, String evidence) {}

    public List<Review> reviews() throws SQLException {
        return store.query("""
                SELECT o.id,e.code,o.player,o.item,o.amount,o.grant_id,o.state,o.evidence
                FROM prize_ops o JOIN events e ON e.id=o.event_id
                WHERE o.state IN ('INTENT','REVIEW') ORDER BY o.id LIMIT 20
                """, row -> new Review(row.getLong(1), row.getString(2), row.getString(3), row.getString(4),
                row.getInt(5), row.getLong(6), row.getString(7), row.getString(8)));
    }

    public List<Stock> stock(UUID owner, EventCode code) throws SQLException {
        var draft = drafts.find(owner, code).orElseThrow(DraftRepository.MissingDraft::new);
        return store.query("SELECT item,amount FROM prize_stock WHERE event_id=? AND amount>0 ORDER BY item",
                r -> new Stock(r.getString(1), r.getLong(2)), draft.id());
    }

    static void debit(RunStore store, UUID event, String item, long amount) throws SQLException {
        if (amount <= 0 || store.update("""
                UPDATE prize_stock SET amount=amount-? WHERE event_id=? AND item=? AND amount>=?
                """, amount, event, item, amount) != 1) throw new Rejected("prizeShort");
    }

    public Grant withdraw(UUID owner, EventCode code, String item, int amount) throws SQLException {
        return Database.transaction(store.db, () -> {
            var draft = drafts.find(owner, code).orElseThrow(DraftRepository.MissingDraft::new);
            debit(store, draft.id(), item, amount);
            store.update("""
                    INSERT INTO prize_grants(event_id,player,item,tier,amount,remaining,created_at)
                    VALUES(?,?,?,-2,?,?,?)
                    """, draft.id(), owner, item, amount, amount, System.currentTimeMillis());
            return get(owner, store.count("SELECT last_insert_rowid()"));
        });
    }

    private static final String PENDING = """
            SELECT g.id,e.code,g.run_id,g.player,g.item,g.tier,g.remaining,o.id
            FROM prize_grants g JOIN events e ON e.id=g.event_id
            LEFT JOIN prize_ops o ON o.grant_id=g.id AND o.state IN ('INTENT','REVIEW')
            WHERE g.remaining>0
            """;

    private static Grant grant(ResultSet row) throws SQLException {
        return new Grant(row.getLong(1), row.getString(2), row.getLong(3), UUID.fromString(row.getString(4)),
                row.getString(5), row.getInt(6), row.getLong(7), row.getLong(8));
    }

    public List<Grant> pending(UUID player, long after) throws SQLException {
        return store.query(PENDING + " AND g.player=? AND g.id>? ORDER BY g.id LIMIT 10",
                PrizeLedger::grant, player, after);
    }

    public Grant get(UUID player, long id) throws SQLException {
        return store.query(PENDING + " AND g.player=? AND g.id=?", PrizeLedger::grant, player, id)
                .stream().findFirst().orElseThrow(() -> new Rejected("noClaim"));
    }

    /** Automatic dispatch is scoped to the committed event, never a sweep of historical claims. */
    public List<Grant> issued(long run, UUID finisher) throws SQLException {
        if (finisher != null) {
            return store.query(PENDING + " AND g.run_id=? AND g.player=? AND g.tier=0 AND o.id IS NULL",
                    PrizeLedger::grant, run, finisher);
        }
        return store.query(PENDING + " AND g.run_id=? AND g.tier<>0 AND o.id IS NULL", PrizeLedger::grant, run);
    }

    public Operation deposit(UUID owner, EventCode code, String item, int amount) throws SQLException {
        return Database.transaction(store.db, () -> {
            var draft = drafts.find(owner, code).orElseThrow(DraftRepository.MissingDraft::new);
            if (store.count("""
                    SELECT count(*) FROM prize_ops WHERE event_id=? AND grant_id IS NULL
                    AND state IN ('INTENT','REVIEW')
                    """, draft.id()) != 0) throw new Rejected("prizeBlocked");
            return intent(draft.id(), owner, null, item, amount);
        });
    }

    public Operation begin(UUID player, long id, int amount) throws SQLException {
        return Database.transaction(store.db, () -> {
            Grant grant = get(player, id);
            if (grant.blocked() != 0) throw new Rejected("prizeBlocked");
            if (amount > grant.remaining()) throw new Rejected("noClaim");
            UUID event = store.query("SELECT event_id FROM prize_grants WHERE id=?",
                    r -> UUID.fromString(r.getString(1)), id).getFirst();
            return intent(event, player, id, grant.item(), amount);
        });
    }

    private Operation intent(UUID event, UUID player, Long grant, String item, int amount) throws SQLException {
        long now = System.currentTimeMillis();
        store.update("""
                INSERT INTO prize_ops(event_id,player,grant_id,item,amount,state,created_at,updated_at,evidence)
                VALUES(?,?,?,?,?,'INTENT',?,?,'PREPARED')
                """, event, player, grant, item, amount, now, now);
        return new Operation(store.count("SELECT last_insert_rowid()"), player, grant == null ? 0 : grant, item, amount);
    }

    public void complete(long id, Result result, String evidence) throws SQLException {
        record(id, "INTENT", result, evidence);
    }

    public void review(long id, boolean applied, String evidence) throws SQLException {
        if (evidence.isBlank()) throw new Rejected("prizeUsage");
        record(id, "REVIEW", applied ? Result.DONE : Result.VOID, "CONSOLE " + evidence);
    }

    private void record(long id, String expected, Result result, String evidence) throws SQLException {
        Database.transaction(store.db, () -> {
            if (store.update("""
                    UPDATE prize_ops SET state=?,updated_at=?,evidence=evidence||' / '||? WHERE id=? AND state=?
                    """, result, System.currentTimeMillis(), evidence, id, expected) != 1) throw new Rejected("prizeBlocked");
            if (result != Result.DONE) return null;
            int credited = store.update("""
                    INSERT INTO prize_stock(event_id,item,amount)
                    SELECT event_id,item,amount FROM prize_ops WHERE id=? AND grant_id IS NULL
                    ON CONFLICT(event_id,item) DO UPDATE SET amount=amount+excluded.amount
                    """, id);
            if (credited == 0 && store.update("""
                    UPDATE prize_grants AS g SET remaining=g.remaining-o.amount FROM prize_ops AS o
                    WHERE o.id=? AND g.id=o.grant_id AND g.player=o.player AND g.event_id=o.event_id
                      AND g.item=o.item AND g.remaining>=o.amount
                    """, id) != 1) throw new SQLException("Invalid delivery " + id);
            return null;
        });
    }
}

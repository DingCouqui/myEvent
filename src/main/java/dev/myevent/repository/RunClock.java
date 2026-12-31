package dev.myevent.repository;

import dev.myevent.database.Database;

import java.sql.SQLException;
import java.util.List;
import java.util.function.LongSupplier;

/** anchor_ms belongs to one process only. Never subtract ticks from different boots. */
public final class RunClock {
    private final RunStore store;
    private final LongSupplier ticks;
    private final Settlement settlement;

    RunClock(RunStore store, LongSupplier ticks, Settlement settlement) {
        this.settlement = settlement;
        this.store = store;
        this.ticks = ticks;
    }

    long now() {
        return ticks.getAsLong();
    }

    void audit(long id, String action, long elapsed) throws SQLException {
        store.update("INSERT INTO run_history(run_id,action,elapsed_ms,at) VALUES(?,?,?,?)",
                id, action, elapsed, System.currentTimeMillis());
    }

    public int recover() throws SQLException {
        return Database.transaction(store.db, () -> {
            long wall = System.currentTimeMillis();
            int uncertain = store.update("""
                    INSERT INTO run_history(run_id,action,at,elapsed_ms,previous_checkpoint)
                    SELECT id,'UNCLEAN_RECOVERY',?,elapsed_ms,checkpoint_at FROM runs
                    WHERE state='RUNNING' AND anchor_ms IS NOT NULL
                    """, wall);
            store.update("""
                    UPDATE runs SET anchor_ms=?, checkpoint_at=?, epoch=epoch+1 WHERE state='RUNNING'
                    """, now(), wall);
            settlement.recover();
            return uncertain;
        });
    }

    public List<Long> checkpoint(boolean shutdown) throws SQLException {
        return Database.transaction(store.db, () -> {
            long tick = now();
            long wall = System.currentTimeMillis();
            store.update("""
                    UPDATE runs SET elapsed_ms=elapsed_ms+(?-anchor_ms),anchor_ms=?,checkpoint_at=?
                    WHERE state='RUNNING' AND anchor_ms IS NOT NULL
                    """, tick, shutdown ? null : tick, wall);
            var expired = store.query("""
                    SELECT id FROM runs WHERE state='RUNNING' AND duration_ms>0 AND elapsed_ms>=duration_ms
                    """, row -> row.getLong(1));
            for (long id : expired) {
                store.update("""
                        UPDATE runs SET state='COMPLETED',elapsed_ms=duration_ms,anchor_ms=NULL,epoch=epoch+1 WHERE id=?
                        """, id);
                store.update("""
                        INSERT INTO run_history(run_id,action,at,elapsed_ms)
                        SELECT id,'EXPIRED',?,elapsed_ms FROM runs WHERE id=?
                        """, wall, id);
                settlement.settle(id);
            }
            return expired;
        });
    }
}

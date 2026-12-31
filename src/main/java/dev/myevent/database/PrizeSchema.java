package dev.myevent.database;

import java.sql.SQLException;
import java.sql.Statement;

final class PrizeSchema {
    private PrizeSchema() {}

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("CREATE INDEX run_audit ON run_history(run_id,action,id)");
        sql.executeUpdate("ALTER TABLE participants ADD COLUMN display_name TEXT");
        sql.executeUpdate("""
                CREATE TABLE prize_stock (
                    event_id TEXT NOT NULL REFERENCES events(id), item TEXT NOT NULL,
                    amount INTEGER NOT NULL CHECK(amount>=0), PRIMARY KEY(event_id,item)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE prize_rules (
                    run_id INTEGER NOT NULL REFERENCES run_conditions(run_id),
                    tier INTEGER NOT NULL CHECK(tier BETWEEN 0 AND 32), item TEXT NOT NULL,
                    amount INTEGER NOT NULL CHECK(amount BETWEEN 1 AND 64),
                    PRIMARY KEY(run_id,tier)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE prize_grants (
                    id INTEGER PRIMARY KEY, event_id TEXT NOT NULL REFERENCES events(id),
                    run_id INTEGER REFERENCES runs(id), player TEXT NOT NULL, item TEXT NOT NULL,
                    tier INTEGER NOT NULL, amount INTEGER NOT NULL CHECK(amount>0),
                    remaining INTEGER NOT NULL CHECK(remaining BETWEEN 0 AND amount), created_at INTEGER NOT NULL,
                    CHECK((tier=-2 AND run_id IS NULL) OR (tier BETWEEN -1 AND 32 AND run_id IS NOT NULL)),
                    UNIQUE(run_id,player,tier,item)
                ) STRICT
                """);
        sql.executeUpdate("CREATE INDEX prize_pending ON prize_grants(player,id) WHERE remaining>0");
        sql.executeUpdate("""
                CREATE TABLE prize_ops (
                    id INTEGER PRIMARY KEY, event_id TEXT NOT NULL REFERENCES events(id),
                    player TEXT NOT NULL, grant_id INTEGER REFERENCES prize_grants(id),
                    item TEXT NOT NULL, amount INTEGER NOT NULL CHECK(amount BETWEEN 1 AND 2304),
                    state TEXT NOT NULL CHECK(state IN ('INTENT','REVIEW','DONE','VOID')),
                    created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL, evidence TEXT NOT NULL
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE UNIQUE INDEX prize_inflight ON prize_ops(grant_id) WHERE state IN ('INTENT','REVIEW')
                """);
        sql.executeUpdate("""
                CREATE INDEX prize_deposits ON prize_ops(event_id)
                WHERE grant_id IS NULL AND state IN ('INTENT','REVIEW')
                """);
        sql.executeUpdate("PRAGMA user_version = 5");
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT display_name FROM participants LIMIT 0").close();
        sql.executeQuery("SELECT event_id,item,amount FROM prize_stock LIMIT 0").close();
        sql.executeQuery("SELECT run_id,tier,item,amount FROM prize_rules LIMIT 0").close();
        sql.executeQuery("""
                SELECT id,event_id,run_id,player,item,tier,amount,remaining,created_at FROM prize_grants LIMIT 0
                """).close();
        sql.executeQuery("""
                SELECT id,event_id,player,grant_id,item,amount,state,created_at,updated_at,evidence FROM prize_ops LIMIT 0
                """).close();
    }
}

package dev.myevent.database;

import java.sql.SQLException;
import java.sql.Statement;

final class FinishSchema {
    private FinishSchema() {}

    static void create(Statement sql) throws SQLException {
        // Absence of a rule keeps all pre-V4 runs progress-only.
        sql.executeUpdate("""
                CREATE TABLE run_conditions (
                    run_id INTEGER PRIMARY KEY REFERENCES runs(id),
                    threshold INTEGER, position_groups TEXT,
                    CHECK ((threshold IS NOT NULL AND threshold > 0 AND position_groups IS NULL) OR
                           (threshold IS NULL AND position_groups IS NOT NULL AND length(position_groups) > 0))
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE finishes (
                    run_id INTEGER NOT NULL REFERENCES run_conditions(run_id),
                    player TEXT NOT NULL, sequence INTEGER NOT NULL CHECK(sequence>0),
                    finished_ms INTEGER NOT NULL CHECK(finished_ms>=0),
                    elapsed_ms INTEGER NOT NULL CHECK(elapsed_ms BETWEEN 0 AND finished_ms),
                    target TEXT NOT NULL, matched_groups TEXT NOT NULL,
                    PRIMARY KEY(run_id,player), UNIQUE(run_id,sequence),
                    FOREIGN KEY(run_id,player,target) REFERENCES assignments(run_id,player,target)
                ) STRICT
                """);
        sql.executeUpdate("PRAGMA user_version = 4");
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("SELECT run_id,threshold,position_groups FROM run_conditions LIMIT 0").close();
        sql.executeQuery("""
                SELECT run_id,player,sequence,finished_ms,elapsed_ms,target,matched_groups FROM finishes LIMIT 0
                """).close();
    }
}

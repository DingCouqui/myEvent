package dev.myevent.database;

import java.sql.SQLException;
import java.sql.Statement;

final class RunSchema {
    private RunSchema() {}

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE runs (
                    id INTEGER PRIMARY KEY,
                    event_id TEXT NOT NULL, version INTEGER NOT NULL, host_name TEXT NOT NULL,
                    state TEXT NOT NULL CHECK(state IN ('PUBLISHED','RUNNING','PAUSED','COMPLETED','CANCELLED')),
                    epoch INTEGER NOT NULL DEFAULT 0,
                    rows INTEGER NOT NULL CHECK(rows>0), cols INTEGER NOT NULL CHECK(cols>0),
                    mode TEXT NOT NULL CHECK(mode IN ('ALL','STANDARD','SHARED','INDIVIDUAL')),
                    shape TEXT NOT NULL CHECK(shape IN ('ALL','SPHERE','BOX')),
                    strict INTEGER NOT NULL CHECK(strict IN (0,1)),
                    private INTEGER NOT NULL CHECK(private IN (0,1)),
                    late INTEGER NOT NULL CHECK(late IN (0,1)),
                    capacity INTEGER NOT NULL CHECK(capacity>0),
                    duration_ms INTEGER NOT NULL CHECK(duration_ms>=0),
                    personal_ms INTEGER NOT NULL CHECK(personal_ms>=0),
                    elapsed_ms INTEGER NOT NULL DEFAULT 0 CHECK(elapsed_ms>=0),
                    anchor_ms INTEGER, checkpoint_at INTEGER NOT NULL,
                    FOREIGN KEY(event_id,version) REFERENCES event_versions(event_id,version)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE UNIQUE INDEX current_run ON runs(event_id)
                WHERE state IN ('PUBLISHED','RUNNING','PAUSED')
                """);
        sql.executeUpdate("CREATE INDEX run_state ON runs(state)");
        sql.executeUpdate("""
                CREATE TABLE run_history (
                    id INTEGER PRIMARY KEY, run_id INTEGER NOT NULL REFERENCES runs(id),
                    action TEXT NOT NULL, at INTEGER NOT NULL, elapsed_ms INTEGER NOT NULL,
                    previous_checkpoint INTEGER
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE run_targets (
                    run_id INTEGER NOT NULL REFERENCES runs(id), slot INTEGER NOT NULL CHECK(slot>0),
                    target TEXT NOT NULL, PRIMARY KEY(run_id,slot), UNIQUE(run_id,target)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE invitations (
                    run_id INTEGER NOT NULL REFERENCES runs(id), player TEXT NOT NULL,
                    PRIMARY KEY(run_id,player)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE participants (
                    run_id INTEGER NOT NULL REFERENCES runs(id), player TEXT NOT NULL,
                    joined_at INTEGER NOT NULL, started_ms INTEGER CHECK(started_ms>=0), violation TEXT,
                    PRIMARY KEY(run_id,player)
                ) STRICT
                """);
        sql.executeUpdate("CREATE INDEX player_runs ON participants(player,run_id)");
        sql.executeUpdate("""
                CREATE TABLE assignments (
                    run_id INTEGER NOT NULL, player TEXT NOT NULL, slot INTEGER NOT NULL CHECK(slot>0),
                    target TEXT NOT NULL, reached_ms INTEGER CHECK(reached_ms>=0),
                    PRIMARY KEY(run_id,player,slot), UNIQUE(run_id,player,target),
                    FOREIGN KEY(run_id,player) REFERENCES participants(run_id,player),
                    FOREIGN KEY(run_id,target) REFERENCES run_targets(run_id,target)
                ) STRICT
                """);
        sql.executeUpdate("PRAGMA user_version = 3");
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("""
                SELECT id,event_id,version,host_name,state,epoch,rows,cols,mode,shape,strict,private,late,
                       capacity,duration_ms,personal_ms,elapsed_ms,anchor_ms,checkpoint_at FROM runs LIMIT 0
                """).close();
        sql.executeQuery("SELECT id,run_id,action,at,elapsed_ms,previous_checkpoint FROM run_history LIMIT 0").close();
        sql.executeQuery("SELECT run_id,slot,target FROM run_targets LIMIT 0").close();
        sql.executeQuery("SELECT run_id,player FROM invitations LIMIT 0").close();
        sql.executeQuery("SELECT run_id,player,joined_at,started_ms,violation FROM participants LIMIT 0").close();
        sql.executeQuery("SELECT run_id,player,slot,target,reached_ms FROM assignments LIMIT 0").close();
    }
}

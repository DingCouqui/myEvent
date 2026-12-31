package dev.myevent.database;

import java.sql.SQLException;
import java.sql.Statement;

final class EditorSchema {
    private EditorSchema() {}

    static void create(Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE editor_versions(
                  event_id TEXT NOT NULL, version INTEGER NOT NULL, description TEXT NOT NULL,
                  rows INTEGER NOT NULL, cols INTEGER NOT NULL, mode TEXT NOT NULL, shape TEXT NOT NULL,
                  strict INTEGER NOT NULL, private INTEGER NOT NULL, late INTEGER NOT NULL,
                  capacity INTEGER NOT NULL, duration_ms INTEGER NOT NULL, personal_ms INTEGER NOT NULL,
                  prizes TEXT NOT NULL, goal TEXT NOT NULL, model INTEGER NOT NULL,
                  input TEXT NOT NULL, language INTEGER NOT NULL, source TEXT NOT NULL,
                  PRIMARY KEY(event_id,version),
                  FOREIGN KEY(event_id,version) REFERENCES event_versions(event_id,version)
                ) STRICT
                """);
        sql.executeUpdate("""
                CREATE TABLE run_plans(
                  run_id INTEGER PRIMARY KEY REFERENCES runs(id), model INTEGER NOT NULL,
                  trigger_kind TEXT NOT NULL, progress TEXT NOT NULL, outcome TEXT NOT NULL,
                  goal TEXT NOT NULL, input TEXT NOT NULL, language INTEGER NOT NULL, source TEXT NOT NULL,
                  description TEXT NOT NULL
                ) STRICT
                """);
        sql.executeUpdate("""
                INSERT INTO run_plans
                SELECT r.id,1,'FIRST_ASSIGNED_ENTER','DISTINCT_TARGETS_PER_PLAYER_RUN',
                    CASE WHEN c.run_id IS NULL THEN 'PROGRESS_ONLY' ELSE 'FIRST_FINISH' END,
                    CASE WHEN c.threshold IS NOT NULL THEN 'C'||c.threshold
                         WHEN c.position_groups IS NOT NULL THEN 'P'||c.position_groups ELSE '-' END,
                    'LEGACY',0,'',''
                FROM runs r LEFT JOIN run_conditions c ON c.run_id=r.id
                """);
        sql.executeUpdate("PRAGMA user_version=6");
    }

    static void verify(Statement sql) throws SQLException {
        sql.executeQuery("""
                SELECT event_id,version,description,rows,cols,mode,shape,strict,private,late,capacity,
                  duration_ms,personal_ms,prizes,goal,model,input,language,source FROM editor_versions LIMIT 0
                """).close();
        sql.executeQuery("""
                SELECT run_id,model,trigger_kind,progress,outcome,goal,input,language,source,description
                FROM run_plans LIMIT 0
                """).close();
    }
}

package dev.myevent.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

abstract class DatabaseFixture {
    @TempDir(cleanup = CleanupMode.NEVER) Path dir;

    static void removeEditorSchema(java.sql.Statement sql) throws java.sql.SQLException {
        sql.executeUpdate("DROP TABLE run_plans");
        sql.executeUpdate("DROP TABLE editor_versions");
    }

    static void removePrizeSchema(java.sql.Statement sql) throws java.sql.SQLException {
        removeEditorSchema(sql);
        for (String table : List.of("prize_ops", "prize_grants", "prize_rules", "prize_stock")) {
            sql.executeUpdate("DROP TABLE " + table);
        }
        sql.executeUpdate("DROP INDEX run_audit");
        sql.executeUpdate("ALTER TABLE participants DROP COLUMN display_name");
    }

    // Windows may briefly retain SQLite sidecars. Retry the root directory too.
    @AfterEach
    void removeDatabaseFiles() throws Exception {
        for (int attempt = 0; attempt < 20; attempt++) {
            try {
                List<Path> entries;
                try (var paths = Files.walk(dir)) {
                    entries = paths.sorted(java.util.Comparator.reverseOrder()).toList();
                }
                for (var file : entries) Files.deleteIfExists(file);
                return;
            } catch (java.io.IOException error) {
                if (attempt == 19) throw error;
                Thread.sleep(50);
            }
        }
    }
}

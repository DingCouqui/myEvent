package dev.myevent.database;

import dev.myevent.config.Settings;
import dev.myevent.domain.Draft;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Position;
import dev.myevent.domain.Region;
import dev.myevent.domain.EventCode;
import dev.myevent.repository.DraftRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DraftRepositoryTest {
    @TempDir(cleanup = org.junit.jupiter.api.io.CleanupMode.NEVER) Path dir;
    private final UUID host = UUID.randomUUID();
    private final UUID other = UUID.randomUUID();
    private final EventCode code = new EventCode("0K7M2Q");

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

    @Test
    void interruptedMigrationDoesNotLeavePartialTablesOrAdvanceSchema() throws Exception {
        Path file = dir.resolve("broken.db");
        String url = "jdbc:sqlite:" + file;
        try (var db = DriverManager.getConnection(url); var stmt = db.createStatement()) {
            stmt.executeUpdate("CREATE TABLE event_versions (existing TEXT)");
        }
        assertThrows(SQLException.class, () -> Database.open(file, 500));
        try (var db = DriverManager.getConnection(url); var stmt = db.createStatement()) {
            try (var row = stmt.executeQuery("PRAGMA user_version")) {
                assertTrue(row.next());
                assertEquals(0, row.getInt(1));
            }
            try (var rows = stmt.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
                assertTrue(rows.next());
                assertEquals("event_versions", rows.getString(1));
                assertFalse(rows.next());
            }
            stmt.executeUpdate("PRAGMA user_version = 1");
        }
        assertThrows(SQLException.class, () -> Database.open(file, 500));
    }

    @Test
    void restartKeepsHistoryAndSeparatesOwners() throws Exception {
        Path file = dir.resolve("data/events.db");
        Draft latest;
        try (var db = Database.open(file, 1000)) {
            var repo = new DraftRepository(db, 5, () -> code);
            var original = repo.create(host, "第一版").orElseThrow();
            latest = repo.rename(host, code, "第二版");
            assertEquals(2, latest.version());
            assertEquals(original.id(), latest.id());
            assertEquals(latest, repo.rename(host, code, "第二版"));
            assertTrue(repo.list(other).isEmpty());
            assertTrue(repo.find(other, code).isEmpty());
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.copy(other, code));
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.rename(other, code, "第三版"));
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.delete(other, code));
        }
        try (var db = Database.open(file, 1000); var query = db.createStatement()) {
            var repo = new DraftRepository(db, 5, EventCode::random);
            assertEquals(latest, repo.find(host, EventCode.parse("ok7-m2q")).orElseThrow());
            assertEquals(List.of(latest), repo.list(host));
            try (var history = query.executeQuery("SELECT name FROM event_versions ORDER BY version")) {
                assertTrue(history.next());
                assertEquals("第一版", history.getString(1));
                assertTrue(history.next());
                assertEquals("第二版", history.getString(1));
                assertFalse(history.next());
            }
            query.executeUpdate("PRAGMA user_version = 99");
        }
        assertThrows(SQLException.class, () -> Database.open(file, 1000));
    }

    @Test
    void retriesConflictAndNeverRecyclesDeletedCodes() throws Exception {
        try (var db = Database.open(dir.resolve("events.db"), 1000)) {
            var codes = new ArrayDeque<>(List.of(code, code, new EventCode("123456"), code, new EventCode("ZZZZZZ")));
            var repo = new DraftRepository(db, 2, codes::remove);
            var original = repo.create(host, "Demo").orElseThrow();
            var copy = repo.copy(host, code).orElseThrow();
            assertEquals("123456", copy.code().value());
            assertNotEquals(original.id(), copy.id());
            assertEquals(original.name(), copy.name());
            assertTrue(repo.create(host, "Over limit").isEmpty());
            repo.delete(host, code);
            assertTrue(repo.find(host, code).isEmpty());
            assertEquals("ZZZZZZ", repo.create(host, "New").orElseThrow().code().value());
            var tries = new AtomicInteger();
            var collision = new DraftRepository(db, 5, () -> {
                tries.incrementAndGet();
                return code;
            });
            assertThrows(SQLException.class, () -> collision.create(other, "Blocked"));
            assertEquals(10, tries.get());
            assertTrue(repo.list(other).isEmpty());
        }
    }

    @Test
    void failureWritingVersionRollsBackEntireDraft() throws Exception {
        try (var db = Database.open(dir.resolve("events.db"), 1000); var sql = db.createStatement()) {
            var repo = new DraftRepository(db, 1, () -> code);
            sql.executeUpdate("""
                    CREATE TRIGGER fail BEFORE INSERT ON event_versions
                    BEGIN SELECT RAISE(ABORT, 'test failure'); END
                    """);
            assertThrows(SQLException.class, () -> repo.create(host, "Test"));
            sql.executeUpdate("DROP TRIGGER fail");
            assertTrue(repo.create(host, "Retry").isPresent());
            assertThrows(SQLException.class, () -> sql.executeUpdate("UPDATE events SET code='ABCUIO'"));
            assertThrows(SQLException.class, () -> sql.executeUpdate("DELETE FROM events"));
        }
    }

    @Test
    void migratesV1AndPreservesVersionedPoints() throws Exception {
        Path file = dir.resolve("migrate.db");
        try (var db = Database.open(file, 500); var sql = db.createStatement()) {
            new DraftRepository(db, 5, () -> code).create(host, "Before");
            for (String table : List.of("finishes", "run_conditions", "assignments", "participants", "invitations", "run_targets",
                    "run_history", "runs", "checkpoints")) sql.executeUpdate("DROP TABLE " + table);
            sql.executeUpdate("PRAGMA user_version = 1");
        }
        UUID world = UUID.randomUUID();
        var center = new Position(-2, 64, 0);
        var point = new Checkpoint("Tower", Region.sphere(world, center, 2));
        try (var db = Database.open(file, 500)) {
            var repo = new DraftRepository(db, 5, () -> new EventCode("123456"));
            assertEquals("Before", repo.snapshot(host, code).draft().name());
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.addPoint(other, code, point, 100));
            assertEquals(2, repo.addPoint(host, code, point, 100).version());
            assertThrows(DraftRepository.PointError.class, () -> repo.addPoint(host, code, point, 100));
            assertThrows(DraftRepository.PointError.class, () -> repo.addPoint(host, code,
                    new Checkpoint("Collision", Region.blocks(world, center, center)), 100));
            assertThrows(DraftRepository.PointError.class, () -> repo.addPoint(host, code,
                    new Checkpoint("Other", Region.sphere(UUID.randomUUID(), center, 1)), 100));
            assertThrows(DraftRepository.PointError.class, () -> repo.addPoint(host, code,
                    new Checkpoint("Extra", Region.sphere(world, new Position(25, 2, 0), 1)), 1));
            assertEquals(3, repo.rename(host, code, "After").version());
            var copy = repo.copy(host, code).orElseThrow();
            assertEquals(List.of(point), repo.snapshot(host, copy.code()).points());
            assertThrows(DraftRepository.MissingDraft.class, () -> repo.removePoint(other, code, "Tower"));
            assertEquals(4, repo.removePoint(host, code, "Tower").version());
            assertTrue(repo.snapshot(host, code).points().isEmpty());
        }
        try (var db = Database.open(file, 500); var sql = db.createStatement()) {
            var repo = new DraftRepository(db, 5, EventCode::random);
            assertEquals(List.of(point), repo.snapshot(host, new EventCode("123456")).points());
            try (var row = sql.executeQuery("SELECT count(*) FROM checkpoints")) {
                assertTrue(row.next());
                assertEquals(3, row.getInt(1));
            }
            try (var row = sql.executeQuery("PRAGMA user_version")) {
                assertTrue(row.next());
                assertEquals(4, row.getInt(1));
            }
        }
    }

    @Test
    void workerDrainsAndPersistsPendingOperations() throws Exception {
        Path file = dir.resolve("db/events.db");
        var settings = new Settings(1, 500, "zh_CN", true, 100, 1);
        try (var worker = new DraftWorker(file, settings)) {
            worker.ready().get(5, TimeUnit.SECONDS);
            assertEquals("myEvent-database", worker.submit(repo -> Thread.currentThread().getName()).get());
            worker.submit(repo -> repo.create(host, "One"));
            worker.submit(repo -> repo.create(host, "Two"));
        }
        try (var db = Database.open(file, 500)) {
            var drafts = new DraftRepository(db, 1, EventCode::random).list(host);
            assertEquals(1, drafts.size());
            assertEquals("One", drafts.getFirst().name());
        }
    }
}

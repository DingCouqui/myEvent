package dev.myevent.database;

import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteDataSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;

public final class Database {
    private Database() {}

    public static Connection open(Path file, int busyTimeoutMs) throws IOException, SQLException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        var config = new SQLiteConfig();
        config.enforceForeignKeys(true);
        config.setJournalMode(SQLiteConfig.JournalMode.WAL);
        config.setSynchronous(SQLiteConfig.SynchronousMode.FULL);
        config.setBusyTimeout(busyTimeoutMs);
        config.setTransactionMode(SQLiteConfig.TransactionMode.IMMEDIATE);
        var source = new SQLiteDataSource(config);
        source.setUrl("jdbc:sqlite:" + file.toAbsolutePath().toString().replace('\\', '/'));
        Connection connection = source.getConnection();
        try {
            migrate(connection);
            return connection;
        } catch (SQLException | RuntimeException error) {
            try {
                connection.close();
            } catch (SQLException closeError) {
                error.addSuppressed(closeError);
            }
            throw error;
        }
    }

    private static void migrate(Connection connection) throws SQLException {
        transaction(connection, () -> {
            try (var sql = connection.createStatement()) {
                int version;
                try (var result = sql.executeQuery("PRAGMA user_version")) {
                    if (!result.next()) throw new SQLException("Missing schema version");
                    version = result.getInt(1);
                }
                if (version == 0) {
                    createV1(sql);
                    version = 1;
                }
                if (version >= 1 && version <= 6) {
                    // Fail during bootstrap rather than on the first player command.
                    sql.executeQuery("SELECT id, owner_uuid, code, state, deleted_at, created_at FROM events LIMIT 0").close();
                    sql.executeQuery("SELECT event_id, version, name, created_at FROM event_versions LIMIT 0").close();
                } else {
                    throw new SQLException("Unsupported database version " + version);
                }
                if (version == 1) {
                    sql.executeUpdate("""
                            CREATE TABLE checkpoints (
                                event_id TEXT NOT NULL, version INTEGER NOT NULL,
                                name TEXT NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 40),
                                world TEXT NOT NULL,
                                ax REAL NOT NULL, ay REAL NOT NULL, az REAL NOT NULL,
                                bx REAL NOT NULL, by REAL NOT NULL, bz REAL NOT NULL,
                                radius REAL NOT NULL,
                                CHECK ((radius=0 AND ax<bx AND ay<by AND az<bz)
                                    OR (radius>0 AND radius<=128 AND ax=bx AND ay=by AND az=bz)),
                                PRIMARY KEY(event_id, version, name),
                                FOREIGN KEY(event_id, version) REFERENCES event_versions(event_id, version)
                            ) STRICT
                            """);
                    sql.executeUpdate("PRAGMA user_version = 2");
                }
                sql.executeQuery("SELECT event_id,version,name,world,ax,ay,az,bx,by,bz,radius FROM checkpoints LIMIT 0").close();
                if (version < 3) RunSchema.create(sql);
                RunSchema.verify(sql);
                if (version < 4) FinishSchema.create(sql);
                FinishSchema.verify(sql);
                if (version < 5) PrizeSchema.create(sql);
                PrizeSchema.verify(sql);
                if (version < 6) EditorSchema.create(sql);
                EditorSchema.verify(sql);
            }
            return null;
        });
    }

    private static void createV1(java.sql.Statement sql) throws SQLException {
        sql.executeUpdate("""
                CREATE TABLE events (
                    id TEXT PRIMARY KEY NOT NULL,
                    owner_uuid TEXT NOT NULL,
                    deleted_at INTEGER,
                    code TEXT UNIQUE NOT NULL CHECK (
                        length(code) = 6 AND code NOT GLOB '*[^0123456789ABCDEFGHJKMNPQRSTVWXYZ]*'),
                    state TEXT NOT NULL DEFAULT 'DRAFT' CHECK (state IN
                        ('DRAFT','VALIDATING','PUBLISHED','RUNNING','PAUSED','COMPLETED','CANCELLED')),
                    created_at INTEGER NOT NULL
                ) STRICT
                """);
        sql.executeUpdate("CREATE INDEX events_owner ON events(owner_uuid, state)");
        sql.executeUpdate("""
                CREATE TABLE event_versions (
                    event_id TEXT NOT NULL REFERENCES events(id),
                    version INTEGER NOT NULL CHECK (version > 0),
                    name TEXT NOT NULL CHECK (length(trim(name)) BETWEEN 1 AND 40),
                    created_at INTEGER NOT NULL,
                    PRIMARY KEY (event_id, version)
                ) STRICT
                """);
        sql.executeUpdate("PRAGMA user_version = 1");
    }

    @FunctionalInterface
    public interface Work<T> {
        T run() throws SQLException;
    }

    public static <T> T transaction(Connection connection, Work<T> work) throws SQLException {
        connection.setAutoCommit(false);
        try {
            T result = work.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException error) {
            connection.rollback();
            throw error;
        } finally {
            connection.setAutoCommit(true);
        }
    }
}

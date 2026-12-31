package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/** One connection owned by the database worker. All reads are scoped to the requesting owner. */
public final class DraftRepository {
    private static final String LATEST = """
            SELECT e.id, e.code, v.version, v.name FROM events e
            JOIN event_versions v ON v.event_id = e.id
              AND v.version = (SELECT MAX(version) FROM event_versions WHERE event_id = e.id)
            WHERE e.owner_uuid = ? AND e.state = 'DRAFT' AND e.deleted_at IS NULL
            """;
    private final Connection db;
    private final CheckpointStore checkpoints;
    private final int limit;
    private final Supplier<EventCode> codes;

    public DraftRepository(Connection db, int limit, Supplier<EventCode> codes) {
        this.db = db;
        this.checkpoints = new CheckpointStore(db);
        this.limit = limit;
        this.codes = codes;
    }

    public List<Draft> list(UUID owner) throws SQLException {
        try (var query = db.prepareStatement(LATEST + " ORDER BY e.created_at, e.code")) {
            return read(owner, query);
        }
    }

    public Optional<Draft> find(UUID owner, EventCode code) throws SQLException {
        try (var query = db.prepareStatement(LATEST + " AND e.code = ?")) {
            query.setString(2, code.value());
            return read(owner, query).stream().findFirst();
        }
    }

    private List<Draft> read(UUID owner, PreparedStatement query) throws SQLException {
        query.setString(1, owner.toString());
        var drafts = new ArrayList<Draft>();
        try (var rows = query.executeQuery()) {
            while (rows.next()) {
                drafts.add(new Draft(UUID.fromString(rows.getString("id")), owner,
                        new EventCode(rows.getString("code")), rows.getInt("version"), rows.getString("name")));
            }
        }
        return List.copyOf(drafts);
    }

    /** Empty only when the owner has reached the configured limit. */
    public Optional<Draft> create(UUID owner, String name) throws SQLException {
        String title = Draft.validateName(name);
        return Database.transaction(db, () -> insert(owner, title, List.of()));
    }

    public Optional<Draft> copy(UUID owner, EventCode code) throws SQLException, MissingDraft {
        return Database.transaction(db, () -> {
            Draft source = find(owner, code).orElseThrow(MissingDraft::new);
            var copy = insert(owner, source.name(), checkpoints.load(source));
            if (copy.isPresent()) EditorStore.copy(db, source, copy.get());
            return copy;
        });
    }

    private Optional<Draft> insert(UUID owner, String name, List<Checkpoint> points) throws SQLException {
        try (var count = db.prepareStatement("SELECT count(*) FROM events WHERE owner_uuid=? AND state='DRAFT' AND deleted_at IS NULL")) {
            count.setString(1, owner.toString());
            try (var row = count.executeQuery()) {
                if (!row.next()) throw new SQLException("Missing count");
                if (row.getInt(1) >= limit) return Optional.empty();
            }
        }
        UUID id = UUID.randomUUID();
        try (var add = db.prepareStatement("""
                INSERT INTO events(id, owner_uuid, code, created_at) VALUES(?,?,?,?)
                ON CONFLICT(code) DO NOTHING
                """)) {
            add.setString(1, id.toString());
            add.setString(2, owner.toString());
            add.setLong(4, System.currentTimeMillis());
            for (int attempt = 0; attempt < 10; attempt++) {
                EventCode code = codes.get();
                add.setString(3, code.value());
                if (add.executeUpdate() == 1) {
                    return Optional.of(append(new Draft(id, owner, code, 1, name), points));
                }
            }
        }
        throw new SQLException("Could not allocate a unique activity code after 10 attempts");
    }

    public Draft rename(UUID owner, EventCode code, String name) throws SQLException {
        String title = Draft.validateName(name);
        return Database.transaction(db, () -> {
            Draft old = find(owner, code).orElseThrow(MissingDraft::new);
            if (old.name().equals(title)) return old;
            return append(new Draft(old.id(), owner, code, old.version() + 1, title), checkpoints.load(old));
        });
    }

    public void delete(UUID owner, EventCode code) throws SQLException {
        // Keep the unique code reserved so an old share link can never point at a new owner.
        try (var update = db.prepareStatement("""
                UPDATE events SET deleted_at=? WHERE code=? AND owner_uuid=?
                  AND state='DRAFT' AND deleted_at IS NULL
                  AND NOT EXISTS (SELECT 1 FROM prize_stock WHERE event_id=events.id AND amount>0)
                  AND NOT EXISTS (SELECT 1 FROM prize_ops WHERE event_id=events.id AND grant_id IS NULL
                                  AND state IN ('INTENT','REVIEW'))
                  AND NOT EXISTS (SELECT 1 FROM runs WHERE event_id=events.id
                                  AND state IN ('PUBLISHED','RUNNING','PAUSED'))
                """)) {
            update.setLong(1, System.currentTimeMillis());
            update.setString(2, code.value());
            update.setString(3, owner.toString());
            if (update.executeUpdate() != 1) throw new MissingDraft();
        }
    }

    public record Snapshot(Draft draft, List<Checkpoint> points) {}

    public Snapshot snapshot(UUID owner, EventCode code) throws SQLException {
        Draft draft = find(owner, code).orElseThrow(MissingDraft::new);
        return new Snapshot(draft, checkpoints.load(draft));
    }

    public Draft addPoint(UUID owner, EventCode code, Checkpoint point, int maximum) throws SQLException {
        return Database.transaction(db, () -> {
            Snapshot current = snapshot(owner, code);
            if (current.points().size() >= maximum) throw new PointError("pointLimit");
            for (var other : current.points()) {
                if (other.name().equals(point.name())) throw new PointError("duplicatePoint");
                if (!other.region().world().equals(point.region().world())) throw new PointError("differentWorld");
                if (other.region().overlaps(point.region())) throw new PointError("overlap");
            }
            var points = new ArrayList<>(current.points());
            points.add(point);
            return revise(current.draft(), points);
        });
    }

    public Draft removePoint(UUID owner, EventCode code, String name) throws SQLException {
        return Database.transaction(db, () -> {
            Snapshot current = snapshot(owner, code);
            var points = new ArrayList<>(current.points());
            if (!points.removeIf(point -> point.name().equals(name))) throw new PointError("missingPoint");
            return revise(current.draft(), points);
        });
    }

    private Draft revise(Draft old, List<Checkpoint> points) throws SQLException {
        return append(new Draft(old.id(), old.owner(), old.code(), old.version() + 1, old.name()), points);
    }

    public static final class PointError extends RuntimeException {
        public PointError(String key) { super(key); }
    }

    Draft saveEditor(Snapshot snapshot, String name) throws SQLException {
        var old = snapshot.draft();
        return append(new Draft(old.id(), old.owner(), old.code(), old.version() + 1, name), snapshot.points());
    }

    private Draft append(Draft draft, List<Checkpoint> points) throws SQLException {
        try (var insert = db.prepareStatement("""
                INSERT INTO event_versions(event_id, version, name, created_at) VALUES(?,?,?,?)
                """)) {
            insert.setString(1, draft.id().toString());
            insert.setInt(2, draft.version());
            insert.setString(3, draft.name());
            insert.setLong(4, System.currentTimeMillis());
            insert.executeUpdate();
        }
        checkpoints.save(draft, points);
        return draft;
    }

    public static final class MissingDraft extends RuntimeException {}
}

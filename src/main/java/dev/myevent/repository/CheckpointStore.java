package dev.myevent.repository;

import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Draft;
import dev.myevent.domain.Position;
import dev.myevent.domain.Region;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Accessed only via owner-checked DraftRepository operations on the same connection. */
final class CheckpointStore {
    private final Connection db;

    CheckpointStore(Connection db) {
        this.db = db;
    }

    List<Checkpoint> load(Draft draft) throws SQLException {
        try (var query = db.prepareStatement("""
                SELECT name, world, ax, ay, az, bx, by, bz, radius
                FROM checkpoints WHERE event_id=? AND version=? ORDER BY name
                """)) {
            query.setString(1, draft.id().toString());
            query.setInt(2, draft.version());
            List<Checkpoint> points = new ArrayList<>();
            try (var rows = query.executeQuery()) {
                while (rows.next()) {
                    var a = new Position(rows.getDouble(3), rows.getDouble(4), rows.getDouble(5));
                    var b = new Position(rows.getDouble(6), rows.getDouble(7), rows.getDouble(8));
                    var shape = new Region(UUID.fromString(rows.getString(2)), a, b, rows.getDouble(9));
                    points.add(new Checkpoint(rows.getString(1), shape));
                }
            }
            return List.copyOf(points);
        }
    }

    void save(Draft draft, List<Checkpoint> points) throws SQLException {
        if (points.isEmpty()) return;
        try (var insert = db.prepareStatement("""
                INSERT INTO checkpoints(event_id,version,name,world,ax,ay,az,bx,by,bz,radius)
                VALUES(?,?,?,?,?,?,?,?,?,?,?)
                """)) {
            for (var point : points) {
                var region = point.region();
                insert.setString(1, draft.id().toString());
                insert.setInt(2, draft.version());
                insert.setString(3, point.name());
                insert.setString(4, region.world().toString());
                insert.setDouble(5, region.a().x());
                insert.setDouble(6, region.a().y());
                insert.setDouble(7, region.a().z());
                insert.setDouble(8, region.b().x());
                insert.setDouble(9, region.b().y());
                insert.setDouble(10, region.b().z());
                insert.setDouble(11, region.radius());
                insert.addBatch();
            }
            insert.executeBatch();
        }
    }
}

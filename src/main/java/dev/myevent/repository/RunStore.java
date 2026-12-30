package dev.myevent.repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Parameter binding shared by the run queries and clock checkpoints. */
final class RunStore {
    final Connection db;

    RunStore(Connection db) {
        this.db = db;
    }

    private static void bind(PreparedStatement statement, Object... args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            Object value = args[i];
            if (value instanceof UUID || value instanceof Enum<?>) value = value.toString();
            if (value instanceof Boolean flag) value = flag ? 1 : 0;
            statement.setObject(i + 1, value);
        }
    }

    int update(String sql, Object... args) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            bind(statement, args);
            return statement.executeUpdate();
        }
    }

    interface Reader<T> {
        T read(ResultSet row) throws SQLException;
    }

    <T> List<T> query(String sql, Reader<T> reader, Object... args) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            bind(statement, args);
            var values = new ArrayList<T>();
            try (var rows = statement.executeQuery()) {
                while (rows.next()) values.add(reader.read(rows));
            }
            return List.copyOf(values);
        }
    }

    long count(String sql, Object... args) throws SQLException {
        return query(sql, row -> row.getLong(1), args).getFirst();
    }

    void saveTargets(long id, UUID player, List<String> targets) throws SQLException {
        String sql = player == null ? "INSERT INTO run_targets(run_id,slot,target) VALUES(?,?,?)"
                : "INSERT INTO assignments(run_id,slot,target,player) VALUES(?,?,?,?)";
        try (var statement = db.prepareStatement(sql)) {
            for (int i = 0; i < targets.size(); i++) {
                bind(statement, id, i + 1, targets.get(i));
                if (player != null) statement.setString(4, player.toString());
                statement.addBatch();
            }
            statement.executeBatch();
        }
    }
}

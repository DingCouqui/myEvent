package dev.myevent.repository;

import dev.myevent.domain.*;
import dev.myevent.domain.basic.Source;
import dev.myevent.domain.collection.Layout;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.stream.Collectors;

/** Only editor changes append settings. Other draft revisions inherit the nearest preceding row. */
final class EditorStore {
    private EditorStore() {}

    static String encode(Goal goal) {
        return switch (goal) {
            case Goal.Timer timer -> "T" + timer.from() + "," + timer.to();
            case Goal.None ignored -> "-";
            case Goal.Count count -> "C" + count.minimum();
            case Goal.Pattern pattern -> "P" + PositionGroups.encode(pattern);
        };
    }

    static Goal decode(String value) {
        if (value.startsWith("T")) {
            var pair = value.substring(1).split(",", -1);
            if (pair.length != 2) throw new IllegalArgumentException();
            return new Goal.Timer(pair[0], pair[1]);
        }
        if (value.equals("-")) return Goal.NONE;
        if (value.startsWith("C")) return new Goal.Count(Integer.parseInt(value.substring(1)));
        if (value.startsWith("P")) return PositionGroups.decode(value.substring(1));
        throw new IllegalArgumentException();
    }

    private static String pages(Source source) {
        // Form feed cannot appear in accepted v1 source.
        return String.join("\f", source.pages());
    }

    static Source source(ResultSet row) throws SQLException {
        return new Source(Source.Mode.valueOf(row.getString("input")),
                Arrays.asList(row.getString("source").split("\f", -1)), Math.toIntExact(row.getLong("language")));
    }

    static void copy(Connection db, Draft old, Draft copy) throws SQLException {
        var store = new RunStore(db);
        var config = read(store, old);
        if (config != null) save(store, copy, config);
    }

    static EditorConfig read(RunStore store, Draft draft) throws SQLException {
        return store.query("""
                SELECT * FROM editor_versions WHERE event_id=? AND version<=? ORDER BY version DESC LIMIT 1
                """, row -> {
            var plan = RulePlan.forGoal(decode(row.getString("goal")));
            if (row.getLong("model") != plan.modelVersion()) throw new RunRepository.Rejected("basicCorrupt");
            String encoded = row.getString("prizes");
            var prizes = encoded.isEmpty() ? Prizes.NONE : new Prizes(Arrays.stream(encoded.split(",")).map(s -> {
                String[] parts = s.split(":");
                return new Prizes.Item(Integer.parseInt(parts[0]), parts[1], Integer.parseInt(parts[2]));
            }).toList());
            var layout = new Layout(row.getInt("rows"), row.getInt("cols"));
            var rules = new Run.Rules(layout, Run.Mode.valueOf(row.getString("mode")),
                    Run.Shape.valueOf(row.getString("shape")), row.getBoolean("strict"), row.getBoolean("private"),
                    row.getBoolean("late"), row.getInt("capacity"), row.getLong("duration_ms"), row.getLong("personal_ms"),
                    plan.checked(layout), prizes);
            return new EditorConfig(draft.name(), row.getString("description"), rules, source(row));
        }, draft.id(), draft.version()).stream().findFirst().orElse(null);
    }

    static void save(RunStore store, Draft draft, EditorConfig config) throws SQLException {
        var r = config.rules();
        var s = config.source();
        String prizes = r.prizes().items().stream().map(i -> i.tier() + ":" + i.material() + ":" + i.amount())
                .collect(Collectors.joining(","));
        store.update("""
                INSERT INTO editor_versions(event_id,version,description,rows,cols,mode,shape,strict,private,late,
                    capacity,duration_ms,personal_ms,prizes,goal,model,input,language,source)
                VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                """, draft.id(), draft.version(), config.description(), r.layout().rows(), r.layout().columns(),
                r.mode(), r.shape(), r.strict(), r.inviteOnly(), r.late(), r.capacity(), r.duration(), r.personal(),
                prizes, encode(r.goal()), r.plan().modelVersion(), s.mode(), s.languageVersion(), pages(s));
    }

    static void freeze(RunStore store, long run, RulePlan plan, Source source, String description) throws SQLException {
        store.update("""
                INSERT INTO run_plans(run_id,model,trigger_kind,progress,outcome,goal,input,language,source,description)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """, run, plan.modelVersion(), plan.trigger(), plan.progress(), plan.outcome(), encode(plan.goal()),
                source == null ? "COMMAND" : source.mode(), source == null ? 0 : source.languageVersion(),
                source == null ? "" : pages(source), description);
    }

    static void verify(ResultSet row, RulePlan plan) throws SQLException {
        if (row.getLong("model") != plan.modelVersion() || !plan.trigger().name().equals(row.getString("trigger_kind"))
                || !plan.progress().name().equals(row.getString("progress"))
                || !plan.outcome().name().equals(row.getString("outcome"))
                || !encode(plan.goal()).equals(row.getString("goal"))) {
            throw new IllegalArgumentException("Invalid frozen RulePlan");
        }
    }
}

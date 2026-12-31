package dev.myevent.repository;

import dev.myevent.database.Database;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.EditorConfig;
import dev.myevent.domain.Goal;
import dev.myevent.domain.Run;
import dev.myevent.domain.Run.*;
import dev.myevent.domain.basic.BasicCompiler;
import dev.myevent.domain.basic.RuleContext;
import dev.myevent.domain.basic.Source;
import dev.myevent.domain.collection.Layout;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

/** All operations are serialized with draft edits on the single SQLite worker. */
public final class RunRepository {
    public static final class Rejected extends RuntimeException {
        public Rejected(String key) { super(key); }
    }

    private static final String CURRENT = """
            SELECT r.*, e.code, e.owner_uuid, v.name, c.run_id AS condition_id, c.threshold, c.position_groups,
                   rp.model,rp.trigger_kind,rp.progress,rp.outcome,rp.goal,rp.description
            FROM runs r LEFT JOIN run_conditions c ON c.run_id=r.id
            LEFT JOIN run_plans rp ON rp.run_id=r.id
            JOIN events e ON e.id=r.event_id
            JOIN event_versions v ON v.event_id=r.event_id AND v.version=r.version
            WHERE r.state IN ('PUBLISHED','RUNNING','PAUSED')
            """;
    private final DraftRepository drafts;
    private final int maxRuns;
    private final int maxPoints;
    private final RandomGenerator random;
    final RunStore store;
    final FinishStore finishes;
    public final RunClock clock;
    public final Settlement settlement;
    public final PrizeLedger prizes;
    public final Participation players;

    public RunRepository(Connection db, DraftRepository drafts, int maxRuns, int maxPoints,
                         RandomGenerator random, LongSupplier ticks) {
        this.drafts = drafts;
        this.maxRuns = maxRuns;
        this.maxPoints = maxPoints;
        this.random = random;
        store = new RunStore(db);
        finishes = new FinishStore(store);
        settlement = new Settlement(store);
        prizes = new PrizeLedger(store, drafts);
        clock = new RunClock(store, ticks, settlement);
        players = new Participation(this, random);
    }

    private Run read(ResultSet row, long tick) throws SQLException {
        try {
            return decode(row, tick);
        } catch (IllegalArgumentException | ArithmeticException invalid) {
            throw new InvalidRun(row.getLong("id"), invalid);
        }
    }

    public static final class InvalidRun extends RuntimeException {
        InvalidRun(long id, RuntimeException cause) {
            super("Invalid frozen data in run " + id + ". Inspect frozen configuration before resuming.", cause);
        }
    }

    private Run decode(ResultSet row, long tick) throws SQLException {
        var draft = new Draft(UUID.fromString(row.getString("event_id")), UUID.fromString(row.getString("owner_uuid")),
                new EventCode(row.getString("code")), row.getInt("version"), row.getString("name"));
        var layout = new Layout(Math.toIntExact(row.getLong("rows")), Math.toIntExact(row.getLong("cols")));
        if (layout.columns() != 1 && !layout.equals(Layout.GRID)) {
            throw new IllegalArgumentException("Unsupported V4 layout");
        }
        var rules = new Rules(layout,
                Mode.valueOf(row.getString("mode")), Shape.valueOf(row.getString("shape")),
                row.getBoolean("strict"), row.getBoolean("private"), row.getBoolean("late"),
                row.getInt("capacity"), row.getLong("duration_ms"), row.getLong("personal_ms"),
                FinishStore.readPlan(row, layout), settlement.read(row.getLong("id")));
        EditorStore.verify(row, rules.plan());
        State state = State.valueOf(row.getString("state"));
        long elapsed = row.getLong("elapsed_ms");
        if (state == State.RUNNING) elapsed += tick - row.getLong("anchor_ms");
        return new Run(row.getLong("id"), draft, row.getString("host_name"), state, row.getInt("epoch"), rules, elapsed, row.getString("description"));
    }

    Run current(EventCode code, long tick) throws SQLException {
        var run = store.query(CURRENT + " AND e.code=?", row -> read(row, tick), code.value())
                .stream().findFirst().orElseThrow(() -> new Rejected("noRun"));
        if (run.expired()) throw new Rejected("noRun");
        return run;
    }

    public Run owned(UUID owner, EventCode code) throws SQLException {
        return owned(owner, code, clock.now());
    }

    private Run owned(UUID owner, EventCode code, long tick) throws SQLException {
        Run run = current(code, tick);
        if (!owner.equals(run.draft().owner())) throw new Rejected("denied");
        return run;
    }

    public record Preview(RuleContext context, Rules rules, Source source) {}

    private RuleContext context(DraftRepository.Snapshot snapshot, Rules rules) {
        var points = snapshot.points();
        if (points.isEmpty() || points.size() > maxPoints) throw new Rejected("runPoints");
        int available = (int) points.stream().filter(rules.shape()::accepts).count();
        if (available == 0) throw new Rejected("runPoints");
        Layout layout = rules.mode() == Mode.ALL ? Layout.list(available) : rules.layout();
        if (layout == null || layout.size() > available) throw new Rejected("runPoints");
        return new RuleContext(snapshot.draft().id(), snapshot.draft().version(), layout, rules.mode(), rules.shape(),
                points.stream().filter(rules.shape()::accepts).map(point -> point.name()).toList());
    }

    /** Read only. In particular this never calls prepare() or consumes any randomness. */
    public Preview preview(UUID owner, EventCode code, Rules options, Source source) throws SQLException {
        if (!(options.goal() instanceof Goal.None)) throw new Rejected("invalidGoal");
        var context = context(drafts.snapshot(owner, code), options);
        var plan = BasicCompiler.compile(source, context);
        if (plan.goal() instanceof Goal.None && !options.prizes().items().isEmpty()) throw new Rejected("prizeGoal");
        return new Preview(context, options.bind(context.layout(), plan), source);
    }

    public Draft point(UUID owner, EventCode code, int version, dev.myevent.domain.Checkpoint point,
                       String remove, int limit) throws SQLException {
        var draft = drafts.find(owner, code).orElseThrow(DraftRepository.MissingDraft::new);
        if (draft.version() != version) throw new Rejected("basicStale");
        return point == null ? drafts.removePoint(owner, code, remove) : drafts.addPoint(owner, code, point, limit);
    }

    public record Sheet(DraftRepository.Snapshot snapshot, EditorConfig config) {}
    public record Review(int version, EditorConfig before, EditorConfig after) {}

    public Sheet sheet(UUID owner, EventCode code) throws SQLException {
        var snapshot = drafts.snapshot(owner, code);
        return new Sheet(snapshot, EditorStore.read(store, snapshot.draft()));
    }

    public EditorConfig history(UUID owner, EventCode code, int version) throws SQLException {
        Draft current = drafts.find(owner, code).orElseThrow(DraftRepository.MissingDraft::new);
        var past = store.query("SELECT name FROM event_versions WHERE event_id=? AND version=?",
                row -> new Draft(current.id(), owner, code, version, row.getString(1)), current.id(), version)
                .stream().findFirst().orElseThrow(() -> new Rejected("noSource"));
        var config = EditorStore.read(store, past);
        if (config == null) throw new Rejected("noSource");
        return config;
    }

    public Source runSource(UUID owner, EventCode code, long run) throws SQLException {
        return store.query("""
                SELECT rp.input,rp.source,rp.language FROM run_plans rp JOIN runs r ON r.id=rp.run_id
                JOIN events e ON e.id=r.event_id WHERE e.owner_uuid=? AND e.code=? AND r.id=?
                AND rp.input IN ('LINE','BOOK')
                """, EditorStore::source, owner, code.value(), run).stream().findFirst()
                .orElseThrow(() -> new Rejected("noSource"));
    }

    public Review review(UUID owner, EventCode code, int version, String name, String description,
                         Rules options, Source source) throws SQLException {
        var sheet = sheet(owner, code);
        if (sheet.snapshot.draft().version() != version) throw new Rejected("basicStale");
        var context = context(sheet.snapshot, options);
        var plan = BasicCompiler.compile(source, context);
        if (plan.goal() instanceof Goal.None && !options.prizes().items().isEmpty()) throw new Rejected("prizeGoal");
        return new Review(version, sheet.config, new EditorConfig(name, description,
                options.bind(context.layout(), plan), source));
    }

    public Draft save(UUID owner, EventCode code, Review review) throws SQLException {
        return Database.transaction(store.db, () -> {
            var after = review.after;
            if (!review.equals(review(owner, code, review.version, after.name(), after.description(),
                    after.rules(), after.source()))) throw new Rejected("basicStale");
            var snapshot = drafts.snapshot(owner, code);
            if (after.equals(review.before)) return snapshot.draft();
            Draft draft = drafts.saveEditor(snapshot, after.name());
            EditorStore.save(store, draft, after);
            return draft;
        });
    }

    public Run publishSaved(UUID owner, String host, EventCode code, int version) throws SQLException {
        var sheet = sheet(owner, code);
        if (sheet.snapshot.draft().version() != version || sheet.config == null) throw new Rejected("basicStale");
        var r = sheet.config.rules();
        var context = context(sheet.snapshot, r);
        return confirm(owner, host, code, new Preview(context, r.bind(context.layout(), r.plan()), sheet.config.source()));
    }

    public record Listing(EventCode code, long id, String name, State state, int epoch, boolean joined,
                          boolean owner, boolean invited, boolean late, int participants) {}

    public boolean canSelect(UUID viewer, EventCode code) throws SQLException {
        return store.count("""
                SELECT count(*) FROM events e WHERE e.code=? AND (
                    (e.owner_uuid=? AND e.deleted_at IS NULL) OR EXISTS (
                        SELECT 1 FROM runs r WHERE r.event_id=e.id AND (
                            (r.state IN ('PUBLISHED','RUNNING','PAUSED') AND (r.private=0 OR EXISTS (
                                SELECT 1 FROM invitations WHERE run_id=r.id AND player=?)))
                            OR EXISTS (SELECT 1 FROM participants WHERE run_id=r.id AND player=?)
                        )
                    )
                )
                """, code.value(), viewer, viewer, viewer) > 0;
    }

    public List<Listing> browse(UUID viewer, EventCode own, int page) throws SQLException {
        if (page < 0) throw new Rejected("runState");
        return store.query("""
                SELECT e.code,r.id,v.name,r.state,r.epoch,p.player,e.owner_uuid,r.private,r.late,
                    (SELECT count(*) FROM participants WHERE run_id=r.id)
                FROM runs r JOIN events e ON e.id=r.event_id JOIN event_versions v
                  ON v.event_id=e.id AND v.version=r.version
                LEFT JOIN participants p ON p.run_id=r.id AND p.player=?
                WHERE ((? IS NULL AND r.state IN ('PUBLISHED','RUNNING','PAUSED')
                    AND (r.private=0 OR e.owner_uuid=? OR p.player IS NOT NULL OR EXISTS
                      (SELECT 1 FROM invitations WHERE run_id=r.id AND player=?)))
                    OR (e.code=? AND e.owner_uuid=?))
                ORDER BY r.id DESC LIMIT 37 OFFSET ?
                """, row -> new Listing(new EventCode(row.getString(1)), row.getLong(2), row.getString(3),
                State.valueOf(row.getString(4)), row.getInt(5), row.getString(6) != null,
                viewer.toString().equals(row.getString(7)), row.getBoolean(8), row.getBoolean(9), row.getInt(10)),
                viewer, own == null ? null : own.value(), viewer, viewer, own == null ? null : own.value(), viewer, page * 36L);
    }

    public record Guest(UUID id, boolean invited, boolean joined, long hits, boolean finished) {}

    public List<Guest> guests(UUID owner, Listing listing, int page) throws SQLException {
        requireCurrent(listing.code(), listing.id(), listing.epoch());
        owned(owner, listing.code());
        return store.query("""
                WITH people AS (SELECT player FROM invitations WHERE run_id=?
                  UNION SELECT player FROM participants WHERE run_id=?)
                SELECT x.player,i.player,p.player,
                  (SELECT count(*) FROM assignments a WHERE a.run_id=? AND a.player=x.player AND reached_ms IS NOT NULL),
                  f.player FROM people x LEFT JOIN invitations i ON i.run_id=? AND i.player=x.player
                  LEFT JOIN participants p ON p.run_id=? AND p.player=x.player
                  LEFT JOIN finishes f ON f.run_id=? AND f.player=x.player
                ORDER BY x.player LIMIT 37 OFFSET ?
                """, r -> new Guest(UUID.fromString(r.getString(1)), r.getString(2)!=null, r.getString(3)!=null,
                r.getLong(4), r.getString(5)!=null), listing.id(), listing.id(), listing.id(), listing.id(),
                listing.id(), listing.id(), page * 36L);
    }

    public void requireCurrent(EventCode code, long id, int epoch) throws SQLException {
        var current = current(code, clock.now());
        if (current.id() != id || current.epoch() != epoch) throw new Rejected("stalePreview");
    }

    public Run publish(UUID owner, String host, EventCode code, Rules rules) throws SQLException {
        return publish(owner, host, code, rules, null);
    }

    public Run confirm(UUID owner, String host, EventCode code, Preview preview) throws SQLException {
        return publish(owner, host, code, preview.rules(), preview);
    }

    private Run publish(UUID owner, String host, EventCode code, Rules rules, Preview preview) throws SQLException {
        return Database.transaction(store.db, () -> {
            var snapshot = drafts.snapshot(owner, code);
            var draft = snapshot.draft();
            var points = snapshot.points();
            if (store.count("SELECT count(*) FROM runs WHERE event_id=? AND state IN ('PUBLISHED','RUNNING','PAUSED')",
                    draft.id()) != 0) throw new Rejected("existingRun");
            if (preview != null && (!draft.id().equals(preview.context().event())
                    || draft.version() != preview.context().version())) throw new Rejected("basicStale");
            var context = context(snapshot, rules);
            for (int i = 0; i < points.size(); i++) {
                var region = points.get(i).region();
                if (!region.world().equals(points.getFirst().region().world())) throw new Rejected("differentWorld");
                for (int j = 0; j < i; j++) {
                    if (region.overlaps(points.get(j).region())) throw new Rejected("overlap");
                }
            }
            var layout = context.layout();
            if (preview != null && (!context.equals(preview.context())
                    || !BasicCompiler.compile(preview.source(), context).equals(rules.plan()))) {
                throw new Rejected("basicStale");
            }
            Rules frozen;
            try {
                frozen = rules.bind(layout, rules.plan());
            } catch (IllegalArgumentException invalid) {
                throw new Rejected("invalidGoal");
            }
            List<String> targets;
            try {
                targets = frozen.prepare(points, random).ids();
            } catch (IllegalArgumentException invalid) {
                throw new Rejected("runPoints");
            }
            store.update("""
                    INSERT INTO runs(event_id,version,host_name,state,rows,cols,mode,shape,strict,private,late,
                                     capacity,duration_ms,personal_ms,checkpoint_at)
                    VALUES(?,?,?,'PUBLISHED',?,?,?,?,?,?,?,?,?,?,?)
                    """, draft.id(), draft.version(), host, frozen.layout().rows(), frozen.layout().columns(), frozen.mode(), frozen.shape(),
                    frozen.strict(), frozen.inviteOnly(), frozen.late(), frozen.capacity(), frozen.duration(),
                    frozen.personal(), System.currentTimeMillis());
            long id = store.count("SELECT last_insert_rowid()");
            store.saveTargets(id, null, targets);
            finishes.savePlan(id, frozen.plan());
            settlement.freeze(id, draft, frozen);
            var saved = EditorStore.read(store, draft);
            EditorStore.freeze(store, id, frozen.plan(), preview == null ? null : preview.source(),
                    saved == null ? "" : saved.description());
            clock.audit(id, "PUBLISHED", 0);
            return current(code, clock.now());
        });
    }

    public Run invite(UUID owner, EventCode code, UUID guest) throws SQLException {
        return Database.transaction(store.db, () -> {
            Run run = owned(owner, code);
            if (!run.rules().inviteOnly()) throw new Rejected("runState");
            store.update("INSERT INTO invitations(run_id,player) VALUES(?,?) ON CONFLICT DO NOTHING", run.id(), guest);
            return run;
        });
    }

    public record Change(Run run, List<Active> resumed) {}

    public Run change(UUID owner, EventCode code, String action) throws SQLException {
        return change(owner, code, action, Set.of()).run();
    }

    public Change change(UUID owner, EventCode code, String action, Set<UUID> online) throws SQLException {
        return Database.transaction(store.db, () -> {
            long tick = clock.now();
            Run run = owned(owner, code, tick);
            State state = run.state();
            if (action.equals("close")) {
                if (state != State.RUNNING || !run.rules().late()) throw new Rejected("runState");
                store.update("UPDATE runs SET late=0 WHERE id=?", run.id());
                clock.audit(run.id(), "CLOSE", run.elapsed());
                return new Change(current(code, tick), List.of());
            }
            State next = switch (action) {
                case "launch" -> state == State.PUBLISHED ? State.RUNNING : null;
                case "pause" -> state == State.RUNNING ? State.PAUSED : null;
                case "resume" -> state == State.PAUSED ? State.RUNNING : null;
                case "cancel" -> state == State.PUBLISHED ? State.CANCELLED : null;
                case "end" -> state == State.RUNNING || state == State.PAUSED ? State.COMPLETED : null;
                default -> null;
            };
            if (next == null) throw new Rejected("runState");
            if (action.equals("launch") && store.count("""
                    SELECT count(*) FROM runs r JOIN events e ON e.id=r.event_id
                    WHERE e.owner_uuid=? AND r.state IN ('RUNNING','PAUSED')
                    """, owner) >= maxRuns) throw new Rejected("runLimit");
            store.update("""
                    UPDATE runs SET state=?,epoch=epoch+1,elapsed_ms=?,anchor_ms=?,checkpoint_at=? WHERE id=?
                    """, next, run.elapsed(), next == State.RUNNING ? tick : null, System.currentTimeMillis(), run.id());
            clock.audit(run.id(), next.name(), run.elapsed());
            if (next == State.COMPLETED || next == State.CANCELLED) settlement.settle(run.id());
            Run changed = new Run(run.id(), run.draft(), run.host(), next, run.epoch() + 1, run.rules(), run.elapsed(), run.description());
            return new Change(changed, action.equals("resume") ? players.resumed(changed, online) : List.of());
        });
    }

    List<Run> running(UUID player) throws SQLException {
        long tick = clock.now();
        return store.query(CURRENT + """
                 AND r.state='RUNNING' AND r.id IN
                     (SELECT run_id FROM participants WHERE player=? AND started_ms IS NOT NULL)
                """, row -> {
            try {
                return Optional.of(read(row, tick));
            } catch (InvalidRun invalid) {
                System.getLogger("myEvent").log(System.Logger.Level.ERROR, invalid.getMessage(), invalid);
                return Optional.<Run>empty();
            }
        }, player).stream().flatMap(Optional::stream).toList();
    }
}

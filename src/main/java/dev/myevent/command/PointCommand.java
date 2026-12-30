package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Position;
import dev.myevent.domain.Region;
import dev.myevent.domain.Trial;
import dev.myevent.domain.collection.Assignment;
import dev.myevent.domain.collection.AssignmentPlan;
import dev.myevent.domain.collection.Layout;
import dev.myevent.domain.collection.TargetPool;
import dev.myevent.i18n.Messages;
import dev.myevent.listener.MovementListener;
import dev.myevent.listener.SelectionTool;
import dev.myevent.repository.DraftRepository;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class PointCommand {
    static final List<String> ACTIONS = List.of("tool", "box", "sphere", "list", "remove", "test", "stop");
    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;
    private final SelectionTool tool;
    private final MovementListener movement;
    private final int limit;
    private final Map<UUID, Object> pending = new HashMap<>();

    public PointCommand(MyEventPlugin plugin, DraftWorker worker, Messages messages,
                        SelectionTool tool, MovementListener movement, int limit) {
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
        this.tool = tool;
        this.movement = movement;
        this.limit = limit;
    }

    void execute(Player player, String[] args) {
        UUID owner = player.getUniqueId();
        String action = args.length > 1 ? args[1].toLowerCase(Locale.ROOT) : "";
        if (args.length == 2 && action.equals("tool")) {
            tool.toggle(player);
            return;
        }
        if (args.length == 2 && action.equals("stop")) {
            pending.remove(owner);
            Trial trial = movement.stop(player);
            if (trial == null) messages.send(player, "noTrial");
            else messages.send(player, "stopped", Map.of("count", "" + trial.count(),
                    "cause", trial.violation() == null ? "—" : trial.violation(), "skipped", "" + trial.skipped()));
            return;
        }
        boolean valid = switch (action) {
            case "box", "remove" -> args.length >= 4;
            case "sphere" -> args.length >= 5;
            case "test" -> args.length >= 3 && args.length <= 7;
            case "list" -> args.length == 3;
            default -> false;
        };
        if (!valid) {
            messages.send(player, "pointsHelp");
            return;
        }

        EventCode code;
        try {
            code = EventCode.parse(args[2]);
        } catch (IllegalArgumentException invalid) {
            messages.send(player, "invalidCode");
            return;
        }
        if (action.equals("test")) {
            TrialOptions options;
            try {
                options = TrialOptions.parse(args);
            } catch (IllegalArgumentException invalid) {
                messages.send(player, "trialUsage");
                return;
            }
            Object token = new Object();
            pending.put(owner, token);
            submit(player, repo -> repo.snapshot(owner, code), snapshot -> {
                if (pending.remove(owner, token)) startTrial(player, snapshot, options);
            }, token);
            return;
        }
        if (action.equals("list")) {
            submit(player, repo -> repo.snapshot(owner, code), snapshot -> {
                if (snapshot.points().isEmpty()) messages.send(player, "noPoints");
                else snapshot.points().forEach(point -> describe(player, point));
            }, null);
            return;
        }

        boolean sphere = action.equals("sphere");
        String name;
        try {
            name = Draft.validateName(String.join(" ", Arrays.copyOfRange(args, sphere ? 4 : 3, args.length)));
        } catch (IllegalArgumentException invalid) {
            messages.send(player, "invalidName");
            return;
        }
        Consumer<Draft> updated = draft -> messages.send(player, "updatedPoint",
                Map.of("code", code.value(), "version", "" + draft.version(), "name", name));
        if (action.equals("remove")) {
            submit(player, repo -> repo.removePoint(owner, code, name), updated, null);
            return;
        }
        Region region;
        try {
            region = tool.selected(player, sphere ? Double.valueOf(args[3]) : null);
        } catch (IllegalArgumentException invalid) {
            messages.send(player, "invalidRegion");
            return;
        }
        if (region == null) {
            messages.send(player, "needSelection");
            return;
        }
        var point = new Checkpoint(name, region);
        submit(player, repo -> repo.addPoint(owner, code, point, limit), updated, null);
    }

    private void startTrial(Player player, DraftRepository.Snapshot snapshot, TrialOptions options) {
        var pool = TargetPool.collect(snapshot.points(), Checkpoint::name, options::accepts);
        int available = pool.ids().size();
        int required = options.layout().map(Layout::size).orElse(available);
        if (available < required) {
            messages.send(player, "insufficientPoints", Map.of("available", "" + available, "required", "" + required));
            return;
        }
        if (available == 0) {
            messages.send(player, "noPoints");
            return;
        }

        Assignment<String> assignment;
        if (options.layout().isPresent()) {
            var random = ThreadLocalRandom.current();
            var plan = AssignmentPlan.standard(options.layout().get());
            assignment = plan.prepare(pool, random).newAssignment(random);
        } else {
            assignment = new Assignment<>(Layout.list(available), pool.ids());
        }
        var selected = snapshot.points().stream()
                .filter(point -> assignment.positionOf(point.name()).isPresent()).toList();
        movement.start(player, new Trial(selected, options.strict()));
        messages.send(player, options.strict() ? "strictTrial" : "trial", Map.of(
                "code", snapshot.draft().code().value(), "version", "" + snapshot.draft().version(),
                "count", "" + assignment.ids().size()));
        if (options.layout().isPresent()) showAssignment(messages, player, assignment, Set.of());
    }

    static void showAssignment(Messages messages, Player player, Assignment<String> assignment, Set<String> completed) {
        var layout = assignment.layout();
        for (int row = 1; row <= layout.rows(); row++) {
            int first = layout.position(row, 1);
            int last = layout.position(row, layout.columns());
            String names = String.join(" | ", assignment.ids().subList(first - 1, last).stream()
                    .map(name -> completed.contains(name) ? "✓ " + name : name).toList());
            messages.send(player, "assignmentRow", Map.of("row", "" + row, "targets", names));
        }
    }

    private void describe(Player player, Checkpoint point) {
        Region r = point.region();
        var world = plugin.getServer().getWorld(r.world());
        messages.send(player, r.radius() > 0 ? "sphereInfo" : "boxInfo",
                Map.of("name", point.name(), "world", world == null ? r.world().toString() : world.getName(),
                        "a", format(r.a()), "b", format(r.b()), "radius", "" + r.radius()));
    }

    private static String format(Position p) {
        return p.x() + ", " + p.y() + ", " + p.z();
    }

    private <T> void submit(Player player, DraftWorker.Query<T> query, Consumer<T> success, Object token) {
        worker.submit(query).whenComplete((value, error) -> plugin.onServer(() -> {
            if (token != null && (error != null || !player.isOnline() || !player.hasPermission("myevent.edit"))) {
                pending.remove(player.getUniqueId(), token);
            }
            if (!player.isOnline() || !player.hasPermission("myevent.edit")) return;
            if (error == null) success.accept(value);
            else if (error instanceof DraftRepository.MissingDraft) messages.send(player, "missing");
            else if (error instanceof DraftRepository.PointError) messages.send(player, error.getMessage());
            else if (error instanceof DraftWorker.Busy) messages.send(player, "busy");
            else {
                plugin.getLogger().log(Level.SEVERE, "Checkpoint operation failed", error);
                messages.send(player, "error");
            }
        }));
    }
}

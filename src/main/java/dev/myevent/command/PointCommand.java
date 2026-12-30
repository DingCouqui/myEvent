package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Position;
import dev.myevent.domain.Region;
import dev.myevent.domain.Trial;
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
import java.util.UUID;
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
            case "test" -> args.length == 3 || (args.length == 4 && args[3].equalsIgnoreCase("strict"));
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
        if (action.equals("test") || action.equals("list")) {
            boolean test = action.equals("test");
            Object token = new Object();
            if (test) pending.put(owner, token);
            submit(player, repo -> repo.snapshot(owner, code), snapshot -> {
                if (test && !pending.remove(owner, token)) return;
                if (snapshot.points().isEmpty()) {
                    messages.send(player, "noPoints");
                } else if (test) {
                    boolean strict = args.length == 4;
                    movement.start(player, new Trial(snapshot.points(), strict));
                    messages.send(player, strict ? "strictTrial" : "trial", Map.of("code", code.value(),
                            "version", "" + snapshot.draft().version(), "count", "" + snapshot.points().size()));
                } else {
                    snapshot.points().forEach(point -> describe(player, point));
                }
            }, test ? token : null);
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

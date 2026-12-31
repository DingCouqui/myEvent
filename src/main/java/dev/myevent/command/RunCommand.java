package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Goal;
import dev.myevent.domain.PositionGroups;
import dev.myevent.domain.Run;
import dev.myevent.i18n.Messages;
import dev.myevent.listener.RunTracker;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.Participation;
import dev.myevent.repository.RunRepository;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class RunCommand implements Listener {
    static final List<String> MANAGE = List.of("publish", "share", "invite", "launch", "close", "pause", "resume", "cancel", "end");
    static final List<String> PLAY = List.of("join", "start", "status", "result");
    private record Preview(EventCode code, long run, long until) {}

    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;
    private final RunTracker tracker;
    private final Map<UUID, Preview> previews = new HashMap<>();
    private final Map<UUID, Long> queries = new HashMap<>();

    public RunCommand(MyEventPlugin plugin, DraftWorker worker, Messages messages, RunTracker tracker) {
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
        this.tracker = tracker;
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        previews.remove(event.getPlayer().getUniqueId());
        queries.remove(event.getPlayer().getUniqueId());
    }

    void execute(Player player, String action, String[] args) {
        UUID id = player.getUniqueId();
        if (args.length < 2) {
            messages.send(player, action.equals("publish") ? "publishUsage" : "runUsage");
            return;
        }
        EventCode code;
        try {
            code = EventCode.parse(args[1]);
        } catch (IllegalArgumentException invalid) {
            messages.send(player, "invalidCode");
            return;
        }
        try {
            if (action.equals("publish")) {
                var rules = PublishOptions.parse(args);
                String host = player.getName();
                submit(player, repo -> repo.publish(id, host, code, rules), run -> describe(player, run));
            } else if (action.equals("invite") && args.length == 3) {
                var online = plugin.getServer().getPlayerExact(args[2]);
                UUID guest = online == null ? UUID.fromString(args[2]) : online.getUniqueId();
                submit(player, repo -> repo.invite(id, code, guest), run ->
                        messages.send(player, "invited", Map.of("player", guest.toString(), "id", "" + run.id())));
            } else if (action.equals("join") && (args.length == 3 || args.length == 4) && args[2].equalsIgnoreCase("confirm")) {
                var preview = previews.get(id);
                if (preview == null || !preview.code.equals(code) || System.nanoTime() - preview.until >= 0
                        || (args.length == 4 && !args[3].equals(Long.toString(preview.run)))) {
                    messages.send(player, "stalePreview");
                    return;
                }
                previews.remove(id);
                submit(player, repo -> repo.players.join(id, code, preview.run), run ->
                        messages.send(player, "joined", Map.of("code", code.value(), "id", "" + run.id())));
            } else if (action.equals("result") && args.length == 3) {
                long runId = Long.parseLong(args[2]);
                if (runId < 1) throw new IllegalArgumentException();
                submit(player, repo -> repo.players.result(id, code, runId), finish -> {
                    if (player.isOnline() && player.hasPermission("myevent.join")) {
                        messages.finish(player, code.value(), runId, finish);
                    }
                });
            } else if (args.length != 2 || action.equals("invite") || action.equals("result")) {
                messages.send(player, "runUsage");
            } else if (action.equals("join") || action.equals("status")) {
                long now = System.nanoTime();
                Long last = queries.get(id);
                if (last != null && now - last < 400_000_000L) {
                    messages.send(player, "slowDown");
                    return;
                }
                queries.put(id, now);
                if (action.equals("status")) {
                    submit(player, repo -> repo.players.status(id, code), status -> show(player, status));
                } else {
                    previews.remove(id);
                    submit(player, repo -> repo.players.preview(id, code), run -> {
                        if (!player.isOnline() || !player.hasPermission("myevent.join")) return;
                        previews.put(id, new Preview(code, run.id(), System.nanoTime() + 60_000_000_000L));
                        describe(player, run);
                        String confirm = "/myevent join " + code.value() + " confirm " + run.id();
                        player.sendMessage(Component.text(Messages.render(messages.forSender(player), "confirmJoin",
                                Map.of("command", confirm))).clickEvent(ClickEvent.runCommand(confirm)));
                    });
                }
            } else if (action.equals("share")) {
                submit(player, repo -> repo.owned(id, code), run -> {
                    if (!player.isOnline()) return;
                    String command = "/myevent join " + code.value();
                    player.sendMessage(Component.text(Messages.render(messages.forSender(player), "shareRun",
                            Map.of("code", code.value(), "command", command))).clickEvent(ClickEvent.copyToClipboard(command)));
                });
            } else if (action.equals("start")) {
                submit(player, repo -> repo.players.start(id, code), active -> {
                    tracker.activate(active);
                    if (player.isOnline()) show(player, new Participation.Status(active.progress().run(), true, active.progress()));
                });
            } else {
                Set<UUID> online = action.equals("resume")
                        ? plugin.getServer().getOnlinePlayers().stream().map(Player::getUniqueId).collect(Collectors.toUnmodifiableSet())
                        : Set.of();
                submit(player, repo -> repo.change(id, code, action, online), change -> {
                    if (!action.equals("close")) tracker.remove(change.run().id());
                    change.resumed().forEach(tracker::activate);
                    if (player.isOnline()) {
                        if (action.equals("close")) messages.send(player, "registrationClosed");
                        else describe(player, change.run());
                    }
                });
            }
        } catch (IllegalArgumentException invalid) {
            messages.send(player, action.equals("publish") ? "publishUsage" : "runUsage");
        }
    }

    private void describe(Player player, Run run) {
        if (!player.isOnline()) return;
        var rules = run.rules();
        var lang = messages.forSender(player);
        String limit = rules.duration() == 0 ? "∞" : "" + (rules.duration() - run.elapsed() + 999) / 1000;
        String goal = switch (rules.goal()) {
            case Goal.None ignored -> lang.getProperty("progressOnly");
            case Goal.Count count -> Messages.render(lang, "countGoal", Map.of("count", "" + count.minimum()));
            case Goal.Pattern pattern -> Messages.render(lang, "patternGoal",
                    Map.of("groups", PositionGroups.encode(pattern).replace("+", " / ")));
        };
        var fields = new HashMap<String, String>();
        fields.put("code", run.draft().code().value());
        fields.put("name", run.draft().name());
        fields.put("id", "" + run.id());
        fields.put("version", "" + run.draft().version());
        fields.put("host", run.host());
        fields.put("state", run.state().name());
        fields.put("remaining", limit);
        fields.put("personal", rules.personal() == 0 ? "∞" : "" + rules.personal() / 1000);
        fields.put("policy", lang.getProperty(rules.strict() ? "strictPolicy" : "normalPolicy"));
        fields.put("capacity", "" + rules.capacity());
        fields.put("goal", goal);
        messages.send(player, "runInfo", fields);
    }

    private void show(Player player, Participation.Status status) {
        if (!player.isOnline() || !player.hasPermission("myevent.join")) return;
        describe(player, status.run());
        var progress = status.progress();
        if (progress == null) {
            messages.send(player, status.joined() ? "waitingStart" : "notJoined");
            return;
        }
        messages.send(player, "runProgress", Map.of("count", "" + progress.completed().size(),
                "total", "" + progress.assignment().ids().size(), "elapsed", "" + progress.elapsed(),
                "cause", progress.violation() == null ? "—" : progress.violation()));
        if (progress.finish() != null) {
            messages.finish(player, status.run().draft().code().value(), status.run().id(), progress.finish());
        } else if (status.run().timedOut(progress.started())) {
            messages.send(player, "timedOut");
        }
        PointCommand.showAssignment(messages, player, progress.assignment(), progress.completed());
    }

    private <T> void submit(Player player, DraftWorker.RunQuery<T> query, Consumer<T> success) {
        worker.submitRun(query).whenComplete((value, error) -> plugin.onServer(() -> {
            // The host may disconnect before a committed transition reaches the main thread.
            if (error == null) {
                success.accept(value);
                return;
            }
            String key;
            if (error instanceof RunRepository.Rejected) key = error.getMessage();
            else if (error instanceof DraftRepository.MissingDraft) key = "missing";
            else if (error instanceof DraftWorker.Busy) key = "busy";
            else {
                plugin.getLogger().log(Level.SEVERE, "Run operation failed", error);
                key = "error";
            }
            if (player.isOnline()) messages.send(player, key);
        }));
    }
}

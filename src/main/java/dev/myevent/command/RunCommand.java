package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Goal;
import dev.myevent.domain.PositionGroups;
import dev.myevent.domain.Run;
import dev.myevent.domain.basic.Diagnostic;
import dev.myevent.domain.basic.Source;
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

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class RunCommand implements Listener {
    static final List<String> MANAGE = List.of("publish", "rule", "share", "invite", "launch", "close", "pause", "resume", "cancel", "end",
            "deposit", "stock", "withdraw");
    static final List<String> PLAY = List.of("join", "start", "status", "result", "rank", "claim");
    private record PendingRule(EventCode code, String ticket, long until, RunRepository.Preview preview) {}
    private record Preview(EventCode code, long run, long until) {}

    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;
    private final RunTracker tracker;
    private final PrizeCommand prizes;
    private final Map<UUID, PendingRule> pendingRules = new HashMap<>();
    private final Map<UUID, Preview> previews = new HashMap<>();
    private final Map<UUID, Long> queries = new HashMap<>();

    public RunCommand(MyEventPlugin plugin, DraftWorker worker, Messages messages, RunTracker tracker, PrizeCommand prizes) {
        this.prizes = prizes;
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
        this.tracker = tracker;
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        previews.remove(event.getPlayer().getUniqueId());
        queries.remove(event.getPlayer().getUniqueId());
        pendingRules.remove(event.getPlayer().getUniqueId());
    }

    private static String usage(String action) {
        return switch (action) {
            case "rule" -> "basicUsage";
            case "publish" -> "publishUsage";
            default -> "runUsage";
        };
    }

    private void previewRule(Player player, EventCode code, String[] args) {
        int separator = 2;
        while (separator < args.length && !args[separator].equalsIgnoreCase("line")
                && !args[separator].equalsIgnoreCase("book")) separator++;
        if (separator + 1 >= args.length) throw new IllegalArgumentException();
        var options = PublishOptions.parse(Arrays.copyOf(args, separator));
        if (!(options.goal() instanceof Goal.None)) throw new IllegalArgumentException();
        String text = String.join(" ", Arrays.copyOfRange(args, separator + 1, args.length));
        Source source = args[separator].equalsIgnoreCase("line") ? Source.line(text)
                : Source.book(Arrays.asList(text.split("[|]", -1)));
        UUID owner = player.getUniqueId();
        submit(player, repo -> repo.preview(owner, code, options, source), preview -> {
            if (!player.isOnline() || !player.hasPermission("myevent.manage")) return;
            String ticket = UUID.randomUUID().toString();
            pendingRules.put(owner, new PendingRule(code, ticket, System.nanoTime() + 60_000_000_000L, preview));
            var context = preview.context();
            var lang = messages.forSender(player);
            messages.send(player, "basicPreview", Map.of("code", code.value(), "version", "" + context.version(),
                    "size", "" + preview.rules().layout().size(), "goal", describeGoal(player, preview.rules().goal()),
                    "prizes", prizes.describe(player, preview.rules().prizes()),
                    "shape", context.shape().name(), "mode", context.mode().name()));
            String confirm = "/myevent publish " + code.value() + " rule " + ticket;
            player.sendMessage(Component.text(Messages.render(lang, "basicConfirm", Map.of("command", confirm)))
                    .clickEvent(ClickEvent.runCommand(confirm)));
        });
    }

    void execute(Player player, String action, String[] args) {
        execute(player, action, args, null);
    }

    void execute(Player player, String action, String[] args, RunRepository.Listing listing) {
        if (PrizeCommand.ACTIONS.contains(action)) {
            prizes.execute(player, action, args);
            return;
        }
        UUID id = player.getUniqueId();
        if (args.length < 2) {
            messages.send(player, usage(action));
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
            if (action.equals("rule")) {
                previewRule(player, code, args);
            } else if (action.equals("publish") && args.length == 4 && args[2].equalsIgnoreCase("rule")) {
                var pending = pendingRules.get(id);
                if (pending == null || !pending.code.equals(code) || !pending.ticket.equals(args[3])
                        || System.nanoTime() - pending.until >= 0) {
                    messages.send(player, "basicStale");
                    return;
                }
                pendingRules.remove(id);
                String host = player.getName();
                submit(player, repo -> repo.confirm(id, host, code, pending.preview), run -> describe(player, run));
            } else if (action.equals("publish")) {
                var rules = PublishOptions.parse(args);
                String host = player.getName();
                submit(player, repo -> repo.publish(id, host, code, rules), run -> describe(player, run));
            } else if (action.equals("invite") && args.length == 3) {
                var online = plugin.getServer().getPlayerExact(args[2]);
                UUID guest = online == null ? UUID.fromString(args[2]) : online.getUniqueId();
                submit(player, repo -> { guard(repo, listing); return repo.invite(id, code, guest); }, run ->
                        messages.send(player, "invited", Map.of("player", guest.toString(), "id", "" + run.id())));
            } else if (action.equals("join") && (args.length == 3 || args.length == 4) && args[2].equalsIgnoreCase("confirm")) {
                var preview = previews.get(id);
                if (preview == null || !preview.code.equals(code) || System.nanoTime() - preview.until >= 0
                        || (args.length == 4 && !args[3].equals(Long.toString(preview.run)))) {
                    messages.send(player, "stalePreview");
                    return;
                }
                previews.remove(id);
                String name = player.getName();
                submit(player, repo -> repo.players.join(id, code, preview.run, name), run ->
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
                    submit(player, repo -> { guard(repo, listing); return repo.players.preview(id, code); }, run -> {
                        if (!player.isOnline() || !player.hasPermission("myevent.join")) return;
                        previews.put(id, new Preview(code, run.id(), System.nanoTime() + 60_000_000_000L));
                        describe(player, run);
                        String confirm = "/myevent join " + code.value() + " confirm " + run.id();
                        player.sendMessage(Component.text(Messages.render(messages.forSender(player), "confirmJoin",
                                Map.of("command", confirm))).clickEvent(ClickEvent.runCommand(confirm)));
                    });
                }
            } else if (action.equals("share")) {
                submit(player, repo -> { guard(repo, listing); return repo.owned(id, code); }, run -> {
                    if (!player.isOnline()) return;
                    String command = "/myevent join " + code.value();
                    player.sendMessage(Component.text(Messages.render(messages.forSender(player), "shareRun",
                            Map.of("code", code.value(), "command", command))).clickEvent(ClickEvent.copyToClipboard(command)));
                });
            } else if (action.equals("start")) {
                submit(player, repo -> { guard(repo, listing); return repo.players.start(id, code); }, active -> {
                    tracker.activate(active);
                    if (player.isOnline()) show(player, new Participation.Status(active.progress().run(), true, active.progress()));
                });
            } else {
                Set<UUID> online = action.equals("resume")
                        ? plugin.getServer().getOnlinePlayers().stream().map(Player::getUniqueId).collect(Collectors.toUnmodifiableSet())
                        : Set.of();
                submit(player, repo -> { guard(repo, listing); return repo.change(id, code, action, online); }, change -> {
                    if (!action.equals("close")) tracker.remove(change.run().id());
                    change.resumed().forEach(tracker::activate);
                    if ((action.equals("end") || action.equals("cancel")) && !change.run().rules().prizes().items().isEmpty()) {
                        prizes.dispatch(change.run().id(), null);
                    }
                    if (player.isOnline()) {
                        if (action.equals("close")) messages.send(player, "registrationClosed");
                        else describe(player, change.run());
                    }
                });
            }
        } catch (IllegalArgumentException invalid) {
            messages.send(player, usage(action));
        }
    }

    private void guard(RunRepository repo, RunRepository.Listing listing) throws java.sql.SQLException {
        if (listing != null) repo.requireCurrent(listing.code(), listing.id(), listing.epoch());
    }

    String describeGoal(Player player, Goal goal) {
        var lang = messages.forSender(player);
        return switch (goal) {
            case Goal.Timer timer -> Messages.render(lang, "timerGoal", Map.of("from", timer.from(), "to", timer.to()));
            case Goal.None ignored -> lang.getProperty("progressOnly");
            case Goal.Count count -> Messages.render(lang, "countGoal", Map.of("count", "" + count.minimum()));
            case Goal.Pattern pattern -> Messages.render(lang, "patternGoal",
                    Map.of("groups", PositionGroups.encode(pattern).replace("+", " / ")));
        };
    }

    void describe(Player player, Run run) {
        if (!player.isOnline()) return;
        var rules = run.rules();
        var lang = messages.forSender(player);
        String limit = rules.duration() == 0 ? "∞" : "" + (rules.duration() - run.elapsed() + 999) / 1000;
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
        fields.put("goal", describeGoal(player, rules.goal()));
        fields.put("prizes", prizes.describe(player, rules.prizes()));
        messages.send(player, "runInfo", fields);
        if (!run.description().isEmpty()) player.sendMessage(Component.text(run.description()));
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
        } else if (progress.started() == Run.WAITING) {
            messages.send(player, "timerWaiting");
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
            if (error instanceof Diagnostic.Failure failure) {
                if (player.isOnline()) messages.diagnostic(player, failure.diagnostic());
                return;
            }
            String key;
            if (error instanceof RunRepository.InvalidRun) {
                plugin.getLogger().log(Level.SEVERE, error.getMessage(), error);
                key = "basicCorrupt";
            } else if (error instanceof RunRepository.Rejected) key = error.getMessage();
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

package dev.myevent.listener;

import dev.myevent.MyEventPlugin;
import dev.myevent.command.PrizeCommand;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.Goal;
import dev.myevent.domain.Position;
import dev.myevent.domain.Run;
import dev.myevent.domain.Trial;
import dev.myevent.i18n.Messages;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

/** Main-thread cache of started runs only. Every write is authorized again on the database worker. */
public final class RunTracker implements Listener {
    private static final class Entry {
        final Run.Progress progress;
        final Trial detector;
        long expires;

        Entry(Run.Progress progress, Trial detector, long expires) {
            this.progress = progress;
            this.detector = detector;
            this.expires = expires;
        }
    }
    private final Map<UUID, Map<Long, Entry>> active = new HashMap<>();
    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final MovementListener movement;
    private final Messages messages;
    private final PrizeCommand prizes;

    public RunTracker(MyEventPlugin plugin, DraftWorker worker, MovementListener movement, Messages messages, PrizeCommand prizes) {
        this.prizes = prizes;
        this.plugin = plugin;
        this.worker = worker;
        this.movement = movement;
        this.messages = messages;
        movement.track(this);
    }

    public void ready() {
        plugin.getServer().getOnlinePlayers().forEach(this::restore);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            worker.submitRun(repo -> repo.clock.checkpoint(false)).whenComplete((expired, error) ->
                    plugin.onServer(() -> {
                        if (error != null) plugin.getLogger().log(Level.WARNING, "Run checkpoint failed", error);
                        else for (long id : expired) {
                            remove(id);
                            prizes.dispatch(id, null);
                        }
                    }));
            long now = System.nanoTime() / 1_000_000L;
            active.values().removeIf(entries -> {
                entries.values().removeIf(entry -> entry.expires <= now);
                return entries.isEmpty();
            });
        }, 100, 100);
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        if (worker.ready().isDone()) restore(event.getPlayer());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        active.remove(event.getPlayer().getUniqueId());
    }

    private void restore(Player player) {
        UUID id = player.getUniqueId();
        worker.submitRun(repo -> repo.players.restore(id)).whenComplete((sessions, error) -> plugin.onServer(() -> {
            if (!player.isOnline()) return;
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not restore participation", error);
                plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                    if (player.isOnline()) restore(player);
                }, 100);
                return;
            }
            active.remove(id);
            sessions.forEach(this::activate);
        }));
    }

    public void activate(Run.Active session) {
        var progress = session.progress();
        var run = progress.run();
        var player = plugin.getServer().getPlayer(progress.player());
        if (player == null) return;
        var detector = new Trial(session.remaining(), run.rules().strict() && progress.violation() == null);
        long remaining = Long.MAX_VALUE;
        if (run.rules().duration() > 0) remaining = run.rules().duration() - run.elapsed();
        if (progress.started() != Run.WAITING && run.rules().personal() > 0) remaining = Math.min(remaining,
                run.rules().personal() - (run.elapsed() - progress.started()));
        long expires = remaining == Long.MAX_VALUE ? remaining : System.nanoTime() / 1_000_000L + remaining;
        active.computeIfAbsent(progress.player(), ignored -> new HashMap<>())
                .put(run.id(), new Entry(progress, detector, expires));
        movement.rebase(player);
    }

    public void remove(long run) {
        active.values().removeIf(entries -> {
            entries.remove(run);
            return entries.isEmpty();
        });
    }

    boolean empty() { return active.isEmpty(); }
    boolean contains(UUID id) { return active.containsKey(id); }

    void move(Player player, UUID world, Position from, Position to) {
        var entries = active.get(player.getUniqueId());
        if (entries == null || !player.hasPermission("myevent.join")) return;
        for (Entry entry : entries.values()) {
            if (entry.progress.run().rules().goal() instanceof Goal.Timer timer) {
                switch (entry.detector.timedMove(world, from, to, timer, entry.progress.started() == Run.WAITING)) {
                    case START -> record(player, entry, timer.from(), null);
                    case FINISH -> record(player, entry, timer.to(), null);
                    case BOTH -> record(player, entry, timer.to(), null, true);
                    case NONE -> {}
                }
                continue;
            }
            entry.detector.move(world, from, to, hit -> record(player, entry, hit.name(), null));
        }
    }

    // Capture the session identity before deferring a portal callback.
    Runnable teleport(Player player, String cause) {
        var entries = active.get(player.getUniqueId());
        if (entries == null) return () -> {};
        var snapshot = List.copyOf(entries.values());
        return () -> {
            for (var entry : snapshot) {
                if (current(entry) && entry.detector.teleport(cause)) record(player, entry, null, cause);
            }
        };
    }

    private boolean current(Entry entry) {
        var entries = active.get(entry.progress.player());
        return entries != null && entries.get(entry.progress.run().id()) == entry;
    }

    private void record(Player player, Entry entry, String target, String cause) {
        record(player, entry, target, cause, false);
    }

    private void record(Player player, Entry entry, String target, String cause, boolean both) {
        worker.submitRun(repo -> both ? repo.players.crossBoth(entry.progress)
                : repo.players.record(entry.progress, target, cause))
                .whenComplete((update, error) -> plugin.onServer(() -> {
                    if (error != null) {
                        plugin.getLogger().log(Level.SEVERE, "Could not save progress", error);
                        if (current(entry)) {
                            messages.send(player, "runWriteFailed");
                            restore(player);
                        }
                    } else if (update.saved()) {
                        var run = entry.progress.run();
                        if (target != null && run.rules().goal() instanceof Goal.Timer timer
                                && target.equals(timer.from()) && run.rules().personal() > 0) {
                            entry.expires = Math.min(entry.expires, System.nanoTime() / 1_000_000L + run.rules().personal());
                        }
                        if (update.finish() != null && current(entry)) {
                            var sessions = active.get(entry.progress.player());
                            sessions.remove(run.id());
                            if (sessions.isEmpty()) active.remove(entry.progress.player());
                        }
                        if (!player.isOnline()) return;
                        String code = run.draft().code().value();
                        messages.send(player, target == null ? "runViolation"
                                : run.rules().goal() instanceof Goal.Timer && update.finish() == null
                                ? "timerStarted" : "runHit",
                                Map.of("code", code, "value", target == null ? cause : target));
                        if (update.finish() != null) {
                            messages.finish(player, code, run.id(), update.finish());
                            if (!run.rules().prizes().items().isEmpty()) prizes.dispatch(run.id(), entry.progress.player());
                        }
                    }
                }));
    }
}

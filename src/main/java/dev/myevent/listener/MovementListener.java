package dev.myevent.listener;

import dev.myevent.MyEventPlugin;
import dev.myevent.domain.Position;
import dev.myevent.domain.Trial;
import dev.myevent.i18n.Messages;
import io.papermc.paper.event.entity.EntityMoveEvent;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Main-thread adapter. Only continuous event segments enter the spatial index. */
public final class MovementListener implements Listener {
    private final MyEventPlugin plugin;
    private final Messages messages;
    private final Map<UUID, Trial> trials = new HashMap<>();
    private final Map<UUID, Ride> riders = new HashMap<>();
    private final Map<UUID, Location> landings = new HashMap<>();

    private RunTracker runs;

    void track(RunTracker tracker) { runs = tracker; }

    private boolean tracked(UUID id) {
        return trials.containsKey(id) || (runs != null && runs.contains(id));
    }

    private boolean idle() {
        return trials.isEmpty() && (runs == null || runs.empty());
    }

    void rebase(Player player) {
        UUID id = player.getUniqueId();
        landings.put(id, player.getLocation());
        riders.remove(id);
        if (player.getVehicle() != null) riders.put(id, new Ride(player.getVehicle(), player.getLocation()));
    }

    public MovementListener(MyEventPlugin plugin, Messages messages) {
        this.plugin = plugin;
        this.messages = messages;
    }

    public void start(Player player, Trial trial) {
        if (runs != null && runs.contains(player.getUniqueId())) {
            trials.put(player.getUniqueId(), trial);
            return;
        }
        stop(player);
        trials.put(player.getUniqueId(), trial);
        if (player.getVehicle() != null) {
            riders.put(player.getUniqueId(), new Ride(player.getVehicle(), player.getLocation()));
        }
        landings.remove(player.getUniqueId());
    }

    public Trial stop(Player player) {
        if (runs != null && runs.contains(player.getUniqueId())) return trials.remove(player.getUniqueId());
        landings.remove(player.getUniqueId());
        riders.remove(player.getUniqueId());
        return trials.remove(player.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(PlayerMoveEvent event) {
        if (idle() || event instanceof PlayerTeleportEvent || !event.hasChangedPosition()) return;
        Player player = event.getPlayer();
        if (!tracked(player.getUniqueId())) return;
        if (player.isInsideVehicle()) {
            queueRide(player);
        } else {
            segment(player, event.getFrom(), event.getTo());
        }
    }

    private void segment(Player player, Location from, Location to) {
        UUID id = player.getUniqueId();
        Trial trial = trials.get(id);
        if (!tracked(id) || to == null || from.getWorld() != to.getWorld()) return;
        Location landing = landings.remove(id);
        // Paper may supply a stale pre-teleport origin on the first displacement.
        if (landing != null && (landing.getWorld() != from.getWorld() || landing.distanceSquared(from) > 0.01)) return;
        if (player.getGameMode() == GameMode.SPECTATOR || player.isFlying() || player.isDead()) return;
        if (runs != null) runs.move(player, from.getWorld().getUID(), position(from), position(to));
        if (trial == null) return;
        if (!player.hasPermission("myevent.edit")) {
            stop(player);
            return;
        }
        trial.move(from.getWorld().getUID(), position(from), position(to),
                hit -> messages.send(player, "hit", Map.of("name", hit.name(), "count", "" + trial.count())));
    }

    private static Position position(Location location) {
        return new Position(location.getX(), location.getY(), location.getZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleport(PlayerTeleportEvent event) {
        if (event instanceof PlayerPortalEvent) return;
        Player player = event.getPlayer();
        Trial trial = trials.get(player.getUniqueId());
        if (!tracked(player.getUniqueId()) || event.getTo() == null) return;
        riders.remove(player.getUniqueId());
        landings.put(player.getUniqueId(), event.getTo().clone());
        switch (event.getCause()) {
            case DISMOUNT, EXIT_BED -> { /* position reset only */ }
            default -> violation(player, trial, event.getCause().name());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void portal(PlayerPortalEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Trial trial = trials.get(id);
        if (!tracked(id)) return;
        // A portal search alone does not prove the transition succeeded.
        var source = event.getFrom().getWorld();
        String cause = event.getCause().name();
        Runnable formal = runs == null ? () -> {} : runs.teleport(player, cause);
        plugin.onServer(() -> {
            if (player.getWorld() != source) {
                formal.run();
                if (trials.get(id) == trial) trialViolation(player, trial, cause);
            }
        });
    }

    private void violation(Player player, Trial trial, String cause) {
        if (runs != null) runs.teleport(player, cause).run();
        trialViolation(player, trial, cause);
    }

    private void trialViolation(Player player, Trial trial, String cause) {
        if (trial != null && trial.teleport(cause)) messages.send(player, "violation", Map.of("cause", cause));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void vehicle(VehicleMoveEvent event) {
        if (!idle()) passengers(event.getVehicle(), event.getFrom(), event.getTo());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mountMove(EntityMoveEvent event) {
        if (!idle() && event.hasChangedPosition()) {
            passengers(event.getEntity(), event.getFrom(), event.getTo());
        }
    }

    private void passengers(Entity vehicle, Location from, Location to) {
        if (vehicle.isEmpty() || from.getWorld() != to.getWorld()) return;
        for (var passenger : vehicle.getPassengers()) {
            if (!(passenger instanceof Player player) || !tracked(player.getUniqueId())) continue;
            queueRide(player);
        }
    }

    // A client-controlled horse can emit only PlayerMoveEvent. At that instant the
    // player can temporarily be at the mount's origin. Sample the settled seat once.
    private void queueRide(Player player) {
        UUID id = player.getUniqueId();
        Entity vehicle = player.getVehicle();
        if (vehicle == null) return;
        Ride ride = riders.computeIfAbsent(id, ignored -> new Ride(vehicle, null));
        if (ride.scheduled) return;
        ride.scheduled = true;
        plugin.onServer(() -> {
            if (riders.get(id) != ride) return;
            ride.scheduled = false;
            if (player.getVehicle() != ride.vehicle) {
                riders.remove(id);
                return;
            }
            Location previous = ride.last;
            ride.last = player.getLocation();
            if (previous != null) segment(player, previous, ride.last);
        });
    }

    private static final class Ride {
        final Entity vehicle;
        Location last;
        boolean scheduled;

        Ride(Entity vehicle, Location last) {
            this.vehicle = vehicle;
            this.last = last;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void vehicleTeleport(EntityTeleportEvent event) {
        if (idle() || event.getEntity().isEmpty() || event.getTo() == null) return;
        for (var passenger : event.getEntity().getPassengers()) {
            if (passenger instanceof Player player && tracked(player.getUniqueId())) {
                riders.remove(player.getUniqueId());
                landings.remove(player.getUniqueId());
                violation(player, trials.get(player.getUniqueId()), "VEHICLE");
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void mount(EntityMountEvent event) {
        if (!(event.getEntity() instanceof Player player) || !tracked(player.getUniqueId())) return;
        UUID id = player.getUniqueId();
        landings.remove(id);
        Ride ride = new Ride(event.getMount(), null);
        riders.put(id, ride);
        plugin.onServer(() -> {
            if (riders.get(id) == ride && player.getVehicle() == ride.vehicle) ride.last = player.getLocation();
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dismount(EntityDismountEvent event) {
        riders.remove(event.getEntity().getUniqueId());
        landings.remove(event.getEntity().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void respawn(PlayerRespawnEvent event) {
        if (tracked(event.getPlayer().getUniqueId())) {
            riders.remove(event.getPlayer().getUniqueId());
            landings.put(event.getPlayer().getUniqueId(), event.getRespawnLocation().clone());
        }
    }

    @EventHandler
    public void changedWorld(PlayerChangedWorldEvent event) {
        Player player = event.getPlayer();
        riders.remove(player.getUniqueId());
        if (tracked(player.getUniqueId())) landings.put(player.getUniqueId(), player.getLocation());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        trials.remove(id);
        landings.remove(id);
        riders.remove(id);
    }
}

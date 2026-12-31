package dev.myevent.listener;

import dev.myevent.domain.Position;
import dev.myevent.domain.Region;
import dev.myevent.i18n.Messages;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Opt in per player. No special items to spawn, persist or recover. */
public final class SelectionTool implements Listener {
    public static final Material TOOL = Material.IRON_INGOT;

    private final Map<UUID, Selection> active = new HashMap<>();
    private final Messages messages;

    public SelectionTool(Messages messages) {
        this.messages = messages;
    }

    public void toggle(Player player) {
        if (active.remove(player.getUniqueId()) != null) {
            messages.send(player, "toolOff");
        } else {
            active.put(player.getUniqueId(), new Selection());
            messages.send(player, "toolOn");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void select(PlayerInteractEvent event) {
        var player = event.getPlayer();
        var selection = active.get(player.getUniqueId());
        var block = event.getClickedBlock();
        if (selection == null || block == null || event.getHand() != EquipmentSlot.HAND
                || event.getMaterial() != TOOL || !player.hasPermission("myevent.edit")) return;
        boolean first = event.getAction() == Action.LEFT_CLICK_BLOCK;
        if (!first && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        event.setCancelled(true);
        var corner = new Position(block.getX(), block.getY(), block.getZ());
        if (first) selection.first = corner;
        else selection.second = corner;
        messages.send(player, first ? "first" : "second", Map.of("pos",
                block.getX() + ", " + block.getY() + ", " + block.getZ()));
    }

    public Region selected(Player player, Double radius) {
        var selection = active.get(player.getUniqueId());
        if (selection == null || selection.first == null) return null;
        var world = player.getWorld().getUID();
        var a = selection.first;
        if (radius != null) {
            var center = new Position(a.x() + 0.5, a.y() + 0.5, a.z() + 0.5);
            return Region.sphere(world, center, radius);
        }
        return selection.second == null ? null : Region.blocks(world, a, selection.second);
    }

    @EventHandler
    public void changeWorld(PlayerChangedWorldEvent event) {
        active.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        active.remove(event.getPlayer().getUniqueId());
    }

    private static final class Selection {
        Position first;
        Position second;
    }
}

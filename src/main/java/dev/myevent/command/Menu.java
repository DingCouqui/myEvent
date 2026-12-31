package dev.myevent.command;

import dev.myevent.i18n.Messages;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.function.IntConsumer;

/** The holder owns its callbacks. Item names, titles and client-provided item data are never actions. */
final class Menu implements InventoryHolder {
    final Player player;
    private final Inventory inventory;
    private final Properties lang;
    private final Map<Integer, IntConsumer> actions = new HashMap<>();
    private boolean consumed;

    Menu(Player player, Messages messages, String title, String suffix) {
        this.player = player;
        lang = messages.forSender(player);
        inventory = player.getServer().createInventory(this, 54, Component.text(text(title) + "  " + suffix,
                NamedTextColor.DARK_AQUA));
    }

    @Override public Inventory getInventory() { return inventory; }

    String text(String key) { return lang.getProperty(key); }

    void button(int slot, Material icon, String label, String value, Runnable action) {
        control(slot, icon, label, value, ignored -> action.run());
    }

    void control(int slot, Material icon, String label, String value, IntConsumer action) {
        var item = ItemStack.of(icon);
        item.editMeta(meta -> {
            meta.displayName(Component.text(text(label), NamedTextColor.AQUA).decoration(TextDecoration.ITALIC, false));
            var lines = new ArrayList<Component>();
            for (String line : value.split("\n")) {
                for (int i = 0; i < line.length();) {
                    int end = line.offsetByCodePoints(i, Math.min(40, line.codePointCount(i, line.length())));
                    lines.add(Component.text(line.substring(i, end), NamedTextColor.WHITE)
                            .decoration(TextDecoration.ITALIC, false));
                    i = end;
                }
            }
            meta.lore(lines);
        });
        inventory.setItem(slot, item);
        actions.put(slot, action);
    }

    Runnable consume(int slot, int change) {
        var action = actions.get(slot);
        if (consumed || action == null) return null;
        consumed = true;
        return () -> action.accept(change);
    }

    void open() { player.openInventory(inventory); }
}

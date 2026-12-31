package dev.myevent.command;

import dev.myevent.repository.PrizeLedger.Operation;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;

/** Main thread only. Plan on detached stacks, then install the entire storage change or none of it. */
final class PrizeItems {
    private PrizeItems() {}

    static String material(String key) {
        var type = Material.getMaterial(key.toUpperCase(Locale.ROOT));
        if (type == null || type.name().startsWith("LEGACY_") || !type.isItem() || type.isAir()) {
            throw new IllegalArgumentException();
        }
        return type.name();
    }

    static int available(Player player, String item, boolean deposit) {
        if (!player.isOnline() || player.isDead()
                || (player.getGameMode() != GameMode.SURVIVAL && player.getGameMode() != GameMode.ADVENTURE)) return 0;
        var sample = ItemStack.of(Material.valueOf(item));
        int result = 0;
        for (var stack : player.getInventory().getStorageContents()) {
            result += space(sample, stack, deposit);
        }
        return result;
    }

    private static int space(ItemStack sample, ItemStack stack, boolean deposit) {
        if (stack == null || stack.getType().isAir()) return deposit ? 0 : sample.getMaxStackSize();
        if (!sample.isSimilar(stack) || stack.getAmount() > sample.getMaxStackSize()) return 0;
        return deposit ? stack.getAmount() : sample.getMaxStackSize() - stack.getAmount();
    }

    static boolean apply(Player player, Operation op) {
        if (player == null || !op.player().equals(player.getUniqueId())
                || !player.hasPermission(op.deposit() ? "myevent.manage" : "myevent.claim")
                || available(player, op.item(), op.deposit()) < op.amount()) return false;
        var sample = ItemStack.of(Material.valueOf(op.item()));
        var inventory = player.getInventory();
        var contents = inventory.getStorageContents();
        int left = op.amount();
        for (int i = 0; i < contents.length && left > 0; i++) {
            int change = Math.min(left, space(sample, contents[i], op.deposit()));
            if (change <= 0) continue;
            int old = contents[i] == null || contents[i].getType().isAir() ? 0 : contents[i].getAmount();
            int next = old + (op.deposit() ? -change : change);
            contents[i] = next == 0 ? null : ItemStack.of(sample.getType(), next);
            left -= change;
        }
        if (left != 0) return false;
        inventory.setStorageContents(contents);
        return true;
    }
}

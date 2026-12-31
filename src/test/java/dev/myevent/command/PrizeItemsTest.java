package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.repository.PrizeLedger.Operation;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class PrizeItemsTest {
    @Test
    void rechecksPlainStorageIdentityAndCapacityImmediatelyBeforeApplying() {
        var server = MockBukkit.mock();
        try {
            MockBukkit.load(MyEventPlugin.class);
            var player = server.addPlayer("Owner");
            assertTrue(player.hasPermission("myevent.manage"));
            assertTrue(player.hasPermission("myevent.claim"));
            player.setGameMode(GameMode.SURVIVAL);
            var id = player.getUniqueId();
            var inv = player.getInventory();
            var named = ItemStack.of(Material.DIAMOND, 5);
            named.editMeta(meta -> meta.displayName(Component.text("Token")));
            inv.setItem(0, named);
            inv.setItemInOffHand(ItemStack.of(Material.DIAMOND, 5));
            inv.setItem(1, ItemStack.of(Material.DIAMOND, 2));
            inv.setItem(2, ItemStack.of(Material.DIAMOND, 1));
            assertEquals(3, PrizeItems.available(player, "DIAMOND", true));
            assertFalse(PrizeItems.apply(player, new Operation(1, id, 0, "DIAMOND", 4)));
            assertFalse(PrizeItems.apply(player, new Operation(2, UUID.randomUUID(), 0, "DIAMOND", 1)));
            assertEquals(3, PrizeItems.available(player, "DIAMOND", true));
            assertTrue(PrizeItems.apply(player, new Operation(3, id, 0, "DIAMOND", 3)));
            assertEquals(named, inv.getItem(0));
            assertEquals(5, inv.getItemInOffHand().getAmount());
            assertEquals(0, PrizeItems.available(player, "DIAMOND", true));
            for (int i = 1; i < inv.getStorageContents().length; i++) {
                inv.setItem(i, ItemStack.of(Material.DIAMOND, 64));
            }
            inv.setItem(1, ItemStack.of(Material.DIAMOND, 63));
            assertEquals(1, PrizeItems.available(player, "DIAMOND", false));
            assertFalse(PrizeItems.apply(player, new Operation(4, id, 1, "DIAMOND", 2)));
            assertEquals(63, inv.getItem(1).getAmount());
            assertTrue(PrizeItems.apply(player, new Operation(5, id, 1, "DIAMOND", 1)));
            assertEquals(64, inv.getItem(1).getAmount());
            player.setGameMode(GameMode.CREATIVE);
            assertFalse(PrizeItems.apply(player, new Operation(6, id, 0, "DIAMOND", 1)));
        } finally {
            MockBukkit.unmock();
        }
    }
}

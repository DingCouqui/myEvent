package dev.myevent;

import dev.myevent.config.Settings;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

class MyEventCommandTest {
    private ServerMock server;
    private MyEventPlugin plugin;

    @BeforeEach
    void start() {
        server = MockBukkit.mock();
        plugin = MockBukkit.load(MyEventPlugin.class);
        assertTrue(plugin.isEnabled());
    }

    @AfterEach
    void stop() {
        MockBukkit.unmock();
    }

    @Test
    void manageDraftsWithOwnerChecksAndLiteralNames() throws Exception {
        var player = server.addPlayer("Host");
        player.setLocale(Locale.US);
        var other = server.addPlayer("Other");
        other.setLocale(Locale.US);
        String list = "Database starting";
        for (int attempt = 0; attempt < 100 && list.startsWith("Database starting"); attempt++) {
            list = run(player, "list");
            Thread.sleep(10);
        }
        assertTrue(list.startsWith("No drafts"), list);
        String created = run(player, "create <red> My Activity");
        assertTrue(created.matches("\\[[0-9A-Z]{6}] <red> My Activity · Draft v1"), created);
        String code = created.substring(1, 7);
        assertEquals(created, run(player, "info " + code.toLowerCase(Locale.ROOT)));
        assertTrue(run(other, "info " + code).startsWith("No matching"));
        assertTrue(run(other, "delete " + code + " confirm").startsWith("No matching"));
        assertTrue(run(player, "rename " + code + " New").endsWith("New · Draft v2"));
        assertTrue(run(player, "copy " + code).endsWith("New · Draft v1"));
        assertTrue(run(player, "delete " + code).startsWith("myEvent drafts"));
        assertTrue(run(player, "delete " + code + " confirm").startsWith("Deleted"));
        assertTrue(run(player, "info " + code).startsWith("No matching"));
    }

    @Test
    void permissionsInputAndLocales() throws Exception {
        var player = server.addPlayer("Guest");
        player.setLocale(Locale.SIMPLIFIED_CHINESE);
        player.addAttachment(plugin, "myevent.create", false);
        assertTrue(run(player, "create").contains("权限"));
        assertTrue(run(player, "info ABCU12").contains("六位"));
        player.setLocale(Locale.US);
        assertTrue(run(player, "copy ABCDEF").contains("permission"));
        assertTrue(run(player, "rename 000000 " + "a".repeat(41)).contains("1–40"));
        assertTrue(plugin.getCommand("myevent").tabComplete(player, "myevent", new String[]{"c"}).isEmpty());
        player.setLocale(Locale.FRANCE);
        assertTrue(run(player, "help").contains("草稿"));
    }

    @Test
    void invalidConfigIsRejected() {
        YamlConfiguration config = new YamlConfiguration();
        config.setDefaults(plugin.getConfig());
        assertEquals(5, Settings.read(config).maxDrafts());
        config.set("limits.drafts-per-owner", 0);
        assertThrows(IllegalArgumentException.class, () -> Settings.read(config));
    }

    private String run(PlayerMock player, String args) throws Exception {
        assertTrue(player.performCommand("myevent " + args));
        for (int attempt = 0; attempt < 300; attempt++) {
            server.getScheduler().performOneTick();
            var message = player.nextComponentMessage();
            if (message != null) return PlainTextComponentSerializer.plainText().serialize(message);
            Thread.sleep(10);
        }
        throw new AssertionError("No reply for " + args);
    }
}

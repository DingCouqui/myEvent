package dev.myevent;

import dev.myevent.config.Settings;
import dev.myevent.domain.Checkpoint;
import dev.myevent.domain.Position;
import dev.myevent.domain.Region;
import dev.myevent.domain.Trial;
import dev.myevent.i18n.Messages;
import dev.myevent.listener.MovementListener;
import org.mockbukkit.mockbukkit.entity.HorseMock;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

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
    void eventSelectionIsScopedAndExplicitCodesOverrideOnlyOneCommand() throws Exception {
        var host = server.addPlayer("Host");
        var other = server.addPlayer("Guest");
        host.setLocale(Locale.US);
        other.setLocale(Locale.US);
        String first = "Database starting";
        for (int i = 0; i < 100 && first.startsWith("Database starting"); i++) {
            first = run(host, "create First");
            Thread.sleep(10);
        }
        String code = first.substring(1, 7);
        String second = run(host, "create Second");
        String otherCode = second.substring(1, 7);
        assertTrue(run(host, "select " + code.toLowerCase(Locale.ROOT)).contains(code));
        assertTrue(run(host, "select").contains(code));
        assertTrue(run(other, "select").startsWith("No event"));
        assertTrue(run(other, "select " + code).startsWith("Event unavailable"));
        assertEquals(second, run(host, "info " + otherCode));
        assertEquals(first, run(host, "info"));
        assertTrue(run(host, "rename New Name").contains("New Name"));
        assertTrue(run(host, "delete").startsWith("myEvent drafts"));
        assertTrue(run(host, "unselect").contains("cleared"));
        assertTrue(run(host, "info").startsWith("myEvent drafts"));
        assertTrue(run(host, "select " + code).contains(code));
        assertTrue(run(host, "select bad").contains("six"));
        assertTrue(run(host, "select").startsWith("No event"));
        assertTrue(run(host, "select " + otherCode).contains(otherCode));
        assertTrue(run(host, "delete confirm").contains(otherCode));
        assertTrue(run(host, "select").startsWith("No event"));
        assertTrue(run(host, "select " + code).contains(code));
        host.addAttachment(plugin, "myevent.edit", false);
        assertTrue(run(host, "rename Blocked").contains("permission"));
        server.getPluginManager().callEvent(new PlayerQuitEvent(host, net.kyori.adventure.text.Component.empty(),
                PlayerQuitEvent.QuitReason.DISCONNECTED));
        assertTrue(run(host, "select").startsWith("No event"));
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
        assertEquals(List.of("close", "cancel", "claim"), plugin.getCommand("myevent").tabComplete(player, "myevent", new String[]{"c"}));
        player.setLocale(Locale.FRANCE);
        assertTrue(run(player, "help").contains("草稿"));
    }

    @Test
    void selectionAndTrialRespectPermissionsCancellationAndTeleportBoundaries() throws Exception {
        var player = server.addPlayer("Runner");
        player.setLocale(Locale.US);
        var world = player.getWorld();
        String created = "Database starting";
        for (int i = 0; i < 100 && created.startsWith("Database starting"); i++) {
            created = run(player, "create Trial");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        assertTrue(run(player, "point tool").startsWith("Selection on"));
        var oldTool = new PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, ItemStack.of(Material.STICK),
                world.getBlockAt(0, 64, 0), BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(oldTool);
        assertNotEquals(org.bukkit.event.Event.Result.DENY, oldTool.useInteractedBlock());
        assertNull(player.nextComponentMessage());
        assertTrue(run(player, "point sphere " + code + " 1 Start").contains("iron ingot"));
        var ingot = ItemStack.of(Material.IRON_INGOT);
        var left = new PlayerInteractEvent(player, Action.LEFT_CLICK_BLOCK, ingot,
                world.getBlockAt(0, 64, 0), BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(left);
        assertEquals(org.bukkit.event.Event.Result.DENY, left.useInteractedBlock());
        assertNotNull(player.nextComponentMessage());
        assertTrue(run(player, "point sphere " + code + " NaN Start").startsWith("Radius"));
        assertTrue(run(player, "point sphere " + code + " 1 Start").contains("v2"));
        assertTrue(run(player, "point list " + code).contains("Start"));
        assertTrue(run(player, "point test " + code + " strict").contains("Strict trial"));
        var outside = new Location(world, -3, 64.5, 0.5);
        var inside = new Location(world, 0.5, 64.5, 0.5);
        var cancelled = new PlayerMoveEvent(player, outside, inside);
        cancelled.setCancelled(true);
        var aborted = new PlayerTeleportEvent(player, outside, inside, PlayerTeleportEvent.TeleportCause.COMMAND);
        aborted.setCancelled(true);
        var events = server.getPluginManager();
        events.callEvent(cancelled);
        events.callEvent(aborted);
        events.callEvent(new PlayerMoveEvent(player, outside, outside.clone().setDirection(new org.bukkit.util.Vector(1, 0, 0))));
        assertNull(player.nextComponentMessage());
        events.callEvent(new PlayerTeleportEvent(player, outside, inside, PlayerTeleportEvent.TeleportCause.COMMAND));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(player.nextComponentMessage()).contains("COMMAND"));
        events.callEvent(new PlayerMoveEvent(player, inside, outside));
        assertNull(player.nextComponentMessage());
        events.callEvent(new PlayerMoveEvent(player, outside, inside));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(player.nextComponentMessage()).contains("Start"));
        events.callEvent(new PlayerMoveEvent(player, outside, inside));
        assertNull(player.nextComponentMessage());
        assertTrue(run(player, "point stop").contains("Completed 1"));
        assertTrue(run(player, "point remove " + code + " Start").contains("v3"));
        player.addAttachment(plugin, "myevent.edit", false);
        assertTrue(run(player, "point tool").contains("permission"));
    }

    @Test
    void filteredTrialOnlyCountsAssignedCheckpointsAndSurvivesRejectedRequests() throws Exception {
        var player = server.addPlayer("Planner");
        player.setLocale(Locale.US);
        String created = "Database starting";
        for (int i = 0; i < 100 && created.startsWith("Database starting"); i++) {
            created = run(player, "create Collection");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        var world = player.getWorld();
        assertTrue(run(player, "point tool").startsWith("Selection on"));
        select(player, 0, Action.LEFT_CLICK_BLOCK);
        assertTrue(run(player, "point sphere " + code + " 1 Center").contains("v2"));
        select(player, 5, Action.LEFT_CLICK_BLOCK);
        select(player, 6, Action.RIGHT_CLICK_BLOCK);
        assertTrue(run(player, "point box " + code + " Gate").contains("v3"));

        String test = "point test " + code;
        assertTrue(run(player, test + " list 1 box strict").contains("Strict trial"));
        assertEquals("1 · Gate", PlainTextComponentSerializer.plainText().serialize(player.nextComponentMessage()));
        assertTrue(run(player, test + " grid sphere").contains("only 1"));
        assertTrue(run(player, test + " list 3").contains("only 2"));
        for (var invalid : List.of("list", "list 0", "list -1", "list 999999999999",
                "grid 2", "list 1 box extra", "unknown", "strict strict")) {
            assertTrue(run(player, test + " " + invalid).contains("positive count"), invalid);
        }
        var start = new Location(world, -2, 64.5, 0.5);
        var middle = new Location(world, 3, 64.5, 0.5);
        var end = new Location(world, 9, 64.5, 0.5);
        server.getPluginManager().callEvent(new PlayerMoveEvent(player, start, middle));
        assertNull(player.nextComponentMessage());
        server.getPluginManager().callEvent(new PlayerMoveEvent(player, middle, end));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(player.nextComponentMessage()).contains("Gate"));
        assertTrue(run(player, "point stop").contains("Completed 1"));
        assertTrue(run(player, test + " sphere").contains("1 checkpoints"));
        assertTrue(run(player, "point stop").contains("Completed 0"));
        assertTrue(run(player, test).contains("2 checkpoints"));
    }

    private void select(PlayerMock player, int x, Action action) {
        var event = new PlayerInteractEvent(player, action, ItemStack.of(Material.IRON_INGOT),
                player.getWorld().getBlockAt(x, 64, 0), BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(event);
        assertNotNull(player.nextComponentMessage());
    }

    @Test
    void mountedPlayerMovementUsesSettledPassengerPositionOnce() {
        var player = server.addPlayer("Rider");
        var horse = new HorseMock(server, UUID.randomUUID());
        var world = player.getWorld();
        var from = new Location(world, -3, 65, 0);
        var to = new Location(world, 3, 65, 0);
        player.setLocation(from);
        horse.setLocation(from);
        assertTrue(horse.addPassenger(player));
        assertTrue(player.isInsideVehicle());
        var listener = new MovementListener(plugin, new Messages(Settings.read(plugin.getConfig())));
        var trial = new Trial(List.of(new Checkpoint("Gate",
                Region.sphere(world.getUID(), new Position(0, 65, 0), 0.5))), false);
        listener.start(player, trial);
        listener.move(new PlayerMoveEvent(player, from, to));
        listener.move(new PlayerMoveEvent(player, from, to));
        assertEquals(0, trial.count());
        player.setLocation(to);
        server.getScheduler().performOneTick();
        assertEquals(1, trial.count());
    }

    @Test
    void formalCommandsBindPreviewAndVerifyPermissionsBeforeRevealing() throws Exception {
        var host = server.addPlayer("Host");
        var guest = server.addPlayer("Guest");
        host.setLocale(Locale.US);
        guest.setLocale(Locale.US);
        String created = "Database starting";
        for (int i = 0; i < 100 && created.startsWith("Database starting"); i++) {
            created = run(host, "create Formal");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        assertTrue(run(host, "publish " + code).contains("checkpoint limit"));
        run(host, "point tool");
        select(host, 0, Action.LEFT_CLICK_BLOCK);
        run(host, "point sphere " + code + " 1 Secret");
        for (var options : List.of("grid list 1", "capacity 0", "duration -1", "personal", "shared",
                "list 1 shared individual", "box sphere", "invite invite")) {
            assertTrue(run(host, "publish " + code + " " + options).startsWith("/myevent publish"), options);
        }
        assertTrue(run(host, "publish " + code + " grid").contains("checkpoint limit"));
        var published = run(host, "publish " + code + " list 1 shared capacity 1 invite");
        assertTrue(published.contains("PUBLISHED"), published);
        String id = published.split("#")[1].split(" ")[0];
        assertTrue(run(guest, "join " + code + " confirm").startsWith("Preview"));
        assertTrue(run(guest, "pause " + code).contains("permission"));
        assertTrue(run(host, "invite " + code + " Guest").contains(guest.getUniqueId().toString()));
        String preview = run(guest, "join " + code);
        assertFalse(preview.contains("Secret"));
        assertTrue(PlainTextComponentSerializer.plainText().serialize(guest.nextComponentMessage()).endsWith("confirm " + id));
        assertTrue(run(guest, "join " + code + " confirm 99999").startsWith("Preview"));
        var permission = guest.addAttachment(plugin, "myevent.join", false);
        assertTrue(run(guest, "join " + code + " confirm " + id).contains("permission"));
        permission.setPermission("myevent.join", true);
        assertTrue(run(guest, "join " + code + " confirm " + id).contains("Joined"));
        assertNull(guest.nextComponentMessage());
        assertTrue(run(guest, "start " + code).contains("unavailable"));
        assertTrue(run(host, "launch " + code).contains("RUNNING"));
        guest.addAttachment(plugin, "myevent.edit", false);
        var from = new Location(guest.getWorld(), -2, 64.5, 0.5);
        var to = new Location(guest.getWorld(), 2, 64.5, 0.5);
        guest.setLocation(from);
        assertTrue(run(guest, "start " + code).contains("RUNNING"));
        assertNotNull(guest.nextComponentMessage());
        assertTrue(PlainTextComponentSerializer.plainText().serialize(guest.nextComponentMessage()).contains("Secret"));
        server.getPluginManager().callEvent(new PlayerMoveEvent(guest, from, to));
        assertTrue(awaitMessage(guest, "hit").contains("Reached Secret"));
        assertTrue(run(guest, "start " + code).contains("Already started"));
    }

    @Test
    void completionCommandsValidateAndReportOnlyThePlayersOwnResult() throws Exception {
        var host = server.addPlayer("Owner");
        var runner = server.addPlayer("Runner");
        host.setLocale(Locale.US);
        runner.setLocale(Locale.US);
        String created = "Database starting";
        for (int i = 0; i < 100 && created.startsWith("Database starting"); i++) {
            created = run(host, "create Check");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        run(host, "point tool");
        select(host, 0, Action.LEFT_CLICK_BLOCK);
        run(host, "point sphere " + code + " 1 Secret");
        String publish = "publish " + code + " ";
        for (String bad : List.of("set", "set 0", "set 1 pattern 1", "pattern 1+1", "pattern rows",
                "list 1 pattern columns", "pattern 1,1", "set 2 set 1")) {
            assertTrue(run(host, publish + bad).startsWith("/myevent publish"), bad);
        }
        assertTrue(run(host, publish + "set 2").contains("exceeds"));
        assertTrue(run(host, publish + "pattern 2").contains("exceeds"));
        var published = run(host, publish + "pattern 1");
        assertTrue(published.contains("Complete any one group"), published);
        String id = published.split("#")[1].split(" ")[0];
        var preview = run(runner, "join " + code);
        assertTrue(preview.contains("Complete any one group"));
        assertFalse(preview.contains("Secret"));
        assertNotNull(runner.nextComponentMessage());
        assertTrue(run(runner, "join " + code + " confirm").contains("Joined"));
        assertTrue(run(host, "launch " + code).contains("RUNNING"));
        var from = new Location(runner.getWorld(), -2, 64.5, 0.5);
        var to = new Location(runner.getWorld(), 2, 64.5, 0.5);
        runner.setLocation(from);
        assertTrue(run(runner, "start " + code).contains("RUNNING"));
        assertNotNull(runner.nextComponentMessage());
        assertNotNull(runner.nextComponentMessage());
        server.getPluginManager().callEvent(new PlayerMoveEvent(runner, from, to));
        assertTrue(awaitMessage(runner, "hit").contains("Reached Secret"));
        String message = awaitMessage(runner, "finish");
        assertTrue(message.contains("Completed groups 1"), message);
        assertTrue(run(host, "end " + code).contains("COMPLETED"));
        String result = "result " + code + " " + id;
        assertTrue(run(host, result).startsWith("No finish"));
        assertEquals(message, run(runner, result));
        runner.addAttachment(plugin, "myevent.join", false);
        assertTrue(run(runner, result).contains("permission"));
    }

    @Test
    void basicPreviewChecksOwnershipVersionAndPermissionAndLocalizesErrors() throws Exception {
        var host = server.addPlayer("RuleHost");
        var other = server.addPlayer("Guest");
        host.setLocale(Locale.US);
        other.setLocale(Locale.US);
        String created = "Database starting";
        for (int i = 0; i < 100 && created.startsWith("Database starting"); i++) {
            created = run(host, "create Preview");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        run(host, "point tool");
        select(host, 0, Action.LEFT_CLICK_BLOCK);
        run(host, "point sphere " + code + " 1 Hidden");
        String source = "PROGRAM A:DIM V AS SET:ON ENTER Sites:ADD TARGET TO|V:"
                + "IF COUNT(V)>=1 THEN:COMPLETE:END IF:END ON:END";
        String command = "rule " + code + " book " + source;
        assertTrue(run(other, command).contains("No matching"));
        String invalid = command.replace("|V:", "|Other:");
        assertTrue(run(host, invalid).contains("page 2, line 1, column 1, statement 4"));
        host.setLocale(Locale.SIMPLIFIED_CHINESE);
        assertTrue(run(host, invalid).contains("第 2 页第 1 行第 1 列"));
        host.setLocale(Locale.US);
        assertTrue(run(host, command).contains("Reach at least 1"));
        String first = awaitMessage(host, "confirm").split("/myevent ")[1];
        assertTrue(run(other, first).contains("expired"));
        assertTrue(run(host, "rename " + code + " Revised").contains("v3"));
        assertTrue(run(host, first).contains("expired"));
        assertTrue(run(host, command).contains("Draft v3"));
        String second = awaitMessage(host, "confirm").split("/myevent ")[1];
        var permission = host.addAttachment(plugin, "myevent.manage", false);
        assertTrue(run(host, second).contains("permission"));
        permission.setPermission("myevent.manage", true);
        assertTrue(run(host, second).contains("PUBLISHED"));
        assertTrue(run(host, second).contains("expired"));
    }

    @Test
    void prizePermissionsAreIndependentAndReviewIsConsoleOnly() throws Exception {
        var player = server.addPlayer("Runner");
        player.setLocale(Locale.US);
        String list = "Database starting";
        for (int i = 0; i < 100 && list.startsWith("Database starting"); i++) {
            list = run(player, "list");
            Thread.sleep(10);
        }
        player.addAttachment(plugin, "myevent.join", false);
        assertTrue(run(player, "rank ABCDEF 1").contains("permission"));
        assertTrue(run(player, "claim").contains("No pending"));
        player.addAttachment(plugin, "myevent.claim", false);
        assertTrue(run(player, "claim").contains("permission"));
        assertTrue(run(player, "deposit ABCDEF diamond 1").contains("matching plain items"));
        for (String invalid : List.of("finish air:1", "finish diamond:0", "places diamond:1,",
                "capacity 1 places diamond:2,diamond:1", "finish diamond:1 finish diamond:2")) {
            assertTrue(run(player, "publish ABCDEF set 1 " + invalid).startsWith("/myevent publish"), invalid);
        }
        player.addAttachment(plugin, "myevent.manage", false);
        assertTrue(run(player, "stock ABCDEF").contains("permission"));
        player.setOp(true);
        assertTrue(run(player, "review 1 done confirmed").contains("permission"));
    }

    @Test
    void editorOwnsClicksAndDoesNotSaveAfterPermissionLoss() throws Exception {
        var owner = server.addPlayer("Owner");
        owner.setLocale(Locale.US);
        String created = "Database starting";
        for (int attempt = 0; attempt < 100 && created.startsWith("Database starting"); attempt++) {
            created = run(owner, "create Menu");
            Thread.sleep(10);
        }
        String code = created.substring(1, 7);
        run(owner, "point tool");
        select(owner, 0, Action.LEFT_CLICK_BLOCK);
        run(owner, "point sphere " + code + " 1 Gate");
        var other = server.addPlayer("Other");
        other.setLocale(Locale.US);
        assertTrue(run(other, "edit " + code).contains("No matching"));
        assertTrue(run(owner, "book " + code).contains("unsigned"));
        assertTrue(owner.performCommand("myevent edit " + code));
        waitForIcon(owner, 19, Material.TARGET);
        assertEquals(Material.IRON_INGOT, owner.getOpenInventory().getTopInventory().getItem(1).getType());
        clickMenu(owner, 19, org.bukkit.event.inventory.ClickType.SHIFT_LEFT);
        clickMenu(owner, 19, org.bukkit.event.inventory.ClickType.LEFT);
        server.getScheduler().performOneTick();
        clickMenu(owner, 36, org.bukkit.event.inventory.ClickType.LEFT);
        waitForIcon(owner, 53, Material.LIME_CONCRETE);
        owner.addAttachment(plugin, "myevent.edit", false);
        clickMenu(owner, 53, org.bukkit.event.inventory.ClickType.LEFT);
        assertTrue(awaitMessage(owner, "denied").contains("permission"));
        assertTrue(run(owner, "info " + code).contains("v2"));
        assertFalse(owner.getInventory().contains(Material.TARGET));
    }

    private void waitForIcon(PlayerMock player, int slot, Material icon) throws Exception {
        for (int i = 0; i < 200; i++) {
            server.getScheduler().performOneTick();
            var top = player.getOpenInventory().getTopInventory();
            if (top != null && top.getSize() > slot && top.getItem(slot) != null && top.getItem(slot).getType() == icon) return;
            Thread.sleep(10);
        }
        fail("Missing editor icon " + icon);
    }

    private void clickMenu(PlayerMock player, int slot, org.bukkit.event.inventory.ClickType type) {
        var click = new org.bukkit.event.inventory.InventoryClickEvent(player.getOpenInventory(),
                org.bukkit.event.inventory.InventoryType.SlotType.CONTAINER, slot, type,
                org.bukkit.event.inventory.InventoryAction.PICKUP_ALL);
        server.getPluginManager().callEvent(click);
        assertTrue(click.isCancelled());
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
        return awaitMessage(player, args);
    }

    private String awaitMessage(PlayerMock player, String args) throws Exception {
        for (int attempt = 0; attempt < 300; attempt++) {
            server.getScheduler().performOneTick();
            var message = player.nextComponentMessage();
            if (message != null) return PlainTextComponentSerializer.plainText().serialize(message);
            Thread.sleep(10);
        }
        throw new AssertionError("No reply for " + args);
    }
}

package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.*;
import dev.myevent.domain.basic.Diagnostic;
import dev.myevent.domain.basic.Source;
import dev.myevent.domain.collection.Layout;
import dev.myevent.i18n.Messages;
import dev.myevent.listener.SelectionTool;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.RunRepository;
import dev.myevent.repository.RunRepository.Listing;
import dev.myevent.repository.RunRepository.Review;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.meta.WritableBookMeta;

import java.util.*;
import java.util.function.Consumer;
import java.util.logging.Level;

import static org.bukkit.Material.*;

public final class Editor implements Listener {
    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;
    private final RunCommand runs;
    private final PrizeCommand prizes;
    private final SelectionTool tool;
    private final int limit;
    private final Map<UUID, Object> pending = new HashMap<>();

    public Editor(MyEventPlugin plugin, DraftWorker worker, Messages messages, RunCommand runs,
                  PrizeCommand prizes, SelectionTool tool, int limit) {
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
        this.runs = runs;
        this.prizes = prizes;
        this.tool = tool;
        this.limit = limit;
    }

    public void close() {
        pending.clear();
        for (var player : plugin.getServer().getOnlinePlayers()) {
            var top = player.getOpenInventory().getTopInventory();
            if (top != null && top.getHolder() instanceof Menu) player.closeInventory();
        }
    }

    @EventHandler
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Menu menu)) return;
        event.setCancelled(true);
        if (event.getWhoClicked() != menu.player || event.getClick() != ClickType.LEFT
                && event.getClick() != ClickType.RIGHT) return;
        Runnable action = menu.consume(event.getRawSlot(), event.isLeftClick() ? 1 : -1);
        if (action == null) return;
        plugin.onServer(() -> {
            var p = menu.player;
            if (!p.isOnline() || p.getOpenInventory().getTopInventory().getHolder() != menu) return;
            p.closeInventory();
            try {
                action.run();
            } catch (IllegalArgumentException invalid) {
                messages.send(p, "uiInvalid");
            }
        });
    }

    @EventHandler
    public void drag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Menu) event.setCancelled(true);
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) { pending.remove(event.getPlayer().getUniqueId()); }

    private boolean allowed(Player player, String permission) {
        if (player.hasPermission("myevent." + permission)) return true;
        messages.send(player, "denied");
        return false;
    }

    private <T> void query(Player p, String permission, DraftWorker.RunQuery<T> job, Consumer<T> success) {
        if (!allowed(p, permission)) return;
        UUID id = p.getUniqueId();
        Object token = new Object();
        pending.put(id, token);
        worker.submitRun(job).whenComplete((value, error) -> plugin.onServer(() -> {
            if (!pending.remove(id, token) || !p.isOnline() || !allowed(p, permission)) return;
            if (error == null) {
                try { success.accept(value); }
                catch (IllegalArgumentException invalid) { messages.send(p, "uiInvalid"); }
            } else if (error instanceof Diagnostic.Failure failure) messages.diagnostic(p, failure.diagnostic());
            else if (error instanceof RunRepository.Rejected || error instanceof DraftRepository.PointError)
                messages.send(p, error.getMessage());
            else if (error instanceof DraftRepository.MissingDraft) messages.send(p, "missing");
            else if (error instanceof DraftWorker.Busy) messages.send(p, "busy");
            else if (error instanceof IllegalArgumentException) messages.send(p, "uiInvalid");
            else {
                plugin.getLogger().log(Level.SEVERE, "Editor operation failed", error);
                messages.send(p, "error");
            }
        }));
    }

    private List<String> book(Player player) {
        var held = player.getInventory().getItemInMainHand();
        if (held.getType() != WRITABLE_BOOK || !(held.getItemMeta() instanceof WritableBookMeta meta)
                || !meta.hasPages()) {
            messages.send(player, "uiNeedBook");
            return null;
        }
        return List.copyOf(meta.getPages());
    }

    void command(Player p, String action, String[] args) {
        UUID owner = p.getUniqueId();
        try {
            if (action.equals("browse") && args.length == 1) {
                browse(p, null, 0);
                return;
            }
            if (args.length < 2) throw new IllegalArgumentException();
            var code = EventCode.parse(args[1]);
            if (action.equals("edit")) {
                Run.Rules options = args.length > 2 ? PublishOptions.parse(args) : null;
                load(p, code, form -> {
                    if (options != null) form.load(options, EditorConfig.generate(options.goal()));
                    form.draw();
                });
            } else if (action.equals("book") && args.length == 2) {
                var pages = book(p);
                if (pages != null) load(p, code, form -> form.preview(Source.book(pages)));
            } else if (action.equals("source") && args.length <= 4) {
                if (args.length == 4 && args[2].equalsIgnoreCase("run")) {
                    long id = Long.parseLong(args[3]);
                    query(p, "edit", repo -> repo.runSource(owner, code, id), s -> print(p, s));
                } else if (args.length == 3) {
                    int version = Integer.parseInt(args[2]);
                    query(p, "edit", repo -> repo.history(owner, code, version), c -> print(p, c.source()));
                } else if (args.length == 2) load(p, code, form -> print(p, form.source));
                else throw new IllegalArgumentException();
            } else throw new IllegalArgumentException();
        } catch (IllegalArgumentException invalid) {
            messages.send(p, "uiUsage");
        }
    }

    private void print(Player p, Source source) {
        if (!allowed(p, "edit")) return;
        messages.send(p, "uiSourceInfo", Map.of("mode", source.mode().name(), "version", "" + source.languageVersion()));
        for (int i = 0; i < source.pages().size(); i++) {
            p.sendMessage(Component.text("[" + (i + 1) + "] " + source.pages().get(i)));
        }
    }

    void open(Player p, EventCode code) { load(p, code, Form::draw); }

    private void load(Player p, EventCode code, Consumer<Form> ready) {
        var id = p.getUniqueId();
        query(p, "edit", repo -> repo.sheet(id, code), sheet -> ready.accept(new Form(p, sheet)));
    }

    private final class Form {
        final Player p;
        final UUID owner;
        final Draft draft;
        final EventCode code;
        final List<Checkpoint> points;
        final EditorConfig saved;
        String name, description = "";
        int rewardSlot;
        Run.Shape shape = Run.Shape.ALL;
        Run.Mode mode = Run.Mode.ALL;
        int size, capacity = 100;
        boolean grid, strict, invite, late = true;
        long duration, personal;
        Source source = EditorConfig.generate(Goal.NONE);
        Goal goal = Goal.NONE;
        Prizes rewards = Prizes.NONE;
        double radius = 1;

        Form(Player player, RunRepository.Sheet sheet) {
            p = player;
            owner = p.getUniqueId();
            rewardSlot = p.getInventory().getHeldItemSlot();
            draft = sheet.snapshot().draft();
            code = draft.code();
            points = sheet.snapshot().points();
            name = draft.name();
            saved = sheet.config();
            if (saved != null) {
                description = saved.description();
                load(saved.rules(), saved.source());
            }
        }

        void load(Run.Rules rules, Source input) {
            mode = rules.mode();
            shape = rules.shape();
            size = mode == Run.Mode.ALL ? 0 : rules.layout().size();
            grid = Layout.GRID.equals(rules.layout());
            strict = rules.strict();
            invite = rules.inviteOnly();
            late = rules.late();
            capacity = rules.capacity();
            duration = rules.duration();
            personal = rules.personal();
            rewards = rules.prizes();
            goal = rules.goal();
            source = input;
        }

        int available() { return (int) points.stream().filter(shape::accepts).count(); }
        int count() { return size == 0 ? available() : size; }
        String title() { return code.value() + " v" + draft.version(); }

        void set(Goal next) {
            goal = next;
            source = EditorConfig.generate(next);
            draw();
        }

        void draw() {
            if (!allowed(p, "edit")) return;
            var m = new Menu(p, messages, "uiEditor", title());
            m.button(0, NAME_TAG, "uiName", name + "\n" + description, () -> {
                var pages = book(p);
                if (pages != null) {
                    name = Draft.validateName(pages.getFirst().strip());
                    description = String.join(" ", pages.subList(1, pages.size())).replaceAll("\\s+", " ").strip();
                }
                draw();
            });
            m.button(1, SelectionTool.TOOL, "uiSelect", "" + points.size(), () -> {
                if (allowed(p, "edit")) tool.toggle(p);
            });
            m.control(2, SPYGLASS, "uiRadius", "" + radius, d -> {
                radius = Math.clamp(radius + d * .5, .5, 128);
                draw();
            });
            m.button(3, SLIME_BALL, "uiSphere", "" + radius, () -> add(radius));
            m.button(4, BRICKS, "uiBox", "", () -> add(null));
            m.button(5, MAP, "uiPoints", "" + points.size(), () -> locations(0));
            m.button(8, CLOCK, "uiRuns", "", () -> browse(p, code, 0));
            m.control(9, HOPPER, "uiShape", shape + " · " + available(), d -> {
                var shapes = Arrays.stream(Run.Shape.values()).filter(s -> points.stream().anyMatch(s::accepts)).toList();
                if (!shapes.isEmpty()) shape = shapes.get(Math.floorMod(shapes.indexOf(shape) + d, shapes.size()));
                if (size > available()) { size = 0; grid = false; mode = Run.Mode.ALL; }
                draw();
            });
            m.control(10, PAPER, "uiList", size == 0 ? "ALL" : "" + size, d -> {
                size = Math.floorMod((grid ? 0 : size) + d, available() + 1);
                grid = false;
                mode = size == 0 ? Run.Mode.ALL : Run.Mode.STANDARD;
                draw();
            });
            if (available() >= 25) m.button(11, CRAFTING_TABLE, "uiGrid", grid ? "✓" : "", () -> {
                grid = true; size = 25; mode = Run.Mode.STANDARD; draw();
            });
            if (size > 0) m.control(12, ENDER_PEARL, "uiMode", mode.name(), d -> {
                mode = Run.Mode.values()[1 + Math.floorMod(mode.ordinal() - 1 + d, 3)];
                draw();
            });
            toggle(m, 13, FEATHER, "uiStrict", strict, () -> strict = !strict);
            toggle(m, 14, IRON_DOOR, "uiInvite", invite, () -> invite = !invite);
            toggle(m, 15, OAK_DOOR, "uiLate", late, () -> late = !late);
            m.control(16, PLAYER_HEAD, "uiCapacity", "" + capacity, d -> {
                capacity = (int) Math.clamp((long) capacity + d, 1, Integer.MAX_VALUE); draw();
            });
            m.button(18, BARRIER, "uiNone", "", () -> set(Goal.NONE));
            if (count() > 0) m.control(19, TARGET, "uiCount", runs.describeGoal(p, goal), d -> {
                int n = goal instanceof Goal.Count current ? current.minimum() : 0;
                set(new Goal.Count(1 + Math.floorMod(n - 1 + d, count())));
            });
            if (grid) {
                lines(m, 20, "uiRows", "rows");
                lines(m, 21, "uiColumns", "columns");
                lines(m, 22, "uiMain", "main");
                lines(m, 23, "uiAnti", "anti");
            }
            m.control(24, CLOCK, "uiDuration", duration == 0 ? "∞" : duration / 1000 + "s", d -> {
                duration = Math.max(0, duration + d * 60000L); draw();
            });
            m.control(25, COMPASS, "uiPersonal", personal == 0 ? "∞" : personal / 1000 + "s", d -> {
                personal = Math.max(0, personal + d * 60000L); draw();
            });
            m.button(27, WRITABLE_BOOK, "uiBook", source.mode().name(), () -> {
                var pages = book(p);
                if (pages == null) draw();
                else preview(Source.book(pages));
            });
            m.button(28, BOOK, "uiSource", source.mode().name(), () -> print(p, source));
            m.button(29, GOLD_INGOT, "uiRewards", prizes.describe(p, rewards), this::rewardMenu);
            m.button(36, COMPARATOR, "uiPreview", runs.describeGoal(p, goal), () -> preview(source));
            m.button(44, CHEST, "uiBrowse", "", () -> browse(p, null, 0));
            m.button(49, OAK_SIGN, "uiHelp", m.text("uiTips"), this::draw);
            if (saved != null) m.button(53, BEACON, "uiPublish", saved.name() + "\n" +
                    runs.describeGoal(p, saved.rules().goal()), this::publish);
            m.open();
        }

        void toggle(Menu m, int slot, Material icon, String label, boolean value, Runnable action) {
            m.button(slot, icon, label, value ? "✓" : "×", () -> { action.run(); draw(); });
        }

        void lines(Menu m, int slot, String label, String expression) {
            var subset = PositionGroups.expand(Layout.GRID, expression).groups();
            var groups = goal instanceof Goal.Pattern pattern ? new ArrayList<>(pattern.groups())
                    : new ArrayList<Set<Integer>>();
            boolean selected = groups.containsAll(subset);
            m.button(slot, LIME_DYE, label, selected ? "✓" : "×", () -> {
                if (selected) groups.removeAll(subset);
                else for (var group : subset) if (!groups.contains(group)) groups.add(group);
                set(groups.isEmpty() ? Goal.NONE : new Goal.Pattern(groups));
            });
        }

        void add(Double sphere) {
            if (!allowed(p, "edit")) return;
            var region = tool.selected(p, sphere);
            if (region == null) { messages.send(p, "needSelection"); return; }
            var names = points.stream().map(Checkpoint::name).toList();
            int i = 1;
            while (names.contains("P" + i)) i++;
            var point = new Checkpoint("P" + i, region);
            query(p, "edit", r -> r.point(owner, code, draft.version(), point, null, limit), result -> open(p, code));
        }

        void locations(int page) {
            var m = new Menu(p, messages, "uiPoints", title());
            for (int i = 36 * page; i < Math.min(points.size(), 36 * (page + 1)); i++) {
                var point = points.get(i);
                var region = point.region();
                m.control(i % 36, MAP, "uiRemove", point.name() + "\n" + region.a() + "\n" + region.b()
                        + "\nR " + region.radius(), d -> {
                    if (d > 0) locations(page);
                    else confirm(p, "uiRemove", point.name(), () -> query(p, "edit",
                            r -> r.point(owner, code, draft.version(), null, point.name(), limit), result -> open(p, code)));
                });
            }
            pages(m, page, points.size() > 36 * (page + 1), this::locations);
            m.button(49, ARROW, "uiBack", "", this::draw);
            m.open();
        }

        void rewardMenu() {
            var m = new Menu(p, messages, "uiRewards", title());
            m.control(0, DIAMOND, "uiFinish", prizes.describe(p, rewards), d -> {
                var items = new ArrayList<>(rewards.items());
                if (!items.isEmpty() && items.getFirst().tier() == 0) items.removeFirst();
                if (d > 0) items.addFirst(held(0));
                rewards = new Prizes(items);
                rewardMenu();
            });
            m.control(1, GOLD_INGOT, "uiPlaces", prizes.describe(p, rewards), d -> {
                var items = new ArrayList<>(rewards.items());
                int last = items.isEmpty() ? 0 : items.getLast().tier();
                if (d > 0 && last < Math.min(32, capacity)) items.add(held(last + 1));
                if (d < 0 && last > 0) items.removeLast();
                rewards = new Prizes(items);
                rewardMenu();
            });
            for (int i = 0; i < 9; i++) {
                int slot = i;
                var item = p.getInventory().getItem(slot);
                if (item == null || item.getType().isAir()) continue;
                m.button(18 + slot, item.getType(), "uiChoose", (slot == rewardSlot ? "✓ " : "")
                        + item.getType().name() + " × " + item.getAmount(), () -> {
                    rewardSlot = slot;
                    rewardMenu();
                });
            }
            m.button(3, CHEST, "uiStock", "", () -> {
                if (allowed(p, "manage")) prizes.execute(p, "stock", new String[]{"stock", code.value()});
            });
            m.button(49, ARROW, "uiBack", "", this::draw);
            m.open();
        }

        Prizes.Item held(int tier) {
            var stack = p.getInventory().getItem(rewardSlot);
            if (stack == null || stack.getType().isAir() || !stack.isSimilar(org.bukkit.inventory.ItemStack.of(stack.getType()))) {
                throw new IllegalArgumentException();
            }
            return new Prizes.Item(tier, stack.getType().name(), stack.getAmount());
        }

        void preview(Source proposed) {
            Layout layout = grid ? Layout.GRID : size == 0 ? null : Layout.list(size);
            var rules = new Run.Rules(layout, mode, shape, strict, invite, late, capacity, duration, personal,
                    RulePlan.v1(Goal.NONE), rewards);
            String title = name, text = description;
            query(p, "edit", r -> r.review(owner, code, draft.version(), title, text, rules, proposed),
                    review -> compare(review, false));
        }

        String details(EditorConfig config) {
            if (config == null) return messages.forSender(p).getProperty("uiBlank");
            var r = config.rules();
            return config.name() + "\n" + config.description() + "\n" + config.source().mode() + " v"
                    + config.source().languageVersion() + " · " + r.shape() + " · " + r.mode() + " · "
                    + r.layout().rows() + "×" + r.layout().columns() + "\n" + runs.describeGoal(p, r.goal())
                    + "\n" + Messages.render(messages.forSender(p), "uiSettings", Map.of(
                    "capacity", "" + r.capacity(), "time", "" + r.duration()/1000, "personal", "" + r.personal()/1000,
                    "strict", r.strict() ? "✓" : "×", "invite", r.inviteOnly() ? "✓" : "×", "late", r.late() ? "✓" : "×"))
                    + "\n" + prizes.describe(p, r.prizes());
        }

        void compare(Review review, boolean publishing) {
            var m = new Menu(p, messages, "uiPreview", title());
            m.button(11, BOOK, "uiBefore", details(review.before()), () -> {
                if (review.before() != null) print(p, review.before().source());
            });
            m.button(15, WRITABLE_BOOK, "uiAfter", details(review.after()), () -> print(p, review.after().source()));
            m.button(22, TARGET, "uiSim", "", () -> simulate(review, publishing, new HashSet<>(), 0));
            m.button(45, ARROW, "uiBack", "", this::draw);
            long deadline = System.nanoTime() + 60_000_000_000L;
            m.button(53, LIME_CONCRETE, publishing ? "uiPublishConfirm" : "uiSave", details(review.after()), () -> {
                if (System.nanoTime() - deadline >= 0) { messages.send(p, "basicStale"); return; }
                if (publishing) {
                    if (!allowed(p, "edit")) return;
                    String host = p.getName();
                    query(p, "manage", r -> r.publishSaved(owner, host, code, draft.version()), run -> runs.describe(p, run));
                } else {
                    query(p, "edit", r -> r.save(owner, code, review), updated -> {
                        messages.send(p, "uiSaved", Map.of("version", "" + updated.version(), "code", code.value()));
                        open(p, code);
                    });
                }
            });
            m.open();
        }

        void publish() {
            if (!allowed(p, "manage")) return;
            query(p, "edit", r -> r.review(owner, code, draft.version(), saved.name(), saved.description(),
                    saved.rules(), saved.source()), review -> {
                if (!review.after().rules().plan().equals(saved.rules().plan())) messages.send(p, "basicCorrupt");
                else compare(review, true);
            });
        }

        void simulate(Review review, boolean publishing, Set<Integer> chosen, int page) {
            var config = review.after();
            var layout = config.rules().layout();
            var match = config.simulate(chosen);
            var m = new Menu(p, messages, "uiSim", chosen.size() + "/" + layout.size());
            for (int i = page * 36; i < Math.min(layout.size(), (page + 1) * 36); i++) {
                int slot = i + 1;
                int index = layout.equals(Layout.GRID) ? i / 5 * 9 + i % 5 + 2 : i % 36;
                m.button(index, chosen.contains(slot) ? LIME_STAINED_GLASS_PANE : GRAY_STAINED_GLASS_PANE,
                        "uiHit", "" + slot, () -> {
                            if (config.rules().goal() instanceof Goal.Timer) {
                                if (slot == 2 && !chosen.contains(1)) return;
                                if (slot == 1) chosen.remove(2);
                            }
                            if (!chosen.add(slot)) chosen.remove(slot);
                            simulate(review, publishing, chosen, page);
                        });
            }
            pages(m, page, layout.size() > (page + 1) * 36, n -> simulate(review, publishing, chosen, n));
            m.button(47, match.satisfied() ? EMERALD : COAL, match.satisfied() ? "uiMet" : "uiMiss",
                    match.groups().toString(), () -> simulate(review, publishing, new HashSet<>(), 0));
            m.button(49, ARROW, "uiBack", "", () -> compare(review, publishing));
            m.open();
        }
    }

    private void confirm(Player p, String key, String detail, Runnable action) {
        var m = new Menu(p, messages, "uiConfirm", "");
        m.button(22, RED_CONCRETE, key, detail, action);
        m.open();
    }

    private void pages(Menu menu, int page, boolean more, Consumer<Integer> change) {
        if (page > 0) menu.button(45, ARROW, "uiPrev", "", () -> change.accept(page - 1));
        if (more) menu.button(53, ARROW, "uiNext", "", () -> change.accept(page + 1));
    }

    private void browse(Player p, EventCode own, int page) {
        UUID viewer = p.getUniqueId();
        query(p, own == null ? "join" : "manage", repo -> repo.browse(viewer, own, page), listings -> {
            var m = new Menu(p, messages, own == null ? "uiBrowse" : "uiRuns", "" + (page + 1));
            int index = 0;
            for (var listing : listings.stream().limit(36).toList()) {
                m.button(index++, listing.joined() ? EMERALD : MAP, "uiRun", summary(listing),
                        () -> manage(p, listing, own, page));
            }
            pages(m, page, listings.size() > 36, n -> browse(p, own, n));
            if (own != null) m.button(49, ARROW, "uiBack", "", () -> open(p, own));
            m.open();
        });
    }

    private String summary(Listing row) {
        return row.code().value() + " #" + row.id() + " · " + row.state() + "\n" + row.name()
                + "\n" + row.participants() + " ♟";
    }

    private void manage(Player p, Listing row, EventCode own, int page) {
        var m = new Menu(p, messages, "uiRun", row.code().value() + " #" + row.id());
        var state = row.state();
        boolean active = state != Run.State.CANCELLED && state != Run.State.COMPLETED;
        if (row.owner() && active && p.hasPermission("myevent.manage")) {
            String action = switch (state) {
                case PUBLISHED -> "launch";
                case PAUSED -> "resume";
                default -> "pause";
            };
            m.button(10, CLOCK, "ui" + action, summary(row), () -> run(p, row, action));
            String end = state == Run.State.PUBLISHED ? "cancel" : "end";
            m.button(11, RED_CONCRETE, "ui" + end, summary(row),
                    () -> confirm(p, "ui" + end, summary(row), () -> run(p, row, end)));
            m.button(12, PAPER, "uishare", summary(row), () -> run(p, row, "share"));
            if (state == Run.State.RUNNING && row.late())
                m.button(13, IRON_DOOR, "uiclose", summary(row), () -> run(p, row, "close"));
            if (row.invited()) m.button(14, NAME_TAG, "uiinvite", "", () -> invite(p, row, 0));
            m.button(15, PLAYER_HEAD, "uiRoster", "", () -> roster(p, row, 0));
        }
        if (active) {
            m.button(28, COMPASS, "uistatus", summary(row), () -> progress(p, row, own, page, 0));
            if (!row.joined() && state != Run.State.PAUSED && (state == Run.State.PUBLISHED || row.late()))
                m.button(29, EMERALD, "uijoin", "", () -> run(p, row, "join"));
            if (row.joined() && state == Run.State.RUNNING)
                m.button(30, CLOCK, "uistart", "", () -> run(p, row, "start"));
        }
        if (row.owner() || row.joined()) {
            m.button(31, GOLD_INGOT, "uirank", "", () -> board(p, row, own, page, 1));
            if (row.joined()) m.button(32, BOOK, "uiresult", "", () -> run(p, row, "result", "" + row.id()));
        }
        m.button(49, ARROW, "uiBack", "", () -> browse(p, own, page));
        m.open();
    }

    private void run(Player p, Listing row, String action, String... extra) {
        if (!allowed(p, RunCommand.MANAGE.contains(action) ? "manage" : "join")) return;
        var args = new ArrayList<>(List.of(action, row.code().value()));
        args.addAll(List.of(extra));
        runs.execute(p, action, args.toArray(String[]::new), row);
    }

    private void progress(Player p, Listing row, EventCode own, int page, int index) {
        UUID viewer = p.getUniqueId();
        query(p, "join", repo -> {
            repo.requireCurrent(row.code(), row.id(), row.epoch());
            return repo.players.status(viewer, row.code());
        }, status -> {
            var progress = status.progress();
            if (progress == null) {
                runs.describe(p, status.run());
                messages.send(p, status.joined() ? "waitingStart" : "notJoined");
                return;
            }
            var assignment = progress.assignment();
            int size = assignment.ids().size();
            var m = new Menu(p, messages, "uistatus", progress.completed().size() + "/" + size);
            for (int i = index * 36; i < Math.min(size, (index + 1) * 36); i++) {
                String target = assignment.targetAt(i + 1);
                int slot = assignment.layout().equals(Layout.GRID) ? i / 5 * 9 + i % 5 + 2 : i % 36;
                m.button(slot, progress.completed().contains(target) ? EMERALD : PAPER, "uiTarget",
                        (i + 1) + " · " + target, () -> run(p, row, "status"));
            }
            pages(m, index, size > (index + 1) * 36, next -> progress(p, row, own, page, next));
            m.button(49, ARROW, "uiBack", "", () -> manage(p, row, own, page));
            m.open();
        });
    }

    private void board(Player p, Listing row, EventCode own, int page, int number) {
        UUID viewer = p.getUniqueId();
        query(p, "join", repo -> repo.settlement.board(viewer, row.code(), row.id(), number), board -> {
            var m = new Menu(p, messages, "uirank", "#" + row.id() + " · " + number);
            if (board.held()) messages.send(p, "clockHeld");
            if (board.entries().isEmpty()) messages.send(p, "noScores");
            int slot = 0;
            for (var entry : board.entries()) {
                String text = Messages.render(messages.forSender(p), "score", Map.of("rank", "" + entry.rank(),
                        "name", entry.name(), "elapsed", "" + entry.elapsed(), "sequence", "" + entry.sequence(),
                        "host", entry.host() ? m.text("hostLabel") : ""));
                m.button(slot++, GOLD_INGOT, "uiDone", text, () -> board(p, row, own, page, number));
            }
            pages(m, number - 1, board.entries().size() == 10, next -> board(p, row, own, page, next + 1));
            m.button(49, ARROW, "uiBack", "", () -> manage(p, row, own, page));
            m.open();
        });
    }

    private void invite(Player p, Listing row, int page) {
        if (!allowed(p, "manage")) return;
        var online = plugin.getServer().getOnlinePlayers().stream().filter(other -> other != p)
                .sorted(Comparator.comparing(Player::getName)).skip(36L * page).limit(37).toList();
        var m = new Menu(p, messages, "uiinvite", row.code().value());
        int slot = 0;
        for (var other : online.stream().limit(36).toList()) {
            String id = other.getUniqueId().toString();
            m.button(slot++, PLAYER_HEAD, "uiinvite", other.getName(), () -> run(p, row, "invite", id));
        }
        pages(m, page, online.size() > 36, n -> invite(p, row, n));
        m.button(49, ARROW, "uiBack", "", () -> browse(p, row.code(), 0));
        m.open();
    }

    private void roster(Player p, Listing row, int page) {
        UUID owner = p.getUniqueId();
        query(p, "manage", r -> r.guests(owner, row, page), guests -> {
            var m = new Menu(p, messages, "uiRoster", row.code().value());
            int slot = 0;
            for (var guest : guests.stream().limit(36).toList()) {
                var player = plugin.getServer().getPlayer(guest.id());
                String label = guest.finished() ? "uiDone" : guest.joined() ? "uiMember" : "uiInvited";
                m.button(slot++, guest.finished() ? EMERALD : PAPER, label,
                        (player == null ? guest.id().toString() : player.getName()) + " · " + guest.hits(),
                        () -> roster(p, row, page));
            }
            pages(m, page, guests.size() > 36, n -> roster(p, row, n));
            m.button(49, ARROW, "uiBack", "", () -> browse(p, row.code(), 0));
            m.open();
        });
    }
}

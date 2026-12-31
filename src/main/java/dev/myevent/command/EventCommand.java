package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.Draft;
import dev.myevent.domain.EventCode;
import dev.myevent.i18n.Messages;
import dev.myevent.repository.DraftRepository.MissingDraft;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;
import java.util.logging.Level;

import static dev.myevent.i18n.Messages.render;

public final class EventCommand implements TabExecutor, Listener {
    private final Map<UUID, EventCode> selected = new HashMap<>();
    private final Map<UUID, EventCode> pending = new HashMap<>();
    private static final List<String> ACTIONS = List.of("select", "unselect", "edit", "book", "source", "browse", "help", "create", "list", "info", "copy", "rename", "delete", "point");
    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;
    private final PointCommand points;
    private final RunCommand runs;
    private final PrizeCommand prizes;
    private final Editor editor;

    public EventCommand(MyEventPlugin plugin, DraftWorker worker, Messages messages, PointCommand points, RunCommand runs, PrizeCommand prizes, Editor editor) {
        this.editor = editor;
        this.prizes = prizes;
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
        this.points = points;
        this.runs = runs;
    }

    private static String permission(String action) {
        if (RunCommand.MANAGE.contains(action)) return "myevent.manage";
        if (action.equals("claim")) return "myevent.claim";
        if (RunCommand.PLAY.contains(action)) return "myevent.join";
        return switch (action) {
            case "create", "copy" -> "myevent.create";
            case "browse" -> "myevent.join";
            case "edit", "book", "source", "rename", "delete", "point" -> "myevent.edit";
            default -> "myevent.view";
        };
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String action = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        Properties lang = messages.forSender(sender);
        if (action.equals("review")) {
            if (sender instanceof ConsoleCommandSender) prizes.review(sender, args);
            else send(sender, lang, "denied");
        } else if (!sender.hasPermission(permission(action))) {
            send(sender, lang, "denied");
        } else if (action.equals("help") || (!ACTIONS.contains(action)
                && !RunCommand.MANAGE.contains(action) && !RunCommand.PLAY.contains(action))) {
            send(sender, lang, "help");
        } else if (!(sender instanceof Player player)) {
            send(sender, lang, "player");
        } else if (action.equals("select") || action.equals("unselect")) {
            select(player, action, args, lang);
        } else {
            dispatch(player, action, EventArguments.expand(action, args, selected.get(player.getUniqueId())), lang);
        }
        return true;
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        pending.remove(id);
        selected.remove(id);
    }

    private void select(Player player, String action, String[] args, Properties lang) {
        UUID id = player.getUniqueId();
        if (action.equals("unselect") && args.length == 1) {
            pending.remove(id);
            selected.remove(id);
            send(player, lang, "eventCleared");
        } else if (action.equals("select") && args.length == 1) {
            EventCode current = selected.get(id);
            if (current == null) send(player, lang, "eventNone");
            else send(player, lang, "eventSelected", Map.of("code", current.value()));
        } else if (action.equals("select") && args.length == 2) {
            // Never silently use the previous target during or after a failed switch.
            pending.remove(id);
            selected.remove(id);
            EventCode code;
            try {
                code = EventCode.parse(args[1]);
            } catch (IllegalArgumentException invalid) {
                send(player, lang, "invalidCode");
                return;
            }
            pending.put(id, code);
            worker.submitRun(repo -> repo.canSelect(id, code)).whenComplete((visible, error) -> plugin.onServer(() -> {
                // Identity distinguishes repeated requests even for the same code.
                if (pending.get(id) != code) return;
                pending.remove(id);
                if (!player.isOnline()) return;
                if (error != null) {
                    if (!(error instanceof DraftWorker.Busy)) plugin.getLogger().log(Level.SEVERE, "Selection failed", error);
                    send(player, lang, error instanceof DraftWorker.Busy ? "busy" : "error");
                } else if (!visible) {
                    send(player, lang, "eventUnavailable");
                } else {
                    selected.put(id, code);
                    send(player, lang, "eventSelected", Map.of("code", code.value()));
                }
            }));
        } else {
            send(player, lang, "eventUsage");
        }
    }

    private void dispatch(Player player, String action, String[] args, Properties lang) {
        if (List.of("edit", "book", "source", "browse").contains(action)) {
            editor.command(player, action, args);
        } else if (action.equals("point")) {
            points.execute(player, args);
        } else if (!ACTIONS.contains(action)) {
            runs.execute(player, action, args);
        } else {
            execute(player, action, args, lang);
        }
    }

    private void execute(Player player, String action, String[] args, Properties lang) {
        UUID owner = player.getUniqueId();
        if (!validSyntax(action, args)) {
            send(player, lang, "help");
            return;
        }
        EventCode code;
        try {
            code = switch (action) {
                case "create", "list" -> null;
                default -> EventCode.parse(args[1]);
            };
        } catch (IllegalArgumentException invalid) {
            send(player, lang, "invalidCode");
            return;
        }
        DraftWorker.Query<List<Draft>> query;
        try {
            query = switch (action) {
                case "list" -> repo -> repo.list(owner);
                case "create" -> {
                    String name = args.length == 1 ? render(lang, "untitled", Map.of()) : name(args, 1);
                    yield repo -> created(repo.create(owner, name));
                }
                case "info" -> repo -> List.of(repo.find(owner, code).orElseThrow(MissingDraft::new));
                case "copy" -> repo -> created(repo.copy(owner, code));
                case "rename" -> {
                    String name = name(args, 2);
                    yield repo -> List.of(repo.rename(owner, code, name));
                }
                case "delete" -> repo -> {
                    repo.delete(owner, code);
                    return List.of();
                };
                default -> throw new IllegalStateException(action);
            };
        } catch (IllegalArgumentException invalid) {
            send(player, lang, "invalidName");
            return;
        }

        worker.submit(query).whenComplete((drafts, error) -> plugin.onServer(() -> {
            if (error != null && !(error instanceof MissingDraft || error instanceof DraftWorker.Busy)) {
                plugin.getLogger().log(Level.SEVERE, "Draft operation failed: " + action, error);
            }
            if (!player.isOnline()) return;
            if (error != null) {
                send(player, lang, error instanceof MissingDraft ? "missing"
                        : error instanceof DraftWorker.Busy ? "busy" : "error");
            } else if (action.equals("delete")) {
                selected.remove(owner, code);
                pending.remove(owner, code);
                send(player, lang, "deleted", Map.of("code", code.value()));
            } else if (drafts.isEmpty()) {
                send(player, lang, action.equals("list") ? "empty" : "limit");
            } else {
                for (Draft draft : drafts) {
                    send(player, lang, "draft", Map.of("code", draft.code().value(),
                            "name", draft.name(), "version", String.valueOf(draft.version())));
                }
                if (action.equals("create") && args.length == 1 && player.hasPermission("myevent.edit")) {
                    editor.open(player, drafts.getFirst().code());
                }
            }
        }));
    }

    private static List<Draft> created(Optional<Draft> draft) {
        return draft.stream().toList();
    }

    private static boolean validSyntax(String action, String[] args) {
        return switch (action) {
            case "create" -> true;
            case "list" -> args.length == 1;
            case "info", "copy" -> args.length == 2;
            case "rename" -> args.length >= 3;
            case "delete" -> args.length == 3 && args[2].equalsIgnoreCase("confirm");
            default -> false;
        };
    }

    private static String name(String[] args, int start) {
        return Draft.validateName(String.join(" ", Arrays.copyOfRange(args, start, args.length)));
    }

    private static void send(CommandSender sender, Properties lang, String key) {
        send(sender, lang, key, Map.of());
    }

    private static void send(CommandSender sender, Properties lang, String key, Map<String, String> args) {
        sender.sendMessage(Component.text(render(lang, key, args)));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 2 && args[0].equalsIgnoreCase("point") && sender.hasPermission("myevent.edit")) {
            return PointCommand.ACTIONS.stream().filter(it -> it.startsWith(args[1].toLowerCase(Locale.ROOT))).toList();
        }
        if (args.length != 1) return List.of();
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return java.util.stream.Stream.of(ACTIONS, RunCommand.MANAGE, RunCommand.PLAY)
                .flatMap(List::stream).filter(action -> action.startsWith(prefix))
                .filter(action -> sender.hasPermission(permission(action))).toList();
    }
}

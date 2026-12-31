package dev.myevent.command;

import dev.myevent.MyEventPlugin;
import dev.myevent.database.DraftWorker;
import dev.myevent.domain.EventCode;
import dev.myevent.domain.Prizes;
import dev.myevent.i18n.Messages;
import dev.myevent.repository.DraftRepository;
import dev.myevent.repository.PrizeLedger.Grant;
import dev.myevent.repository.PrizeLedger.Operation;
import dev.myevent.repository.PrizeLedger.Result;
import dev.myevent.repository.RunRepository;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

public final class PrizeCommand {
    static final Set<String> ACTIONS = Set.of("deposit", "stock", "withdraw", "rank", "claim");
    private final MyEventPlugin plugin;
    private final DraftWorker worker;
    private final Messages messages;

    public PrizeCommand(MyEventPlugin plugin, DraftWorker worker, Messages messages) {
        this.plugin = plugin;
        this.worker = worker;
        this.messages = messages;
    }

    String describe(Player player, Prizes prizes) {
        var lang = messages.forSender(player);
        if (prizes.items().isEmpty()) return lang.getProperty("noPrizes");
        var text = new StringBuilder(lang.getProperty("prizePolicy"));
        for (var item : prizes.items()) {
            text.append(" · ").append(item.tier() == 0 ? lang.getProperty("finishPrize") : "#" + item.tier())
                    .append(" ").append(item.material()).append(" × ").append(item.amount());
        }
        return text.toString();
    }

    void execute(Player player, String action, String[] args) {
        UUID id = player.getUniqueId();
        try {
            if (action.equals("claim")) {
                if (args.length == 2) {
                    long grant = Long.parseLong(args[1]);
                    submit(player, repo -> repo.prizes.get(id, grant), this::offer);
                } else if (args.length == 1 || (args.length == 3 && args[1].equalsIgnoreCase("after"))) {
                    long after = args.length == 1 ? 0 : Long.parseLong(args[2]);
                    submit(player, repo -> repo.prizes.pending(id, after), list -> {
                        if (list.isEmpty()) messages.send(player, "noClaim");
                        for (var grant : list) show(player, grant);
                        if (list.size() == 10) messages.send(player, "claimNext", Map.of("id", "" + list.getLast().id()));
                    });
                } else throw new IllegalArgumentException();
                return;
            }
            if (args.length < 2) throw new IllegalArgumentException();
            var code = EventCode.parse(args[1]);
            if (action.equals("rank") && (args.length == 3 || args.length == 4)) {
                long run = Long.parseLong(args[2]);
                int page = args.length == 4 ? Integer.parseInt(args[3]) : 1;
                submit(player, repo -> repo.settlement.board(id, code, run, page), board -> {
                    if (!player.isOnline() || !player.hasPermission("myevent.join")) return;
                    messages.send(player, "board", Map.of("run", "" + run, "page", "" + page, "state", board.state()));
                    if (board.held()) messages.send(player, "clockHeld");
                    if (board.entries().isEmpty()) messages.send(player, "noScores");
                    for (var entry : board.entries()) {
                        messages.send(player, "score", Map.of("rank", "" + entry.rank(), "name", entry.name(),
                                "elapsed", "" + entry.elapsed(), "sequence", "" + entry.sequence(),
                                "host", entry.host() ? messages.forSender(player).getProperty("hostLabel") : ""));
                    }
                });
            } else if (action.equals("stock") && args.length == 2) {
                submit(player, repo -> repo.prizes.stock(id, code), items -> {
                    if (items.isEmpty()) messages.send(player, "noStock");
                    for (var item : items) messages.send(player, "freeStock",
                            Map.of("item", item.item(), "amount", "" + item.amount()));
                });
            } else if (args.length == 4 && (action.equals("deposit") || action.equals("withdraw"))) {
                String item = PrizeItems.material(args[2]);
                int amount = Integer.parseInt(args[3]);
                if (amount < 1 || amount > 2304) throw new IllegalArgumentException();
                if (action.equals("deposit")) {
                    if (PrizeItems.available(player, item, true) < amount) {
                        messages.send(player, "needItems");
                        return;
                    }
                    submit(player, repo -> repo.prizes.deposit(id, code, item, amount), this::apply);
                } else {
                    submit(player, repo -> repo.prizes.withdraw(id, code, item, amount), this::offer);
                }
            } else throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            messages.send(player, "prizeUsage");
        }
    }

    // EventCommand only routes the local server console here. Require evidence for a manual resolution.
    void review(CommandSender sender, String[] args) {
        try {
            if (args.length == 1) {
                submit(sender, repo -> repo.prizes.reviews(), reviews -> {
                    if (reviews.isEmpty()) messages.send(sender, "noReviews");
                    for (var row : reviews) {
                        messages.send(sender, "reviewRow", Map.of("op", "" + row.id(), "code", row.code(),
                                "player", row.player(), "item", row.item(), "amount", "" + row.amount(),
                                "grant", "" + row.grant(), "state", row.state(), "evidence", row.evidence()));
                    }
                });
                return;
            }
            long id = Long.parseLong(args[1]);
            if (id <= 0) throw new IllegalArgumentException();
            if (args.length == 3 && args[2].equals("clock-checked")) {
                submit(sender, repo -> {
                    repo.settlement.checkClock(id);
                    return id;
                }, run -> {
                    messages.send(sender, "reviewed");
                    dispatch(run, null);
                });
            } else if (args.length >= 4 && (args[2].equals("done") || args[2].equals("void"))) {
                String reason = String.join(" ", Arrays.copyOfRange(args, 3, args.length));
                submit(sender, repo -> {
                    repo.prizes.review(id, args[2].equals("done"), reason);
                    return id;
                }, ignored -> messages.send(sender, "reviewed"));
            } else throw new IllegalArgumentException();
        } catch (IllegalArgumentException e) {
            messages.send(sender, "reviewUsage");
        }
    }

    public void dispatch(long run, UUID finisher) {
        submit(null, repo -> repo.prizes.issued(run, finisher), grants -> grants.forEach(this::offer));
    }

    private void show(Player player, Grant grant) {
        var lang = messages.forSender(player);
        String kind = switch (grant.tier()) {
            case -2 -> "withdrawal";
            case -1 -> "refund";
            case 0 -> "finishPrize";
            default -> "placePrize";
        };
        messages.send(player, "pendingPrize", Map.of("code", grant.code(), "run", "" + grant.run(),
                "kind", lang.getProperty(kind), "item", grant.item(), "amount", "" + grant.remaining(),
                "id", "" + grant.id(), "blocked", grant.blocked() == 0 ? "" :
                        Messages.render(lang, "blockedOp", Map.of("op", "" + grant.blocked()))));
    }

    private void offer(Grant grant) {
        var player = plugin.getServer().getPlayer(grant.player());
        if (player == null || !player.hasPermission("myevent.claim")) return;
        int amount = (int) Math.min(Math.min(2304, grant.remaining()), PrizeItems.available(player, grant.item(), false));
        if (amount == 0 || grant.blocked() != 0) {
            show(player, grant);
            return;
        }
        submit(player, repo -> repo.prizes.begin(grant.player(), grant.id(), amount), this::apply);
    }

    private void apply(Operation operation) {
        var player = plugin.getServer().getPlayer(operation.player());
        Result outcome;
        try {
            outcome = PrizeItems.apply(player, operation) ? Result.DONE : Result.VOID;
            if (outcome == Result.DONE) player.saveData();
        } catch (RuntimeException error) {
            plugin.getLogger().log(Level.SEVERE, "Check inventory operation " + operation.id(), error);
            outcome = Result.REVIEW;
        }
        Result result = outcome;
        worker.submitRun(repo -> {
            repo.prizes.complete(operation.id(), result, switch (result) {
                case DONE -> "STORAGE_SAVED";
                case VOID -> "NOT_APPLIED";
                case REVIEW -> "STORAGE_EXCEPTION";
            });
            return result;
        }).whenComplete((saved, error) -> plugin.onServer(() -> {
            if (error != null) plugin.getLogger().log(Level.SEVERE, "Check prize operation " + operation.id(), error);
            if (player == null || !player.isOnline()) return;
            String key = error != null || saved == Result.REVIEW ? "unknownOp" : saved == Result.VOID ? "voidOp"
                    : operation.deposit() ? "deposited" : "delivered";
            messages.send(player, key, Map.of("op", "" + operation.id(), "item", operation.item(),
                    "amount", "" + operation.amount(), "id", "" + operation.grant()));
        }));
    }

    private <T> void submit(CommandSender sender, DraftWorker.RunQuery<T> query, Consumer<T> success) {
        worker.submitRun(query).whenComplete((value, error) -> plugin.onServer(() -> {
            if (error == null) {
                success.accept(value);
                return;
            }
            String key;
            if (error instanceof RunRepository.Rejected) key = error.getMessage();
            else if (error instanceof DraftRepository.MissingDraft) key = "missing";
            else if (error instanceof DraftWorker.Busy) key = "busy";
            else {
                plugin.getLogger().log(Level.SEVERE, "Prize operation failed", error);
                key = "error";
            }
            if (sender != null) messages.send(sender, key);
        }));
    }
}

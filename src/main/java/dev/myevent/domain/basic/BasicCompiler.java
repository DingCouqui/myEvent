package dev.myevent.domain.basic;

import dev.myevent.domain.Goal;
import dev.myevent.domain.Run;
import dev.myevent.domain.RulePlan;
import dev.myevent.domain.basic.Lexer.Token;
import dev.myevent.domain.basic.Parser.Program;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

import static dev.myevent.domain.basic.Diagnostic.error;

/** Pure, fail-fast compilation. Source is never needed for evaluation or V4 recovery. */
public final class BasicCompiler {
    private BasicCompiler() {}

    public static RulePlan compile(Source source, RuleContext context) {
        Program program = new Parser(Lexer.scan(source)).parse();
        return bind(program, context).plan();
    }

    private record BoundRule(RuleContext context, Goal goal) {
        RulePlan plan() {
            return RulePlan.forGoal(goal).checked(context.layout());
        }
    }

    private static String site(Token token, RuleContext context) {
        var matches = context.sites().stream().filter(s -> s.equalsIgnoreCase(token.text())).toList();
        if (matches.size() != 1) throw error("basicTimerSite", token.span());
        return matches.getFirst();
    }

    private static BoundRule bind(Program program, RuleContext context) {
        Token declaration = program.declaration();
        if (declaration != null) checkReference(declaration, program.destination());
        int size = context.layout().size();
        Goal goal = switch (program.condition()) {
            case null -> Goal.NONE;
            case Parser.Timer timer -> {
                String from = site(timer.from(), context);
                String to = site(timer.to(), context);
                if (from.equals(to) || context.mode() != Run.Mode.ALL) {
                    throw error("basicTimerSite", timer.to().span());
                }
                yield new Goal.Timer(from, to);
            }
            case Parser.Count count -> {
                checkReference(declaration, count.reference());
                if (count.minimum().value() > size) {
                    throw error("basicThreshold", count.minimum().span(), "size", size);
                }
                yield new Goal.Count(count.minimum().value());
            }
            case Parser.Groups pattern -> {
                var groups = new ArrayList<Set<Integer>>();
                for (var group : pattern.groups()) {
                    checkReference(declaration, group.reference());
                    var slots = new HashSet<Integer>();
                    for (var slot : group.slots()) {
                        if (slot.value() > size) throw error("basicSlot", slot.span(), "size", size);
                        if (!slots.add(slot.value())) throw error("basicRepeatedSlot", slot.span(), "slot", slot.value());
                    }
                    if (groups.contains(slots)) throw error("basicRepeatedGroup", group.span());
                    groups.add(slots);
                }
                yield new Goal.Pattern(groups);
            }
        };
        return new BoundRule(context, goal);
    }

    private static void checkReference(Token declaration, Token reference) {
        if (!declaration.text().equals(reference.text())) {
            throw error("basicReference", reference.span(), "name", reference.text());
        }
    }
}

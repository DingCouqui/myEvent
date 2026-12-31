package dev.myevent.domain.basic;

import dev.myevent.domain.Goal;
import dev.myevent.domain.RulePlan;
import dev.myevent.domain.Run;
import dev.myevent.domain.collection.Layout;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

class BasicCompilerTest {
    private static final RuleContext GRID = new RuleContext(UUID.randomUUID(), 7, Layout.GRID,
            Run.Mode.STANDARD, Run.Shape.ALL);
    private static final String PREFIX = "PROGRAM Trail:DIM Visited AS SET:ON ENTER Sites:ADD TARGET TO Visited:";
    private static final String SUFFIX = "END ON:END";
    private static final String COUNT = "IF COUNT(Visited) >= 3 THEN:COMPLETE:END IF:";
    private static final String LINE = PREFIX + COUNT + SUFFIX;
    private static final String GROUP = "ALL(Visited,SLOTS(";

    private static RulePlan compile(String text) {
        return BasicCompiler.compile(Source.line(text), GRID);
    }

    private static String program(String expression) {
        return PREFIX + "IF " + expression + " THEN:COMPLETE:END IF:" + SUFFIX;
    }

    private static Diagnostic reject(Source source, String code) {
        var failure = assertThrows(Diagnostic.Failure.class, () -> BasicCompiler.compile(source, GRID));
        assertEquals(code, failure.diagnostic().code());
        return failure.diagnostic();
    }

    @Test
    void lineBookAndLegacyCountAgreeWithDuplicateEnter() {
        var plan = compile("::\n" + LINE.replace(":", "\r\n").replace("Visited", "v_2").toLowerCase(java.util.Locale.ROOT) + "::");
        var book = Source.book(List.of(":PROGRAM Other:DIM Visited AS SET:ON\nENTER Sites",
                ":ADD TARGET TO visited:IF COUNT (", "Visited )>=3 THEN:COMPLETE:END IF:END ON:END"));
        assertEquals(RulePlan.v1(new Goal.Count(3)), plan);
        assertEquals(plan, BasicCompiler.compile(book, GRID));
        assertEquals(RulePlan.Outcome.FIRST_FINISH, plan.outcome());
        var reached = new HashSet<Integer>();
        for (int slot : List.of(1, 2, 1)) {
            reached.add(slot);
            assertFalse(plan.evaluate(reached).satisfied());
        }
        reached.add(3);
        assertTrue(plan.evaluate(reached).satisfied());
        var none = compile(PREFIX + SUFFIX);
        assertEquals(RulePlan.Outcome.PROGRESS_ONLY, none.outcome());
        assertFalse(none.evaluate(reached).satisfied());
        assertEquals(none, BasicCompiler.compile(Source.book(List.of(PREFIX, SUFFIX)), GRID));
    }

    @Test
    void orderedPatternsNormalizeSlotsAndReturnBothMatches() {
        var text = program(GROUP + "5,2,3,4,1)) OR " + GROUP + "25,19,13,7,1))");
        var plan = compile(text);
        assertEquals(plan, BasicCompiler.compile(Source.book(List.of(text.replace(" OR ", "\nOR\n"))), GRID));
        var goal = assertInstanceOf(Goal.Pattern.class, plan.goal());
        assertEquals(List.of(1, 2, 3, 4, 5), List.copyOf(goal.groups().getFirst()));
        assertEquals(List.of(2), plan.evaluate(Set.of(25, 19, 13, 7, 1)).groups());
        assertEquals(List.of(1, 2), plan.evaluate(Set.of(1, 2, 3, 4, 5, 7, 13, 19, 25)).groups());
        assertThrows(UnsupportedOperationException.class, () -> goal.groups().getFirst().add(6));
    }

    @Test
    void diagnosticsPreservePageLineColumnAndStatement() {
        var bad = Source.book(List.of("::" + PREFIX + ":IF COUNT(", "\n\tUnknown) >= 3 THEN:COMPLETE:END IF:" + SUFFIX));
        var diagnostic = reject(bad, "basicReference");
        assertEquals(new Diagnostic.Location(2, 2, 2, 5), diagnostic.span().start());
        assertEquals(9, diagnostic.span().end().column());
        assertEquals("UNKNOWN", diagnostic.arguments().get("name"));
        var missing = reject(Source.line(PREFIX + "END ON\n"), "basicExpected");
        assertEquals(new Diagnostic.Location(1, 2, 1, 6), missing.span().start());
        assertEquals("END", missing.arguments().get("expected"));
        reject(Source.book(List.of(LINE.replaceFirst(":", "\n"))), "basicExtra");
        reject(new Source(Source.Mode.LINE, List.of(LINE), 2), "basicVersion");
    }

    @Test
    void rejectsExtraCapabilitiesAndMalformedPrograms() {
        for (String statement : List.of("PAY Reward", "RECORD 2", "ISSUE Item", "REDEEM", "GOTO Start",
                "FOR I", "WHILE X", "ON JOIN Sites", "PRINT X", "IF COUNT(Visited)>=1 THEN", "CALL X")) {
            reject(Source.line(PREFIX + statement + ":" + SUFFIX), "basicExpected");
        }
        reject(Source.line(LINE + ":PAY Reward"), "basicTrailing");
        reject(Source.line(LINE + " command"), "basicExtra");
        reject(Source.line(LINE.replace("TARGET TO Visited", "TARGET TO Other")), "basicReference");
        reject(Source.line(LINE.replace("Sites", "Other")), "basicExpected");
        reject(Source.line(LINE.replace("DIM Visited AS SET", "DIM Visited AS TEXT")), "basicExpected");
        reject(Source.line(LINE.replace("3 THEN", "3THEN")), "basicNumber");
        for (String invalid : List.of("中文", "\u0000", "\u001b", "\u007f", "\r")) {
            reject(Source.line(LINE + invalid), "basicCharacter");
        }
        for (String name : List.of("END", "sIteS", "target", "SLOTS", "1var", "_v", "a".repeat(33))) {
            reject(Source.line(LINE.replace("Trail", name)), "basicIdentifier");
        }
        compile(LINE.replace("Trail", "a".repeat(32)));
        for (String number : List.of("01", "0", "2147483648", "1".repeat(500))) {
            reject(Source.line(LINE.replace("3", number)), "basicNumber");
        }
        for (String signed : List.of("+3", "-3")) reject(Source.line(LINE.replace("3", signed)), "basicSymbol");
        reject(Source.line(LINE.replace("3", "26")), "basicThreshold");
        reject(Source.line(program(GROUP + "))")), "basicNumber");
        reject(Source.line(program(GROUP + "1,1))")), "basicRepeatedSlot");
        reject(Source.line(program(GROUP + "1,26))")), "basicSlot");
        reject(Source.line(program(GROUP + "1,2)) OR " + GROUP + "2,1))")), "basicRepeatedGroup");
    }

    @Test
    void scannerEnforcesEachLimitAtFirstExcessIncludingPageBreaks() {
        var full = Source.book(List.of(LINE, " ".repeat(16383 - LINE.length())));
        assertEquals(compile(LINE), BasicCompiler.compile(full, GRID));
        var excess = reject(Source.book(List.of(LINE, " ".repeat(16384 - LINE.length()))), "basicBytes");
        assertEquals(2, excess.span().start().page());
        assertEquals(4096, Lexer.scan(Source.line("A ".repeat(4096))).statements().getFirst().tokens().size());
        assertEquals(8193, reject(Source.line("A ".repeat(4097)), "basicTokens").span().start().column());
        assertEquals(32, Lexer.scan(Source.line(":A::".repeat(32))).statements().size());
        assertEquals(33, reject(Source.line(":A::".repeat(33)), "basicStatements").span().start().statement());
    }

    private static String pattern(int groups, int extra) {
        return program(IntStream.range(0, groups).mapToObj(i -> GROUP +
                IntStream.rangeClosed(1, 15).mapToObj(String::valueOf).collect(Collectors.joining(","))
                + "," + (i + 16) + (i == 0 && extra > 0 ? ",80" : "") + "))").collect(Collectors.joining(" OR ")));
    }

    @Test
    void groupAndSlotBoundariesAndModelValidation() {
        var context = new RuleContext(GRID.event(), 7, Layout.list(80), Run.Mode.ALL, Run.Shape.SPHERE);
        var plan = BasicCompiler.compile(Source.line(pattern(64, 0)), context);
        assertEquals(64, ((Goal.Pattern) plan.goal()).groups().size());
        reject(Source.line(pattern(65, 0)), "basicGroups");
        reject(Source.line(pattern(64, 1)), "basicSlots");
        assertThrows(IllegalArgumentException.class, () -> new RulePlan(2, plan.trigger(), plan.progress(),
                plan.goal(), plan.outcome()));
        assertThrows(IllegalArgumentException.class, () -> new RulePlan(1, plan.trigger(), plan.progress(),
                Goal.NONE, RulePlan.Outcome.FIRST_FINISH));
        assertThrows(IllegalArgumentException.class, () -> plan.checked(Layout.GRID));
    }
}

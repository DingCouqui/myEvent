package dev.myevent.domain.basic;

import dev.myevent.domain.Goal;
import dev.myevent.domain.basic.Diagnostic.Span;
import dev.myevent.domain.basic.Lexer.Input;
import dev.myevent.domain.basic.Lexer.Statement;
import dev.myevent.domain.basic.Lexer.Token;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

import static dev.myevent.domain.basic.Diagnostic.error;

/** Fixed-depth grammar. Both program forms consume every statement before binding. */
final class Parser {
    private static final Set<String> RESERVED = Set.of("PROGRAM", "DIM", "AS", "SET", "ON", "ENTER",
            "SITES", "ADD", "TARGET", "TO", "IF", "THEN", "COMPLETE", "END", "COUNT", "ALL", "SLOTS", "OR");
    private static final Pattern IDENTIFIER = Pattern.compile("[A-Z][A-Z0-9_]{0,31}");

    record Program(Token name, Token declaration, Token destination, Condition condition, Span span) {}
    sealed interface Condition {}
    record Timer(Token from, Token to) implements Condition {}
    record Count(Token reference, Number minimum, Span span) implements Condition {}
    record Groups(List<Group> groups, Span span) implements Condition {}
    record Group(Token reference, List<Number> slots, Span span) {}
    record Number(int value, Span span) {}

    private final Input input;
    private Statement statement;
    private int index;
    private int cursor;

    Parser(Input input) {
        this.input = input;
    }

    Program parse() {
        begin("PROGRAM");
        var start = statement.span().start();
        Token name = identifier();
        end();
        if (index < input.statements().size()
                && input.statements().get(index).tokens().getFirst().text().equals("ON")) {
            begin("ON");
            expect("LEAVE");
            Token from = identifier();
            end();
            line("START", "TIMER");
            line("END", "ON");
            begin("ON");
            expect("ENTER");
            Token to = identifier();
            end();
            line("STOP", "TIMER");
            line("COMPLETE");
            line("END", "ON");
            line("RANK", "BY", "TIMER", "ASC");
            line("END");
            if (index < input.statements().size()) throw error("basicTrailing", input.statements().get(index).span());
            return new Program(name, null, null, new Timer(from, to), new Span(start, statement.span().end()));
        }
        begin("DIM");
        Token declaration = identifier();
        expect("AS");
        expect("SET");
        end();
        begin("ON");
        expect("ENTER");
        expect("SITES");
        end();
        begin("ADD");
        expect("TARGET");
        expect("TO");
        Token destination = identifier();
        end();
        Condition condition = null;
        if (index < input.statements().size()
                && input.statements().get(index).tokens().getFirst().text().equals("IF")) {
            begin("IF");
            condition = condition();
            expect("THEN");
            end();
            begin("COMPLETE");
            end();
            begin("END");
            expect("IF");
            end();
        }
        begin("END");
        expect("ON");
        end();
        begin("END");
        end();
        if (index < input.statements().size()) {
            throw error("basicTrailing", input.statements().get(index).span());
        }
        return new Program(name, declaration, destination, condition, new Span(start, statement.span().end()));
    }

    private Condition condition() {
        var start = here().start();
        if (take("COUNT")) {
            expect("(");
            var reference = identifier();
            expect(")");
            expect(">=");
            var minimum = number();
            return new Count(reference, minimum, new Span(start, minimum.span.end()));
        }
        var groups = new ArrayList<Group>();
        int total = 0;
        do {
            if (groups.size() == Goal.Pattern.MAX_GROUPS) {
                throw error("basicGroups", here(), "limit", Goal.Pattern.MAX_GROUPS);
            }
            var groupStart = here().start();
            expect("ALL");
            expect("(");
            Token reference = identifier();
            expect(",");
            expect("SLOTS");
            expect("(");
            var slots = new ArrayList<Number>();
            do {
                if (++total > Goal.Pattern.MAX_SLOTS) {
                    throw error("basicSlots", here(), "limit", Goal.Pattern.MAX_SLOTS);
                }
                slots.add(number());
            } while (take(","));
            expect(")");
            expect(")");
            groups.add(new Group(reference, List.copyOf(slots), new Span(groupStart, previous().span().end())));
        } while (take("OR"));
        return new Groups(List.copyOf(groups), new Span(start, previous().span().end()));
    }

    private void line(String first, String... rest) {
        begin(first);
        for (String word : rest) expect(word);
        end();
    }

    private void begin(String keyword) {
        if (index >= input.statements().size()) {
            throw error("basicExpected", new Span(input.end(), input.end()), "expected", keyword);
        }
        statement = input.statements().get(index++);
        cursor = 0;
        expect(keyword);
    }

    private void end() {
        if (cursor != statement.tokens().size()) throw error("basicExtra", here());
    }

    private Span here() {
        if (cursor < statement.tokens().size()) return statement.tokens().get(cursor).span();
        return new Span(statement.span().end(), statement.span().end());
    }

    private Token previous() {
        return statement.tokens().get(cursor - 1);
    }

    private boolean take(String text) {
        if (cursor >= statement.tokens().size() || !statement.tokens().get(cursor).text().equals(text)) return false;
        cursor++;
        return true;
    }

    private void expect(String text) {
        if (!take(text)) throw error("basicExpected", here(), "expected", text);
    }

    private Token identifier() {
        if (cursor >= statement.tokens().size()) throw error("basicIdentifier", here());
        Token token = statement.tokens().get(cursor++);
        if (!IDENTIFIER.matcher(token.text()).matches() || RESERVED.contains(token.text())) {
            throw error("basicIdentifier", token.span());
        }
        return token;
    }

    private Number number() {
        if (cursor >= statement.tokens().size()) throw error("basicNumber", here());
        Token token = statement.tokens().get(cursor++);
        if (token.text().charAt(0) == '0') throw error("basicNumber", token.span());
        try {
            return new Number(Integer.parseInt(token.text()), token.span());
        } catch (NumberFormatException invalid) {
            throw error("basicNumber", token.span());
        }
    }
}

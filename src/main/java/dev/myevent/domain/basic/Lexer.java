package dev.myevent.domain.basic;

import dev.myevent.domain.basic.Diagnostic.Location;
import dev.myevent.domain.basic.Diagnostic.Span;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import static dev.myevent.domain.basic.Diagnostic.error;

final class Lexer {
    static final int MAX_BYTES = 16 * 1024;
    static final int MAX_TOKENS = 4096;
    static final int MAX_STATEMENTS = 32;

    record Token(String text, Span span) {}
    record Statement(List<Token> tokens, Span span) {}
    record Input(List<Statement> statements, Location end) {}

    private final List<Statement> statements = new ArrayList<>();
    private final List<Token> tokens = new ArrayList<>();
    private int bytes;
    private int tokenCount;
    private int page = 1, line = 1, column = 1;

    private Location location() {
        return new Location(page, line, column, statements.size() + 1);
    }

    private Span here() {
        return new Span(location(), location());
    }

    static Input scan(Source source) {
        return new Lexer().read(source);
    }

    private Input read(Source source) {
        if (source.languageVersion() != 1) {
            throw error("basicVersion", here(), "version", source.languageVersion());
        }
        for (int i = 0; i < source.pages().size(); i++) {
            if (i > 0) {
                if (source.mode() == Source.Mode.LINE) endStatement();
                page++;
                line = column = 1;
                countByte(); // A page separator is not a character on the new page.
            }
            scanPage(source.pages().get(i), source.mode());
        }
        endStatement();
        return new Input(List.copyOf(statements), location());
    }

    // Every accepted source character is ASCII and costs exactly one UTF-8 byte.
    private void countByte() {
        if (++bytes > MAX_BYTES) throw error("basicBytes", here(), "limit", MAX_BYTES);
    }

    private void consume() {
        countByte();
        column++;
    }

    private void endStatement() {
        if (tokens.isEmpty()) return;
        var span = new Span(tokens.getFirst().span.start(), tokens.getLast().span.end());
        statements.add(new Statement(List.copyOf(tokens), span));
        tokens.clear();
    }

    private static boolean word(char c) {
        return (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_';
    }

    private void scanPage(String text, Source.Mode mode) {
        for (int i = 0; i < text.length();) {
            char c = text.charAt(i);
            boolean crlf = c == '\r' && text.startsWith("\r\n", i);
            if (c == '\n' || crlf || c == ':' || c == '\t' || c == ' ') {
                consume();
                i++;
                if (crlf) {
                    consume();
                    i++;
                }
                if (c == ':') endStatement();
                if (c == '\n' || crlf) {
                    if (mode == Source.Mode.LINE) endStatement();
                    line++;
                    column = 1;
                }
                continue;
            }
            if (c < 32 || c > 126) throw error("basicCharacter", here());
            if (tokens.isEmpty() && statements.size() >= MAX_STATEMENTS) {
                throw error("basicStatements", here(), "limit", MAX_STATEMENTS);
            }
            if (++tokenCount > MAX_TOKENS) throw error("basicTokens", here(), "limit", MAX_TOKENS);
            int start = i;
            var at = location();
            if (word(c)) {
                do {
                    consume();
                    i++;
                } while (i < text.length() && word(text.charAt(i)));
            } else if (text.startsWith(">=", i)) {
                consume();
                consume();
                i += 2;
            } else if (c == '(' || c == ')' || c == ',') {
                consume();
                i++;
            } else {
                throw error("basicSymbol", here(), "symbol", c);
            }
            tokens.add(new Token(text.substring(start, i).toUpperCase(Locale.ROOT), new Span(at, location())));
        }
    }
}

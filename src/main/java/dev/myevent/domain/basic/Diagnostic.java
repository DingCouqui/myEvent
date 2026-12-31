package dev.myevent.domain.basic;

import java.util.Map;

/** One-based positions, exclusive end. Codes are catalog keys, never player-supplied strings. */
public record Diagnostic(String code, Span span, Map<String, String> arguments) {
    public record Location(int page, int line, int column, int statement) {}
    public record Span(Location start, Location end) {}

    public Diagnostic {
        arguments = Map.copyOf(arguments);
    }

    static Failure error(String code, Span span) {
        return new Failure(new Diagnostic(code, span, Map.of()));
    }

    static Failure error(String code, Span span, String key, Object value) {
        return new Failure(new Diagnostic(code, span, Map.of(key, value.toString())));
    }

    /** A failed compilation never returns a partial plan. */
    public static final class Failure extends RuntimeException {
        private final Diagnostic diagnostic;

        private Failure(Diagnostic diagnostic) {
            super(diagnostic.code(), null, false, false);
            this.diagnostic = diagnostic;
        }

        public Diagnostic diagnostic() { return diagnostic; }
    }
}

package dev.myevent.domain.basic;

import java.util.List;
import java.util.Objects;

public record Source(Mode mode, List<String> pages, int languageVersion) {
    public enum Mode { LINE, BOOK }

    public Source {
        Objects.requireNonNull(mode);
        pages = List.copyOf(pages);
    }

    public static Source line(String text) {
        return new Source(Mode.LINE, List.of(text), 1);
    }

    public static Source book(List<String> pages) {
        return new Source(Mode.BOOK, pages, 1);
    }
}

package dev.myevent.domain.basic;

import dev.myevent.domain.Run;
import dev.myevent.domain.collection.Layout;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** The layout is resolved after filtering, but before any draw. */
public record RuleContext(UUID event, int version, Layout layout, Run.Mode mode, Run.Shape shape,
                          List<String> sites) {
    public RuleContext(UUID event, int version, Layout layout, Run.Mode mode, Run.Shape shape) {
        this(event, version, layout, mode, shape, List.of());
    }
    public RuleContext {
        sites = List.copyOf(sites);
        Objects.requireNonNull(event);
        Objects.requireNonNull(layout);
        Objects.requireNonNull(mode);
        Objects.requireNonNull(shape);
        if (version < 1) throw new IllegalArgumentException("Invalid draft version");
    }
}

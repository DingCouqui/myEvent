package dev.myevent.domain;

import java.util.Objects;

public record Checkpoint(String name, Region region) {
    public Checkpoint {
        name = Draft.validateName(name);
        Objects.requireNonNull(region);
    }
}

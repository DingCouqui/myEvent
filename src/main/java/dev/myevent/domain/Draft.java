package dev.myevent.domain;

import java.util.UUID;

public record Draft(UUID id, UUID owner, EventCode code, int version, String name) {
    public static String validateName(String name) {
        if (name == null || name.isBlank() || name.codePointCount(0, name.length()) > 40
                || name.codePoints().anyMatch(Character::isISOControl) || name.indexOf('§') >= 0) {
            throw new IllegalArgumentException("Expected a plain name of 1-40 characters");
        }
        return name.strip();
    }
}

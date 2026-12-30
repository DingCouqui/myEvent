package dev.myevent.domain;

import java.util.concurrent.ThreadLocalRandom;

public record EventCode(String value) {
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";

    public EventCode {
        if (value == null || !value.matches("[0-9A-HJKMNP-TV-Z]{6}")) {
            throw new IllegalArgumentException("Expected a canonical six-character activity code");
        }
    }

    public static EventCode parse(String input) {
        if (input == null || !input.matches("[a-zA-Z0-9]+(-[a-zA-Z0-9]+)*")) {
            throw new IllegalArgumentException("Invalid code");
        }
        return new EventCode(input.replace("-", "").toUpperCase(java.util.Locale.ROOT)
                .replace('O', '0').replace('I', '1').replace('L', '1'));
    }

    public static EventCode random() {
        int bits = ThreadLocalRandom.current().nextInt(1 << 30);
        char[] chars = new char[6];
        for (int i = chars.length - 1; i >= 0; i--) {
            chars[i] = ALPHABET.charAt(bits & 31);
            bits >>>= 5;
        }
        return new EventCode(new String(chars));
    }
}

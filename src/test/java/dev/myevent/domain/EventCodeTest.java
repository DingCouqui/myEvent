package dev.myevent.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class EventCodeTest {
    @Test
    void acceptsCrockfordAliasesAndPreservesZeros() {
        assertEquals("0K7M2Q", EventCode.parse("ok7-m2q").value());
        assertEquals("110001", EventCode.parse("ilOo01").value());
        assertEquals("000000", EventCode.parse("000000").value());
        for (char c : "0123456789ABCDEFGHJKMNPQRSTVWXYZ".toCharArray()) {
            String input = String.valueOf(c).repeat(6);
            assertEquals(input, EventCode.parse(input).value());
        }
        for (int i = 0; i < 1000; i++) {
            var code = EventCode.random();
            assertEquals(code, EventCode.parse(code.value()));
        }
    }

    @Test
    void rejectsMalformedCodesAndNonCanonicalStorage() {
        for (String code : new String[]{"", "1", "0000000", "AB#123", "ABU123", "ß1234", "０00000", "-000000"}) {
            assertThrows(IllegalArgumentException.class, () -> EventCode.parse(code), code);
        }
        assertThrows(IllegalArgumentException.class, () -> new EventCode("I00000"));
    }

    @Test
    void namesAreBoundedPlainText() {
        assertEquals("活动", Draft.validateName(" 活动 "));
        assertEquals("🌏".repeat(40), Draft.validateName("🌏".repeat(40)));
        for (String name : new String[]{"", "  ", "§ared", "A\nB", "a".repeat(41)}) {
            assertThrows(IllegalArgumentException.class, () -> Draft.validateName(name));
        }
    }
}

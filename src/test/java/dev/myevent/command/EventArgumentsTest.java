package dev.myevent.command;

import dev.myevent.domain.EventCode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class EventArgumentsTest {
    @ParameterizedTest
    @CsvSource({
            "edit, edit ABC123",
            "book, book ABC123",
            "source run 12, source ABC123 run 12",
            "point tool, point tool",
            "point stop, point stop",
            "point list, point list ABC123",
            "point sphere 1 Main Gate, point sphere ABC123 1 Main Gate",
            "point test sphere strict, point test ABC123 sphere strict",
            "point box XYZ123 Home, point box XYZ123 Home",
            "point remove . Center Gate, point remove ABC123 Center Gate",
            "rule line WIN 1, rule ABC123 line WIN 1",
            "publish rule ticket, publish ABC123 rule ticket",
            "publish strict, publish ABC123 strict",
            "publish SPHERE, publish SPHERE",
            "publish xyz123 list 3, publish xyz123 list 3",
            "invite Runner, invite ABC123 Runner",
            "join confirm 5, join ABC123 confirm 5",
            "join XYZ123 confirm, join XYZ123 confirm",
            "result 123456, result ABC123 123456",
            "rank 3 2, rank ABC123 3 2",
            "rank 123456 2, rank 123456 2",
            "deposit carrot 3, deposit ABC123 carrot 3",
            "withdraw XYZ123 carrot 2, withdraw XYZ123 carrot 2",
            "claim 123456, claim 123456",
            "browse, browse",
            "create My Event, create My Event",
            "delete bad confirm, delete bad confirm",
            "end bad, end bad"
    })
    void expandOnlyEventSlot(String input, String expected) {
        String[] args = input.split(" ");
        assertArrayEquals(args, EventArguments.expand(args[0], args, null));
        assertArrayEquals(expected.split(" "), EventArguments.expand(args[0], args, EventCode.parse("ABC123")));
    }
}

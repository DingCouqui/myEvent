package dev.myevent.i18n;

import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Properties;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class MessagesTest {
    @Test
    void catalogsMatchAndPlayerTextIsNeverReinterpreted() throws Exception {
        var zh = read("zh_CN");
        var en = read("en_US");
        assertEquals(zh.keySet(), en.keySet());
        var token = Pattern.compile("\\{[a-z]+}");
        for (String key : zh.stringPropertyNames()) {
            assertFalse(zh.getProperty(key).isBlank(), key);
            assertFalse(en.getProperty(key).isBlank(), key);
            assertEquals(token.matcher(zh.getProperty(key)).results().map(MatchResult::group).sorted().toList(),
                    token.matcher(en.getProperty(key)).results().map(MatchResult::group).sorted().toList(), key);
        }
        String input = "<red> {code} $1 \\";
        var args = Map.of("name", input, "code", "AB1234", "version", "2");
        assertEquals("[AB1234] " + input + " · Draft v2", Messages.render(en, "draft", args));
    }

    private Properties read(String locale) throws Exception {
        var catalog = new Properties();
        try (var stream = getClass().getResourceAsStream("/messages/" + locale + ".properties")) {
            assertNotNull(stream);
            catalog.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        }
        return catalog;
    }
}

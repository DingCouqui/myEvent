package dev.myevent.i18n;

import dev.myevent.config.Settings;
import dev.myevent.domain.Run;
import dev.myevent.domain.basic.Diagnostic;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Properties;

public final class Messages {
    private static final Pattern TOKEN = Pattern.compile("\\{([a-z]+)}");
    private final Properties chinese = load("zh_CN");
    private final Properties english = load("en_US");
    private final Settings settings;

    public Messages(Settings settings) {
        this.settings = settings;
        if (!chinese.keySet().equals(english.keySet())) {
            throw new IllegalStateException("Mismatched message keys");
        }
    }

    private static Properties load(String locale) {
        String path = "/messages/" + locale + ".properties";
        var messages = new Properties();
        try (var input = Messages.class.getResourceAsStream(path)) {
            if (input == null) throw new IllegalStateException("Missing " + path);
            messages.load(new InputStreamReader(input, StandardCharsets.UTF_8));
            return messages;
        } catch (IOException e) {
            throw new IllegalStateException("Cannot read " + path, e);
        }
    }

    public Properties forSender(CommandSender sender) {
        if (settings.clientLocale() && sender instanceof Player player) {
            switch (player.locale().getLanguage()) {
                case "zh": return chinese;
                case "en": return english;
            }
        }
        return settings.locale().equals("en_US") ? english : chinese;
    }

    public void send(CommandSender sender, String key) {
        send(sender, key, Map.of());
    }

    public void send(CommandSender sender, String key, Map<String, String> args) {
        sender.sendMessage(net.kyori.adventure.text.Component.text(render(forSender(sender), key, args)));
    }

    public void diagnostic(Player player, Diagnostic diagnostic) {
        var at = diagnostic.span().start();
        send(player, "basicDiagnostic", Map.of("page", "" + at.page(), "line", "" + at.line(),
                "column", "" + at.column(), "statement", "" + at.statement(),
                "reason", render(forSender(player), diagnostic.code(), diagnostic.arguments())));
    }

    public void finish(Player player, String code, long runId, Run.Finish finish) {
        var lang = forSender(player);
        String reason = finish.matchedGroups().isEmpty() ? lang.getProperty("metCount")
                : render(lang, "metGroups", Map.of("groups", finish.matchedGroups()));
        send(player, "finished", Map.of("code", code, "id", "" + runId,
                "elapsed", "" + finish.elapsed(), "target", finish.target(), "reason", reason));
    }

    public static String render(Properties messages, String key, Map<String, String> args) {
        return TOKEN.matcher(messages.getProperty(key)).replaceAll(match ->
                Matcher.quoteReplacement(args.get(match.group(1))));
    }
}

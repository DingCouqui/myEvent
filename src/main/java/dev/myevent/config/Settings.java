package dev.myevent.config;

import org.bukkit.configuration.file.FileConfiguration;

public record Settings(int maxDrafts, int busyTimeoutMs, String locale, boolean clientLocale, int maxPoints, int maxRuns) {
    public static Settings read(FileConfiguration config) {
        if (!config.isInt("config-version") || config.getInt("config-version") != 1) {
            throw new IllegalArgumentException("Unsupported config-version");
        }
        String locale = config.getString("language.default-locale");
        if (!"zh_CN".equals(locale) && !"en_US".equals(locale)) {
            throw new IllegalArgumentException("language.default-locale must be zh_CN or en_US");
        }
        if (!config.isBoolean("language.use-client-locale")) {
            throw new IllegalArgumentException("Expected boolean language.use-client-locale");
        }
        return new Settings(positive(config, "limits.drafts-per-owner"),
                positive(config, "database.busy-timeout-ms"), locale,
                config.getBoolean("language.use-client-locale"), positive(config, "limits.points-per-draft"),
                positive(config, "limits.running-per-owner"));
    }

    private static int positive(FileConfiguration config, String key) {
        if (!config.isInt(key) || config.getInt(key) <= 0) {
            throw new IllegalArgumentException("Expected a positive integer for " + key);
        }
        return config.getInt(key);
    }
}

package dev.myevent;

import dev.myevent.command.EventCommand;
import dev.myevent.config.Settings;
import dev.myevent.database.DraftWorker;
import dev.myevent.i18n.Messages;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.logging.Level;

public class MyEventPlugin extends JavaPlugin {
    private DraftWorker worker;
    private volatile boolean stopping;

    @Override
    public void onEnable() {
        stopping = false;
        try {
            saveDefaultConfig();
            var settings = Settings.read(getConfig());
            var messages = new Messages(settings);
            var command = Objects.requireNonNull(getCommand("myevent"));
            var file = getDataFolder().toPath().resolve("data/myevent.db");
            worker = new DraftWorker(file, settings);
            command.setExecutor(new EventCommand(this, worker, messages));
            worker.ready().whenComplete((ignored, error) -> onServer(() -> {
                if (error != null) {
                    disable(error);
                } else {
                    getLogger().info("SQLite ready: schemaVersion=1, file=" + file);
                }
            }));
        } catch (RuntimeException error) {
            disable(error);
        }
    }

    private void disable(Throwable cause) {
        getLogger().log(Level.SEVERE, "Cannot initialize myEvent", cause);
        getServer().getPluginManager().disablePlugin(this);
    }

    public void onServer(Runnable task) {
        if (stopping) return;
        try {
            getServer().getScheduler().runTask(this, task);
        } catch (IllegalPluginAccessException error) {
            if (!stopping) throw error;
        }
    }

    @Override
    public void onDisable() {
        stopping = true;
        if (worker != null) {
            worker.close();
            worker = null;
            getLogger().info("SQLite closed");
        }
    }
}

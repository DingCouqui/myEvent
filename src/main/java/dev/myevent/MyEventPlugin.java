package dev.myevent;

import dev.myevent.command.Editor;
import dev.myevent.command.EventCommand;
import dev.myevent.command.PointCommand;
import dev.myevent.command.PrizeCommand;
import dev.myevent.command.RunCommand;
import dev.myevent.listener.RunTracker;
import dev.myevent.listener.MovementListener;
import dev.myevent.listener.SelectionTool;
import dev.myevent.config.Settings;
import dev.myevent.database.DraftWorker;
import dev.myevent.i18n.Messages;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Objects;
import java.util.logging.Level;

public class MyEventPlugin extends JavaPlugin {
    private DraftWorker worker;
    private Editor editor;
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
            var tool = new SelectionTool(messages);
            var movement = new MovementListener(this, messages);
            getServer().getPluginManager().registerEvents(tool, this);
            getServer().getPluginManager().registerEvents(movement, this);
            var points = new PointCommand(this, worker, messages, tool, movement, settings.maxPoints());
            var prizes = new PrizeCommand(this, worker, messages);
            var tracker = new RunTracker(this, worker, movement, messages, prizes);
            var runs = new RunCommand(this, worker, messages, tracker, prizes);
            getServer().getPluginManager().registerEvents(tracker, this);
            getServer().getPluginManager().registerEvents(runs, this);
            editor = new Editor(this, worker, messages, runs, prizes, tool, settings.maxPoints());
            getServer().getPluginManager().registerEvents(editor, this);
            var events = new EventCommand(this, worker, messages, points, runs, prizes, editor);
            getServer().getPluginManager().registerEvents(events, this);
            command.setExecutor(events);
            worker.ready().whenComplete((ignored, error) -> onServer(() -> {
                if (error != null) {
                    disable(error);
                } else {
                    tracker.ready();
                    getLogger().info("SQLite ready: schemaVersion=6, file=" + file);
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
        if (editor != null) editor.close();
        if (worker != null) {
            worker.close();
            worker = null;
            getLogger().info("SQLite closed");
        }
    }
}

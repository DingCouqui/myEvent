package dev.myevent;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerCommandEvent;

import java.util.Arrays;
import java.util.Locale;

/** Temporary build only. All observations are taken on the server thread. */
public final class Probe implements Listener {
    public static boolean disabled;
    public static int moves, candidates, exact, hits, teleports, queue, saves;
    public static long saveNs;
    public static boolean hold;
    private String label;
    private final double[] ticks = new double[120];
    private int next;

    @EventHandler
    public void console(ServerCommandEvent event) {
        if (!event.getCommand().startsWith("m7probe ")) return;
        event.setCancelled(true);
        String arg = event.getCommand().substring(8);
        if (arg.equals("hold")) {
            hold = true;
            return;
        }
        label = arg;
        disabled = arg.startsWith("off");
        next = moves = candidates = exact = hits = teleports = queue = saves = 0;
        saveNs = 0;
    }

    @EventHandler
    public void tick(ServerTickEndEvent event) {
        if (label == null) return;
        ticks[next++] = event.getTickDuration();
        if (next < ticks.length) return;
        Arrays.sort(ticks);
        System.out.printf(Locale.ROOT, "M7ROW %s,%d,%d,%d,%d,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%.3f%n",
                label, moves, teleports, candidates, exact, hits, queue, saves, saveNs / 1e6,
                (ticks[59] + ticks[60]) / 2, ticks[113], ticks[118], ticks[119]);
        label = null;
        disabled = false;
    }

    public static void saved(long start) {
        saves++;
        saveNs += System.nanoTime() - start;
        if (hold) {
            hold = false;
            System.out.println("M7_SAVED_BEFORE_RECEIPT");
            try {
                Thread.sleep(10000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}

"""Create a disposable Gradle project. Never deploy its JAR outside the isolated test server."""

import shutil
from pathlib import Path

out = Path("TEST/m7-build")
out.mkdir(parents=True, exist_ok=True)
for name in ("build.gradle.kts", "settings.gradle.kts", "gradle.properties"):
    shutil.copy2(name, out)
shutil.copytree("src/main", out / "src/main", dirs_exist_ok=True)
base = out / "src/main/java/dev/myevent"
shutil.copy2(Path(__file__).with_name("Probe.java"), base)


def patch(name, old, new):
    path = base / (name + ".java")
    text = path.read_text("utf8")
    assert text.count(old) == 1, old
    path.write_text(
        text.replace(old, new.replace("Probe", "dev.myevent.Probe")), "utf8"
    )


patch(
    "MyEventPlugin",
    "saveDefaultConfig();",
    "saveDefaultConfig(); getServer().getPluginManager().registerEvents(new Probe(), this);",
)
patch(
    "listener/MovementListener",
    "if (idle() || event instanceof PlayerTeleportEvent",
    "Probe.moves++; if (Probe.disabled || idle() || event instanceof PlayerTeleportEvent",
)
patch(
    "listener/MovementListener",
    "if (event instanceof PlayerPortalEvent) return;",
    "Probe.teleports++; if (Probe.disabled || event instanceof PlayerPortalEvent) return;",
)
patch(
    "domain/Trial",
    "for (var point : candidates) {",
    "Probe.candidates += candidates.size(); for (var point : candidates) {",
)
patch(
    "domain/Trial",
    "if (!completed.contains(point.name()) && point.region().entered(from, to)) {",
    "if (completed.contains(point.name())) continue; Probe.exact++; if (point.region().entered(from, to)) { Probe.hits++;",
)
patch(
    "database/DraftWorker",
    "return result;",
    "Probe.queue = Math.max(Probe.queue, jobs.size()); return result;",
)
patch(
    "command/PrizeCommand",
    "if (outcome == Result.DONE) player.saveData();",
    "if (outcome == Result.DONE) { long t = System.nanoTime(); player.saveData(); Probe.saved(t); }",
)

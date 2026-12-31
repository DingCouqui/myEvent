import time

from lab import (
    Client,
    boot,
    console,
    host,
    names,
    prepare,
    publish,
    root,
    sql,
    stop,
    teleport,
)


def sample(players, kind, repeat, rid=None):
    teleport()
    label = f"{kind},{len(players)},{repeat}"
    console("m7probe " + label, 0.12)
    start = time.monotonic()
    for i in range(108):
        x = 2 + min(i % 36, 36 - i % 36) / 3
        for player in players:
            player.move(x)
        time.sleep(max(0.0, start + (i + 1) * 0.05 - time.monotonic()))
    time.sleep(1.0)
    deadline = time.monotonic() + 8
    while time.monotonic() < deadline:
        if "M7ROW " + label in (root / "logs/latest.log").read_text(
            "utf8", errors="replace"
        ):
            break
        time.sleep(0.2)
    log = (root / "logs/latest.log").read_text("utf8", errors="replace")
    assert "M7ROW " + label in log, label
    if rid:
        rows = sql(
            "select target,count(*) from assignments where run_id=? and reached_ms is not null group by target",
            rid,
        )
        expected = [] if kind == "paused" else [("P00", len(players))]
        print("CHECK", label, rows)
        assert rows == expected, (label, rows)


if __name__ == "__main__":
    prepare()
    try:
        boot()
        h = Client(host)
        players = []
        console("spark profiler start --interval 2")
        for count in (1, 2, 12):
            players.extend(Client(name) for name in names[len(players) : count])
            console("team add m7")
            console("team modify m7 collisionRule never")
            console("team join m7 @a")
            teleport()
            time.sleep(2)
            for kind in ("off", "idle", "sparse", "dense"):
                for repeat in (1, 2):
                    rid = None
                    if kind in ("sparse", "dense"):
                        code = "DENSE1" if kind == "dense" else "SPARS1"
                        rid = publish(h, players, code)
                        if repeat == 2 and kind == "dense":
                            h.run("pause " + code, "PAUSED")
                            sample(players, "paused", repeat, rid)
                            h.run("resume " + code, "RUNNING")
                        teleport(5)
                        teleport()
                        assert sql(
                            "select count(*) from assignments where run_id=? and reached_ms is not null",
                            rid,
                        ) == [(0,)]
                    sample(players, kind, repeat, rid)
                    if rid:
                        h.run("end " + code, "COMPLETED")
                        time.sleep(0.4)
        console("spark profiler stop --save-to-file", 3)
        print("PASS load")
    finally:
        stop()

"""Disposable server only. Stop the child JVM after saving inventory and before acknowledging it."""

import re
import struct
import time

import lab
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
from load import sample
from protocol import var


def wait_for(predicate, timeout=12):
    deadline = time.monotonic() + timeout
    while not predicate():
        assert time.monotonic() < deadline, predicate
        time.sleep(0.1)


def log():
    return (root / "logs/latest.log").read_text("utf8", errors="replace")


def verify_count(name, item, count):
    offset = len(log())
    console(f"clear {name} minecraft:{item} 0")
    wait_for(lambda: f"Found {count} matching item" in log()[offset:])


def stock(h, item, amount):
    console(f"give {host} {item} {amount}")
    h.run(f"deposit AWARD1 {item} {amount}", "Deposited")


def walk(players):
    for i in range(1, 13):
        for p in players:
            p.move(2.5 + i * 0.25)
        time.sleep(0.065)


def grants(rid):
    return sql(
        "select tier,sum(amount),sum(remaining) from prize_grants where run_id=? group by tier order by tier",
        rid,
    )


def history(rid, action):
    return sql(
        "select count(*) from run_history where run_id=? and action=?", rid, action
    )[0][0]


def burst(h, players, repeat=1):
    stock(h, "diamond", 40)
    stock(h, "netherite_ingot", 6)
    rid = publish(
        h,
        players,
        "AWARD1",
        "capacity 20 set 1 finish diamond:2 places netherite_ingot:3,netherite_ingot:2,netherite_ingot:1",
    )
    console(f"m7probe awards,12,{repeat}")
    teleport(5.0)
    teleport()
    assert not sql("select 1 from finishes where run_id=?", rid)
    walk(players)
    for p in players:
        p.expect("Received DIAMOND")
    h.run("pause AWARD1", "PAUSED")
    h.run("end AWARD1", "COMPLETED")
    wait_for(lambda: f"M7ROW awards,12,{repeat}" in log())
    assert grants(rid) == [(-1, 16, 0), (0, 24, 0), (1, 3, 0), (2, 2, 0), (3, 1, 0)]
    assert sql("select count(*) from finishes where run_id=?", rid) == [(12,)]
    verify_count(host, "diamond", 16)
    for p in players:
        verify_count(p.name, "diamond", 2)
    print("PASS simultaneous finishes", rid, grants(rid))
    return rid


def offline_expiry(h, player):
    stock(h, "diamond", 4)
    rid = publish(h, [player], "AWARD1", "capacity 2 duration 5 set 1 finish diamond:2")
    h.close()
    wait_for(lambda: history(rid, "EXPIRED") == 1, 16)
    assert grants(rid) == [(-1, 4, 4)]
    assert not sql("select 1 from finishes where run_id=?", rid)
    print("PASS offline expiry", rid, grants(rid))
    return rid


def interrupt(h, player):
    stock(h, "diamond", 2)
    stock(h, "gold_ingot", 3)
    rid = publish(
        h, [player], "AWARD1", "capacity 1 set 1 finish diamond:2 places gold_ingot:3"
    )
    console("m7probe hold")
    walk([player])
    wait_for(lambda: "M7_SAVED_BEFORE_RECEIPT" in log(), 5)
    assert sql("select count(*) from prize_ops where state='INTENT'") == [(1,)]
    lab.proc.kill()
    lab.proc.wait(20)
    print("PASS interrupted receipt", rid, grants(rid))
    return rid


def recover(rid):
    boot()
    h, r = Client(host), Client(names[0])
    assert history(rid, "UNCLEAN_RECOVERY") == 1
    [(op, grant)] = sql("select id,grant_id from prize_ops where state='REVIEW'")
    verify_count(r.name, "diamond", 4)
    r.run(f"claim {grant}", "locked")
    h.run("end AWARD1", "COMPLETED")
    assert grants(rid) == [(0, 2, 2)] and not history(rid, "SETTLED")
    console(f"myevent review {op} done isolated-test-saved-and-count-checked", 0.6)
    console(f"myevent review {rid} clock-checked", 0.6)
    wait_for(lambda: grants(rid) == [(0, 2, 0), (1, 3, 0)])
    verify_count(r.name, "diamond", 4)
    verify_count(r.name, "gold_ingot", 3)
    console(f"myevent review {rid} clock-checked")
    r.run(f"claim {grant}", "No pending")
    assert history(rid, "SETTLED") == 1
    print("PASS review and clock hold", rid, grants(rid))
    stop()


def flight():
    h, r = Client(host), Client(names[0])
    rid = publish(h, [r], "EDGE01", "set 1")
    console(f"spawnpoint {r.name} 2 80 8")
    console(f"kill {r.name}", 1)
    r.send(12, var(0))
    time.sleep(1)
    r.send(44)  # Client loaded after respawning
    time.sleep(0.5)
    console(f"item replace entity {r.name} armor.chest with minecraft:elytra")
    console(f"tp {r.name} 14.0 92.0 8.5")
    entity = int(re.findall(rf"{r.name}.*?logged in with entity id (\d+)", log())[-1])

    def air(x, y):
        r.send(30, struct.pack(">dddB", x, y, 8.5, 0))
        r.send(13)
        time.sleep(0.1)

    air(14.5, 91.5)
    console(f"data get entity {r.name} Pos")
    console(f"data get entity {r.name} OnGround")
    r.send(42, var(entity) + var(6) + var(0))
    air(15.0, 91.15)
    offset = len(log())
    console(f"data get entity {r.name} FallFlying")
    assert "1b" in log()[offset:], log()[-250:]
    assert not sql("select 1 from finishes where run_id=?", rid)
    air(18.0, 90.85)
    r.expect("Finished #")
    [(elapsed,)] = sql("select elapsed_ms from finishes where run_id=?", rid)
    assert elapsed >= 2500
    h.run("end EDGE01", "COMPLETED")
    print("PASS death, respawn and elytra crossing", elapsed)


if __name__ == "__main__":
    prepare()
    try:
        boot()
        h = Client(host)
        players = [Client(names[0])]
        console("spark profiler start --interval 2")
        teleport()
        time.sleep(8)
        seen = set()
        for kind in ("off", "idle", "idle", "off"):
            sample(players, kind, 3 if kind not in seen else 4)
            seen.add(kind)
        players.extend(Client(name) for name in names[1:])
        console("team add m7")
        console("team modify m7 collisionRule never")
        console("team join m7 @a")
        console("clear @a")
        a = burst(h, players)
        console("spark profiler stop --save-to-file", 2)
        b = offline_expiry(h, players[0])
        h = Client(host)
        stock(h, "diamond", 2)
        h.run("publish AWARD1 capacity 1 set 1 finish diamond:2", "PUBLISHED")
        h.run("cancel AWARD1", "CANCELLED")
        h.expect("Received DIAMOND")
        c = sql("select max(id) from runs")[0][0]
        assert grants(c) == [(-1, 2, 0)]
        d = interrupt(h, players[0])
        recover(d)
        before = [grants(i) for i in (a, b, c, d)]
        boot()
        assert before == [grants(i) for i in (a, b, c, d)]
        assert all(history(i, "SETTLED") == 1 for i in (a, b, c, d))
        assert sql("pragma integrity_check") == [("ok",)] and not sql(
            "pragma foreign_key_check"
        )
        print("PASS repeat restart", before)
    finally:
        stop()

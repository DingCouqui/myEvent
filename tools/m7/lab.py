"""Run from the repository root against a disposable, offline test fixture only."""

import hashlib
import json
import os
import queue
import re
import shutil
import socket
import sqlite3
import struct
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path

from protocol import connect, string, var

port = 25774
host = "M7Host"
java = os.environ.get("M7_JAVA", "java")
root = Path("TEST") / ("paper-m7-" + sys.argv[1])
db = root / "plugins/myEvent/data/myevent.db"
names = [f"M7R{i:02}" for i in range(12)]


def offline(name):
    return str(
        uuid.UUID(
            bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(), version=3
        )
    )


def prepare():
    if not __debug__:
        raise RuntimeError("Assertions required for this test")
    assert re.fullmatch("[a-z0-9]+", sys.argv[1]) and not root.exists()
    seed = Path(os.environ.get("M7_SEED", "TEST/paper-select2"))
    assert (seed / "paper-26.4.1-73.jar").is_file()
    shutil.copytree(
        seed,
        root,
        ignore=shutil.ignore_patterns(
            "logs",
            "*.log",
            "session.lock",
            "*.lck",
            "plugins",
            "ops.json",
            "usercache.json",
        ),
    )
    settings = root / "server.properties"
    text = settings.read_text()
    for key, value in {
        "server-ip": "127.0.0.1",
        "server-port": port,
        "max-players": 13,
        "white-list": "true",
        "enable-rcon": "false",
        "enable-query": "false",
    }.items():
        text, n = re.subn(
            "^" + key + "=.*$", f"{key}={value}", text, flags=re.MULTILINE
        )
        assert n == 1
    assert "online-mode=false" in text and "network-compression-threshold=-1" in text
    settings.write_text(text)
    (root / "whitelist.json").write_text(
        json.dumps([{"name": x, "uuid": offline(x)} for x in [host, *names]])
    )
    db.parent.mkdir(parents=True)
    shutil.copy2(
        next(Path("TEST/m7-build/build/libs").glob("myEvent*.jar")), root / "plugins"
    )
    schema = seed / "plugins/myEvent/data/myevent.db"
    with (
        sqlite3.connect(f"file:{schema.as_posix()}?mode=ro", uri=True) as src,
        sqlite3.connect(db) as c,
    ):
        assert src.execute("pragma user_version").fetchone()[0] == 6
        world = src.execute(
            "select world from checkpoints order by rowid desc limit 1"
        ).fetchone()[0]
        for (sql,) in src.execute(
            "select sql from sqlite_master where sql is not null and name not like 'sqlite_%' order by rowid"
        ):
            c.execute(sql)
        c.execute("pragma user_version=6")
        for code in ["DENSE1", "SPARS1", "AWARD1", "EDGE01"]:
            eid = str(uuid.uuid4())
            c.execute(
                "insert into events(id,owner_uuid,code,created_at) values(?,?,?,1)",
                (eid, offline(host), code),
            )
            c.execute("insert into event_versions values(?,1,?,1)", (eid, code))
            for i in range(1 if code in ("AWARD1", "EDGE01") else 100):
                x, z = (5.0, 8.5) if not i else (1.0 + i % 14, 1.0 + i // 14)
                y = 80.0
                if code == "EDGE01":
                    x, y = 16.5, 91.0
                if i and code == "SPARS1":
                    x, z = 16 * (1 + i % 10) + 5.0, 16 * (i // 10) + 4.0
                c.execute(
                    "insert into checkpoints values(?,1,?,?,?,?,?,?,?,?,?)",
                    (eid, f"P{i:02}", world, x, y, z, x, y, z, 0.32),
                )
        assert not c.execute("pragma foreign_key_check").fetchall()


def boot():
    global proc
    ready = threading.Event()
    proc = subprocess.Popen(
        [
            java,
            "-Xms512M",
            "-Xmx1800M",
            "-Dfile.encoding=UTF-8",
            "-jar",
            "paper-26.4.1-73.jar",
            "--nogui",
        ],
        cwd=root,
        stdin=subprocess.PIPE,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        encoding="utf8",
        errors="replace",
    )

    def read(stream):
        for line in stream:
            if "Done (" in line:
                ready.set()
            if any(
                k in line
                for k in (
                    "M7ROW",
                    "M7_SAVED",
                    "myEvent]",
                    "spark]",
                    "ERROR",
                    "Exception",
                )
            ):
                print(line.strip()[:240])

    threading.Thread(target=read, args=(proc.stdout,), daemon=True).start()
    assert ready.wait(110)
    console("difficulty peaceful")
    console("forceload add 0 8 16 8")
    console("fill 0 79 7 16 79 9 minecraft:stone")
    console("fill 0 80 7 16 83 9 minecraft:air")


def console(line, delay=0.25):
    proc.stdin.write(line + "\n")
    proc.stdin.flush()
    time.sleep(delay)


def stop():
    if proc.poll() is None:
        console("stop")
        proc.wait(60)


def sql(query, *args):
    with sqlite3.connect(f"file:{db.as_posix()}?mode=ro", uri=True) as c:
        return c.execute(query, args).fetchall()


class Client:
    def __init__(self, name):
        self.name = name
        self.sock = socket.create_connection(("127.0.0.1", port), 10)
        self.sock.settimeout(60)
        self.q = queue.Queue()
        joined = threading.Event()
        self.send, loop = connect(self.sock, joined, self.q)
        self.send(0, var(779) + string("localhost") + struct.pack(">H", port) + var(2))
        self.send(0, string(name) + uuid.uuid4().bytes)
        threading.Thread(target=loop, daemon=True).start()
        assert joined.wait(15), name
        time.sleep(0.45)

    def cmd(self, command):
        self.send(7, string("myevent " + command))

    def expect(self, match):
        history = []
        while True:
            try:
                line = self.q.get(timeout=5)
            except queue.Empty:
                raise AssertionError((self.name, match, history[-4:])) from None
            history.append(line)
            if match in line:
                return line

    def run(self, command, match):
        self.cmd(command)
        return self.expect(match)

    def move(self, x):
        self.send(30, struct.pack(">dddB", x, 80.0, 8.5, 1))
        self.send(13)

    def close(self):
        self.sock.shutdown(socket.SHUT_RDWR)
        self.sock.close()


def batch(players, command, match):
    for p in players:
        p.cmd(command)
    for p in players:
        p.expect(match)
    time.sleep(0.3)


def teleport(x=2):
    console(f"tp @a[name=!{host}] {x} 80 8.5", 0.55)


def publish(h, players, code, options=""):
    time.sleep(0.5)
    line = h.run(("publish " + code + " " + options).strip(), "PUBLISHED")
    rid = int(re.search(r"#(\d+)", line)[1])
    batch(players, "join " + code, "PUBLISHED")
    batch(players, f"join {code} confirm {rid}", "Joined")
    h.run("launch " + code, "RUNNING")
    teleport()
    batch(players, "start " + code, "RUNNING")
    return rid

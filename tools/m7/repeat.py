"""Repeat the award burst in a warm JVM, on fresh test balances."""

import time

from lab import Client, boot, console, host, names, prepare, stop
from recovery import burst, flight

prepare()
try:
    boot()
    h = Client(host)
    players = [Client(name) for name in names]
    console("team add m7")
    console("team modify m7 collisionRule never")
    console("team join m7 @a")
    console("spark profiler start --interval 2")
    time.sleep(12)
    for repeat in (2, 3):
        console("clear @a")
        burst(h, players, repeat)
    console("spark profiler stop --save-to-file", 4)
    for p in [h, *players]:
        p.close()
    time.sleep(2)
    flight()
finally:
    stop()

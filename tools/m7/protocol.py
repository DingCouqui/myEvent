"""Minimal local loopback client for the Paper 26.4.1 test fixture (protocol 779)."""

import io
import struct
import zlib


def var(v):
    return bytes([v]) if v < 128 else bytes([(v & 127) | 128]) + var(v >> 7)


def string(s):
    return var(len(s.encode())) + s.encode()


def integer(f):
    n = 0
    for i in range(5):
        b = f.read(1)
        if not b:
            raise EOFError()
        n |= (b[0] & 127) << (7 * i)
        if b[0] < 128:
            return n
    raise ValueError()


def connect(sock, joined, replies):
    f = sock.makefile("rb")
    compression = False

    def msg(i, data=b""):
        body = var(i) + data
        if compression:
            body = b"\0" + body
        sock.sendall(var(len(body)) + body)

    def loop():
        nonlocal compression
        stage = "login"
        try:
            while True:
                buf = f.read(integer(f))
                if compression:
                    tmp = io.BytesIO(buf)
                    length = integer(tmp)
                    buf = zlib.decompress(tmp.read()) if length else tmp.read()
                q = io.BytesIO(buf)
                i = integer(q)
                data = q.read()
                if stage == "login":
                    if i == 3:
                        compression = True
                    if i == 6:
                        msg(5)
                    if i == 2:
                        msg(3)
                        stage = "config"
                elif stage == "config":
                    if i == 15:
                        msg(7, b"\0")
                    if i == 4:
                        msg(4, data)
                    if i == 5:
                        msg(5, data)
                    if i == 20:
                        msg(9)
                    if i == 2:
                        print("disconnect", data[:250])
                    if i == 3:
                        msg(3)
                        stage = "play"
                else:
                    if i == 46:
                        msg(28, data)
                    if i == 12:
                        msg(11, struct.pack(">f", 12.0))
                    if i == 74:
                        t = io.BytesIO(data)
                        idx = integer(t)
                        msg(
                            0,
                            data[: len(var(idx)) + 24]
                            + data[len(var(idx)) + 48 : len(var(idx)) + 56],
                        )
                        if not joined.is_set():
                            msg(44)
                            joined.set()
                    if i == 33:
                        print("disconnect", data[:250])
                    if i == 125:
                        s = data.decode("utf8", "replace")
                        replies.put(s)
        except (EOFError, OSError):
            pass

    return msg, loop

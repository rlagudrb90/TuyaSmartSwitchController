"""Listen for Tuya LAN discovery broadcasts (UDP 6666/6667/7000) and report
each device's local IP and protocol version. Stdlib only. Never prints keys.

    py tools\\tuya_scan.py [seconds]
"""
import hashlib
import json
import os
import select
import socket
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from aes_pure import ecb_decrypt, gcm_decrypt  # noqa: E402

UDP_KEY = hashlib.md5(b"yGAdlopoPVldABfn").digest()
DEV_FILE = os.path.join(os.path.dirname(HERE), "secrets", "devices.json")


def _json_from(b):
    i = b.find(b"{")
    j = b.rfind(b"}")
    return json.loads(b[i:j + 1].decode("utf-8")) if i >= 0 and j > i else None


def parse(data):
    if data[:4] == b"\x00\x00\x55\xaa":
        body = data[20:-8]
        try:
            return _json_from(body)  # 3.1 plaintext
        except Exception:
            pass
        return _json_from(ecb_decrypt(UDP_KEY, body))
    if data[:4] == b"\x00\x00\x66\x99":
        header = data[:18]
        length = int.from_bytes(data[14:18], "big")
        enc = data[18:18 + length]
        plain = gcm_decrypt(UDP_KEY, enc[:12], enc[12:], header[4:])
        return _json_from(plain)
    return None


def main():
    secs = float(sys.argv[1]) if len(sys.argv) > 1 else 20
    names = {}
    if os.path.exists(DEV_FILE):
        with open(DEV_FILE, encoding="utf-8") as f:
            names = {d["id"]: d["name"] for d in json.load(f)}

    socks = []
    for port in (6666, 6667, 7000):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("", port))
            socks.append(s)
        except OSError as e:
            print(f"cannot bind {port}: {e}")

    print(f"Listening {secs:.0f}s on UDP 6666/6667/7000 ...")
    found = {}
    end = time.time() + secs
    while time.time() < end:
        r, _, _ = select.select(socks, [], [], 1)
        for s in r:
            data, addr = s.recvfrom(4096)
            try:
                info = parse(data)
            except Exception as e:
                print(f"  undecodable packet from {addr[0]} port {s.getsockname()[1]}: {e}")
                continue
            if not info:
                continue
            gid = info.get("gwId")
            if gid and gid not in found:
                found[gid] = info
                print(f"  {names.get(gid, '?'):<22} id={gid} ip={info.get('ip')} "
                      f"version={info.get('version')} productKey={info.get('productKey')}")
    print(f"Done. {len(found)} device(s) seen.")


if __name__ == "__main__":
    main()

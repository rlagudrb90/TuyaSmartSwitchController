"""Minimal Tuya LAN client (protocol 3.3 / 3.4 / 3.5). Stdlib + aes_pure.py.

    py tools\\tuya_local.py detect "Remote plug" 192.168.0.34
    py tools\\tuya_local.py status "Remote plug"
    py tools\\tuya_local.py on "Remote plug"
    py tools\\tuya_local.py off "Remote plug"

Keys are read from secrets\\devices.json; detected ip/version are cached in
secrets\\local.json. Keys are never printed.
"""
import hashlib
import hmac
import json
import os
import socket
import struct
import sys
import time
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from aes_pure import ecb_decrypt, ecb_encrypt, gcm_decrypt, gcm_encrypt  # noqa: E402

SECRETS = os.path.join(os.path.dirname(HERE), "secrets")

CONTROL, DP_QUERY = 0x07, 0x0A
SESS_START, SESS_RESP, SESS_FINISH = 0x03, 0x04, 0x05
CONTROL_NEW, DP_QUERY_NEW = 0x0D, 0x10
NO_HEADER_CMDS = {DP_QUERY, DP_QUERY_NEW, 0x09, 0x12, SESS_START, SESS_RESP, SESS_FINISH}


class TuyaError(Exception):
    pass


class TuyaDevice:
    def __init__(self, dev_id, ip, local_key, version, timeout=5.0):
        self.id, self.ip, self.version = dev_id, ip, version
        self.real_key = local_key.encode("latin1")
        self.key = self.real_key
        self.timeout = timeout
        self.seq = 1
        self.sock = None

    # ---------- framing ----------
    def _pack(self, cmd, payload):
        seq = self.seq
        self.seq += 1
        if self.version == "3.5":
            iv = os.urandom(12)
            header = struct.pack(">IHIII", 0x6699, 0, seq, cmd, 12 + len(payload) + 16)
            ct = gcm_encrypt(self.key, iv, payload, header[4:])
            return header + iv + ct + struct.pack(">I", 0x9966)
        if self.version == "3.4":
            header = struct.pack(">IIII", 0x55AA, seq, cmd, len(payload) + 32 + 4)
            mac = hmac.new(self.key, header + payload, hashlib.sha256).digest()
            return header + payload + mac + struct.pack(">I", 0xAA55)
        header = struct.pack(">IIII", 0x55AA, seq, cmd, len(payload) + 4 + 4)
        crc = zlib.crc32(header + payload) & 0xFFFFFFFF
        return header + payload + struct.pack(">II", crc, 0xAA55)

    def _recv_exact(self, n):
        buf = b""
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise TuyaError("connection closed by device")
            buf += chunk
        return buf

    def _recv(self):
        """Returns (cmd, payload_without_retcode). Payload still encrypted for 55AA."""
        prefix = self._recv_exact(4)
        if prefix == b"\x00\x00\x66\x99":
            rest = self._recv_exact(14)
            header = prefix + rest
            _, _, seq, cmd, length = struct.unpack(">IHIII", header)
            body = self._recv_exact(length + 4)[:-4]
            plain = gcm_decrypt(self.key, body[:12], body[12:], header[4:])
            return cmd, self._strip_retcode(plain)
        if prefix != b"\x00\x00\x55\xaa":
            raise TuyaError(f"bad prefix {prefix.hex()}")
        rest = self._recv_exact(12)
        header = prefix + rest
        _, seq, cmd, length = struct.unpack(">IIII", header)
        body = self._recv_exact(length)
        trailer = 32 + 4 if self.version == "3.4" else 4 + 4
        payload = body[:-trailer]
        if self.version == "3.4":
            mac = body[-trailer:-4]
            if not hmac.compare_digest(mac, hmac.new(self.key, header + payload, hashlib.sha256).digest()):
                raise TuyaError("HMAC mismatch (wrong key or version)")
        return cmd, self._strip_retcode(payload)

    @staticmethod
    def _strip_retcode(p):
        if len(p) >= 4 and p[:3] == b"\x00\x00\x00":
            return p[4:]
        return p

    def _decrypt_55aa(self, payload):
        if self.version == "3.3" and payload[:3] == b"3.3":
            payload = payload[15:]
        return ecb_decrypt(self.key, payload)

    def _decode(self, payload):
        if not payload:
            return None
        if self.version != "3.5":
            payload = self._decrypt_55aa(payload)
        if payload[:3] in (b"3.3", b"3.4", b"3.5"):
            payload = payload[15:]
        i = payload.find(b"{")
        if i < 0:
            return None
        return json.loads(payload[i:payload.rfind(b"}") + 1].decode("utf-8"))

    def _encode(self, cmd, obj):
        raw = json.dumps(obj, separators=(",", ":")).encode()
        if self.version == "3.5":
            if cmd not in NO_HEADER_CMDS:
                raw = b"3.5" + b"\x00" * 12 + raw
            return raw
        if self.version == "3.4":
            if cmd not in NO_HEADER_CMDS:
                raw = b"3.4" + b"\x00" * 12 + raw
            return ecb_encrypt(self.key, raw)
        enc = ecb_encrypt(self.key, raw)
        if cmd not in NO_HEADER_CMDS:
            enc = b"3.3" + b"\x00" * 12 + enc
        return enc

    # ---------- connection ----------
    def connect(self):
        self.sock = socket.create_connection((self.ip, 6668), timeout=self.timeout)
        self.sock.settimeout(self.timeout)
        self.key = self.real_key
        if self.version in ("3.4", "3.5"):
            self._negotiate()

    def close(self):
        if self.sock:
            try:
                self.sock.close()
            finally:
                self.sock = None

    def _negotiate(self):
        local_nonce = os.urandom(8).hex().encode()  # 16 ascii bytes
        if self.version == "3.4":
            self.sock.sendall(self._pack(SESS_START, ecb_encrypt(self.key, local_nonce)))
            cmd, payload = self._recv()
            payload = ecb_decrypt(self.key, payload)
        else:
            self.sock.sendall(self._pack(SESS_START, local_nonce))
            cmd, payload = self._recv()
        if cmd != SESS_RESP or len(payload) < 48:
            raise TuyaError(f"session negotiation failed (cmd={cmd}, len={len(payload)})")
        remote_nonce, their_mac = payload[:16], payload[16:48]
        if not hmac.compare_digest(their_mac, hmac.new(self.key, local_nonce, hashlib.sha256).digest()):
            raise TuyaError("session HMAC mismatch (wrong key?)")
        finish = hmac.new(self.key, remote_nonce, hashlib.sha256).digest()
        if self.version == "3.4":
            self.sock.sendall(self._pack(SESS_FINISH, ecb_encrypt(self.key, finish)))
            x = bytes(a ^ b for a, b in zip(local_nonce, remote_nonce))
            self.key = ecb_encrypt(self.real_key, x)[:16]
        else:
            self.sock.sendall(self._pack(SESS_FINISH, finish))
            x = bytes(a ^ b for a, b in zip(local_nonce, remote_nonce))
            self.key = gcm_encrypt(self.real_key, local_nonce[:12], x)[:16]

    def _request(self, cmd, obj, want_reply=True):
        self.sock.sendall(self._pack(cmd, self._encode(cmd, obj)))
        if not want_reply:
            return None
        deadline = time.time() + self.timeout
        while time.time() < deadline:
            rcmd, payload = self._recv()
            data = self._decode(payload)
            if data is not None:
                return data
        raise TuyaError("no reply")

    # ---------- API ----------
    def status(self):
        if self.version == "3.3":
            t = str(int(time.time()))
            return self._request(DP_QUERY, {"gwId": self.id, "devId": self.id, "uid": self.id, "t": t})
        return self._request(DP_QUERY_NEW, {})

    def set_dp(self, dp, value):
        if self.version == "3.3":
            obj = {"devId": self.id, "uid": self.id, "t": str(int(time.time())), "dps": {str(dp): value}}
            return self._request(CONTROL, obj)
        obj = {"protocol": 5, "t": int(time.time()), "data": {"dps": {str(dp): value}}}
        return self._request(CONTROL_NEW, obj)


def find_device(name_or_id):
    with open(os.path.join(SECRETS, "devices.json"), encoding="utf-8") as f:
        devs = json.load(f)
    for d in devs:
        if name_or_id in (d["id"], d["name"]):
            return d
    sys.exit(f"device not found: {name_or_id}")


def load_cache():
    p = os.path.join(SECRETS, "local.json")
    if os.path.exists(p):
        with open(p, encoding="utf-8") as f:
            return json.load(f)
    return {}


def save_cache(c):
    with open(os.path.join(SECRETS, "local.json"), "w", encoding="utf-8") as f:
        json.dump(c, f, indent=2)


def detect(d, ip):
    for ver in ("3.3", "3.4", "3.5"):
        dev = TuyaDevice(d["id"], ip, d["local_key"], ver)
        try:
            dev.connect()
            st = dev.status()
            print(f"  version {ver}: OK -> {st}")
            return ver
        except Exception as e:
            print(f"  version {ver}: {type(e).__name__}: {e}")
        finally:
            dev.close()
        time.sleep(1)
    return None


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    action, name = sys.argv[1], sys.argv[2]
    d = find_device(name)
    cache = load_cache()
    if action == "detect":
        ip = sys.argv[3]
        ver = detect(d, ip)
        if not ver:
            sys.exit("Could not talk to device with any version.")
        cache[d["id"]] = {"ip": ip, "version": ver}
        save_cache(cache)
        print(f"Saved: {d['name']} ip={ip} version={ver}")
        return
    c = cache.get(d["id"]) or sys.exit("run detect first")
    dev = TuyaDevice(d["id"], c["ip"], d["local_key"], c["version"])
    dev.connect()
    try:
        if action == "status":
            print(dev.status())
        elif action in ("on", "off"):
            print(dev.set_dp(1, action == "on"))
        else:
            sys.exit(f"unknown action {action}")
    finally:
        dev.close()


if __name__ == "__main__":
    main()

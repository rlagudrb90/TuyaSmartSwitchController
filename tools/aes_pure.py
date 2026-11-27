"""Pure-Python AES (ECB block ops) + AES-GCM. Standard library only.

Slow but fine for a handful of small API messages. Verified by test_aes.py
against FIPS-197 and NIST GCM test vectors.
"""
import hmac


# ---------- GF(2^8) helpers and S-box (generated, not hand-typed) ----------
def _xtime(a):
    a <<= 1
    return (a ^ 0x11B) if a & 0x100 else a


def _gmul(a, b):
    r = 0
    while b:
        if b & 1:
            r ^= a
        a = _xtime(a)
        b >>= 1
    return r


def _build_tables():
    exp = [0] * 255
    log = [0] * 256
    p = 1
    for i in range(255):
        exp[i] = p
        log[p] = i
        p ^= _xtime(p)  # multiply by generator 3
    sbox = [0] * 256
    for x in range(256):
        b = 0 if x == 0 else exp[(255 - log[x]) % 255]
        s = b
        for sh in range(1, 5):
            s ^= ((b << sh) | (b >> (8 - sh))) & 0xFF
        sbox[x] = s ^ 0x63
    inv = [0] * 256
    for i, v in enumerate(sbox):
        inv[v] = i
    return sbox, inv


SBOX, INV_SBOX = _build_tables()
_M2 = [_gmul(i, 2) for i in range(256)]
_M3 = [_gmul(i, 3) for i in range(256)]
_M9 = [_gmul(i, 9) for i in range(256)]
_M11 = [_gmul(i, 11) for i in range(256)]
_M13 = [_gmul(i, 13) for i in range(256)]
_M14 = [_gmul(i, 14) for i in range(256)]


class AES:
    def __init__(self, key: bytes):
        if len(key) not in (16, 24, 32):
            raise ValueError("AES key must be 16/24/32 bytes")
        nk = len(key) // 4
        self.nr = nk + 6
        w = [list(key[4 * i:4 * i + 4]) for i in range(nk)]
        rcon = 1
        for i in range(nk, 4 * (self.nr + 1)):
            t = list(w[i - 1])
            if i % nk == 0:
                t = t[1:] + t[:1]
                t = [SBOX[b] for b in t]
                t[0] ^= rcon
                rcon = _xtime(rcon)
            elif nk > 6 and i % nk == 4:
                t = [SBOX[b] for b in t]
            w.append([a ^ b for a, b in zip(w[i - nk], t)])
        self.rk = [sum(w[4 * r:4 * r + 4], []) for r in range(self.nr + 1)]

    def encrypt_block(self, block: bytes) -> bytes:
        s = [b ^ k for b, k in zip(block, self.rk[0])]
        for rnd in range(1, self.nr + 1):
            s = [SBOX[b] for b in s]
            s = [s[r + 4 * ((c + r) % 4)] for c in range(4) for r in range(4)]
            if rnd != self.nr:
                n = []
                for c in range(4):
                    a0, a1, a2, a3 = s[4 * c:4 * c + 4]
                    n += [
                        _M2[a0] ^ _M3[a1] ^ a2 ^ a3,
                        a0 ^ _M2[a1] ^ _M3[a2] ^ a3,
                        a0 ^ a1 ^ _M2[a2] ^ _M3[a3],
                        _M3[a0] ^ a1 ^ a2 ^ _M2[a3],
                    ]
                s = n
            s = [b ^ k for b, k in zip(s, self.rk[rnd])]
        return bytes(s)

    def decrypt_block(self, block: bytes) -> bytes:
        s = [b ^ k for b, k in zip(block, self.rk[self.nr])]
        for rnd in range(self.nr - 1, -1, -1):
            s = [s[r + 4 * ((c - r) % 4)] for c in range(4) for r in range(4)]
            s = [INV_SBOX[b] for b in s]
            s = [b ^ k for b, k in zip(s, self.rk[rnd])]
            if rnd != 0:
                n = []
                for c in range(4):
                    a0, a1, a2, a3 = s[4 * c:4 * c + 4]
                    n += [
                        _M14[a0] ^ _M11[a1] ^ _M13[a2] ^ _M9[a3],
                        _M9[a0] ^ _M14[a1] ^ _M11[a2] ^ _M13[a3],
                        _M13[a0] ^ _M9[a1] ^ _M14[a2] ^ _M11[a3],
                        _M11[a0] ^ _M13[a1] ^ _M9[a2] ^ _M14[a3],
                    ]
                s = n
        return bytes(s)


# ---------- ECB with PKCS7 (Tuya LAN protocol 3.3 / discovery) ----------
def ecb_encrypt(key: bytes, data: bytes) -> bytes:
    a = AES(key)
    pad = 16 - len(data) % 16
    data += bytes([pad]) * pad
    return b"".join(a.encrypt_block(data[i:i + 16]) for i in range(0, len(data), 16))


def ecb_decrypt(key: bytes, data: bytes, unpad: bool = True) -> bytes:
    a = AES(key)
    out = b"".join(a.decrypt_block(data[i:i + 16]) for i in range(0, len(data), 16))
    if unpad and out:
        p = out[-1]
        if 1 <= p <= 16 and out[-p:] == bytes([p]) * p:
            out = out[:-p]
    return out


# ---------- GCM ----------
_R = 0xE1 << 120


def _gf_mul(x: int, y: int) -> int:
    z = 0
    v = y
    for i in range(127, -1, -1):
        if (x >> i) & 1:
            z ^= v
        v = (v >> 1) ^ _R if v & 1 else v >> 1
    return z


def _ghash(h: int, aad: bytes, ct: bytes) -> int:
    def blocks(b):
        b = b + b"\x00" * (-len(b) % 16)
        return [int.from_bytes(b[i:i + 16], "big") for i in range(0, len(b), 16)]

    y = 0
    for x in blocks(aad) + blocks(ct):
        y = _gf_mul(y ^ x, h)
    y = _gf_mul(y ^ ((len(aad) * 8) << 64 | (len(ct) * 8)), h)
    return y


def _gctr(a: AES, icb: bytes, data: bytes) -> bytes:
    prefix, ctr = icb[:12], int.from_bytes(icb[12:], "big")
    out = bytearray()
    for i in range(0, len(data), 16):
        ks = a.encrypt_block(prefix + ctr.to_bytes(4, "big"))
        out += bytes(x ^ y for x, y in zip(data[i:i + 16], ks))
        ctr = (ctr + 1) & 0xFFFFFFFF
    return bytes(out)


def gcm_encrypt(key: bytes, nonce: bytes, plaintext: bytes, aad: bytes = b"") -> bytes:
    """Returns ciphertext || 16-byte tag (same layout as cryptography's AESGCM)."""
    if len(nonce) != 12:
        raise ValueError("only 12-byte nonces supported")
    a = AES(key)
    h = int.from_bytes(a.encrypt_block(b"\x00" * 16), "big")
    j0 = nonce + b"\x00\x00\x00\x01"
    ct = _gctr(a, j0[:12] + b"\x00\x00\x00\x02", plaintext)
    s = _ghash(h, aad, ct)
    tag = bytes(x ^ y for x, y in zip(a.encrypt_block(j0), s.to_bytes(16, "big")))
    return ct + tag


def gcm_decrypt(key: bytes, nonce: bytes, ct_and_tag: bytes, aad: bytes = b"") -> bytes:
    if len(nonce) != 12:
        raise ValueError("only 12-byte nonces supported")
    ct, tag = ct_and_tag[:-16], ct_and_tag[-16:]
    a = AES(key)
    h = int.from_bytes(a.encrypt_block(b"\x00" * 16), "big")
    j0 = nonce + b"\x00\x00\x00\x01"
    s = _ghash(h, aad, ct)
    expect = bytes(x ^ y for x, y in zip(a.encrypt_block(j0), s.to_bytes(16, "big")))
    if not hmac.compare_digest(expect, tag):
        raise ValueError("GCM tag mismatch")
    return _gctr(a, j0[:12] + b"\x00\x00\x00\x02", ct)

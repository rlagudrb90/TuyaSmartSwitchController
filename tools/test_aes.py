"""Known-answer tests for aes_pure.py (FIPS-197 + NIST GCM test cases)."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from aes_pure import AES, gcm_encrypt, gcm_decrypt, ecb_encrypt, ecb_decrypt  # noqa: E402

h = bytes.fromhex

# FIPS-197 Appendix C.1 / C.3
k = h("000102030405060708090a0b0c0d0e0f")
assert AES(k).encrypt_block(h("00112233445566778899aabbccddeeff")) == h("69c4e0d86a7b0430d8cdb78070b4c55a")
assert AES(k).decrypt_block(h("69c4e0d86a7b0430d8cdb78070b4c55a")) == h("00112233445566778899aabbccddeeff")
k256 = h("000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f")
assert AES(k256).encrypt_block(h("00112233445566778899aabbccddeeff")) == h("8ea2b7ca516745bfeafc49904b496089")

# NIST GCM test case 2
out = gcm_encrypt(bytes(16), bytes(12), bytes(16))
assert out == h("0388dace60b6a392f328c2b971b2fe78" "ab6e47d42cec13bdf53a67b21257bddf"), out.hex()

# NIST GCM test case 3
K = h("feffe9928665731c6d6a8f9467308308")
IV = h("cafebabefacedbaddecaf888")
P = h("d9313225f88406e5a55909c5aff5269a86a7a9531534f7da2e4c303d8a318a72"
      "1c3c0c95956809532fcf0e2449a6b525b16aedf5aa0de657ba637b391aafd255")
C = h("42831ec2217774244b7221b784d0d49ce3aa212f2c02a4e035c17e2329aca12e"
      "21d514b25466931c7d8f6a5aac84aa051ba30b396a0aac973d58e091473f5985")
T = h("4d5c2af327cd64a62cf35abd2ba6fab4")
assert gcm_encrypt(K, IV, P) == C + T
assert gcm_decrypt(K, IV, C + T) == P

# NIST GCM test case 4 (with AAD, partial block)
A = h("feedfacedeadbeeffeedfacedeadbeefabaddad2")
T4 = h("5bc94fbc3221a5db94fae95ae7121a47")
assert gcm_encrypt(K, IV, P[:60], A) == C[:60] + T4
assert gcm_decrypt(K, IV, C[:60] + T4, A) == P[:60]

# tamper detection
try:
    gcm_decrypt(K, IV, C[:60] + bytes(16), A)
    raise SystemExit("tamper not detected")
except ValueError:
    pass

# ECB round trip
assert ecb_decrypt(k, ecb_encrypt(k, b"hello tuya")) == b"hello tuya"

print("ALL AES TESTS PASSED")

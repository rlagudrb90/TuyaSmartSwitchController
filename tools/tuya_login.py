"""Fetch Tuya device list + local keys via Smart Life QR login.

No Tuya IoT developer account, no third-party packages (stdlib + aes_pure.py).
Same flow as Home Assistant's built-in Tuya integration (tuya-device-sharing-sdk).

Usage (run it yourself in a terminal):
    py tools\\tuya_login.py

1. Asks for your Smart Life "User Code"
   (Smart Life app: Me -> gear icon -> Account and Security -> User Code).
2. Opens a QR page in your browser. Scan it with the Smart Life app and approve.
3. Saves results to secrets\\devices.json (contains local keys - keep private).

Nothing is sent anywhere except Tuya's own API servers.
"""
import base64
import hashlib
import hmac
import json
import os
import random
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid
import webbrowser

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from aes_pure import gcm_decrypt, gcm_encrypt  # noqa: E402

ROOT = os.path.dirname(HERE)
SECRETS = os.path.join(ROOT, "secrets")

CLIENT_ID = "HA_3y9q4ak7g4ephrvke"  # Home Assistant's public client registration
SCHEMA = "haauthorize"
LOGIN_HOST = "https://apigw.iotbing.com"
NONCE_CHARS = "ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"


def http_json(method, url, body=None, headers=None):
    data = None
    hdrs = {"Accept": "application/json", "User-Agent": "smart-switch-controller"}
    if headers:
        hdrs.update(headers)
    if body is not None:
        data = json.dumps(body).encode()
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, method=method, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=20) as r:
            return json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raise RuntimeError(f"HTTP {e.code}: {e.read()[:300]!r}") from None


# ---------------- QR login ----------------
def qr_login(user_code):
    q = urllib.parse.urlencode({"clientid": CLIENT_ID, "usercode": user_code, "schema": SCHEMA})
    resp = http_json("POST", f"{LOGIN_HOST}/v1.0/m/life/home-assistant/qrcode/tokens?{q}")
    if not resp.get("success"):
        raise RuntimeError(f"QR request failed: code={resp.get('code')} msg={resp.get('msg')}")
    token = resp["result"]["qrcode"]
    payload = f"tuyaSmart--qrLogin?token={token}"

    html_path = os.path.join(SECRETS, "qr.html")
    with open(html_path, "w", encoding="utf-8") as f:
        f.write(QR_HTML.replace("__PAYLOAD__", json.dumps(payload)))
    print(f"\nQR page: {html_path}")
    print("Smart Life app -> scan icon (top right of Home) -> scan the QR -> approve.")
    webbrowser.open("file:///" + html_path.replace("\\", "/"))

    q2 = urllib.parse.urlencode({"clientid": CLIENT_ID, "usercode": user_code})
    deadline = time.time() + 180
    while time.time() < deadline:
        time.sleep(2)
        r = http_json("GET", f"{LOGIN_HOST}/v1.0/m/life/home-assistant/qrcode/tokens/{token}?{q2}")
        if r.get("success"):
            info = r.get("result", {})
            info["t"] = r.get("t")
            try:
                os.remove(html_path)
            except OSError:
                pass
            return info
        print(".", end="", flush=True)
    raise RuntimeError("Timed out waiting for QR approval (3 min). Run again.")


QR_HTML = """<!doctype html><html><head><meta charset="utf-8"><title>Tuya QR login</title>
<script src="https://cdnjs.cloudflare.com/ajax/libs/qrcode-generator/1.4.4/qrcode.min.js"></script>
<style>body{font-family:sans-serif;text-align:center;padding:30px;background:#fff;color:#111}</style>
</head><body><h2>Smart Life 앱으로 스캔하세요</h2><div id="q"></div>
<p>앱 홈 화면 우측 상단 스캔 아이콘 → 스캔 → 승인. 승인 후 이 창은 닫아도 됩니다.</p>
<script>var qr=qrcode(0,'Q');qr.addData(__PAYLOAD__);qr.make();
document.getElementById('q').innerHTML=qr.createSvgTag(8,16);</script></body></html>"""


# ---------------- Signed + encrypted API (CustomerApi port) ----------------
class TuyaApi:
    def __init__(self, info):
        self.endpoint = info["endpoint"].rstrip("/")
        self.access_token = info["access_token"]
        self.refresh_token = info["refresh_token"]

    @staticmethod
    def _enc(plain, secret):
        nonce = "".join(random.choice(NONCE_CHARS) for _ in range(12)).encode()
        ct = gcm_encrypt(secret.encode(), nonce, plain.encode())
        return (base64.b64encode(nonce) + base64.b64encode(ct)).decode()

    @staticmethod
    def _dec(data, secret):
        raw = base64.b64decode(data)
        return gcm_decrypt(secret.encode(), raw[:12], raw[12:]).decode("utf-8")

    def get(self, path, params=None):
        rid = str(uuid.uuid4())
        hash_key = hashlib.md5((rid + self.refresh_token).encode()).hexdigest()
        secret = hmac.new(rid.encode(), hash_key.encode(), hashlib.sha256).digest().hex()[:16]

        query_enc = ""
        url = self.endpoint + path
        if params:
            query_enc = self._enc(json.dumps(params, separators=(",", ":")), secret)
            url += "?" + urllib.parse.urlencode({"encdata": query_enc})

        headers = {
            "X-appKey": CLIENT_ID,
            "X-requestId": rid,
            "X-sid": "",
            "X-time": str(int(time.time() * 1000)),
            "X-token": self.access_token,
        }
        sign_str = "||".join(f"{k}={headers[k]}" for k in
                             ("X-appKey", "X-requestId", "X-sid", "X-time", "X-token") if headers[k])
        sign_str += query_enc
        headers["X-sign"] = hmac.new(hash_key.encode(), sign_str.encode(), hashlib.sha256).hexdigest()

        ret = http_json("GET", url, headers=headers)
        if not ret.get("success"):
            raise RuntimeError(f"API {path} failed: code={ret.get('code')} msg={ret.get('msg')}")
        res = ret.get("result")
        if isinstance(res, str) and res:
            res = self._dec(res, secret)
            try:
                res = json.loads(res)
            except ValueError:
                pass
        return res


def mask(s):
    return (s[:3] + "*" * (len(s) - 3)) if s else "(none)"


def main():
    os.makedirs(SECRETS, exist_ok=True)
    user_code = (sys.argv[1] if len(sys.argv) > 1 else input("Smart Life User Code: ")).strip()
    if not user_code:
        sys.exit("User code required.")

    info = qr_login(user_code)
    print("\nLogin OK.")
    api = TuyaApi(info)

    devices = []
    homes = api.get("/v1.0/m/life/users/homes") or []
    for home in homes:
        hid = str(home["ownerId"])
        for d in api.get("/v1.0/m/life/ha/home/devices", {"homeId": hid}) or []:
            entry = {k: d.get(k) for k in (
                "id", "name", "local_key", "ip", "category", "product_id",
                "product_name", "online", "uuid", "sub")}
            entry["home"] = home.get("name")
            entry["status"] = d.get("status")
            try:
                st = api.get(f"/v1.0/m/life/devices/{d['id']}/status")
                entry["dps"] = [
                    {"dpId": x.get("dpId"), "code": x.get("statusCode"),
                     "type": x.get("valueType"), "supportLocal": x.get("supportLocal")}
                    for x in (st or {}).get("dpStatusRelationDTOS", [])
                ]
            except Exception as e:  # informational only
                entry["dps_error"] = str(e)
            devices.append(entry)

    out = os.path.join(SECRETS, "devices.json")
    with open(out, "w", encoding="utf-8") as f:
        json.dump(devices, f, ensure_ascii=False, indent=2)

    print(f"\n{len(devices)} device(s) saved to {out}\n")
    for d in devices:
        print(f"- {d['name']}  id={d['id']}  category={d['category']}  online={d['online']}"
              f"  local_key={mask(d['local_key'])}")
        for dp in d.get("dps", []):
            print(f"    dp {dp['dpId']}: {dp['code']} ({dp['type']}) local={dp['supportLocal']}")


if __name__ == "__main__":
    main()

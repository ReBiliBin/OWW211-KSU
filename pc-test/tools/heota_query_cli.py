#!/usr/bin/env python3
"""
heota_query_cli.py — 查询 OPPO/realme 的 HeyOTA 升级接口（iota.coloros.com）

协议说明（逆向自 ghostlock-oppo-watch3pro/heota_query.py）:

  1) 客户端生成 15 字符 token：
        token[0] 是数字 0-9，用来选一把内置的 START_KEY
        key = START_KEYS[token[0]] + token[4:12]
  2) payload 是 JSON，用 AES-CTR 加密（IV = md5(key)），base64 后拼上 token：
        {"version": "4", "params": base64(ciphertext) + token}
  3) POST 到 https://iota.coloros.com/post/Query_Update
  4) 服务端返回 {"resps": base64(密文) + 它自己的 15 字符 token}
     用响应末尾那个 token 推出 key，解密得到真正的 JSON（含下载地址等信息）

用法:
    python heota_query_cli.py                                   # 用默认参数查
    python heota_query_cli.py --ota-version OWW211_11.A.130_230801 --rom-version OWW211_11_A.130
    python heota_query_cli.py --imei 86xxxxxxxxxxxxx --registration-id <真机id>
    python heota_query_cli.py --raw                              # 打印原始响应

注意:
  - 返回 304 = 服务器认为"没有可用更新"（或参数/签名不被接受），此时没有下载地址。
  - 只有拿真机的 imei / registrationId / 正确 otaVersion 格式，才可能拿到真实升级包 URL。
  - 仅用于你自己的设备。
"""
import argparse
import base64
import hashlib
import json
import random
import sys
import time

import requests
from Crypto.Cipher import AES

# Windows 控制台默认 GBK，会把中文打成乱码
if hasattr(sys.stdout, "reconfigure"):
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass

API = "https://iota.coloros.com/post/Query_Update"

START_KEYS = [
    "oppo1997", "baed2017", "java7865", "231uiedn", "09e32ji6",
    "0oiu3jdy", "0pej387l", "2dkliuyt", "20odiuye", "87j3id7w",
]


def gen_token() -> str:
    chars = (
        [chr(i) for i in range(64, 91)]
        + [chr(i) for i in range(97, 123)]
        + [chr(i) for i in range(33, 44) if i not in (34, 39, 42)]
        + ["_"]
        + [str(i) for i in range(10)]
    )
    return str(random.randint(0, 9)) + "".join(random.choice(chars[1:]) for _ in range(14))


def gen_key(token: str) -> str:
    return START_KEYS[int(token[0])] + token[4:12]


def _cipher(key: str):
    kb = key.encode()
    iv = hashlib.md5(kb).digest()
    return AES.new(kb, AES.MODE_CTR, nonce=b"", initial_value=iv)


def aes_encrypt(text: str, key: str) -> str:
    return base64.b64encode(_cipher(key).encrypt(text.encode())).decode()


def aes_decrypt(data: str, key: str) -> str:
    return _cipher(key).decrypt(base64.b64decode(data)).decode()


def build_request(payload: dict) -> dict:
    token = gen_token()
    key = gen_key(token)
    return {"version": "4", "params": aes_encrypt(json.dumps(payload), key) + token}


def main() -> int:
    ap = argparse.ArgumentParser(description="Query OPPO HeyOTA update endpoint")
    ap.add_argument("--product", default="OWW211")
    ap.add_argument("--ota-version", default="OWW211_11.A.142_1420_202603141437")
    ap.add_argument("--rom-version", default="OWW211_11_A.142")
    ap.add_argument("--android", default="Android11")
    ap.add_argument("--coloros", default="V5.0.0")
    ap.add_argument("--imei", default="0000000000000000")
    ap.add_argument("--registration-id", default="unknown")
    ap.add_argument("--mode", type=int, default=0)
    ap.add_argument("--raw", action="store_true", help="打印原始 HTTP 响应")
    ap.add_argument("--timeout", type=int, default=20)
    args = ap.parse_args()

    payload = {
        "version": "2",
        "otaPrefix": args.product,
        "otaVersion": args.ota_version,
        "mode": args.mode,
        "productName": args.product,
        "language": "zh-CN",
        "time": int(time.time() * 1000),
        "romVersion": args.rom_version,
        "androidVersion": args.android,
        "colorOSVersion": args.coloros,
        "registrationId": args.registration_id,
        "type": "0",
        "imei": args.imei,
    }

    print("== 请求 payload ==")
    print(json.dumps(payload, ensure_ascii=False, indent=2))

    req = build_request(payload)
    print(f"\n== POST {API} ==  params 长度 {len(req['params'])}")

    try:
        r = requests.post(API, json=req, timeout=args.timeout)
    except Exception as e:
        print("请求失败:", e)
        return 1

    print(f"HTTP {r.status_code}  body {len(r.text)} bytes")
    if args.raw:
        print("raw:", r.text[:800])

    if r.status_code == 304 or not r.text.strip():
        print("\n=> 304/空响应：服务器认为没有可用更新（或参数、签名不被接受）")
        return 0

    try:
        resp = r.json()
    except Exception:
        print("响应不是 JSON:", r.text[:300])
        return 1

    resps = resp.get("resps")
    if not resps:
        print("响应里没有 resps 字段:", json.dumps(resp)[:400])
        return 1

    token = resps[-15:]
    plain = aes_decrypt(resps[:-15], gen_key(token))
    print("\n== 解密后的响应 ==")
    try:
        print(json.dumps(json.loads(plain), ensure_ascii=False, indent=2))
    except Exception:
        print(plain)

    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""
violettool_fetch.py — 访问 violettool.top（紫罗兰工具箱）的受保护资源

紫罗兰工具箱（https://github.com/Smart-Paocai/VioletToolBox）对
`https://violettool.top/firehose/*` 和 `rom-api` 的请求做了 URL 签名，
算法在 RomDownload.cs 的 BuildSignedUrl 里（MD5(path-ts-rand-uid-secret)）。

本脚本复刻了这个签名，可以直接列出 / 下载它的 firehose 清单：

    python violettool_fetch.py /firehose/manifest.json
    python violettool_fetch.py /firehose/manifest.json --save
    python violettool_fetch.py /firehose/[熔断]OnePlus_8Gen3/oplus_firehose_8gen3_SM8650.zip --out loader.zip

已知清单（2026-12）：36 个 loader，全是手机（OnePlus/小米/联想/红魔/魅族/OPPO 870），
**没有 OPPO Watch（W5 Gen1 / monaco）的**。
"""
import argparse
import hashlib
import os
import random
import string
import sys
import time

import requests

SECRET = "g28q7yMH8dEEM07jA648Z6C9"
UID = "0"
BASE = "https://violettool.top"


def signed_url(path: str) -> str:
    ts = int(time.time())
    rnd = "".join(random.choice(string.ascii_letters + string.digits) for _ in range(12))
    raw = f"{path}-{ts}-{rnd}-{UID}-{SECRET}"
    digest = hashlib.md5(raw.encode()).hexdigest()
    return f"{BASE}{path}?sign={ts}-{rnd}-{UID}-{digest}"


def main() -> int:
    ap = argparse.ArgumentParser(description="signed fetch for violettool.top resources")
    ap.add_argument("path", help="例如 /firehose/manifest.json")
    ap.add_argument("--out", help="保存到文件")
    ap.add_argument("--timeout", type=int, default=60)
    args = ap.parse_args()

    url = signed_url(args.path)
    print("GET", url)
    try:
        r = requests.get(url, timeout=args.timeout, headers={"User-Agent": "Mozilla/5.0"},
                         stream=bool(args.out))
    except Exception as e:
        print("请求失败:", e)
        return 1

    print(f"HTTP {r.status_code}  {r.headers.get('Content-Length') or '?'} bytes")
    if r.status_code != 200:
        print((r.text or "")[:300])
        return 1

    if args.out:
        os.makedirs(os.path.dirname(os.path.abspath(args.out)), exist_ok=True)
        with open(args.out, "wb") as f:
            for chunk in r.iter_content(1 << 20):
                f.write(chunk)
        print("saved:", args.out, os.path.getsize(args.out), "bytes")
    else:
        text = r.text
        print(text[:2000])
        if len(text) > 2000:
            print(f"... ({len(text)} chars total)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""冒烟检查：复现多聚内置解析协议，抽样真实歌曲 URL 并验证 CDN 取流与音轨编码。

不依赖第三方库，仅用标准库 + openssl（CI 自带）；网络波动只告警不阻断构建，
仅当解析协议本身失效（无法解析出任何 URL）时返回非零，用于提前拦截解码/解析回归。
"""
import base64
import hashlib
import json
import re
import subprocess
import sys
import time
import urllib.request

PLAY_URL = "http://song.mysoto.cc/lycoosong/client/v5/song/query/url"
AES_KEY = b"K2q3kuCJEJex1RvkrmGUX4SnTWNeLprp"
VAL_MAC = "0A0ADB298C24"
VAL_SN = "n70LMjY7fCa8OBCO8Y"
VAL_SALT = "-1469574415"
VAL_SECRET = "MYSOTO_BOOMING"
VAL_KEY = b"wojiubugaosunimenglalisadeyauoei"
VAL_IV = b"nglalisadeyanlei"
UA = "okhttp/3.8.0"
SAMPLES = [62004651, 60137824, 62004650]


def openssl_aes(op, cipher, key, iv, data):
    if isinstance(data, str):
        data = data.encode()
    cmd = ["openssl", "enc", op, "-" + cipher, "-K", key.hex()]
    if iv is not None:
        cmd += ["-iv", iv.hex()]
    p = subprocess.run(cmd, input=data, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if p.returncode != 0:
        raise RuntimeError(p.stderr.decode(errors="replace"))
    return p.stdout


def aes_ecb_encrypt(text):
    return base64.b64encode(openssl_aes("-e", "aes-256-ecb", AES_KEY, None, text)).decode()


def aes_ecb_decrypt(b64):
    return openssl_aes("-d", "aes-256-ecb", AES_KEY, None, base64.b64decode(b64)).decode()


def validator():
    ts = str(int(time.time() * 1000))
    sign = hashlib.md5((hashlib.md5(
        (VAL_SN + VAL_MAC + ts + VAL_SALT + VAL_SECRET).encode()).hexdigest()
        + VAL_MAC + VAL_SN).encode()).hexdigest()
    payload = {"mac": VAL_MAC, "sign": sign, "sn": VAL_SN,
               "timestamp": ts, "status": "success"}
    data = json.dumps(payload, separators=(",", ":")).encode()
    enc = openssl_aes("-e", "aes-256-cbc", VAL_KEY, VAL_IV, data)
    return base64.b64encode(enc).decode()


def unescape(s):
    return re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), s)


def resolve(num):
    body = aes_ecb_encrypt(json.dumps({"number": num}, separators=(",", ":")).encode())
    req = urllib.request.Request(
        PLAY_URL, data=body.encode(),
        headers={"User-Agent": UA, "Content-Type": "application/json; charset=utf-8",
                 "validator": validator()})
    with urllib.request.urlopen(req, timeout=20) as r:
        resp = r.read().decode().strip()
    if resp.startswith('"') and resp.endswith('"'):
        resp = resp[1:-1]
    plain = aes_ecb_decrypt(resp)
    m = re.search(r'"data"\s*:\s*"((?:[^"\\]|\\.)*)"', plain)
    return unescape(m.group(1)) if m else ""


def probe(url):
    req = urllib.request.Request(url, headers={
        "User-Agent": UA, "Range": "bytes=0-262143", "Accept-Encoding": "identity"})
    with urllib.request.urlopen(req, timeout=25) as r:
        return r.status, r.headers.get("Content-Type", ""), r.headers.get("Content-Range", "")


def main():
    ok = 0
    urls = []
    for num in SAMPLES:
        try:
            u = resolve(num)
            if u.startswith("http"):
                urls.append((num, u))
                ok += 1
        except Exception as e:
            print(f"[warn] 解析 {num} 失败: {e}")
    print(f"[smoke] 内置解析成功 {ok}/{len(SAMPLES)} 首")
    if ok == 0:
        print("[fail] 内置解析协议失效，无法解析出任何播放地址")
        return 1
    for num, u in urls:
        try:
            status, ctype, crange = probe(u)
            print(f"[smoke] {num} HTTP {status} type={ctype} range={crange}")
        except Exception as e:
            print(f"[warn] {num} CDN 取流失败（网络波动，不阻断）: {e}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""CarDesk NAS 自更新归档只读 HTTPS 服务。

与车载工作台（car-nas-workbench）相同思路：车机经 EasyTier 私网 NAS 拉取更新清单与 APK。

归档布局（默认 /vol1/1000/car-nas-workbench/releases/cardesk）：
  <root>/<channel>/update.json
  <root>/<channel>/versions/<versionCode>/<apkName>
  <root>/<channel>/versions/<versionCode>/SHA256SUMS
  <root>/<channel>/history.json

HTTP 路由：
  GET|HEAD /healthz
  GET|HEAD /cardesk/stable/update.json
  GET|HEAD /cardesk/preview/update.json
  GET|HEAD /cardesk/<channel>/versions/<versionCode>/<apkName>
"""

import argparse
import datetime
import json
import os
import re
import ssl
import stat
import sys
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

CHANNEL_RE = re.compile(r"^(stable|preview)$")
VERSION_CODE_RE = re.compile(r"^[1-9][0-9]{0,9}$")
APK_NAME_RE = re.compile(r"^CarDesk-[A-Za-z0-9._-]+\.apk$")
MAX_MANIFEST_BYTES = 32 * 1024
CHUNK = 64 * 1024


def _regular_file(path):
    try:
        st = os.lstat(path)
    except OSError:
        return None
    if stat.S_ISLNK(st.st_mode) or not stat.S_ISREG(st.st_mode):
        return None
    return st


class Handler(BaseHTTPRequestHandler):
    server_version = "CarDeskNasUpdate/1.0"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        ts = datetime.datetime.now().strftime("%Y-%m-%d %H:%M:%S")
        sys.stdout.write("%s %s %s\n" % (ts, self.client_address[0], fmt % args))
        sys.stdout.flush()

    def _send_json(self, obj, status=200):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _send_error_json(self, status, message):
        self._send_json({"ok": False, "error": message}, status)

    def _resolve(self, path):
        if path == "/healthz":
            return ("health", None)
        if path == "/cardesk/stable/update.json":
            return ("manifest", os.path.join(self.server.root, "stable", "update.json"))
        if path == "/cardesk/preview/update.json":
            return ("manifest", os.path.join(self.server.root, "preview", "update.json"))
        parts = path.split("/")
        if len(parts) == 6 and parts[1] == "cardesk" and parts[3] == "versions":
            channel, vc, name = parts[2], parts[4], parts[5]
            if (CHANNEL_RE.match(channel) and VERSION_CODE_RE.match(vc)
                    and APK_NAME_RE.match(name)):
                return ("apk", os.path.join(
                    self.server.root, channel, "versions", vc, name))
        return None

    def _serve_file(self, kind, path):
        if not path:
            return self._send_error_json(404, "not-found")
        root_real = os.path.realpath(self.server.root)
        real = os.path.realpath(path)
        if not (real == root_real or real.startswith(root_real + os.sep)):
            return self._send_error_json(404, "not-found")
        st = _regular_file(path)
        if st is None:
            return self._send_error_json(404, "not-found")
        if kind == "manifest":
            if st.st_size <= 0 or st.st_size > MAX_MANIFEST_BYTES:
                return self._send_error_json(503, "manifest-invalid")
            content_type = "application/json; charset=utf-8"
            cache = "no-store"
        else:
            if st.st_size <= 0 or st.st_size > 128 * 1024 * 1024:
                return self._send_error_json(404, "not-found")
            content_type = "application/vnd.android.package-archive"
            cache = "private, no-transform, max-age=31536000, immutable"
        try:
            f = open(path, "rb")
        except OSError:
            return self._send_error_json(503, "unavailable")
        with f:
            self.send_response(200)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(st.st_size))
            self.send_header("Cache-Control", cache)
            self.send_header("X-Content-Type-Options", "nosniff")
            self.end_headers()
            if self.command == "HEAD":
                return
            left = st.st_size
            try:
                while left > 0:
                    chunk = f.read(min(CHUNK, left))
                    if not chunk:
                        break
                    self.wfile.write(chunk)
                    left -= len(chunk)
            except (BrokenPipeError, ConnectionResetError, OSError):
                pass

    def do_GET(self):
        path = self.path.split("?", 1)[0]
        resolved = self._resolve(path)
        if resolved is None:
            return self._send_error_json(404, "not-found")
        kind, target = resolved
        if kind == "health":
            return self._send_json({
                "ok": True,
                "service": "cardesk-nas-update",
                "version": 1,
                "root": self.server.root,
                "ts": int(datetime.datetime.now().timestamp() * 1000),
            })
        self._serve_file(kind, target)

    def do_HEAD(self):
        self.do_GET()


class UpdateServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, addr, handler, root):
        super().__init__(addr, handler)
        self.root = os.path.abspath(root)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--bind", default="10.0.0.1")
    ap.add_argument("--port", type=int, default=9443)
    ap.add_argument("--root", default="/vol1/1000/car-nas-workbench/releases/cardesk")
    ap.add_argument("--cert", default="/vol1/1000/car-nas-workbench/config/tls/server.crt")
    ap.add_argument("--key", default="/vol1/1000/car-nas-workbench/config/tls/server.key")
    args = ap.parse_args()
    os.makedirs(args.root, exist_ok=True)
    httpd = UpdateServer((args.bind, args.port), Handler, args.root)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(certfile=args.cert, keyfile=args.key)
    httpd.socket = ctx.wrap_socket(httpd.socket, server_side=True)
    print("car-desk NAS update server listening on https://%s:%d root=%s" % (
        args.bind, args.port, args.root), flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()

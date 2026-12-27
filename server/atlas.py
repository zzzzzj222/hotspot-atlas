"""本机单用户网关。只从 dist 提供网页，仅向本机 Java 子进程签发只读请求。"""
import argparse
import os
from http.client import HTTPException
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
from pathlib import Path
import re
import signal
import sys
import threading
import time
from urllib.parse import parse_qsl, urlsplit

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "backend/tools"))
from verify_portable import HotspotError, JAR, service

FILTERS = {"source", "keyword", "category", "hours", "sort"}
STORIES = FILTERS | {"location", "page", "size", "id"}
WINDOWS = (6, 24, 72, 120)
ASSETS = {".html", ".js", ".mjs", ".css", ".json", ".png", ".webp", ".svg", ".ico", ".jpeg",
          ".jpg", ".avif", ".wasm", ".woff", ".woff2", ".ttf", ".pbf", ".webmanifest", ".txt", ".md"}


def params(raw, allowed):
    values = {}
    for key, value in parse_qsl(raw, keep_blank_values=True, strict_parsing=True,
                                errors="strict", max_num_fields=len(allowed)):
        if key not in allowed or key in values or len(value) > 100:
            raise ValueError("查询参数无效")
        values[key] = value
    return values


def encode(data):
    return json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode()


class ReadAPI:
    def __init__(self, client):
        self.client = client
        self.locks = {h: threading.Lock() for h in WINDOWS}
        self.snapshots = {}

    def snapshot(self, hours):
        # 合并同一窗口的并发加载。初次采集时缩短有效期，避免一直看到空白或半份榜单。
        with self.locks[hours]:
            deadline, cached = self.snapshots.get(hours, (0, None))
            if time.monotonic() < deadline:
                return cached
            data = self.client.snapshot(hours)
            loading = not data["items"] or any(s["collecting"] for s in data["sources"])
            result = encode(data)
            self.snapshots[hours] = (time.monotonic() + (2 if loading else 30), result)
            return result

    def get(self, path, query):
        if path == "/api/snapshot":
            window = params(query, {"hours"}).get("hours", "24")
            if window not in {str(h) for h in WINDOWS}:
                raise ValueError("时间范围无效")
            return self.snapshot(int(window))
        if path == "/api/locations":
            return encode(self.client.locations(**params(query, FILTERS)))
        if path == "/api/hotspots":
            return encode(self.client.stories(**params(query, STORIES)))
        history = re.fullmatch(r"/api/hotspots/([0-9a-f]{64})/history", path)
        if history and not query:
            return encode(self.client.history(history[1]))
        return None


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass  # 不记录关键词、浏览记录或请求头。

    def reply(self, status, content=b"", mime="text/plain"):
        self.send_response(status)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(content)))
        self.send_header("Cache-Control", "no-store")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "same-origin")
        self.send_header("Content-Security-Policy", "frame-ancestors 'self'")
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(content)

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        port = self.server.server_port
        host = self.headers.get("Host")
        if (host not in (f"127.0.0.1:{port}", f"localhost:{port}")
                or self.headers.get_all("Host") != [host]
                or self.headers.get_all("Origin", []) not in ([], ["http://" + host])):
            return self.reply(403)
        if not self.path.startswith("/") or len(self.path) > 4096:
            return self.reply(400)
        url = urlsplit(self.path)
        if url.path.startswith("/api/"):
            if self.headers.get("Sec-Fetch-Site", "none") not in ("same-origin", "none"):
                return self.reply(403)
            try:
                payload = self.server.api.get(url.path, url.query)
            except HotspotError as error:
                return self.reply(error.status if error.status in (400, 404) else 502)
            except ValueError:
                return self.reply(400)
            except (HTTPException, OSError):
                return self.reply(502)
            return self.reply(404) if payload is None else self.reply(200, payload, "application/json")

        name = "index.html" if url.path == "/" else url.path[1:]
        if not re.fullmatch(r"(?:[\w-]+/)*[\w-]+(?:\.[\w-]+)+", name):
            return self.reply(404)
        file = (self.server.dist / name).resolve()
        if not file.is_relative_to(self.server.dist) or file.suffix not in ASSETS or not file.is_file():
            return self.reply(404)
        mime = "text/javascript" if file.suffix in (".js", ".mjs") else mimetypes.guess_type(name)[0]
        if file.suffix in (".txt", ".md"):
            mime = "text/plain; charset=utf-8"
        self.reply(200, file.read_bytes(), mime or "application/octet-stream")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=5188, help="本机端口，0 表示自动分配")
    args = parser.parse_args()
    if not 0 <= args.port <= 65535:
        parser.error("端口超出范围")
    if not JAR.is_file():
        parser.error("缺少热点服务，请使用 ./start.sh 自动构建。")

    home = ROOT / ".runtime"
    if home.is_symlink() or (home / "runtime").is_symlink() or (home / "runtime/catalog.mv.db").is_symlink():
        parser.error("请使用独立的本机数据库目录。")
    home.mkdir(exist_ok=True, mode=0o700)
    with ThreadingHTTPServer(("127.0.0.1", args.port), Handler) as server:
        server.dist = (ROOT / "dist").resolve()
        with (home / "service.log").open("ab") as log, service(
                home, project="hotspot-atlas", live=True, log=log) as connect:
            client = connect(tenant="public", user="reader", subscribe=False)
            client.sources()  # 确认签名通道和数据库均已就绪。
            server.api = ReadAPI(client)
            print(f"热点图谱已启动 http://127.0.0.1:{server.server_port}/", flush=True)
            print("使用当前项目的本机数据。首次采集需要联网，按 Ctrl+C 退出。", flush=True)
            marker = home / 'gateway.pid'
            pending = home / f'gateway-{os.getpid()}.tmp'
            with pending.open('x') as out:
                out.write(str(os.getpid()))
            pending.replace(marker)
            try:
                server.serve_forever()
            finally:
                if marker.is_file() and marker.read_text().strip() == str(os.getpid()):
                    marker.unlink()


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except KeyboardInterrupt:
        pass
    except (OSError, RuntimeError) as exc:
        raise SystemExit(f"启动失败（{type(exc).__name__}），请检查端口、JDK 21 和 .runtime/service.log。") from None

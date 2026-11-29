# -*- coding: utf-8 -*-
"""chat-bridge MVP 本地 HTTP 服务（标准库，无第三方依赖）。"""
from __future__ import annotations

import argparse
import json
import mimetypes
import os
import sys
import threading
import time
import urllib.parse
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from . import __version__, calendar, config, extractor, paths, secrets
from .adapters import build_sources
from .orchestrator import RunBusy, RunManager

MAX_BODY = 4 * 1024 * 1024


class App:
    def __init__(self):
        self.cfg = config.load()
        paths.ensure_dirs()
        self.manager = RunManager()

    def source_statuses(self) -> dict:
        result = {}
        sources = build_sources(self.cfg)
        for name in ("qq", "wechat"):
            try:
                result[name] = sources[name].status()
            except Exception as exc:
                result[name] = {
                    "ready": False, "running": False, "logged_in": False,
                    "version": "", "code": "STATUS_FAILED",
                    "reason": str(exc)[:300],
                    "capabilities": {"text": True, "media": True, "history": True},
                }
        return result

    def public_config(self) -> dict:
        data = json.loads(json.dumps(self.cfg, ensure_ascii=False))
        online = data.setdefault("online", {})
        online["api_key_set"] = secrets.has_api_key()
        online["api_key_hint"] = secrets.hint()
        return data


class Handler(BaseHTTPRequestHandler):
    server_version = "chat-bridge-mvp/0.1"
    app: App = None

    def log_message(self, fmt, *args):
        sys.stderr.write("[%s] %s\n" % (time.strftime("%H:%M:%S"), fmt % args))

    # --- 基础 ---------------------------------------------------------
    def _json(self, payload, status=200):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def _error(self, message, status=400):
        self._json({"error": str(message)}, status)

    def _body(self) -> dict:
        try:
            length = int(self.headers.get("Content-Length") or 0)
        except ValueError:
            length = 0
        if length <= 0:
            return {}
        if length > MAX_BODY:
            raise ValueError("请求体过大")
        raw = self.rfile.read(length)
        try:
            data = json.loads(raw.decode("utf-8"))
        except Exception as exc:
            raise ValueError("JSON 解析失败：%s" % exc)
        return data if isinstance(data, dict) else {}

    # --- GET ----------------------------------------------------------
    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path
        query = urllib.parse.parse_qs(parsed.query)
        try:
            if path == "/api/status":
                events = calendar.list_events().get("events") or []
                return self._json({
                    "app": "chat-bridge",
                    "version": __version__,
                    "demo": bool(self.app.cfg.get("demo")),
                    "sources": self.app.source_statuses(),
                    "extract": extractor.status(self.app.cfg),
                    "paths": {
                        "config": paths.rel(paths.config_path()),
                        "secrets": paths.rel(paths.root() / "secrets.json"),
                        "outputs": paths.rel(paths.outputs()),
                    },
                    "calendar": {"count": len(events), "upcoming": calendar.upcoming(8)},
                    "run": self.app.manager.current(),
                })
            if path == "/api/config":
                return self._json({"config": self.app.public_config()})
            if path == "/api/chats":
                source = str((query.get("source") or [""])[0])
                if source not in ("qq", "wechat"):
                    return self._error("未知来源")
                adapter = build_sources(self.app.cfg)[source]
                try:
                    chats = adapter.list_chats()
                except Exception as exc:
                    code = getattr(exc, "code", "CHATS_FAILED")
                    message = getattr(exc, "message", str(exc))
                    return self._json({"error": message, "code": code}, 409)
                return self._json({"source": source, "chats": chats})
            if path.startswith("/api/run/"):
                run_id = path[len("/api/run/"):]
                run = self.app.manager.get(run_id)
                if not run:
                    return self._error("run 不存在", 404)
                return self._json({"run": run})
            if path == "/api/runs":
                return self._json({"runs": self.app.manager.list_runs()})
            if path == "/api/calendar":
                return self._json({"events": calendar.list_events().get("events") or [],
                                    "upcoming": calendar.upcoming(20)})
            if path in ("/", "/index.html"):
                return self._static("index.html")
            if path.startswith("/api/"):
                return self._error("未知接口", 404)
            return self._static(path.lstrip("/"))
        except Exception as exc:
            return self._error("请求失败：%s" % exc, 500)

    # --- POST ---------------------------------------------------------
    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
        try:
            if path == "/api/run":
                body = self._body()
                sources = body.get("sources") or ["qq", "wechat"]
                sources = [s for s in sources if s in ("qq", "wechat")]
                if not sources:
                    return self._error("至少选择一个来源")
                request = {
                    "sources": sources,
                    "chat_ids": body.get("chat_ids") or {},
                    "since": str(body.get("since") or ""),
                    "until": str(body.get("until") or ""),
                    "media": bool(body.get("media", self.app.cfg["run"]["media"])),
                    "demo": bool(body.get("demo", self.app.cfg.get("demo", True))),
                }
                try:
                    run = self.app.manager.start(request, self.app.cfg)
                except RunBusy as exc:
                    return self._error(str(exc), 409)
                return self._json({"run": run})
            if path == "/api/commit":
                body = self._body()
                run_id = str(body.get("run_id") or "")
                events = body.get("events")
                if not run_id or not isinstance(events, list) or not events:
                    return self._error("缺少 run_id 或 events")
                result = self.app.manager.commit(
                    run_id, events, bool(body.get("cleanup", True)), self.app.cfg)
                return self._json(result)
            if path == "/api/cleanup":
                body = self._body()
                run_id = str(body.get("run_id") or "")
                if not run_id:
                    return self._error("缺少 run_id")
                return self._json({"cleanup": self.app.manager.cleanup(run_id, self.app.cfg)})
            if path == "/api/config":
                body = self._body()
                new_cfg = body.get("config")
                if not isinstance(new_cfg, dict):
                    return self._error("缺少 config")
                online = new_cfg.setdefault("online", {})
                api_key = str(online.pop("api_key", "") or "").strip()
                if api_key:
                    secrets.save_api_key(api_key)
                if body.get("clear_api_key"):
                    secrets.clear_api_key()
                self.app.cfg = config.save(new_cfg)
                return self._json({"config": self.app.public_config()})
            return self._error("未知接口", 404)
        except ValueError as exc:
            return self._error(str(exc), 400)
        except Exception as exc:
            return self._error("请求失败：%s" % exc, 500)

    def do_PUT(self):
        self.do_POST()

    # --- 静态文件 -----------------------------------------------------
    def _static(self, relative: str):
        base = paths.web_dir().resolve()
        target = (base / relative).resolve()
        if target != base and base not in target.parents:
            return self._error("forbidden", 403)
        if not target.is_file():
            return self._error("not found", 404)
        data = target.read_bytes()
        ctype = mimetypes.guess_type(str(target))[0] or "application/octet-stream"
        if target.suffix == ".js":
            ctype = "application/javascript; charset=utf-8"
        elif target.suffix == ".css":
            ctype = "text/css; charset=utf-8"
        elif target.suffix == ".html":
            ctype = "text/html; charset=utf-8"
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)


def make_server(host: str, port: int, app: App) -> ThreadingHTTPServer:
    handler = type("BoundHandler", (Handler,), {"app": app})
    server = ThreadingHTTPServer((host, port), handler)
    server.daemon_threads = True
    return server


def main(argv=None):
    parser = argparse.ArgumentParser(description="chat-bridge MVP")
    parser.add_argument("--port", type=int, default=0, help="端口（默认读配置）")
    parser.add_argument("--no-open", action="store_true", help="不自动打开浏览器")
    args = parser.parse_args(argv)

    app = App()
    host = app.cfg["server"]["host"]
    port = args.port or int(app.cfg["server"]["port"])
    server = None
    for offset in range(0, 10):
        try:
            server = make_server(host, port + offset, app)
            port = port + offset
            break
        except OSError:
            continue
    if not server:
        print("端口被占用，无法启动", file=sys.stderr)
        return 2
    url = "http://%s:%d" % (host, port)
    print("chat-bridge MVP 已启动：%s" % url)
    print("按 Ctrl+C 停止")
    if not args.no_open:
        threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止")
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

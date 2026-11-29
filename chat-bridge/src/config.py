# -*- coding: utf-8 -*-
"""配置加载/保存。不保存任何 token、key、账号密码。"""
from __future__ import annotations

from copy import deepcopy

from . import paths


def _default_chats_qq():
    return [
        {"id": "qq:group:1001", "name": "项目群", "type": "group", "enabled": True},
        {"id": "qq:private:1002", "name": "班长", "type": "private", "enabled": True},
    ]


def _default_chats_wechat():
    return [
        {"id": "wechat:private:小行星", "name": "小行星", "type": "private", "enabled": True},
    ]


def default_config() -> dict:
    return {
        "version": 1,
        "server": {"host": "127.0.0.1", "port": 40700},
        "demo": True,
        "sources": {
            "qq": {
                "enabled": True,
                "mode": "qqnt_db",
                "qq_number": "",
                "db_dir": "",
                "python": "",
                "vendor_dir": "vendor/qqnt-chl",
                "export_dir": "",
                "chats": _default_chats_qq(),
            },
            "wechat": {
                "enabled": True,
                "mode": "inprocess",
                "source_dir": "vendor/wechat-src/wechat-chat-export-1.4.0",
                "python": "",
                "export_dir": "",
                "chats": _default_chats_wechat(),
            },
        },
        "run": {
            "since_days": 7,
            "media": True,
            "media_network": False,
            "extract_method": "auto",
        },
        "ollama": {
            "base_url": "http://127.0.0.1:11434",
            "model": "qwen2.5:7b",
        },
        "online": {
            "base_url": "https://api.deepseek.com",
            "model": "deepseek-chat",
        },
        "cleanup": {"raw": True, "temp": True, "screenshots": True},
    }


def _merge(base: dict, loaded: dict) -> dict:
    out = deepcopy(base)
    if not isinstance(loaded, dict):
        return out
    for key, value in loaded.items():
        if isinstance(value, dict) and isinstance(out.get(key), dict):
            out[key] = _merge(out[key], value)
        elif key in out or key in ("version", "demo"):
            out[key] = value
    return out


def normalize(cfg: dict) -> dict:
    cfg = _merge(default_config(), cfg)
    server = cfg.setdefault("server", {})
    server["host"] = "127.0.0.1"
    try:
        port = int(server.get("port") or 40700)
    except (TypeError, ValueError):
        port = 40700
    server["port"] = port if 1024 <= port <= 65535 else 40700

    for name in ("qq", "wechat"):
        src = cfg.setdefault("sources", {}).setdefault(name, {})
        src["enabled"] = bool(src.get("enabled", True))
        if name == "qq":
            if src.get("mode") not in ("qqnt_db", "qqnt_export"):
                src["mode"] = "qqnt_db"
            src["qq_number"] = str(src.get("qq_number") or "").strip()
            src["db_dir"] = str(src.get("db_dir") or "").strip()
            src["python"] = str(src.get("python") or "").strip()
            src["vendor_dir"] = str(src.get("vendor_dir") or "vendor/qqnt-chl")
            src["export_dir"] = str(src.get("export_dir") or "").strip()
        chats = src.get("chats")
        if not isinstance(chats, list):
            chats = []
        clean = []
        for chat in chats:
            if not isinstance(chat, dict):
                continue
            cid = str(chat.get("id") or "").strip()
            cname = str(chat.get("name") or "").strip()
            if not cid and cname:
                cid = "%s:private:%s" % (name, cname)
            if not cid:
                continue
            clean.append({
                "id": cid,
                "name": cname or cid,
                "type": "group" if str(chat.get("type")) == "group" else "private",
                "enabled": bool(chat.get("enabled", True)),
            })
        src["chats"] = clean

    run = cfg.setdefault("run", {})
    try:
        run["since_days"] = max(1, min(365, int(run.get("since_days") or 7)))
    except (TypeError, ValueError):
        run["since_days"] = 7
    run["media"] = bool(run.get("media", True))
    run["media_network"] = bool(run.get("media_network", False))
    if run.get("extract_method") not in ("auto", "local", "online", "rules"):
        run["extract_method"] = "auto"

    ollama = cfg.setdefault("ollama", {})
    ollama["base_url"] = str(ollama.get("base_url") or "http://127.0.0.1:11434").rstrip("/")
    ollama["model"] = str(ollama.get("model") or "qwen2.5:7b")

    online = cfg.setdefault("online", {})
    online["base_url"] = str(online.get("base_url") or "https://api.deepseek.com").rstrip("/")
    online["model"] = str(online.get("model") or "deepseek-chat")
    online.pop("api_key", None)
    online.pop("api_key_set", None)
    online.pop("api_key_hint", None)

    cleanup = cfg.setdefault("cleanup", {})
    for key in ("raw", "temp", "screenshots"):
        cleanup[key] = bool(cleanup.get(key, True))

    cfg["demo"] = bool(cfg.get("demo", True))
    return cfg


def load() -> dict:
    data = paths.read_json(paths.config_path(), None)
    if not isinstance(data, dict):
        cfg = default_config()
        save(cfg)
        return cfg
    return normalize(data)


def save(cfg: dict) -> dict:
    cfg = normalize(cfg)
    paths.write_json(paths.config_path(), cfg)
    return cfg

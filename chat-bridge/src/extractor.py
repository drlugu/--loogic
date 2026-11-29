# -*- coding: utf-8 -*-
"""抽取入口：按配置模式运行，并注入本地/在线能力。"""
from __future__ import annotations

from . import chat_extract, online_llm, secrets


def _mode(cfg: dict) -> str:
    method = str((cfg.get("run") or {}).get("extract_method") or "auto")
    return method if method in ("auto", "local", "online", "rules") else "auto"


def run(conversations: list[dict], cfg: dict, since: str = "", until: str = "") -> dict:
    mode = _mode(cfg)
    ollama = cfg.get("ollama") or {}
    if ollama.get("base_url"):
        chat_extract.OLLAMA_URL = str(ollama["base_url"]).rstrip("/")
    if ollama.get("model"):
        chat_extract.OLLAMA_MODEL = str(ollama["model"])

    online_fn = None
    if mode in ("auto", "online"):
        api_key = secrets.load_api_key()
        online_fn = lambda messages: online_llm.extract_rows(messages, cfg, api_key)

    result = chat_extract.extract(
        conversations, since=since, until=until, mode=mode, online_fn=online_fn
    )
    result["mode"] = mode
    result["online_key_set"] = secrets.has_api_key()
    return result


def status(cfg: dict) -> dict:
    models = []
    try:
        models = chat_extract._ollama_models()
    except Exception:
        pass
    online = cfg.get("online") or {}
    return {
        "mode": _mode(cfg),
        "local": {
            "ready": bool(models),
            "models": models[:8],
            "model": (cfg.get("ollama") or {}).get("model") or "qwen2.5:7b",
        },
        "online": {
            "ready": secrets.has_api_key(),
            "base_url": str(online.get("base_url") or "https://api.deepseek.com"),
            "model": str(online.get("model") or "deepseek-chat"),
            "hint": secrets.hint(),
        },
    }

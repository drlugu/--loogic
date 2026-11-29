# -*- coding: utf-8 -*-
"""OpenAI 兼容的在线模型客户端（只依赖标准库）。"""
from __future__ import annotations

import json
import urllib.error
import urllib.request

from . import chat_extract


class OnlineError(RuntimeError):
    pass


def _endpoint(cfg: dict) -> tuple[str, str]:
    online = (cfg or {}).get("online") or {}
    base = str(online.get("base_url") or "https://api.deepseek.com").strip().rstrip("/")
    model = str(online.get("model") or "deepseek-chat").strip()
    return base, model


def chat(messages: list[dict], cfg: dict, api_key: str, timeout: float = 90.0) -> str:
    if not api_key:
        raise OnlineError("尚未配置 API Key")
    base, model = _endpoint(cfg)
    url = base + "/chat/completions"
    payload = {
        "model": model,
        "messages": messages,
        "temperature": 0.1,
        "max_tokens": 1400,
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": "Bearer " + api_key,
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        detail = ""
        try:
            raw = exc.read().decode("utf-8", errors="replace")
            parsed = json.loads(raw)
            detail = str((parsed.get("error") or {}).get("message") or raw)[:240]
        except Exception:
            detail = str(exc)
        raise OnlineError("API HTTP %s：%s" % (exc.code, detail))
    except urllib.error.URLError as exc:
        raise OnlineError("API 连接失败：%s" % exc.reason)
    except Exception as exc:
        raise OnlineError("API 调用失败：%s" % exc)
    try:
        return str(body["choices"][0]["message"]["content"] or "")
    except (KeyError, IndexError, TypeError):
        raise OnlineError("API 返回格式不正确")


def extract_rows(messages: list[dict], cfg: dict, api_key: str):
    system, user = chat_extract._prompt(messages)
    raw = chat(
        [{"role": "system", "content": system},
         {"role": "user", "content": user}],
        cfg, api_key,
    )
    data = chat_extract._parse_json(raw)
    rows = data.get("events") if isinstance(data, dict) else data
    if not isinstance(rows, list):
        rows = []
    _, model = _endpoint(cfg)
    return rows, "api:" + model

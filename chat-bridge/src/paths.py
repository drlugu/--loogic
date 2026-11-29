# -*- coding: utf-8 -*-
"""路径与小工具：全部以 chat-bridge 根目录为基准。"""
from __future__ import annotations

import json
import os
import re
import time
import uuid
from pathlib import Path


def root() -> Path:
    env = os.environ.get("CHAT_BRIDGE_ROOT")
    if env:
        return Path(env).expanduser().resolve()
    return Path(__file__).resolve().parent.parent


def code_root() -> Path:
    """代码/静态资源所在目录；不随数据目录（CHAT_BRIDGE_ROOT）变化。"""
    return Path(__file__).resolve().parent.parent


def outputs() -> Path:
    return root() / "outputs"


def export_root() -> Path:
    return outputs() / "chat-exports"


def shot_root() -> Path:
    return outputs() / "chat-screenshots"


def timetable_dir() -> Path:
    return outputs() / "timetable"


def web_dir() -> Path:
    return code_root() / "web"


def config_path() -> Path:
    return root() / "config.json"


def vendor_dir() -> Path:
    return code_root() / "vendor"


def ensure_dirs() -> None:
    for path in (outputs(), export_root(), shot_root(), timetable_dir()):
        path.mkdir(parents=True, exist_ok=True)


def read_json(path, default=None):
    try:
        with open(path, "r", encoding="utf-8") as fh:
            return json.load(fh)
    except (OSError, ValueError):
        return default


def write_json(path, data) -> None:
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    with open(tmp, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def now_iso() -> str:
    return time.strftime("%Y-%m-%d %H:%M:%S")


def new_id(prefix: str = "run") -> str:
    stamp = time.strftime("%Y%m%d-%H%M%S")
    return "%s-%s-%s" % (prefix, stamp, uuid.uuid4().hex[:6])


def safe_name(text: str, maxlen: int = 60) -> str:
    s = re.sub(r'[<>:"/\\|?*\x00-\x1f]', "_", str(text or ""))
    s = re.sub(r"\s+", "_", s).strip(" ._")
    if not s:
        s = "chat"
    reserved = {"CON", "PRN", "AUX", "NUL"} | {"COM%d" % i for i in range(1, 10)} | \
               {"LPT%d" % i for i in range(1, 10)}
    if s.upper() in reserved:
        s = "_" + s
    return s[:maxlen]


def rel(path) -> str:
    try:
        return str(Path(path).resolve().relative_to(root()))
    except Exception:
        return str(path)

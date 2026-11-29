# -*- coding: utf-8 -*-
"""微信来源：进程内复用上游 exporter_core，不再走 CLI 子进程。

依赖未安装时只报明确错误，不假装成功。
"""
from __future__ import annotations

import importlib
import os
import subprocess
import sys
from pathlib import Path

from .. import paths
from ..chat_import import parse_file
from .base import AdapterError, ChatSource, status_payload

WEIXIN_EXES = (
    r"C:\Program Files\Tencent\Weixin\Weixin.exe",
    r"C:\Program Files\Tencent\WeChat\WeChat.exe",
    r"C:\Program Files (x86)\Tencent\WeChat\WeChat.exe",
    r"D:\Weixin\Weixin.exe",
)


def _file_version(path: str) -> str:
    if not path or not Path(path).is_file() or os.name != "nt":
        return ""
    try:
        out = subprocess.run(
            ["powershell", "-NoProfile", "-Command",
             "(Get-Item -LiteralPath '%s').VersionInfo.FileVersion" % path.replace("'", "''")],
            capture_output=True, text=True, timeout=8,
        )
        return (out.stdout or "").strip()
    except Exception:
        return ""


def _version_tuple(text: str) -> tuple:
    parts = []
    for node in str(text or "").split("."):
        try:
            parts.append(int(node))
        except ValueError:
            break
    return tuple(parts)


def _wechat_running() -> bool:
    try:
        out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq Weixin.exe"],
                             capture_output=True, text=True, timeout=8)
        if "Weixin.exe" in (out.stdout or ""):
            return True
        out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq WeChat.exe"],
                             capture_output=True, text=True, timeout=8)
        return "WeChat.exe" in (out.stdout or "")
    except Exception:
        return False


def _find_exe() -> str:
    for path in WEIXIN_EXES:
        if Path(path).is_file():
            return path
    return ""


class WeChatSource(ChatSource):
    name = "wechat"

    def __init__(self, cfg: dict):
        self.cfg = cfg or {}

    def _source_dir(self) -> Path:
        raw = str(self.cfg.get("source_dir") or "").strip()
        if not raw:
            raw = "vendor/wechat-src/wechat-chat-export-1.4.0"
        path = Path(raw).expanduser()
        if not path.is_absolute():
            path = paths.root() / path
        return path.resolve()

    def _python(self) -> str:
        raw = str(self.cfg.get("python") or "").strip()
        if raw and Path(raw).expanduser().is_file():
            return str(Path(raw).expanduser())
        return sys.executable

    def status(self) -> dict:
        exe = _find_exe()
        version = _file_version(exe) or "未检测到"
        running = _wechat_running()
        source_dir = self._source_dir()
        cli = source_dir / "cli.py"
        if not exe:
            return status_payload(False, running=running, version="", code="WECHAT_NOT_INSTALLED",
                                  reason="未找到微信；当前 MVP 可先用演示数据")
        if _version_tuple(version) and _version_tuple(version) < (4, 1, 12):
            return status_payload(False, running=running, version=version,
                                  code="WECHAT_VERSION_UNSUPPORTED",
                                  reason="微信 %s 低于 4.1.12，上游导出器不支持" % version)
        if not running:
            return status_payload(False, running=False, version=version, code="WECHAT_NOT_RUNNING",
                                  reason="微信未运行；请登录并保持后台运行")
        if not cli.is_file():
            return status_payload(False, running=running, version=version, code="WECHAT_CLI_MISSING",
                                  reason="缺少上游源码：%s" % cli)
        return status_payload(True, running=True, logged_in=True, version=version,
                              reason="微信 %s 已就绪" % version)

    def list_chats(self) -> list[dict]:
        return [{"id": c["id"], "name": c["name"], "type": c["type"]}
                for c in self.cfg.get("chats") or []]

    def _load_exporter(self):
        source_dir = self._source_dir()
        if not (source_dir / "exporter_core.py").is_file():
            raise AdapterError("WECHAT_CLI_MISSING", "缺少 exporter_core.py：%s" % source_dir)
        text = str(source_dir)
        if text not in sys.path:
            sys.path.insert(0, text)
        try:
            return importlib.import_module("exporter_core")
        except Exception as exc:
            raise AdapterError("WECHAT_DEPS_MISSING",
                               "微信依赖未安装或不可用：%s（请在 %s 下安装 requirements.txt）"
                               % (exc, source_dir))

    def fetch(self, chats, since, until, media=False, out_dir=None) -> dict:
        exporter = self._load_exporter()
        base = Path(out_dir or (paths.export_root() / "wechat"))
        base.mkdir(parents=True, exist_ok=True)
        conversations, errors = [], []
        for chat in chats or []:
            name = str(chat.get("name") or "").strip()
            if not name:
                continue
            target = base / paths.safe_name(name)
            try:
                result = exporter.export_chat(
                    name,
                    out_root=str(target),
                    progress=lambda msg: None,
                    export_images=bool(media),
                    export_files=False,
                    export_voices=False,
                    export_videos=False,
                    transcribe_voices=False,
                    db_dir=None,
                )
                json_path = Path(str(result.get("json") or ""))
                if not json_path.is_file():
                    candidates = list(target.rglob("chat_full_parsed.json"))
                    if not candidates:
                        raise AdapterError("WECHAT_NO_OUTPUT", "导出完成但没有 chat_full_parsed.json")
                    json_path = candidates[0]
                parsed = parse_file(json_path.name, json_path.read_bytes(), "微信")
                for conv in parsed.get("conversations") or []:
                    conv["source"] = "微信"
                    conv["type"] = "群聊" if str(conv.get("type")) in ("群聊", "group") else "私聊"
                    conv["id"] = "wechat:%s:%s" % ("group" if conv["type"] == "群聊" else "private", conv["name"])
                    conversations.append(conv)
            except AdapterError as exc:
                errors.append({"chat": name, "code": exc.code, "error": exc.message})
            except Exception as exc:
                errors.append({"chat": name, "code": "WECHAT_EXPORT_FAILED",
                               "error": "%s: %s" % (type(exc).__name__, exc)})
        return {
            "conversations": conversations,
            "errors": errors,
            "artifacts": [str(base)],
            "media_report": {"total": 0, "matched": 0, "missing": 0},
        }

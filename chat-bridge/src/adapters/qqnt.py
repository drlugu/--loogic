# -*- coding: utf-8 -*-
"""QQ 来源（MVP）。

当前阶段：
- 检测 QQNT 版本/数据目录/导出工具；
- 支持读取 QQNT_CHLExport 的导出目录（c2c/group JSON），用于真实数据；
- 本地库自动解密在 M1 接入，不在 MVP 里假装成功。
"""
from __future__ import annotations

import json
import os
import subprocess
from pathlib import Path

from .base import AdapterError, ChatSource, status_payload

QQ_EXES = tuple(p for p in (
    os.environ.get("QQNT_PATH", ""),
    r"C:\Program Files\Tencent\QQNT\QQ.exe",
    r"C:\Program Files (x86)\Tencent\QQNT\QQ.exe",
) if p)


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


def _qq_running() -> bool:
    try:
        out = subprocess.run(["tasklist", "/FI", "IMAGENAME eq QQ.exe"],
                             capture_output=True, text=True, timeout=8)
        return "QQ.exe" in (out.stdout or "")
    except Exception:
        return False


def _find_exe() -> str:
    for path in QQ_EXES:
        if Path(path).is_file():
            return path
    return ""


def _find_db_dirs(qq_number: str = "") -> list[str]:
    base = Path(os.path.expanduser("~")) / "Documents" / "Tencent Files"
    if not base.is_dir():
        return []
    result = []
    for account in base.iterdir():
        if not account.is_dir():
            continue
        if qq_number and account.name != str(qq_number):
            continue
        db_dir = account / "nt_qq" / "nt_db"
        if db_dir.is_dir():
            result.append(str(db_dir))
    return result


def _flatten_contents(contents) -> str:
    parts = []
    for item in contents or []:
        if isinstance(item, (list, tuple)) and len(item) >= 2:
            label, text = str(item[0] or ""), str(item[1] or "")
            if label == "[文本]":
                parts.append(text)
            elif text:
                parts.append("%s %s" % (label, text))
            else:
                parts.append(label)
        elif item:
            parts.append(str(item))
    return " ".join(part for part in parts if part).strip()


def parse_export_dir(path: str, since: str = "", until: str = "") -> list[dict]:
    """解析 QQNT_CHLExport 输出：c2c/*.json + group/*.json。"""
    base = Path(path).expanduser()
    if not base.is_dir():
        raise AdapterError("QQ_EXPORT_DIR", "导出目录不存在：%s" % base)
    conversations = []
    for kind in ("c2c", "group"):
        folder = base / kind
        if not folder.is_dir():
            continue
        for json_path in sorted(folder.glob("*.json")):
            try:
                rows = json.loads(json_path.read_text(encoding="utf-8"))
            except Exception:
                continue
            if not isinstance(rows, list):
                continue
            messages = []
            for row in rows:
                if not isinstance(row, dict):
                    continue
                day = str(row.get("time") or "")[:10].replace("/", "-")
                if since and day and day < since:
                    continue
                if until and day and day > until:
                    continue
                text = _flatten_contents(row.get("contents"))
                if not text:
                    continue
                if kind == "c2c":
                    sender = "我" if str(row.get("direction")) == "发" else json_path.stem
                else:
                    sender = str(row.get("sender") or row.get("sender_qq") or "未知")
                messages.append({"sender": sender, "time": str(row.get("time") or ""), "text": text})
            if messages:
                conversations.append({
                    "id": "qq:%s:%s" % (kind, json_path.stem),
                    "name": json_path.stem,
                    "source": "QQ",
                    "type": "群聊" if kind == "group" else "私聊",
                    "messages": messages,
                })
    return conversations


class QQNTSource(ChatSource):
    name = "qq"

    def __init__(self, cfg: dict):
        self.cfg = cfg or {}

    def status(self) -> dict:
        exe = _find_exe()
        version = _file_version(exe)
        running = _qq_running()
        db_dirs = _find_db_dirs(str(self.cfg.get("qq_number") or ""))
        export_dir = str(self.cfg.get("export_dir") or "").strip()
        if export_dir and Path(export_dir).expanduser().is_dir():
            return status_payload(
                ready=True, running=running, logged_in=True, version=version,
                reason="已配置 QQNT_CHLExport 导出目录，可直接读取",
                capabilities={"text": True, "media": True, "history": True},
            )
        if not exe:
            return status_payload(False, running=False, version="", code="QQ_NOT_INSTALLED",
                                  reason="未找到 QQNT，请确认已安装新版 QQ")
        reason = "已检测到 QQNT %s" % (version or "?")
        if not running:
            reason += "，QQ 未运行"
        if not db_dirs:
            reason += "，未找到 nt_db 数据目录"
        reason += "；本地库自动解密将在 M1 接入，当前可配置导出目录或使用演示数据"
        return status_payload(False, running=running, version=version, code="QQNT_M1",
                              reason=reason)

    def list_chats(self) -> list[dict]:
        return [{"id": c["id"], "name": c["name"], "type": c["type"]}
                for c in self.cfg.get("chats") or []]

    def fetch(self, chats, since, until, media=False, out_dir=None) -> dict:
        export_dir = str(self.cfg.get("export_dir") or "").strip()
        if not export_dir:
            raise AdapterError("QQNT_M1", "MVP 暂未接入 QQNT 本地库自动解密；请配置 QQNT_CHLExport 导出目录，或使用演示数据")
        conversations = parse_export_dir(export_dir, since, until)
        wanted = {str(chat.get("id")) for chat in chats or []}
        if wanted:
            names = {str(chat.get("name")) for chat in chats}
            conversations = [c for c in conversations if c["id"] in wanted or c["name"] in names]
        return {"conversations": conversations, "errors": [], "artifacts": [],
                "media_report": {"total": 0, "matched": 0, "missing": 0}}

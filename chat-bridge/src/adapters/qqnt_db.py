# -*- coding: utf-8 -*-
"""QQNT 本地库来源：qq_dump_db 解密 + worker 查询，不经 QCE/NapCat 注入。"""
from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from .. import paths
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


def _auto_db_dir(qq_number: str) -> Path | None:
    if not qq_number:
        return None
    path = Path(os.path.expanduser("~")) / "Documents" / "Tencent Files" / str(qq_number) / "nt_qq" / "nt_db"
    return path if path.is_dir() else None


class QQNTDBSource(ChatSource):
    name = "qq"
    _list_cache = {}

    def __init__(self, cfg: dict):
        self.cfg = cfg or {}

    # --- 路径 ---------------------------------------------------------
    def _qq_number(self) -> str:
        return str(self.cfg.get("qq_number") or "").strip()

    def _db_dir(self) -> Path | None:
        raw = str(self.cfg.get("db_dir") or "").strip()
        if raw:
            path = Path(raw).expanduser()
            return path if path.is_dir() else None
        return _auto_db_dir(self._qq_number())

    def _vendor(self) -> Path:
        raw = str(self.cfg.get("vendor_dir") or "vendor/qqnt-chl").strip()
        path = Path(raw).expanduser()
        return path if path.is_absolute() else (paths.root() / path)

    def _python(self) -> str:
        raw = str(self.cfg.get("python") or "").strip()
        if raw and Path(raw).expanduser().is_file():
            return str(Path(raw).expanduser())
        env_py = os.environ.get("CHAT_BRIDGE_WORKER_PYTHON", "").strip()
        if env_py and Path(env_py).expanduser().is_file():
            return str(Path(env_py).expanduser())
        for candidate in (shutil.which("python3"), shutil.which("python"), sys.executable):
            if candidate and Path(candidate).is_file():
                return candidate
        return sys.executable

    def _worker(self) -> Path:
        return paths.root() / "scripts" / "qqnt_worker.py"

    def _pic_source(self, db_dir: Path) -> Path:
        return db_dir.parent / "nt_data" / "Pic"

    def _manual_path(self) -> Path:
        return paths.export_root() / "qqnt-manual" / "qqnt.json"

    def _load_manual(self) -> dict | None:
        path = self._manual_path()
        if not path.is_file():
            return None
        try:
            data = json.loads(path.read_text(encoding="utf-8"))
        except Exception:
            return None
        return data if isinstance(data, dict) else None

    # --- 状态 ---------------------------------------------------------
    def status(self) -> dict:
        exe = _find_exe()
        version = _file_version(exe)
        running = _qq_running()
        qq_number = self._qq_number()
        db_dir = self._db_dir()
        vendor = self._vendor()
        worker = self._worker()
        python = self._python()
        exe_dump = vendor / "qq_dump_db" / "qq_dump_db.exe"

        export_dir = str(self.cfg.get("export_dir") or "").strip()
        if export_dir and Path(export_dir).expanduser().is_dir():
            return status_payload(True, running=running, version=version,
                                  reason="已配置 QQNT_CHLExport 导出目录，可直接读取")
        if self._manual_path().is_file():
            return status_payload(True, running=running, logged_in=True, version=version,
                                  reason="已检测到手动导出文件 outputs/chat-exports/qqnt-manual/qqnt.json")

        if not qq_number:
            return status_payload(False, running=running, version=version,
                                  code="QQ_NUMBER_MISSING",
                                  reason="未填写 QQ 号；真实 QQNT 抓取需要测试小号")
        if not exe:
            return status_payload(False, running=False, version="", code="QQ_NOT_INSTALLED",
                                  reason="未找到 QQNT")
        if not running:
            return status_payload(False, running=False, version=version,
                                  code="QQ_NOT_RUNNING",
                                  reason="QQ 未运行；请登录测试小号 %s" % qq_number)
        if db_dir is None:
            return status_payload(False, running=True, version=version,
                                  code="QQ_DB_MISSING",
                                  reason="未找到 %s 的 nt_db；请确认已登录该账号或填写数据库目录" % qq_number)
        nt_msg = db_dir / "nt_msg.db"
        if nt_msg.is_file():
            try:
                if time.time() - nt_msg.stat().st_mtime > 3600:
                    return status_payload(
                        False, running=running, logged_in=False, version=version,
                        code="QQ_LOGIN_STALE",
                        reason="测试小号 %s 的数据库最近没有写入；请先登录该号，再刷新会话" % qq_number,
                    )
            except OSError:
                pass
        if not worker.is_file():
            return status_payload(False, running=True, version=version,
                                  code="QQ_WORKER_MISSING",
                                  reason="缺少 scripts/qqnt_worker.py")
        if not exe_dump.is_file():
            return status_payload(False, running=True, version=version,
                                  code="QQ_DUMP_MISSING",
                                  reason="缺少 vendor/qqnt-chl/qq_dump_db/qq_dump_db.exe")
        return status_payload(
            True, running=True, logged_in=True, version=version,
            reason="QQNT %s · 测试小号 %s · 本地库模式" % (version or "?", qq_number),
            capabilities={"text": True, "media": True, "history": True},
        )

    # --- 列表 ---------------------------------------------------------
    def list_chats(self) -> list[dict]:
        qq = self._qq_number()
        manual = self._load_manual()
        if manual:
            chats = []
            for conv in manual.get("conversations") or []:
                if not conv.get("id"):
                    continue
                chats.append({
                    "id": conv["id"],
                    "name": conv.get("name") or conv["id"],
                    "type": "group" if str(conv.get("type")) == "群聊" else "private",
                })
            if chats:
                return chats
        status = self.status()
        if not status.get("ready"):
            raise AdapterError(status.get("code") or "QQ_NOT_READY",
                               status.get("reason") or "QQ 来源未就绪")
        cache = self._list_cache.get(qq)
        if cache and time.time() - cache[0] < 300:
            return [dict(item) for item in cache[1]]
        result = self._run_worker("list", out=None, since="", until="", chats=None)
        chats = result.get("chats") or []
        self._list_cache[qq] = (time.time(), chats)
        return [dict(item) for item in chats]

    # --- 导出 ---------------------------------------------------------
    def fetch(self, chats, since, until, media=False, out_dir=None) -> dict:
        manual = self._load_manual()
        if manual:
            conversations = []
            for conv in manual.get("conversations") or []:
                item = dict(conv)
                item["source"] = "QQ"
                item.setdefault("type", "私聊")
                conversations.append(item)
            return {
                "conversations": conversations,
                "errors": [],
                "artifacts": [str(self._manual_path().parent)],
                "media_report": manual.get("media_report") or {},
            }
        base = Path(out_dir or (paths.export_root() / "qq"))
        base.mkdir(parents=True, exist_ok=True)
        chat_ids = [str(chat.get("id")) for chat in chats or [] if chat.get("id")]
        if not chat_ids:
            raise AdapterError("QQ_NO_CHATS", "没有选中的 QQ 会话")
        chats_file = base / "chats.json"
        chats_file.write_text(json.dumps(chat_ids, ensure_ascii=False), encoding="utf-8")
        result = self._run_worker(
            "export", out=str(base / "qqnt.json"), since=since, until=until,
            chats=str(chats_file), media_out=str(base / "media"),
        )
        conversations = []
        for conv in result.get("conversations") or []:
            conv["source"] = "QQ"
            conv.setdefault("type", "私聊")
            conversations.append(conv)
        errors = [{"chat": c.get("name"), "code": "QQ_CHAT_FAILED", "error": c.get("error")}
                  for c in conversations if c.get("error")]
        return {
            "conversations": conversations,
            "errors": errors,
            "artifacts": [str(base)],
            "media_report": result.get("media_report") or {},
        }

    # --- worker -------------------------------------------------------
    def _run_worker(self, mode: str, out, since: str, until: str,
                    chats=None, media_out=None) -> dict:
        qq = self._qq_number()
        db_dir = self._db_dir()
        if db_dir is None:
            raise AdapterError("QQ_DB_MISSING", "未找到 nt_db")
        worker = self._worker()
        vendor = self._vendor()
        if out:
            out_path = Path(out)
        else:
            fd, name = tempfile.mkstemp(prefix="qqnt-list-", suffix=".json")
            os.close(fd)
            out_path = Path(name)
        cmd = [
            self._python(), str(worker),
            "--mode", mode,
            "--qq", qq,
            "--db-dir", str(db_dir),
            "--vendor", str(vendor),
            "--out", str(out_path),
        ]
        if mode == "export":
            cmd.extend(["--since", since or "", "--until", until or ""])
            if chats:
                cmd.extend(["--chats-file", str(chats)])
            if media_out:
                cmd.extend(["--media-out", str(media_out)])
            cmd.extend(["--pic-source", str(self._pic_source(db_dir))])
        try:
            result = subprocess.run(
                cmd, capture_output=True, text=True, encoding="utf-8",
                errors="replace", timeout=900,
            )
        except subprocess.TimeoutExpired:
            raise AdapterError("QQ_WORKER_TIMEOUT", "QQNT 读取超时（900 秒）")
        except Exception as exc:
            raise AdapterError("QQ_WORKER_FAILED", "无法启动 worker：%s" % exc)
        if result.returncode != 0:
            detail = (result.stderr or result.stdout or "").strip()[-500:]
            raise AdapterError("QQ_WORKER_FAILED", "QQNT 读取失败：%s" % detail)
        try:
            data = json.loads(out_path.read_text(encoding="utf-8"))
        except Exception as exc:
            raise AdapterError("QQ_WORKER_OUTPUT", "worker 输出无法解析：%s" % exc)
        finally:
            if mode == "list":
                try:
                    out_path.unlink()
                except OSError:
                    pass
        return data

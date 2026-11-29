# -*- coding: utf-8 -*-
"""白名单清理：只删导出目录/截图/微信临时缓存。

绝不删除微信原始库、项目源码、日历、配置或任意用户目录。
"""
from __future__ import annotations

import os
import shutil
from pathlib import Path

from . import paths

TEMP = Path(os.environ.get("TEMP") or os.environ.get("TMP") or "/tmp")
TEMP_SENSITIVE = TEMP / "wechat-chat-export-sensitive"
TEMP_LEGACY_DB = TEMP / "wechatauto_db"
TEMP_LEGACY_KEYS = TEMP / "wechatauto_keys"
DOWNLOADS = Path(os.path.expanduser("~")) / "Downloads"
WECHAT_DATA_MARKERS = (".wechat", "xwechat_files", "Tencent Files", "wechatauto_db")
PROTECTED_DIRS = ("vendor", "src", "web", "docs", "tests", "scripts", ".git")


def _resolved(value) -> Path:
    return Path(str(value)).expanduser().resolve()


def _under(child: Path, parent: Path) -> bool:
    try:
        child.relative_to(parent)
        return True
    except ValueError:
        return False


def _is_protected(path: Path) -> bool:
    text = str(path)
    if any(marker in text for marker in WECHAT_DATA_MARKERS):
        return True
    for name in PROTECTED_DIRS:
        base = (paths.root() / name).resolve()
        if path == base or _under(path, base):
            return True
    if path == paths.config_path().resolve():
        return True
    if _under(path, paths.timetable_dir().resolve()):
        return True
    if path == paths.export_root().resolve() or path == paths.shot_root().resolve():
        return True
    return False


def _allowed(path: Path, include_screenshots: bool) -> bool:
    if _under(path, paths.export_root().resolve()):
        return True
    if _under(path, paths.shot_root().resolve()):
        return True
    if include_screenshots and _under(path, DOWNLOADS.resolve()):
        return path.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp") and \
            path.name.lower().startswith(("qce-", "wechat-", "chat-"))
    return False


def _remove(path: Path) -> int:
    if not path.exists() and not path.is_symlink():
        return 0
    if path.is_dir() and not path.is_symlink():
        total = 0
        for item in path.rglob("*"):
            try:
                if item.is_file():
                    total += item.stat().st_size
            except OSError:
                pass
        shutil.rmtree(path)
        return total
    size = path.stat().st_size if path.is_file() else 0
    path.unlink()
    return size


def _clean_temp(include_temp: bool):
    freed, deleted, errors = 0, [], []
    if not include_temp:
        return freed, deleted, errors
    for base in (TEMP_SENSITIVE, TEMP_LEGACY_DB, TEMP_LEGACY_KEYS):
        if not base.exists():
            continue
        try:
            freed += _remove(base)
            deleted.append(str(base))
        except Exception as exc:
            errors.append("%s：%s" % (base, exc))
    return freed, deleted, errors


def cleanup(paths_in, include_temp: bool = True, include_screenshots: bool = True,
            dry_run: bool = False) -> dict:
    if isinstance(paths_in, str):
        paths_in = [paths_in]
    freed = 0
    deleted, refused, errors = [], [], []
    for raw in paths_in or []:
        if not str(raw).strip():
            continue
        try:
            target = _resolved(raw)
        except Exception as exc:
            refused.append({"path": str(raw), "reason": "路径无法解析：%s" % exc})
            continue
        if _is_protected(target):
            refused.append({"path": str(target),
                            "reason": "受保护路径（源码/日历/配置/微信原始库），拒绝删除"})
            continue
        if not _allowed(target, include_screenshots):
            refused.append({"path": str(target),
                            "reason": "只允许 outputs/chat-exports、outputs/chat-screenshots 或 Downloads 截图"})
            continue
        if dry_run:
            deleted.append(str(target))
            continue
        try:
            freed += _remove(target)
            deleted.append(str(target))
        except Exception as exc:
            errors.append("%s：%s" % (target, exc))
    temp_freed, temp_deleted, temp_errors = _clean_temp(include_temp)
    freed += temp_freed
    deleted.extend(temp_deleted)
    errors.extend(temp_errors)
    return {
        "ok": not errors and not refused,
        "deleted": deleted,
        "refused": refused,
        "errors": errors,
        "freed_bytes": freed,
        "freed_mb": round(freed / (1024 * 1024), 2),
        "dry_run": dry_run,
    }

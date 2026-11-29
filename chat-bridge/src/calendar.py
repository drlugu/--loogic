# -*- coding: utf-8 -*-
"""日历桥接：复用本体 timetable_store 的存储/去重/冲突逻辑。"""
from __future__ import annotations

import os
from datetime import date, datetime

from . import paths

UI_KEYS = {"id", "conflicts", "selected", "_selected"}


def _store():
    # timetable_store 在调用时读取 DH_TIMETABLE_DIR，这里每次指向当前根目录。
    os.environ["DH_TIMETABLE_DIR"] = str(paths.timetable_dir())
    from . import timetable_store
    return timetable_store


def list_events() -> dict:
    return _store().list_payload()


def month_payload(month: str = "") -> dict:
    return _store().month_payload(month)


def commit(events: list[dict]) -> dict:
    store = _store()
    clean = []
    for row in events or []:
        if not isinstance(row, dict):
            continue
        clean.append({k: v for k, v in row.items()
                      if not str(k).startswith("_") and k not in UI_KEYS})
    result = store.import_events(clean)
    for event in result.get("added", []):
        try:
            event["conflicts"] = store.conflicts_for(event, exclude_id=event.get("id"))
        except Exception:
            event["conflicts"] = []
    return result


def conflicts_for(event: dict) -> list[dict]:
    try:
        return _store().conflicts_for(event)
    except Exception:
        return []


def upcoming(limit: int = 8) -> list[dict]:
    try:
        rows = list_events().get("events") or []
    except Exception:
        return []
    now = datetime.now()

    def starts(row):
        text = row.get("start") or (row.get("date") or "") + "T00:00"
        try:
            return datetime.fromisoformat(text)
        except ValueError:
            return datetime.max

    future = [row for row in rows if starts(row) >= now]
    future.sort(key=starts)
    return future[:limit]

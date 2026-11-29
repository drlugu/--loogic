# -*- coding: utf-8 -*-
"""timetable_store.py —— 日历 / 待办的事件存储、冲突检测、月/日查询。

数据文件：outputs/timetable/events.json（可用 DH_TIMETABLE_DIR 覆盖目录）。
时间一律用本机 naive ISO：YYYY-MM-DDTHH:MM。
全天事件用 date/end_date（含首尾两天），冲突只在同日历类型内判断。
"""
from __future__ import annotations

import calendar
import json
import os
import threading
import uuid
from datetime import date, datetime, timedelta

ROOT = os.environ.get("CHAT_BRIDGE_ROOT") or os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
_LOCK = threading.RLock()
_REPEATS = {"none", "daily", "weekly", "monthly"}


class TimetableError(ValueError):
    pass


def _data_dir() -> str:
    d = os.environ.get("DH_TIMETABLE_DIR") or os.path.join(ROOT, "outputs", "timetable")
    os.makedirs(d, exist_ok=True)
    return d


def _path() -> str:
    return os.path.join(_data_dir(), "events.json")


def _now() -> str:
    return datetime.now().replace(microsecond=0).isoformat(timespec="minutes")


def _parse_dt(value, field: str = "时间") -> datetime:
    s = str(value or "").strip()
    if not s:
        raise TimetableError("%s不能为空" % field)
    s = s.replace("/", "-")
    for fmt in ("%Y-%m-%dT%H:%M:%S", "%Y-%m-%dT%H:%M", "%Y-%m-%d %H:%M:%S",
                "%Y-%m-%d %H:%M", "%Y-%m-%d"):
        try:
            return datetime.strptime(s, fmt)
        except ValueError:
            pass
    try:
        return datetime.fromisoformat(s)
    except ValueError:
        raise TimetableError("%s格式不对：%s（要 YYYY-MM-DDTHH:MM）" % (field, s))


def _parse_date(value, field: str = "日期") -> date:
    s = str(value or "").strip()
    if not s:
        raise TimetableError("%s不能为空" % field)
    try:
        return datetime.strptime(s.replace("/", "-")[:10], "%Y-%m-%d").date()
    except ValueError:
        raise TimetableError("%s格式不对：%s" % (field, s))


def _iso(dt: datetime) -> str:
    return dt.replace(second=0, microsecond=0).isoformat(timespec="minutes")


def _bounds(ev: dict):
    """返回 (start, end, all_day)。全天事件 end 是最后一天 24:00 的边界。"""
    if ev.get("all_day"):
        d = _parse_date(ev.get("date") or ev.get("start"), "开始日期")
        e = _parse_date(ev.get("end_date") or ev.get("end") or d, "结束日期")
        if e < d:
            raise TimetableError("结束日期不能早于开始日期")
        return datetime.combine(d, datetime.min.time()), datetime.combine(e + timedelta(days=1), datetime.min.time()), True
    s = _parse_dt(ev.get("start"), "开始时间")
    e = _parse_dt(ev.get("end"), "结束时间")
    if e <= s:
        raise TimetableError("结束时间必须晚于开始时间")
    return s, e, False


def _summary(ev: dict) -> dict:
    return {
        "id": ev.get("id"),
        "title": ev.get("title"),
        "all_day": bool(ev.get("all_day")),
        "start": ev.get("start"),
        "end": ev.get("end"),
        "date": ev.get("date"),
        "end_date": ev.get("end_date"),
        "location": ev.get("location", ""),
        "participants": ev.get("participants", ""),
        "shared_with": ev.get("shared_with", ""),
        "calendar": ev.get("calendar", ""),
        "repeat": ev.get("repeat", "none"),
        "remind_minutes": ev.get("remind_minutes", 0),
        "important": bool(ev.get("important")),
    }


def _normalize(raw: dict, existing: dict | None = None, touch: bool = True) -> dict:
    if not isinstance(raw, dict):
        raise TimetableError("事件必须是对象")
    title = str(raw.get("title") or "").strip()
    if not title:
        raise TimetableError("标题不能为空")
    if len(title) > 200:
        title = title[:200]

    all_day = bool(raw.get("all_day"))
    if not all_day:
        # 兼容只给日期的情况
        s_raw = str(raw.get("start") or "").strip()
        if s_raw and len(s_raw) <= 10 and "T" not in s_raw and " " not in s_raw:
            all_day = True

    ev = {
        "id": str(raw.get("id") or (existing or {}).get("id") or uuid.uuid4().hex),
        "title": title,
        "all_day": all_day,
        "location": str(raw.get("location") or "").strip()[:300],
        "participants": str(raw.get("participants") or "").strip()[:300],
        "notes": str(raw.get("notes") or "").strip()[:2000],
        "calendar": str(raw.get("calendar") or (existing or {}).get("calendar") or "我的日历").strip()[:40],
        "shared_with": str(raw.get("shared_with") or (existing or {}).get("shared_with") or "").strip()[:500],
        "series_id": str(raw.get("series_id") or (existing or {}).get("series_id") or "").strip()[:80],
        "source": str(raw.get("source") or (existing or {}).get("source") or "manual")[:80],
        "source_ref": str(raw.get("source_ref") or (existing or {}).get("source_ref") or "")[:200],
        "created": (existing or {}).get("created") or _now(),
        "updated": (_now() if touch else (existing or {}).get("updated") or _now()),
        "repeat": str(raw.get("repeat") or (existing or {}).get("repeat") or "none").lower(),
        "series_index": int(raw.get("series_index") or 0),
        "important": bool(raw.get("important")),
    }
    if ev["repeat"] not in _REPEATS:
        ev["repeat"] = "none"
    try:
        ev["remind_minutes"] = max(0, min(10080, int(raw.get("remind_minutes") or 0)))
    except Exception:
        ev["remind_minutes"] = 0
    ru = raw.get("repeat_until") or (existing or {}).get("repeat_until")
    ev["repeat_until"] = _parse_date(ru, "重复截止日期").isoformat() if ru else ""
    if all_day:
        d = _parse_date(raw.get("date") or raw.get("start"), "开始日期")
        e = _parse_date(raw.get("end_date") or raw.get("end") or d, "结束日期")
        if e < d:
            raise TimetableError("结束日期不能早于开始日期")
        ev["date"] = d.isoformat()
        ev["end_date"] = e.isoformat()
        ev["start"] = datetime.combine(d, datetime.min.time()).isoformat(timespec="minutes")
        ev["end"] = datetime.combine(e + timedelta(days=1), datetime.min.time()).isoformat(timespec="minutes")
    else:
        s = _parse_dt(raw.get("start"), "开始时间")
        e = _parse_dt(raw.get("end"), "结束时间")
        if e <= s:
            raise TimetableError("结束时间必须晚于开始时间")
        ev["start"] = _iso(s)
        ev["end"] = _iso(e)
        ev["date"] = s.date().isoformat()
        ev["end_date"] = (e - timedelta(microseconds=1)).date().isoformat()
    # 最后再校验一次边界
    _bounds(ev)
    return ev


def _load() -> list[dict]:
    p = _path()
    if not os.path.exists(p):
        return []
    try:
        with open(p, "r", encoding="utf-8") as f:
            data = json.load(f)
    except Exception as exc:
        raise TimetableError("读取 events.json 失败：%s" % exc)
    if isinstance(data, dict):
        data = data.get("events", [])
    if not isinstance(data, list):
        raise TimetableError("events.json 格式不对")
    out = []
    for raw in data:
        try:
            out.append(_normalize(raw, existing=raw if isinstance(raw, dict) else None, touch=False))
        except Exception:
            # 坏数据不阻塞整个日历；保留原始字段尽量展示
            if isinstance(raw, dict):
                out.append(dict(raw))
    return out


def _save(events: list[dict]) -> None:
    d = _data_dir()
    p = _path()
    tmp = os.path.join(d, "events.%d.%d.tmp" % (os.getpid(), threading.get_ident()))
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(events, f, ensure_ascii=False, indent=2)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, p)


def _sort(events: list[dict]) -> list[dict]:
    def key(e):
        if e.get("all_day"):
            return (0, e.get("date") or "", e.get("title") or "")
        return (1, e.get("start") or "", e.get("title") or "")
    return sorted(events, key=key)


def conflicts_for(ev: dict, exclude_id: str | None = None, events: list[dict] | None = None) -> list[dict]:
    s, e, all_day = _bounds(ev)
    out = []
    for other in (events if events is not None else _load()):
        if exclude_id and other.get("id") == exclude_id:
            continue
        if other.get("id") == ev.get("id"):
            continue
        try:
            os_, oe, oa = _bounds(other)
        except Exception:
            continue
        if oa != all_day:
            continue
        if s < oe and os_ < e:
            out.append(_summary(other))
    return out


def _annotate(events: list[dict]) -> list[dict]:
    out = []
    for ev in events:
        one = dict(ev)
        one["conflicts"] = conflicts_for(ev, exclude_id=ev.get("id"), events=events)
        out.append(one)
    return out


def _on_day(ev: dict, day: date) -> bool:
    try:
        s, e, _ = _bounds(ev)
    except Exception:
        return False
    ds = datetime.combine(day, datetime.min.time())
    de = ds + timedelta(days=1)
    return s < de and ds < e


def _add_months(dt: datetime, n: int) -> datetime:
    y = dt.year + (dt.month - 1 + n) // 12
    m = (dt.month - 1 + n) % 12 + 1
    # 月末回退（1/31 +1月 → 2/28）
    last = calendar.monthrange(y, m)[1]
    return dt.replace(year=y, month=m, day=min(dt.day, last))


def _shift_occurrence(ev: dict, i: int) -> dict:
    """按 repeat 生成第 i 次（i=0 是原始事件）。"""
    out = dict(ev)
    out["id"] = uuid.uuid4().hex
    out["series_id"] = ev.get("series_id") or ev.get("id")
    out["series_index"] = i
    out["created"] = ev.get("created") or _now()
    out["updated"] = _now()
    if ev.get("all_day"):
        d = _parse_date(ev.get("date"), "开始日期")
        e = _parse_date(ev.get("end_date") or d, "结束日期")
        if ev.get("repeat") == "daily":
            d += timedelta(days=i); e += timedelta(days=i)
        elif ev.get("repeat") == "weekly":
            d += timedelta(days=7 * i); e += timedelta(days=7 * i)
        else:
            d = _add_months(datetime.combine(d, datetime.min.time()), i).date()
            e = _add_months(datetime.combine(e, datetime.min.time()), i).date()
        out["date"] = d.isoformat()
        out["end_date"] = e.isoformat()
        out["start"] = datetime.combine(d, datetime.min.time()).isoformat(timespec="minutes")
        out["end"] = datetime.combine(e + timedelta(days=1), datetime.min.time()).isoformat(timespec="minutes")
    else:
        s = _parse_dt(ev.get("start"), "开始时间")
        e = _parse_dt(ev.get("end"), "结束时间")
        if ev.get("repeat") == "daily":
            s += timedelta(days=i); e += timedelta(days=i)
        elif ev.get("repeat") == "weekly":
            s += timedelta(days=7 * i); e += timedelta(days=7 * i)
        else:
            s = _add_months(s, i); e = _add_months(e, i)
        out["start"] = _iso(s)
        out["end"] = _iso(e)
        out["date"] = s.date().isoformat()
        out["end_date"] = (e - timedelta(microseconds=1)).date().isoformat()
    return out


def _expand_series(ev: dict) -> list[dict]:
    if ev.get("repeat") not in ("daily", "weekly", "monthly"):
        return [ev]
    base_date = _parse_date(ev.get("date") or ev.get("start"), "开始日期")
    until_s = ev.get("repeat_until")
    until = _parse_date(until_s, "重复截止日期") if until_s else (base_date + timedelta(days=365))
    if until < base_date:
        raise TimetableError("重复截止日期不能早于开始日期")
    out = [ev]
    out[0]["series_id"] = ev.get("id")
    out[0]["series_index"] = 0
    i = 1
    while i < 300:
        nxt = _shift_occurrence(ev, i)
        occ_date = _parse_date(nxt.get("date"), "日期")
        if occ_date > until:
            break
        out.append(nxt)
        i += 1
    return out


def upsert(raw: dict, dry_run: bool = False) -> dict:
    with _LOCK:
        events = _load()
        eid = str(raw.get("id") or "").strip()
        old = None
        idx = -1
        if eid:
            for i, x in enumerate(events):
                if x.get("id") == eid:
                    old = x
                    idx = i
                    break
            if old is None:
                raise TimetableError("要编辑的事件不存在")
        ev = _normalize(raw, existing=old)
        series = _expand_series(ev) if old is None and ev.get("repeat") in ("daily", "weekly", "monthly") else [ev]
        ev = series[0]
        conflicts = []
        seen_conf = set()
        for one in series:
            for c in conflicts_for(one, exclude_id=one.get("id"), events=events):
                if c.get("id") not in seen_conf:
                    seen_conf.add(c.get("id"))
                    conflicts.append(c)
        if dry_run:
            return {"ok": True, "dry_run": True, "event": ev, "events": series,
                    "created_count": len(series), "conflicts": conflicts, "created": old is None}
        if old is None:
            events.extend(series)
        else:
            events[idx] = ev
        _save(_sort(events))
        return {"ok": True, "event": ev, "events": series,
                "created_count": len(series), "conflicts": conflicts,
                "created": old is None, "updated": old is not None}


def delete(event_id: str, series: bool = False) -> dict:
    with _LOCK:
        events = _load()
        target = next((e for e in events if e.get("id") == event_id), None)
        if target is None:
            raise TimetableError("事件不存在")
        if series and target.get("series_id"):
            sid = target.get("series_id")
            keep = [e for e in events if e.get("series_id") != sid and e.get("id") != event_id]
            removed = len(events) - len(keep)
        else:
            keep = [e for e in events if e.get("id") != event_id]
            removed = 1
        _save(_sort(keep))
        return {"ok": True, "deleted": event_id, "removed": removed}


def month_payload(month: str | None = None) -> dict:
    if not month:
        month = date.today().strftime("%Y-%m")
    try:
        first = datetime.strptime(month, "%Y-%m").date().replace(day=1)
    except ValueError:
        raise TimetableError("月份格式要 YYYY-MM")
    days_in = calendar.monthrange(first.year, first.month)[1]
    last = first + timedelta(days=days_in - 1)
    days = {}
    d = first
    while d <= last:
        days[d.isoformat()] = 0
        d += timedelta(days=1)
    with _LOCK:
        events = _load()
        in_month = []
        for ev in events:
            try:
                s, e, _ = _bounds(ev)
            except Exception:
                continue
            if s < datetime.combine(last + timedelta(days=1), datetime.min.time()) and \
                    datetime.combine(first, datetime.min.time()) < e:
                in_month.append(ev)
                ds = max(first, s.date())
                de = min(last, (e - timedelta(microseconds=1)).date())
                cur = ds
                while cur <= de:
                    key = cur.isoformat()
                    if key in days:
                        days[key] += 1
                    cur += timedelta(days=1)
        return {"ok": True, "month": first.strftime("%Y-%m"),
                "events": _annotate(_sort(in_month)), "days": days}


def day_payload(day: str | None = None) -> dict:
    if not day:
        day = date.today().isoformat()
    d = _parse_date(day, "日期")
    with _LOCK:
        events = _load()
        picked = [e for e in events if _on_day(e, d)]
        return {"ok": True, "date": d.isoformat(), "events": _annotate(_sort(picked))}


def list_payload() -> dict:
    with _LOCK:
        events = _load()
        return {"ok": True, "events": _annotate(_sort(events))}


def _sig(ev: dict) -> tuple:
    if ev.get("source_ref"):
        return ("ref", ev.get("source_ref"))
    if ev.get("all_day"):
        return ("day", ev.get("title"), ev.get("date"), ev.get("end_date"))
    return ("time", ev.get("title"), ev.get("start"), ev.get("end"), ev.get("location"))


def import_events(raw_events: list[dict]) -> dict:
    added, skipped, errors = [], [], []
    with _LOCK:
        events = _load()
        seen = {_sig(e) for e in events}
        for raw in raw_events:
            try:
                ev = _normalize(raw)
                sig = _sig(ev)
                if sig in seen:
                    skipped.append({"title": ev.get("title"), "reason": "重复"})
                    continue
                seen.add(sig)
                events.append(ev)
                added.append(ev)
            except Exception as exc:
                errors.append({"title": (raw or {}).get("title") if isinstance(raw, dict) else "",
                               "error": str(exc)})
        if added:
            _save(_sort(events))
    return {"ok": True, "added": added, "skipped": skipped, "errors": errors}

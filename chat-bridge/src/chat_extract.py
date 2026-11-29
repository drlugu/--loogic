# -*- coding: utf-8 -*-
"""chat_extract.py —— 从聊天记录抽取候选待办。

安全模式：不登录账号、不读本地数据库，只处理前端选中的“已导入对话”。
抽取顺序：
  1) 已配置的在线模型（DeepSeek/OpenAI 等，优先）
  2) 本地 Ollama（qwen2.5:7b 等）
  3) 日期/时间规则兜底
所有结果都只是候选，必须用户确认后才写入日历。
"""
from __future__ import annotations

import hashlib
import json
import os
import re
import urllib.error
import urllib.request
from datetime import date, datetime, time, timedelta

OLLAMA_URL = os.environ.get("DH_OLLAMA_URL", "http://127.0.0.1:11434")
OLLAMA_MODEL = os.environ.get("DH_OLLAMA_MODEL", "")


def _now() -> datetime:
    return datetime.now().replace(second=0, microsecond=0)


def _fmt(dt: datetime) -> str:
    return dt.replace(second=0, microsecond=0).isoformat(timespec="minutes")


def _parse_json(raw: str):
    s = (raw or "").strip()
    s = re.sub(r"^```(?:json)?\s*", "", s, flags=re.I)
    s = re.sub(r"\s*```$", "", s)
    starts = [i for i in (s.find("{"), s.find("[")) if i >= 0]
    if starts:
        s = s[min(starts):]
    try:
        return json.loads(s)
    except Exception:
        # 有些模型会在 JSON 前后加解释；找最外层括号
        for a, b in (("{", "}"), ("[", "]")):
            i, j = s.find(a), s.rfind(b)
            if i >= 0 and j > i:
                try:
                    return json.loads(s[i:j + 1])
                except Exception:
                    pass
    raise ValueError("模型没有返回合法 JSON")


def _clean_messages(conversations: list[dict], since: str = "", until: str = "") -> list[dict]:
    out = []
    for conv in conversations or []:
        name = str(conv.get("name") or "对话")[:80]
        source = str(conv.get("source") or "导入")[:20]
        typ = str(conv.get("type") or "对话")[:20]
        for m in conv.get("messages") or []:
            if not isinstance(m, dict):
                continue
            txt = str(m.get("text") or "").strip()
            if not txt:
                continue
            tm = str(m.get("time") or "").strip()
            day = tm[:10].replace("/", "-")
            if since and day and day < since:
                continue
            if until and day and day > until:
                continue
            out.append({"conversation": name, "source": source, "type": typ,
                        "sender": str(m.get("sender") or "未知")[:60],
                        "time": tm, "text": txt[:2000]})
            if len(out) >= 600:
                return out
    return out


def _transcript(messages: list[dict], limit: int = 180) -> str:
    lines = []
    for m in messages[:limit]:
        lines.append("[%s] %s/%s %s: %s" % (
            m.get("time") or "无时间", m.get("conversation"), m.get("type"),
            m.get("sender"), m.get("text")))
    s = "\n".join(lines)
    return s[:16000]


def _prompt(messages: list[dict]) -> tuple[str, str]:
    now = _now()
    system = """你是严谨的日程抽取器。只从聊天记录里抽取**明确的约定或待办**，不要脑补。
当前本地时间：%s（时区 Asia/Shanghai）。
输出严格 JSON：{"events":[{...}]}，不要 markdown、不要解释。
每个事件字段：
- title 字符串（做什么，简短）
- date 开始日期 YYYY-MM-DD
- start 开始时间 HH:MM（全天事件可空）
- end 结束时间 HH:MM（可空；不确定时开始后 1 小时）
- all_day 布尔（只说了日期没时间→true）
- location 地点（没有就空字符串）
- participants 和谁（没有就空字符串）
- calendar 固定用 "我的日历"
- notes 备注（可空）
- confidence 0~1
- source_quote 原文短句（必须来自聊天）
- conversation 对话名
规则：相对日期按当前时间理解；“明天/后天/周三/下周一”要算成具体日期；没有时间/日期的闲聊不要输出；
拿不准就把 confidence 调低；最多 20 条。""" % now.strftime("%Y-%m-%d %H:%M")
    user = "聊天记录：\n" + _transcript(messages) + \
        "\n\n请抽取明确的日程/约定/待办，返回 JSON。"
    return system, user


def _try_online(messages: list[dict], engine) -> tuple[list, str]:
    if engine is None:
        raise RuntimeError("没有在线模型引擎")
    if getattr(engine, "offline_mode", False) or getattr(engine, "local_mode", False):
        raise RuntimeError("当前是离线/本地模式")
    from modules.llm_client import LLMClient
    provider = getattr(engine, "provider", None)
    model = getattr(engine, "model", None)
    llm = LLMClient(provider=provider, model=model)
    system, user = _prompt(messages)
    raw = llm.chat([{"role": "system", "content": system},
                    {"role": "user", "content": user}],
                   temperature=0.1, max_tokens=1400)
    data = _parse_json(raw)
    rows = data.get("events") if isinstance(data, dict) else data
    return (rows if isinstance(rows, list) else []), "online:%s/%s" % (provider, model)


def _ollama_models() -> list[str]:
    try:
        with urllib.request.urlopen(OLLAMA_URL + "/api/tags", timeout=3) as r:
            data = json.loads(r.read().decode("utf-8"))
        return [str(x.get("name")) for x in data.get("models", []) if x.get("name")]
    except Exception:
        return []


def _ollama_chat(model: str, system: str, user: str) -> str:
    body = json.dumps({
        "model": model,
        "messages": [{"role": "system", "content": system},
                     {"role": "user", "content": user}],
        "stream": False,
        "format": "json",
        "options": {"temperature": 0.1},
    }).encode("utf-8")
    req = urllib.request.Request(OLLAMA_URL + "/api/chat", data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=180) as r:
        data = json.loads(r.read().decode("utf-8"))
    return str((data.get("message") or {}).get("content") or "")


def _try_ollama(messages: list[dict]) -> tuple[list, str]:
    models = _ollama_models()
    if not models:
        raise RuntimeError("本地 Ollama 不可用")
    model = OLLAMA_MODEL if OLLAMA_MODEL in models else ("qwen2.5:7b" if "qwen2.5:7b" in models else models[0])
    system, user = _prompt(messages)
    data = _parse_json(_ollama_chat(model, system, user))
    rows = data.get("events") if isinstance(data, dict) else data
    return (rows if isinstance(rows, list) else []), "ollama:" + model


_WEEK = {"一": 0, "二": 1, "三": 2, "四": 3, "五": 4, "六": 5, "日": 6, "天": 6}
_CN = {"零": 0, "一": 1, "二": 2, "两": 2, "三": 3, "四": 4, "五": 5,
       "六": 6, "七": 7, "八": 8, "九": 9, "十": 10}
_ACTION = ("开会", "会议", "见面", "集合", "聚餐", "吃饭", "上课", "考试", "实验",
           "讨论", "面试", "出发", "截止", "交", "约", "安排", "活动", "报告", "讲座",
           "看电影", "运动", "打球", "排练", "答辩", "签到", "开会", "面谈", "体检")


def _cn_num(s: str) -> int:
    if not s:
        return 0
    if s.isdigit():
        return int(s)
    if s == "十":
        return 10
    if s.startswith("十"):
        return 10 + _CN.get(s[1:], 0)
    if "十" in s:
        a, b = s.split("十", 1)
        return _CN.get(a, 0) * 10 + (_CN.get(b, 0) if b else 0)
    return _CN.get(s, 0)


def _date_in_text(text: str, now: datetime):
    m = re.search(r"(20\d{2})[-/年](\d{1,2})[-/月](\d{1,2})日?", text)
    if m:
        try:
            return date(int(m.group(1)), int(m.group(2)), int(m.group(3))), (m.start(), m.end())
        except ValueError:
            pass
    m = re.search(r"(\d{1,2})月(\d{1,2})日?", text)
    if m:
        try:
            return date(now.year, int(m.group(1)), int(m.group(2))), (m.start(), m.end())
        except ValueError:
            pass
    m = re.search(r"(?<!\d)(\d{1,2})/(\d{1,2})(?!\d)", text)
    if m:
        try:
            return date(now.year, int(m.group(1)), int(m.group(2))), (m.start(), m.end())
        except ValueError:
            pass
    for word, delta in (("今天", 0), ("明天", 1), ("后天", 2), ("大后天", 3)):
        if word in text:
            return (now + timedelta(days=delta)).date(), (text.find(word), text.find(word) + len(word))
    m = re.search(r"(下+)?(?:周|星期)([一二三四五六日天])", text)
    if m:
        target = _WEEK[m.group(2)]
        monday = now.date() - timedelta(days=now.weekday())
        d = monday + timedelta(days=target + (7 if m.group(1) else 0))
        if not m.group(1) and d < now.date():
            d += timedelta(days=7)
        return d, (m.start(), m.end())
    return None, None


def _time_in_text(text: str):
    m = re.search(r"(\d{1,2})[:：](\d{2})", text)
    if m:
        h, mi = int(m.group(1)), int(m.group(2))
        return h, mi, (m.start(), m.end())
    m = re.search(r"(上午|早上|早|下午|晚上|中午|凌晨)?\s*([零一二两三四五六七八九十\d]{1,3})\s*点(半|[零一二三四五六七八九十\d]{1,2}分?)?", text)
    if m:
        h = _cn_num(m.group(2))
        mi = 30 if m.group(3) == "半" else (_cn_num((m.group(3) or "").replace("分", "")) if m.group(3) else 0)
        period = m.group(1) or ""
        if period in ("下午", "晚上") and h < 12:
            h += 12
        if period == "中午" and h < 11:
            h += 12
        if 0 <= h < 24 and 0 <= mi < 60:
            return h, mi, (m.start(), m.end())
    # “早7 / 下午3 在…” 这种省略“点”的写法
    m = re.search(r"(上午|早上|早|下午|晚上|中午|凌晨)\s*([零一二两三四五六七八九十\d]{1,2})(?!\d)", text)
    if m:
        h = _cn_num(m.group(2))
        period = m.group(1)
        if period in ("下午", "晚上") and h < 12:
            h += 12
        if period == "中午" and h < 11:
            h += 12
        if 0 <= h < 24:
            return h, 0, (m.start(), m.end())
    return None, None, None


def _title(text: str, location: str = "") -> str:
    s = str(text or "")
    s = re.sub(r"(?:20\d{2}[-/年]\d{1,2}[-/月]\d{1,2}日?|\d{1,2}月\d{1,2}日?|(?<!\d)\d{1,2}/\d{1,2}(?!\d))", "", s)
    s = re.sub(r"(今天|明天|后天|大后天|下+周[一二三四五六日天]|(?:周|星期)[一二三四五六日天])", "", s)
    s = re.sub(r"(上午|早上|下午|晚上|中午|凌晨)?\s*[零一二两三四五六七八九十\d]{1,3}\s*点(半|[零一二三四五六七八九十\d]{1,2}分?)?", "", s)
    s = re.sub(r"\d{1,2}[:：]\d{2}", "", s)
    if location:
        s = s.replace("在" + location, "").replace("到" + location, "").replace(location, "")
    s = re.sub(r"^(那个|就是|咱们|我们|大家|记得|别忘了|要不|到时候|然后|在)\s*", "", s)
    s = re.sub(r"^[\s,，。.!！?？:：]+|[\s,，。.!！?？:：]+$", "", s)
    return s[:80] or "待办"


def _location(text: str) -> str:
    m = re.search(r"(?:在|到|@)\s*([\u4e00-\u9fa5A-Za-z0-9_\-\s]{2,24})", text)
    if not m:
        return ""
    s = re.split(r"[，,。.!！?？；;]|(?:集合|开会|见|上课|吃饭)", m.group(1))[0].strip()
    return s[:40]


def _rules(messages: list[dict]) -> tuple[list, str]:
    now = _now()
    out = []
    for m in messages:
        text = m.get("text") or ""
        if not any(k in text for k in _ACTION):
            continue
        d, dr = _date_in_text(text, now)
        h, mi, tr = _time_in_text(text)
        if d is None and h is None:
            continue
        if d is None:
            d = now.date()
        all_day = h is None
        if all_day:
            start = datetime.combine(d, time(0, 0))
            end = start + timedelta(days=1)
        else:
            start = datetime.combine(d, time(h, mi))
            end = start + timedelta(hours=1)
        loc = _location(text)
        title = _title(text, loc)
        out.append({
            "title": title,
            "date": d.isoformat(),
            "start": "" if all_day else start.strftime("%H:%M"),
            "end": "" if all_day else end.strftime("%H:%M"),
            "all_day": all_day,
            "location": loc,
            "participants": (m.get("conversation") if m.get("type") == "群聊" else m.get("sender") or ""),
            "calendar": "我的日历",
            "notes": "规则兜底抽取",
            "confidence": 0.35,
            "source_quote": text[:120],
            "conversation": m.get("conversation"),
            "_source": m.get("source"),
        })
    return out, "rules"


def _to_event(row: dict, now: datetime) -> dict | None:
    if not isinstance(row, dict):
        return None
    title = str(row.get("title") or "").strip()
    if not title:
        return None
    d_raw = str(row.get("date") or "").strip().replace("/", "-")
    start_raw = str(row.get("start") or "").strip()
    end_raw = str(row.get("end") or "").strip()
    all_day = bool(row.get("all_day"))
    date_s = ""
    if re.match(r"^\d{4}-\d{2}-\d{2}$", d_raw):
        date_s = d_raw
    elif re.match(r"^\d{4}-\d{2}-\d{2}T", start_raw):
        date_s = start_raw[:10]
    if not date_s:
        return None
    def _hm(s):
        m = re.search(r"(\d{1,2}):(\d{2})", s)
        return (int(m.group(1)), int(m.group(2))) if m else None
    sh = _hm(start_raw)
    eh = _hm(end_raw)
    if all_day or not sh:
        all_day = True
        ev = {"title": title, "all_day": True, "date": date_s, "end_date": date_s,
              "calendar": row.get("calendar") or "我的日历"}
    else:
        start = datetime.combine(date.fromisoformat(date_s), time(sh[0], sh[1]))
        if eh:
            end = datetime.combine(date.fromisoformat(date_s), time(eh[0], eh[1]))
            if end <= start:
                end = start + timedelta(hours=1)
        else:
            end = start + timedelta(hours=1)
        ev = {"title": title, "all_day": False,
              "start": _fmt(start), "end": _fmt(end),
              "calendar": row.get("calendar") or "我的日历"}
    ev.update({
        "location": str(row.get("location") or "")[:300],
        "participants": str(row.get("participants") or "")[:300],
        "shared_with": str(row.get("shared_with") or "")[:500],
        "notes": str(row.get("notes") or "")[:2000],
        "remind_minutes": int(row.get("remind_minutes") or 0),
        "important": bool(row.get("important")),
        "source": "chat",
        "source_ref": "chat:" + hashlib.md5((title + date_s + start_raw + str(row.get("conversation") or "")).encode("utf-8")).hexdigest()[:20],
    })
    loc = ev["location"]
    if loc:
        for prefix in ("在" + loc, "到" + loc, loc):
            if ev["title"].startswith(prefix):
                ev["title"] = ev["title"][len(prefix):].strip()
                break
        ev["title"] = ev["title"].replace("在" + loc, "").strip() or title
    if not ev.get("participants"):
        conv = str(row.get("conversation") or "").strip()
        if conv:
            ev["participants"] = conv[:300]
    return ev


def _fix_with_rules(events: list[dict], messages: list[dict]) -> list[str]:
    """用规则校验模型给出的明确日期/时间；模型把“下周一10点”抽错时以规则为准。"""
    try:
        rule_rows, _ = _rules(messages)
    except Exception:
        return []
    rule_events = []
    for row in rule_rows:
        ev = _to_event(row, _now())
        if ev and row.get("source_quote"):
            ev["_source_quote"] = str(row.get("source_quote"))
            rule_events.append(ev)
    if not rule_events:
        return []
    notes = []
    for ev in events:
        q = re.sub(r"\s+", "", str(ev.get("_source_quote") or ""))[:120]
        if not q:
            continue
        hit = None
        for re_ in rule_events:
            rq = re.sub(r"\s+", "", str(re_.get("_source_quote") or ""))[:120]
            if rq and (rq == q or q in rq or rq in q):
                hit = re_
                break
        if not hit:
            continue
        hit_date = hit.get("date") or (hit.get("start") or "")[:10]
        if not hit_date:
            continue
        # 规则只有日期、模型有明确时间时，不要用“全天”覆盖模型时间
        if hit.get("all_day") and not ev.get("all_day"):
            continue
        ev_date = ev.get("date") or (ev.get("start") or "")[:10]
        if ev_date == hit_date and ev.get("start") == hit.get("start") \
                and ev.get("all_day") == hit.get("all_day"):
            continue
        old = ev_date if ev.get("all_day") else ev.get("start", "")
        for k in ("date", "end_date", "start", "end", "all_day"):
            if k in hit:
                ev[k] = hit[k]
        ev["date"] = hit_date
        ev["_rule_fixed"] = "模型日期 %s → 规则 %s" % (old, hit.get("start") or hit_date)
        notes.append("已用规则校准「%s」：%s" % (ev.get("title"), ev["_rule_fixed"]))
    return notes


def _dedupe(events: list[dict]) -> list[dict]:
    seen = set()
    out = []
    for e in events:
        key = (e.get("title"), e.get("date"), e.get("start"), e.get("all_day"))
        if key in seen:
            continue
        seen.add(key)
        out.append(e)
    return out


def extract(conversations: list[dict], engine=None, since: str = "", until: str = "",
            mode: str = "auto", online_fn=None) -> dict:
    """抽取候选待办。

    mode:
      - "rules"：只跑日期/动作规则；
      - "local"：本地 Ollama → 规则；
      - "online"：在线 API → 规则；
      - "auto"：本地 Ollama → 在线 API → 规则（默认）。

    online_fn 是可选注入：接收 messages，返回 (rows, method)。
    独立 app 用自己的 API Key 客户端注入；本体仍可走 engine。
    """
    messages = _clean_messages(conversations, since, until)
    if not messages:
        return {"ok": False, "error": "选中的对话在日期范围内没有消息", "events": [],
                "method": "none", "warnings": []}
    warnings = []
    rows = []
    method = ""

    attempts = []
    if mode in ("auto", "local"):
        attempts.append(("本地 Ollama", lambda: _try_ollama(messages)))
    if mode in ("auto", "online"):
        if online_fn is not None:
            attempts.append(("在线 API", lambda: online_fn(messages)))
        else:
            attempts.append(("在线 API", lambda: _try_online(messages, engine)))

    for label, fn in attempts:
        try:
            rows, method = fn()
            if method:
                break
        except Exception as exc:
            warnings.append("%s 不可用：%s" % (label, str(exc)[:160]))
    if not method:
        rows, method = _rules(messages)
    now = _now()
    events = []
    errors = []
    for row in rows or []:
        ev = _to_event(row, now)
        if not ev:
            errors.append({"title": (row or {}).get("title") if isinstance(row, dict) else "",
                           "error": "缺少/无法解析日期或标题"})
            continue
        ev["_confidence"] = float(row.get("confidence") or 0.5)
        ev["_source_quote"] = str(row.get("source_quote") or "")[:300]
        ev["_conversation"] = str(row.get("conversation") or "")[:80]
        ev["_source"] = str(row.get("_source") or "")
        events.append(ev)
    events = _dedupe(events)
    if method and not method.startswith("rules") and events:
        try:
            fixed = _fix_with_rules(events, messages)
            warnings.extend(fixed)
        except Exception as exc:
            warnings.append("规则校验失败：%s" % str(exc)[:120])
    return {"ok": True, "method": method, "events": events[:40],
            "warnings": warnings, "errors": errors[:20],
            "scanned": len(messages)}


def status(engine=None) -> dict:
    online = False
    provider = model = ""
    try:
        provider = getattr(engine, "provider", "") or ""
        model = getattr(engine, "model", "") or ""
        online = bool(engine) and not getattr(engine, "offline_mode", False) and not getattr(engine, "local_mode", False)
    except Exception:
        pass
    return {"safe_mode": True, "online": online, "provider": provider,
            "model": model, "ollama": _ollama_models()}

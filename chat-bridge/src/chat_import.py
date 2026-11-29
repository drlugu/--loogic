# -*- coding: utf-8 -*-
"""chat_import.py —— 安全模式聊天记录导入/对话解析。

不做账号登录/数据库 hook；只解析用户主动粘贴或导出的文本/JSON。
输出统一结构：
{
  "id": "...", "name": "宿舍群", "source": "QQ", "type": "群聊",
  "messages": [{"sender": "张三", "time": "2026-11-21 10:00:00", "text": "..."}]
}
"""
from __future__ import annotations

import csv
import io
import json
import os
import re
import uuid
from datetime import datetime

MAX_MESSAGES = 5000


class ChatImportError(ValueError):
    pass


def _uid() -> str:
    return uuid.uuid4().hex


def _message(sender, time, text) -> dict:
    return {"sender": str(sender or "未知").strip()[:60],
            "time": str(time or "").strip()[:30],
            "text": str(text or "").strip()[:4000]}


def _time_text(value) -> str:
    """兼容 wechat-chat-export 的 create_time / QCE timestamp（秒或毫秒）。"""
    if value is None:
        return ""
    if isinstance(value, (int, float)) or (isinstance(value, str) and value.isdigit() and len(value) >= 10):
        try:
            n = float(value)
            if n > 1e12:
                n /= 1000.0
            return datetime.fromtimestamp(n).strftime("%Y-%m-%d %H:%M:%S")
        except Exception:
            return str(value)[:30]
    return str(value).strip()[:30]


def _sender_text(sender, is_self=False) -> str:
    if is_self:
        return "我"
    if isinstance(sender, dict):
        for key in ("name", "nickname", "groupCard", "group_card", "remark", "uin", "uid"):
            val = sender.get(key)
            if val:
                return str(val)
        return "未知"
    return str(sender or "未知")


def _content_text(content) -> str:
    """QQ Chat Exporter 的 content 是对象：{text, elements:[{type,data}]}。"""
    if isinstance(content, str):
        return content
    if not isinstance(content, dict):
        return str(content or "")
    text = content.get("text") or content.get("plainText") or ""
    if text:
        return str(text)
    parts = []
    for el in content.get("elements") or []:
        if not isinstance(el, dict):
            continue
        typ = str(el.get("type") or "").lower()
        data = el.get("data") or {}
        if typ in ("text", "plain"):
            if isinstance(data, dict):
                parts.append(str(data.get("text") or data.get("content") or ""))
            else:
                parts.append(str(data))
        elif typ in ("at",) and isinstance(data, dict):
            parts.append("@" + str(data.get("name") or data.get("uid") or ""))
        elif typ in ("image", "video", "file", "audio"):
            parts.append({"image": "[图片]", "video": "[视频]", "file": "[文件]", "audio": "[语音]"}[typ])
    return " ".join(x for x in parts if x)


def _qce_self_ids(info: dict) -> tuple[set, set]:
    uins, uids = set(), set()
    for key in ("selfUin", "self_uin", "selfQQ", "selfQQ号"):
        if info.get(key) is not None:
            uins.add(str(info.get(key)))
    for key in ("selfUid", "self_uid"):
        if info.get(key) is not None:
            uids.add(str(info.get(key)))
    return uins, uids


def _normalize_qce_message(row: dict, self_uins: set, self_uids: set) -> dict | None:
    sender = row.get("sender") or {}
    is_self = bool(row.get("is_self") or row.get("isSelf"))
    if isinstance(sender, dict):
        if str(sender.get("uin") or "") in self_uins or str(sender.get("uid") or "") in self_uids:
            is_self = True
    sender_text = _sender_text(sender, is_self)
    tm = _time_text(row.get("timestamp") or row.get("msgTime") or row.get("time")
                    or row.get("sendTime") or row.get("createdAt") or "")
    txt = _content_text(row.get("content") if row.get("content") is not None else row.get("text"))
    if not txt:
        return None
    return _message(sender_text, tm, txt)


def _normalize_conv(raw: dict, fallback_source: str = "") -> dict:
    if not isinstance(raw, dict):
        raise ChatImportError("对话必须是对象")
    info = raw.get("chatInfo") or raw.get("chat_info") or raw.get("info") or {}
    if not isinstance(info, dict):
        info = {}
    name = str(raw.get("name") or raw.get("chat_name") or raw.get("talker")
               or info.get("name") or info.get("title") or info.get("chatName") or "未命名对话").strip()
    source = str(raw.get("source") or fallback_source or "导入").strip()
    if source in ("", "导入") and isinstance(raw.get("chatInfo"), dict):
        source = "QQ"
    elif source in ("", "导入") and isinstance(raw.get("metadata"), dict) \
            and raw["metadata"].get("name") == "QQChatExporter":
        source = "QQ"
    typ = str(raw.get("type") or raw.get("chat_type") or info.get("type")
              or info.get("chatType") or "对话").strip()
    if typ.lower() in ("group", "群"):
        typ = "群聊"
    elif typ.lower() in ("private", "friend", "c2c", "私聊"):
        typ = "私聊"
    rows = raw.get("messages") or raw.get("msgs") or []
    if not isinstance(rows, list):
        rows = []
    self_uins, self_uids = _qce_self_ids(raw)
    info_uins, info_uids = _qce_self_ids(info)
    self_uins |= info_uins
    self_uids |= info_uids
    msgs = []
    for row in rows[:MAX_MESSAGES]:
        if isinstance(row, str):
            msgs.append(_message("我", "", row))
            continue
        if not isinstance(row, dict):
            continue
        if isinstance(row.get("sender"), dict) or isinstance(row.get("content"), dict):
            msg = _normalize_qce_message(row, self_uins, self_uids)
            if msg:
                msgs.append(msg)
            continue
        is_self = row.get("is_self")
        sender = (row.get("sender") or row.get("sender_name") or row.get("from")
                  or row.get("nickname") or row.get("name")
                  or row.get("sender_username") or row.get("real_sender_id") or "未知")
        if is_self is True:
            sender = "我"
        tm = _time_text(row.get("time") or row.get("date") or row.get("create_time")
                        or row.get("timestamp") or "")
        txt = (row.get("text") or row.get("content") or row.get("message")
               or row.get("msg") or row.get("display_content") or "")
        if txt:
            msgs.append(_message(sender, tm, txt))
    return {"id": str(raw.get("id") or _uid()), "name": name[:80],
            "source": source[:20], "type": typ[:20], "messages": msgs}


def _json_conversations(text: str, source: str) -> list[dict]:
    try:
        data = json.loads(text)
    except Exception as exc:
        raise ChatImportError("JSON 解析失败：%s" % exc)
    rows = data.get("conversations") if isinstance(data, dict) else data
    if isinstance(data, dict) and not rows:
        rows = data.get("chats") or data.get("items")
    if isinstance(data, dict) and data.get("messages"):
        rows = [data]
    if not isinstance(rows, list):
        raise ChatImportError("JSON 要是对话数组，或 {\"conversations\": [...]}")
    return [_normalize_conv(x, source) for x in rows]


_LINE = re.compile(
    r"^\s*(?:\[?(\d{4}[-/]\d{1,2}[-/]\d{1,2}[ T]\d{1,2}:\d{2}(?::\d{2})?)\]?\s*)?"
    r"([^:：]{1,40})[:：]\s*(.*)$"
)


def parse_text(name: str, source: str, type_: str, text: str) -> dict:
    """把“时间 发送人: 内容”逐行文本变成一条对话。没有发送人的行并入上一条。"""
    lines = text.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    msgs = []
    for line in lines:
        if not line.strip():
            continue
        m = _LINE.match(line)
        if m:
            tm, sender, txt = m.group(1) or "", m.group(2), m.group(3)
            if txt:
                msgs.append(_message(sender, tm, txt))
                continue
        # 没有“发送人:”的行：当作续行；否则算“我”说的一句
        if msgs and (line.startswith((" ", "\t"))):
            msgs[-1]["text"] = (msgs[-1]["text"] + "\n" + line.strip())[:4000]
        else:
            msgs.append(_message("我", "", line.strip()))
    if not msgs:
        raise ChatImportError("没有解析到聊天内容")
    return {"id": _uid(), "name": name.strip()[:80] or "粘贴的对话",
            "source": source.strip()[:20] or "导入", "type": type_.strip()[:20] or "对话",
            "messages": msgs[:MAX_MESSAGES]}


def parse_file(filename: str, data: bytes, source: str = "") -> dict:
    """支持 .json / .txt / .csv（CSV 表头 sender,time,text 或 发送人,时间,内容）。"""
    name = os.path.basename(filename or "chat")
    ext = os.path.splitext(name)[1].lower()
    try:
        text = data.decode("utf-8-sig")
    except UnicodeDecodeError:
        try:
            text = data.decode("gb18030")
        except Exception:
            raise ChatImportError("文件编码无法识别（试过 UTF-8/GB18030）")
    if ext == ".json":
        rows = _json_conversations(text, source)
        return {"ok": True, "conversations": rows}
    if ext == ".csv":
        reader = csv.DictReader(io.StringIO(text))
        rows = list(reader)
        msgs = []
        for r in rows:
            sender = r.get("sender") or r.get("发送人") or r.get("昵称") or "未知"
            tm = r.get("time") or r.get("时间") or r.get("日期") or ""
            tx = r.get("text") or r.get("内容") or r.get("消息") or ""
            if tx:
                msgs.append(_message(sender, tm, tx))
        if not msgs:
            raise ChatImportError("CSV 没有消息行")
        return {"ok": True, "conversations": [{
            "id": _uid(), "name": os.path.splitext(name)[0][:80] or "CSV 对话",
            "source": source or "导入", "type": "对话", "messages": msgs[:MAX_MESSAGES],
        }]}
    if ext in (".txt", ".log", ".md"):
        conv = parse_text(os.path.splitext(name)[0], source or "导入", "对话", text)
        return {"ok": True, "conversations": [conv]}
    raise ChatImportError("安全模式只支持 .json / .txt / .csv（WeChat/QQ 导出文件也可以）")

# -*- coding: utf-8 -*-
"""演示来源：不需要账号，用来体验完整流程。"""
from __future__ import annotations

from .base import ChatSource, status_payload

QQ_CONVERSATIONS = [
    {
        "id": "qq:group:1001",
        "name": "项目群",
        "source": "QQ",
        "type": "群聊",
        "messages": [
            {"sender": "张三", "time": "2026-11-29 14:20:00",
             "text": "12月1日下午3点在教学楼201开会"},
            {"sender": "李四", "time": "2026-11-29 14:22:00",
             "text": "12月1日下午3点高数期末考试"},
            {"sender": "我", "time": "2026-11-29 14:23:00",
             "text": "收到，我记一下"},
        ],
    },
    {
        "id": "qq:private:1002",
        "name": "班长",
        "source": "QQ",
        "type": "私聊",
        "messages": [
            {"sender": "班长", "time": "2026-11-29 15:02:00",
             "text": "12月5日上午9点体检，在体育馆"},
            {"sender": "班长", "time": "2026-11-29 15:02:30",
             "text": "[图片] 体检通知"},
        ],
    },
]

WECHAT_CONVERSATIONS = [
    {
        "id": "wechat:private:小行星",
        "name": "小行星",
        "source": "微信",
        "type": "私聊",
        "messages": [
            {"sender": "我", "time": "2026-11-29 16:01:03",
             "text": "12月2日晚上6点在学校二食堂吃饭"},
            {"sender": "小行星", "time": "2026-11-29 16:03:00",
             "text": "12月3日上午10点交实验报告"},
        ],
    },
]


class DemoSource(ChatSource):
    def __init__(self, name: str):
        self.name = name

    def status(self) -> dict:
        return status_payload(
            ready=True, running=True, logged_in=True, version="demo",
            reason="内置演示数据，不需要登录",
            capabilities={"text": True, "media": True, "history": True},
        )

    def list_chats(self) -> list[dict]:
        rows = QQ_CONVERSATIONS if self.name == "qq" else WECHAT_CONVERSATIONS
        return [{"id": row["id"], "name": row["name"],
                 "type": "group" if row["type"] == "群聊" else "private"} for row in rows]

    def fetch(self, chats, since, until, media=False, out_dir=None) -> dict:
        wanted = {str(chat.get("id")) for chat in chats or []}
        rows = QQ_CONVERSATIONS if self.name == "qq" else WECHAT_CONVERSATIONS
        conversations = []
        for row in rows:
            if wanted and row["id"] not in wanted:
                continue
            messages = []
            for msg in row["messages"]:
                day = str(msg.get("time") or "")[:10]
                if since and day and day < since:
                    continue
                if until and day and day > until:
                    continue
                messages.append(dict(msg))
            if messages:
                conversations.append({
                    "id": row["id"],
                    "name": row["name"],
                    "source": row["source"],
                    "type": row["type"],
                    "messages": messages,
                })
        images = sum(1 for conv in conversations for msg in conv["messages"]
                     if "[图片]" in str(msg.get("text")))
        return {
            "conversations": conversations,
            "errors": [],
            "artifacts": [],
            "media_report": {
                "total": images,
                "matched": images,
                "original": images,
                "resized": 0,
                "thumb_only": 0,
                "missing": 0,
                "invalid": 0,
                "remote_only": 0,
            },
        }

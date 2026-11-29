# -*- coding: utf-8 -*-
"""来源接口：QQ / 微信 / 演示数据共用。"""
from __future__ import annotations


class AdapterError(RuntimeError):
    def __init__(self, code: str, message: str):
        super().__init__(message)
        self.code = code
        self.message = message


class ChatSource:
    name = ""

    def status(self) -> dict:
        raise NotImplementedError

    def list_chats(self) -> list[dict]:
        return []

    def fetch(self, chats: list[dict], since: str, until: str,
              media: bool = False, out_dir=None) -> dict:
        raise NotImplementedError


def status_payload(ready=False, running=False, logged_in=False, version="",
                   code="", reason="", capabilities=None, **extra) -> dict:
    return {
        "ready": bool(ready),
        "running": bool(running),
        "logged_in": bool(logged_in),
        "version": str(version or ""),
        "code": code,
        "reason": reason,
        "capabilities": capabilities or {"text": True, "media": True, "history": True},
        **extra,
    }

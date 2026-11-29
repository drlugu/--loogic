# -*- coding: utf-8 -*-
"""来源工厂。"""
from __future__ import annotations

from .demo import DemoSource
from .qqnt import QQNTSource
from .qqnt_db import QQNTDBSource
from .wechat import WeChatSource


def build_sources(cfg: dict, demo: bool = None) -> dict:
    if demo is None:
        demo = bool(cfg.get("demo", True))
    if demo:
        return {"qq": DemoSource("qq"), "wechat": DemoSource("wechat")}
    sources = cfg.get("sources") or {}
    qq_cfg = sources.get("qq") or {}
    qq_source = QQNTDBSource(qq_cfg) if qq_cfg.get("mode") == "qqnt_db" else QQNTSource(qq_cfg)
    return {
        "qq": qq_source,
        "wechat": WeChatSource(sources.get("wechat") or {}),
    }

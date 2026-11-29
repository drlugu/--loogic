# -*- coding: utf-8 -*-
"""MVP 自测：演示流程、日历去重、清理白名单、QQ 导出目录解析。"""
from __future__ import annotations

import importlib
import json
import os
import shutil
import sys
import tempfile
import time
import unittest
import uuid
from pathlib import Path


class MVPTest(unittest.TestCase):
    def setUp(self):
        base = Path(__file__).resolve().parent.parent / ".testtmp"
        base.mkdir(exist_ok=True)
        self.tmp = base / ("test-" + uuid.uuid4().hex[:8])
        self.tmp.mkdir()
        os.environ["CHAT_BRIDGE_ROOT"] = str(self.tmp)
        # 确保 timetable_store 在正确的根目录下重新加载
        for name in ("src.calendar", "src.timetable_store", "src.orchestrator",
                     "src.config", "src.paths", "src.cleanup"):
            sys.modules.pop(name, None)
        self.paths = importlib.import_module("src.paths")
        self.config = importlib.import_module("src.config")
        self.cleanup = importlib.import_module("src.cleanup")
        self.paths.ensure_dirs()
        cfg = self.config.default_config()
        cfg["demo"] = True
        cfg["run"]["extract_method"] = "rules"
        self.cfg = self.config.save(cfg)

    def tearDown(self):
        os.environ.pop("CHAT_BRIDGE_ROOT", None)
        shutil.rmtree(self.tmp, ignore_errors=True)

    def _wait(self, manager, run_id, timeout=20):
        deadline = time.time() + timeout
        while time.time() < deadline:
            run = manager.get(run_id)
            if run and run["status"] not in ("starting", "running"):
                return run
            time.sleep(0.05)
        raise AssertionError("run timeout")

    @staticmethod
    def _events(run):
        return [{k: v for k, v in item.items()
                 if k not in ("id", "conflicts", "selected") and not str(k).startswith("_")}
                for item in run["candidates"]]

    def test_demo_flow_and_dedupe(self):
        orchestrator = importlib.import_module("src.orchestrator")
        manager = orchestrator.RunManager()
        request = {
            "sources": ["qq", "wechat"],
            "chat_ids": {"qq": ["qq:group:1001"], "wechat": ["wechat:private:小行星"]},
            "since": "2026-11-23", "until": "2026-11-30",
            "media": True, "demo": True,
        }
        run = manager.start(request, self.cfg)
        run = self._wait(manager, run["id"])
        self.assertEqual(run["status"], "preview_ready")
        self.assertGreaterEqual(len(run["candidates"]), 4)
        titles = {item["title"] for item in run["candidates"]}
        self.assertIn("开会", titles)
        self.assertIn("吃饭", titles)
        # 候选之间的冲突提示
        conflicts = [item for item in run["candidates"] if item["conflicts"]]
        self.assertTrue(conflicts)

        result = manager.commit(run["id"], self._events(run), True, self.cfg)
        self.assertTrue(result["ok"])
        self.assertEqual(len(result["added"]), len(run["candidates"]))
        self.assertEqual(len(result["skipped"]), 0)

        calendar = importlib.import_module("src.calendar")
        self.assertEqual(len(calendar.list_events()["events"]), len(run["candidates"]))

        # 第二次运行同样的事件：去重，不重复写
        run2 = manager.start(request, self.cfg)
        run2 = self._wait(manager, run2["id"])
        result2 = manager.commit(run2["id"], self._events(run2), True, self.cfg)
        self.assertTrue(result2["ok"])
        self.assertEqual(len(result2["added"]), 0)
        self.assertEqual(len(result2["skipped"]), len(run2["candidates"]))
        self.assertEqual(len(calendar.list_events()["events"]), len(run["candidates"]))

    def test_cleanup_allow_and_refuse(self):
        export = self.paths.export_root() / "run-test"
        export.mkdir(parents=True)
        (export / "chat.json").write_text("{}", encoding="utf-8")
        result = self.cleanup.cleanup([str(export)], include_temp=False)
        self.assertTrue(result["ok"], result)
        self.assertFalse(export.exists())

        secret = self.tmp / "src" / "secret.txt"
        secret.parent.mkdir(parents=True, exist_ok=True)
        secret.write_text("x", encoding="utf-8")
        refused = self.cleanup.cleanup([str(secret)], include_temp=False)
        self.assertTrue(refused["refused"])
        self.assertTrue(secret.exists())

        cal = self.paths.timetable_dir() / "events.json"
        cal.write_text("[]", encoding="utf-8")
        refused_cal = self.cleanup.cleanup([str(cal)], include_temp=False)
        self.assertTrue(refused_cal["refused"])
        self.assertTrue(cal.exists())

    def test_cleanup_temp(self):
        target = self.tmp / "wechat-sensitive"
        target.mkdir()
        (target / "keys.json").write_text("{}", encoding="utf-8")
        old = self.cleanup.TEMP_SENSITIVE
        self.cleanup.TEMP_SENSITIVE = target
        try:
            result = self.cleanup.cleanup([], include_temp=True)
        finally:
            self.cleanup.TEMP_SENSITIVE = old
        self.assertFalse(target.exists())
        self.assertGreater(result["freed_bytes"], 0)

    def test_qq_export_dir(self):
        qqnt = importlib.import_module("src.adapters.qqnt")
        base = self.tmp / "qq-export"
        (base / "c2c").mkdir(parents=True)
        (base / "group").mkdir(parents=True)
        (base / "c2c" / "张三.json").write_text(json.dumps([
            {"time": "2026-12-01 15:00:00", "direction": "收",
             "contents": [["[文本]", "明天下午三点开会"]]},
            {"time": "2026-12-01 15:01:00", "direction": "发",
             "contents": [["[文本]", "收到"]]},
        ], ensure_ascii=False), encoding="utf-8")
        (base / "group" / "项目群.json").write_text(json.dumps([
            {"time": "2026-12-02 18:00:00", "sender": "李四", "sender_qq": 10002,
             "contents": [["[文本]", "晚上六点吃饭"]]},
        ], ensure_ascii=False), encoding="utf-8")
        rows = qqnt.parse_export_dir(str(base))
        self.assertEqual(len(rows), 2)
        names = {row["name"] for row in rows}
        self.assertEqual(names, {"张三", "项目群"})
        c2c = next(row for row in rows if row["name"] == "张三")
        self.assertEqual(c2c["messages"][0]["sender"], "张三")
        self.assertEqual(c2c["messages"][1]["sender"], "我")
        group = next(row for row in rows if row["name"] == "项目群")
        self.assertEqual(group["messages"][0]["sender"], "李四")

    def test_extract_fallback_order(self):
        chat_extract = importlib.import_module("src.chat_extract")
        conversations = [{
            "id": "t", "name": "测试", "source": "QQ", "type": "群聊",
            "messages": [{"sender": "张三", "time": "2026-11-29 10:00:00",
                          "text": "12月1日下午3点开会"}],
        }]
        local_rows = [{"title": "本地开会", "date": "2026-12-01",
                       "start": "15:00", "end": "16:00", "all_day": False,
                       "confidence": 0.9, "source_quote": "12月1日下午3点开会"}]
        api_rows = [{"title": "API开会", "date": "2026-12-01",
                     "start": "15:00", "end": "16:00", "all_day": False,
                     "confidence": 0.8, "source_quote": "12月1日下午3点开会"}]
        old_ollama = chat_extract._try_ollama
        try:
            # 本地成功：不应调用 API
            called = {"api": False}

            def local_ok(messages):
                return local_rows, "ollama:test"

            def api_should_not(messages):
                called["api"] = True
                raise AssertionError("本地成功后不应调用 API")

            chat_extract._try_ollama = local_ok
            result = chat_extract.extract(conversations, mode="auto", online_fn=api_should_not)
            self.assertTrue(result["method"].startswith("ollama"))
            self.assertFalse(called["api"])

            # 本地失败：走 API
            def local_fail(messages):
                raise RuntimeError("ollama down")

            chat_extract._try_ollama = local_fail
            result = chat_extract.extract(
                conversations, mode="auto",
                online_fn=lambda messages: (api_rows, "api:test"))
            self.assertTrue(result["method"].startswith("api"))
            self.assertEqual(result["events"][0]["title"], "API开会")

            # 本地和 API 都失败：规则兜底
            def api_fail(messages):
                raise RuntimeError("api down")

            result = chat_extract.extract(conversations, mode="auto", online_fn=api_fail)
            self.assertEqual(result["method"], "rules")
            self.assertTrue(any("本地" in w for w in result["warnings"]))
            self.assertTrue(any("在线" in w for w in result["warnings"]))
        finally:
            chat_extract._try_ollama = old_ollama

    def test_api_key_roundtrip(self):
        secrets = importlib.import_module("src.secrets")
        key = "sk-test-1234567890"
        secrets.save_api_key(key)
        self.assertTrue(secrets.has_api_key())
        self.assertEqual(secrets.load_api_key(), key)
        self.assertIn("****", secrets.hint())
        self.assertNotIn(key, secrets.hint())
        secrets.clear_api_key()
        self.assertFalse(secrets.has_api_key())


    def test_qqnt_db_adapter_mock(self):
        adapter_mod = importlib.import_module("src.adapters.qqnt_db")
        src = adapter_mod.QQNTDBSource({
            "qq_number": "10001",
            "db_dir": str(self.tmp / "nt_db"),
            "vendor_dir": "vendor/qqnt-chl",
        })
        source = self.tmp / "nt_db"
        source.mkdir()
        (source / "nt_msg.db").write_bytes(b"x")

        src._run_worker = lambda mode, out, since, until, chats=None, media_out=None: {
            "chats": [{"id": "qq:group:1", "name": "测试群", "type": "group",
                       "last_message_at": "2026-12-01 15:00:00"}]
        }
        src.status = lambda: {"ready": True}
        chats = src.list_chats()
        self.assertEqual(chats[0]["name"], "测试群")

        def fake_export(mode, out, since, until, chats=None, media_out=None):
            return {
                "conversations": [{
                    "id": "qq:group:1", "name": "测试群", "source": "QQ", "type": "群聊",
                    "messages": [{"sender": "张三", "time": "2026-12-01 15:00:00",
                                  "text": "明天开会", "media": []}],
                }],
                "media_report": {"total": 0, "matched": 0, "missing": 0},
            }

        src._run_worker = fake_export
        out_dir = self.tmp / "export"
        result = src.fetch([{"id": "qq:group:1"}], "2026-11-23", "2026-11-30",
                           media=True, out_dir=str(out_dir))
        self.assertEqual(result["conversations"][0]["source"], "QQ")
        self.assertTrue((out_dir / "chats.json").is_file())
        self.assertEqual(result["artifacts"], [str(out_dir)])


if __name__ == "__main__":
    unittest.main()

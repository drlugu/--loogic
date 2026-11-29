# -*- coding: utf-8 -*-
"""一键同步编排：检查来源 → 读取 → 统一 → 抽取 → 候选。"""
from __future__ import annotations

import threading
import traceback
from datetime import date, datetime, timedelta

from . import calendar, cleanup, extractor, paths
from .adapters import build_sources
from .adapters.base import AdapterError

SOURCE_LABEL = {"qq": "QQ", "wechat": "微信"}


class RunBusy(RuntimeError):
    pass


def _date_text(days: int) -> tuple[str, str]:
    until = date.today()
    since = until - timedelta(days=max(0, int(days) - 1))
    return since.isoformat(), until.isoformat()


def _stage(name: str, label: str) -> dict:
    return {"name": name, "label": label, "status": "pending", "message": ""}


def _overlaps(a: dict, b: dict) -> bool:
    if not a.get("date") or a.get("date") != b.get("date"):
        return False
    if a.get("all_day") or b.get("all_day"):
        return True
    start_a, end_a = a.get("start") or "", a.get("end") or ""
    start_b, end_b = b.get("start") or "", b.get("end") or ""
    if not (start_a and start_b):
        return False
    if not end_a:
        end_a = start_a
    if not end_b:
        end_b = start_b
    return start_a < end_b and start_b < end_a


def _same_event(a: dict, b: dict) -> bool:
    if a.get("source_ref") and b.get("source_ref"):
        return a.get("source_ref") == b.get("source_ref")
    return (str(a.get("title")) == str(b.get("title"))
            and (a.get("start") or a.get("date")) == (b.get("start") or b.get("date")))


def _attach_cross_conflicts(candidates: list[dict]) -> None:
    """候选之间也提示冲突，避免同一时间两条都被无感写入。"""
    for index, left in enumerate(candidates):
        for right in candidates[index + 1:]:
            if _same_event(left, right) or not _overlaps(left, right):
                continue
            for current, other in ((left, right), (right, left)):
                conflicts = current.setdefault("conflicts", [])
                if any(str(item.get("title")) == str(other.get("title")) for item in conflicts):
                    continue
                conflicts.append({"title": other.get("title"), "candidate": True})


class RunManager:
    def __init__(self):
        self._lock = threading.RLock()
        self._runs = {}
        self._active = ""

    # --- 查询 ---------------------------------------------------------
    def get(self, run_id: str) -> dict | None:
        with self._lock:
            run = self._runs.get(run_id)
            return self._public(run) if run else None

    def current(self) -> dict | None:
        with self._lock:
            run = self._runs.get(self._active)
            return self._public(run) if run else None

    def list_runs(self) -> list[dict]:
        with self._lock:
            return [self._public(run) for run in list(self._runs.values())[-20:]]

    # --- 启动 ---------------------------------------------------------
    def start(self, request: dict, cfg: dict) -> dict:
        with self._lock:
            active = self._runs.get(self._active)
            if active and active["status"] in ("running", "starting"):
                raise RunBusy("已有同步任务在运行")
            run_id = paths.new_id("run")
            run = {
                "id": run_id,
                "status": "starting",
                "created_at": paths.now_iso(),
                "stages": [],
                "candidates": [],
                "errors": [],
                "warnings": [],
                "artifacts": [],
                "stats": {"conversations": 0, "messages": 0, "images": 0},
                "media": {},
                "extract_method": "",
                "extract_mode": "",
                "request": request,
                "cleanup": None,
            }
            self._runs[run_id] = run
            self._active = run_id
        thread = threading.Thread(target=self._execute, args=(run_id, request, dict(cfg)),
                                  daemon=True)
        thread.start()
        return self.get(run_id)

    # --- 内部 ---------------------------------------------------------
    def _set(self, run_id: str, **fields):
        with self._lock:
            run = self._runs.get(run_id)
            if run:
                run.update(fields)

    def _stage(self, run_id: str, name: str, status: str, message: str = ""):
        with self._lock:
            run = self._runs.get(run_id)
            if not run:
                return
            for stage in run["stages"]:
                if stage["name"] == name:
                    stage["status"] = status
                    stage["message"] = message
                    return

    def _add_error(self, run_id: str, source: str, code: str, message: str):
        with self._lock:
            run = self._runs.get(run_id)
            if run:
                run["errors"].append({"source": source, "code": code, "message": message})

    def _execute(self, run_id: str, request: dict, cfg: dict):
        sources = [s for s in (request.get("sources") or ["qq", "wechat"])
                   if s in ("qq", "wechat")]
        stages = []
        for source in sources:
            stages.append(_stage("%s_status" % source, "检查 %s" % SOURCE_LABEL[source]))
            stages.append(_stage("%s_fetch" % source, "读取 %s" % SOURCE_LABEL[source]))
        stages.append(_stage("normalize", "统一消息格式"))
        stages.append(_stage("extract", "抽取待办"))
        self._set(run_id, status="running", stages=stages)

        until = str(request.get("until") or "")
        since = str(request.get("since") or "")
        if not since or not until:
            since, until = _date_text(cfg.get("run", {}).get("since_days", 7))
        media = bool(request.get("media", cfg.get("run", {}).get("media", True)))
        demo = bool(request.get("demo", cfg.get("demo", True)))
        try:
            adapters = build_sources(cfg, demo=demo)
            conversations = []
            artifacts = []
            media_total = {"total": 0, "matched": 0, "original": 0, "resized": 0,
                           "thumb_only": 0, "missing": 0, "invalid": 0, "remote_only": 0}
            any_fetch = False

            for source in sources:
                adapter = adapters[source]
                self._stage(run_id, "%s_status" % source, "running")
                try:
                    status = adapter.status()
                except Exception as exc:
                    self._stage(run_id, "%s_status" % source, "failed", str(exc))
                    self._add_error(run_id, source, "STATUS_FAILED", str(exc))
                    continue
                if not status.get("ready"):
                    self._stage(run_id, "%s_status" % source, "failed",
                                status.get("reason") or "来源未就绪")
                    self._add_error(run_id, source, status.get("code") or "NOT_READY",
                                    status.get("reason") or "来源未就绪")
                    continue
                self._stage(run_id, "%s_status" % source, "done", status.get("reason") or "就绪")

                selected = []
                wanted = set((request.get("chat_ids") or {}).get(source) or [])
                for chat in (cfg.get("sources", {}).get(source, {}).get("chats") or []):
                    if not chat.get("enabled"):
                        continue
                    if wanted and chat.get("id") not in wanted:
                        continue
                    selected.append(chat)
                if not selected:
                    self._stage(run_id, "%s_fetch" % source, "skipped", "没有选中的会话")
                    continue

                self._stage(run_id, "%s_fetch" % source, "running")
                out_dir = paths.export_root() / run_id / source
                try:
                    result = adapter.fetch(selected, since, until, media=media, out_dir=out_dir)
                except AdapterError as exc:
                    self._stage(run_id, "%s_fetch" % source, "failed", exc.message)
                    self._add_error(run_id, source, exc.code, exc.message)
                    continue
                except Exception as exc:
                    self._stage(run_id, "%s_fetch" % source, "failed", str(exc)[:300])
                    self._add_error(run_id, source, "FETCH_FAILED", str(exc)[:500])
                    continue

                convs = result.get("conversations") or []
                conversations.extend(convs)
                artifacts.extend(result.get("artifacts") or [])
                report = result.get("media_report") or {}
                for key in media_total:
                    media_total[key] += int(report.get(key) or 0)
                if result.get("errors"):
                    for err in result["errors"]:
                        self._add_error(run_id, source, err.get("code") or "PARTIAL",
                                        "%s：%s" % (err.get("chat") or "", err.get("error") or ""))
                    self._stage(run_id, "%s_fetch" % source, "partial",
                                "部分会话失败，已读取 %d 个" % len(convs))
                else:
                    self._stage(run_id, "%s_fetch" % source, "done",
                                "读取 %d 个会话" % len(convs))
                any_fetch = any_fetch or bool(convs)

            self._set(run_id, artifacts=artifacts)
            self._stage(run_id, "normalize", "running")
            message_count = sum(len(c.get("messages") or []) for c in conversations)
            image_count = sum(1 for c in conversations for m in (c.get("messages") or [])
                              if "[图片]" in str(m.get("text") or ""))
            self._set(run_id, stats={"conversations": len(conversations),
                                     "messages": message_count, "images": image_count},
                      media=media_total)
            if not conversations:
                self._stage(run_id, "normalize", "failed", "没有可抽取的对话")
                self._set(run_id, status="failed", warnings=["没有可抽取的对话"])
                return
            self._stage(run_id, "normalize", "done", "%d 个会话 / %d 条消息" %
                        (len(conversations), message_count))

            self._stage(run_id, "extract", "running")
            try:
                result = extractor.run(conversations, cfg, since=since, until=until)
            except Exception as exc:
                self._stage(run_id, "extract", "failed", str(exc)[:300])
                self._add_error(run_id, "extract", "EXTRACT_FAILED", str(exc)[:500])
                self._set(run_id, status="failed")
                return
            if not result.get("ok"):
                self._stage(run_id, "extract", "failed", result.get("error") or "抽取失败")
                self._add_error(run_id, "extract", "EXTRACT_FAILED",
                                result.get("error") or "抽取失败")
                self._set(run_id, status="failed")
                return

            candidates = []
            seen = set()
            for index, event in enumerate(result.get("events") or []):
                key = (event.get("title"), event.get("date"), event.get("start"),
                       bool(event.get("all_day")), event.get("location"))
                if key in seen:
                    continue
                seen.add(key)
                candidate = {
                    "id": "cand-%d" % index,
                    "title": event.get("title") or "待办",
                    "all_day": bool(event.get("all_day")),
                    "date": event.get("date") or (event.get("start") or "")[:10],
                    "end_date": event.get("end_date") or event.get("date") or "",
                    "start": event.get("start") or "",
                    "end": event.get("end") or "",
                    "location": event.get("location") or "",
                    "participants": event.get("participants") or "",
                    "notes": event.get("notes") or "",
                    "calendar": event.get("calendar") or "我的日历",
                    "confidence": float(event.get("_confidence") or 0.5),
                    "source_quote": event.get("_source_quote") or "",
                    "conversation": event.get("_conversation") or event.get("participants") or "",
                    "source": event.get("_source") or "",
                    "source_ref": event.get("source_ref") or "",
                    "selected": True,
                    "conflicts": [],
                }
                try:
                    candidate["conflicts"] = [
                        item for item in calendar.conflicts_for(candidate)
                        if not _same_event(item, candidate)
                    ]
                except Exception:
                    candidate["conflicts"] = []
                candidates.append(candidate)

            candidates.sort(key=lambda item: (item.get("date") or "", item.get("start") or ""))
            self._stage(run_id, "extract", "done",
                        "抽出 %d 条候选 · %s" % (len(candidates), result.get("method") or "规则"))
            _attach_cross_conflicts(candidates)
            warnings = list(result.get("warnings") or [])
            self._set(run_id, status="preview_ready", candidates=candidates,
                      warnings=warnings, extract_method=result.get("method") or "",
                      extract_mode=result.get("mode") or "")
        except Exception as exc:
            traceback.print_exc()
            self._add_error(run_id, "internal", "INTERNAL", str(exc)[:500])
            self._set(run_id, status="failed")

    # --- 提交/清理 ----------------------------------------------------
    def commit(self, run_id: str, events: list[dict], cleanup_enabled: bool,
               cfg: dict) -> dict:
        run = self.get(run_id)
        if not run:
            raise ValueError("run 不存在")
        if run["status"] not in ("preview_ready", "partial"):
            raise ValueError("当前运行不可写入（%s）" % run["status"])
        result = calendar.commit(events or [])
        added = result.get("added") or []
        skipped = result.get("skipped") or []
        errors = result.get("errors") or []
        if not added and errors:
            return {"ok": False, "error": "写入日历失败", "detail": errors,
                    "run": self.get(run_id)}

        cleanup_result = None
        if cleanup_enabled and (added or skipped):
            with self._lock:
                internal = self._runs.get(run_id)
                artifacts = list(internal.get("artifacts") or []) if internal else []
            cleanup_result = cleanup.cleanup(
                artifacts,
                include_temp=bool(cfg.get("cleanup", {}).get("temp", True)),
                include_screenshots=bool(cfg.get("cleanup", {}).get("screenshots", True)),
            )
        status = "committed"
        if cleanup_result and (cleanup_result.get("errors") or cleanup_result.get("refused")):
            status = "partial"
        self._set(run_id, status=status, cleanup=cleanup_result)
        return {"ok": True, "added": added, "skipped": skipped, "errors": errors,
                "cleanup": cleanup_result, "run": self.get(run_id)}

    def cleanup(self, run_id: str, cfg: dict) -> dict:
        with self._lock:
            run = self._runs.get(run_id)
            if not run:
                raise ValueError("run 不存在")
            artifacts = list(run.get("artifacts") or [])
        result = cleanup.cleanup(
            artifacts,
            include_temp=bool(cfg.get("cleanup", {}).get("temp", True)),
            include_screenshots=bool(cfg.get("cleanup", {}).get("screenshots", True)),
        )
        self._set(run_id, cleanup=result,
                  status="committed" if not result.get("errors") else "partial")
        return result

    def _public(self, run: dict) -> dict:
        if not run:
            return None
        return {
            "id": run["id"],
            "status": run["status"],
            "created_at": run.get("created_at"),
            "stages": [dict(stage) for stage in run.get("stages") or []],
            "candidates": [dict(c) for c in run.get("candidates") or []],
            "errors": list(run.get("errors") or []),
            "warnings": list(run.get("warnings") or []),
            "artifacts": list(run.get("artifacts") or []),
            "stats": dict(run.get("stats") or {}),
            "media": dict(run.get("media") or {}),
            "extract_method": run.get("extract_method") or "",
            "extract_mode": run.get("extract_mode") or "",
            "cleanup": run.get("cleanup"),
            "request": dict(run.get("request") or {}),
        }

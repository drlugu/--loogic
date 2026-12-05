#!/usr/bin/env python3
"""从拉取到本机的 loogic_ingest.db 生成标注骨架 JSONL（不含标签，供人工标注）。

用法：
    python tools/export-labeling-skeleton.py --db ingest.db --out datasets/labeling/real-skeleton-01.jsonl [--limit 200]
    python tools/export-labeling-skeleton.py --self-test

纪律：
- 输出文件包含聊天原文，只能留在本机，禁止提交；`.gitignore` 已排除 `real-*.jsonl`。
- 骨架里的 `isCommitment` 只是占位 false，必须人工逐条标注后才能用于评测。
- 标注口径见 docs/标注与评测.md；字段定义见 datasets/labeling/schema.json。
"""

import argparse
import json
import os
import sqlite3
import sys
import tempfile
from datetime import datetime


def iso_local(millis):
    """epoch 毫秒 → 本地 ISO 时间（作为相对时间解析基准）。"""
    return datetime.fromtimestamp(millis / 1000).strftime("%Y-%m-%dT%H:%M:%S")


def build_skeleton(row):
    """把 raw_message 行转成 schemaVersion=2 的标注样本（标签字段留空/占位）。"""
    return {
        "id": row["id"],
        "text": row["text"],
        "source": row["source_package"],
        "receivedAt": iso_local(row["received_at"]),
        "isCommitment": False,
        "direction": None,
        "what": None,
        "timeRaw": None,
        "timeStart": None,
        "timeEnd": None,
        "needsConfirm": False,
        "note": "",
        "synthetic": False,
        "schemaVersion": 2,
    }


def export_rows(db_path, out_path, limit):
    connection = sqlite3.connect(db_path)
    connection.row_factory = sqlite3.Row
    try:
        rows = connection.execute(
            "SELECT id, source_package, text, received_at FROM raw_message ORDER BY received_at DESC LIMIT ?",
            (limit,),
        ).fetchall()
    except sqlite3.Error as error:
        raise SystemExit(
            f"读取失败：{error}；请确认这是 loogic_ingest.db 且包含 raw_message 表"
        )
    finally:
        connection.close()

    with open(out_path, "w", encoding="utf-8") as handle:
        for row in rows:
            handle.write(json.dumps(build_skeleton(row), ensure_ascii=False) + "\n")
    return len(rows)


def self_test():
    """用内存 SQLite 构造与 App 相同的表结构，验证导出字段齐全且可回读。"""
    with tempfile.TemporaryDirectory() as temp_dir:
        db_path = os.path.join(temp_dir, "ingest.db")
        out_path = os.path.join(temp_dir, "skeleton.jsonl")
        connection = sqlite3.connect(db_path)
        connection.execute(
            "CREATE TABLE raw_message (id TEXT PRIMARY KEY, source_package TEXT, "
            "text TEXT, received_at INTEGER)"
        )
        connection.execute(
            "INSERT INTO raw_message VALUES ('m-2', 'com.tencent.mm', '明天下午三点开会', 2000)"
        )
        connection.execute(
            "INSERT INTO raw_message VALUES ('m-1', 'com.tencent.mobileqq', '周五前交报告', 1000)"
        )
        connection.commit()
        connection.close()

        count = export_rows(db_path, out_path, limit=10)
        if count != 2:
            print(f"自检失败：期望 2 条，实际 {count}")
            return 1

        with open(out_path, encoding="utf-8") as handle:
            samples = [json.loads(line) for line in handle if line.strip()]
        if [sample["id"] for sample in samples] != ["m-2", "m-1"]:
            print("自检失败：应按 received_at 倒序")
            return 1
        required = {
            "id", "text", "source", "receivedAt", "isCommitment", "direction", "what",
            "timeRaw", "timeStart", "timeEnd", "needsConfirm", "note",
            "synthetic", "schemaVersion",
        }
        for sample in samples:
            missing = required - sample.keys()
            if missing:
                print(f"自检失败：缺少字段 {sorted(missing)}")
                return 1
            if sample["schemaVersion"] != 2 or sample["synthetic"] or sample["isCommitment"]:
                print("自检失败：骨架默认值不符合约定")
                return 1
            if not sample["receivedAt"] or "T" not in sample["receivedAt"]:
                print("自检失败：receivedAt 必须是 ISO 本地时间")
                return 1
        print("自检通过：字段齐全、按时间倒序、schemaVersion=2")
        return 0


def main():
    parser = argparse.ArgumentParser(description="生成真实标注骨架 JSONL")
    parser.add_argument("--db", help="拉取到本机的 loogic_ingest.db 路径")
    parser.add_argument("--out", help="输出 JSONL 路径（建议 datasets/labeling/real-skeleton-*.jsonl）")
    parser.add_argument("--limit", type=int, default=200, help="最多导出多少条（默认 200）")
    parser.add_argument("--self-test", action="store_true", help="用内存数据库自检脚本")
    args = parser.parse_args()

    if args.self_test:
        return self_test()
    if not args.db or not args.out:
        parser.error("需要同时提供 --db 与 --out（或使用 --self-test）")
    if args.limit <= 0:
        parser.error("--limit 必须为正数")
    if not os.path.isfile(args.db):
        print(f"找不到数据库文件：{args.db}")
        return 2

    count = export_rows(args.db, args.out, args.limit)
    print(f"已导出 {count} 条到 {args.out}")
    print("注意：文件含聊天原文，仅限本机；请勿提交仓库。标注完成后再用于评测。")
    return 0


if __name__ == "__main__":
    sys.exit(main())

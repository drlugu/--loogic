#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""QQNT 本地库 worker。

在独立 Python（3.11+）下运行：
  1. qq_dump_db.exe 从 QQ 进程内存取 SQLCipher 密钥并解密 nt_msg.db；
  2. copy_tables_from_corrupt.py 修复库；
  3. 用上游 db.models / exporter 读取会话与消息；
  4. 图片按 md5 + 变体优先级从 nt_data/Pic 复制；
  5. 输出统一 JSON，finally 清理明文临时库。

不注入、不修改 QQ；只读进程内存 + 本地库。
"""
from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
import uuid
from datetime import datetime
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEFAULT_VENDOR = HERE.parent / "vendor" / "qqnt-chl"
PYDEPS = HERE.parent / "vendor" / "pydeps"
IMAGE_RE = re.compile(r"^([0-9a-fA-F]{32})(?:_([0-9A-Za-z]+))?(\.[A-Za-z0-9]+)?$")
HEX32_RE = re.compile(r"(?i)(?<![0-9a-f])[0-9a-f]{32}(?![0-9a-f])")


def _bootstrap(vendor: Path) -> None:
    paths = [HERE / "_stubs", PYDEPS, vendor]
    for path in paths:
        text = str(path)
        if not Path(path).is_dir():
            continue
        if text in sys.path:
            sys.path.remove(text)
        sys.path.insert(0, text)


def _run(cmd, cwd=None, timeout=600):
    return subprocess.run(
        [str(part) for part in cmd],
        cwd=str(cwd) if cwd else None,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
    )


def _fail(message: str):
    raise RuntimeError(message)


def _decrypt(qq: str, db_dir: str, vendor: Path, work: Path) -> Path:
    exe = vendor / "qq_dump_db" / "qq_dump_db.exe"
    if not exe.is_file():
        _fail("缺少 qq_dump_db.exe：%s" % exe)
    result = _run([exe, "--qq", qq, "--db-dir", db_dir], cwd=work, timeout=240)
    if result.returncode != 0:
        tail = (result.stderr or result.stdout or "").strip()[-400:]
        _fail("QQNT 数据库解密失败（退出码 %s）：%s" % (result.returncode, tail))
    files = sorted(work.rglob("nt_msg.db"))
    if not files:
        _fail("解密完成但没有找到 nt_msg.db；请确认 QQ 已登录且数据库目录正确")
    return files[0]


def _repair(nt_msg: Path, vendor: Path) -> Path:
    script = vendor / "copy_tables_from_corrupt.py"
    if not script.is_file():
        _fail("缺少 copy_tables_from_corrupt.py")
    result = _run([sys.executable, script, nt_msg], cwd=vendor, timeout=600)
    if result.returncode != 0:
        tail = (result.stderr or result.stdout or "").strip()[-400:]
        _fail("聊天库修复失败：%s" % tail)
    copied = nt_msg.with_name(nt_msg.stem + "_copied" + nt_msg.suffix)
    if not copied.is_file():
        _fail("修复后没有生成 %s" % copied.name)
    shutil.copy2(copied, nt_msg)
    return nt_msg


def _ts(value: str, end: bool = False) -> int:
    if not value:
        return 0 if not end else int(time.time())
    try:
        day = datetime.strptime(value[:10], "%Y-%m-%d")
    except ValueError:
        return 0 if not end else int(time.time())
    if end:
        day = day.replace(hour=23, minute=59, second=59)
    return int(day.timestamp())


def _iso(value) -> str:
    try:
        return datetime.fromtimestamp(int(value)).strftime("%Y-%m-%d %H:%M:%S")
    except Exception:
        return ""


def _magic_ext(path: Path) -> str:
    try:
        with path.open("rb") as handle:
            head = handle.read(16)
    except OSError:
        return ""
    if head.startswith(b"\xff\xd8\xff"):
        return ".jpg"
    if head.startswith(b"\x89PNG\r\n\x1a\n"):
        return ".png"
    if head.startswith(b"GIF87a") or head.startswith(b"GIF89a"):
        return ".gif"
    if head.startswith(b"RIFF") and head[8:12] == b"WEBP":
        return ".webp"
    if head[4:12] in (b"ftypavif", b"ftypavis"):
        return ".avif"
    return ""


def _flatten(contents) -> str:
    parts = []
    for item in contents or []:
        if isinstance(item, (list, tuple)) and len(item) >= 2:
            label, text = str(item[0] or ""), str(item[1] or "")
            if label == "[文本]":
                if text:
                    parts.append(text)
            elif label == "[图片]":
                parts.append("[图片]")
            elif label in ("[语音]", "[视频]", "[文件]", "[表情]", "[红包]", "[通话]"):
                parts.append(label)
            elif label:
                parts.append((label + " " + text).strip())
        elif item:
            parts.append(str(item))
    return " ".join(parts).strip()


def _md5_candidates(element) -> list[str]:
    values = []
    try:
        raw = bytes(element.md5HexStr)
        if raw:
            values.append(raw.hex())
    except Exception:
        pass
    for value in (
        getattr(element, "originImageMd5", ""),
        getattr(element, "fileName", ""),
        getattr(element, "imageFilePath", ""),
        getattr(element, "imageUrlOrigin", ""),
        getattr(element, "imageUrlHigh", ""),
        getattr(element, "imageUrlLow", ""),
    ):
        if not value:
            continue
        for match in HEX32_RE.findall(str(value)):
            values.append(match.lower())
    result = []
    for value in values:
        if value and value not in result:
            result.append(value)
    return result


def _build_image_index(pic_source: Path) -> dict:
    index = {}
    if not pic_source or not pic_source.is_dir():
        return index
    for path in pic_source.rglob("*"):
        try:
            if not path.is_file() or path.stat().st_size <= 0:
                continue
        except OSError:
            continue
        name = path.name
        if name.endswith(".tmp"):
            continue
        match = IMAGE_RE.match(name)
        if not match:
            continue
        md5, variant, suffix = match.group(1).lower(), (match.group(2) or "").lower(), (match.group(3) or "").lower()
        parts = {part.lower() for part in path.parts}
        in_ori = "ori" in parts
        in_thumb = "thumb" in parts
        if "oritemp" in parts or "thumbtemp" in parts:
            continue
        variant_rank = {"": 0, "0": 0, "hd": 1, "1080": 2, "720": 3, "t": 4}.get(variant, 5)
        score = (0 if in_ori else 1, variant_rank, 0 if suffix else 1)
        current = index.get(md5)
        if current is None or score < current["score"]:
            index[md5] = {"path": path, "score": score, "dir": "Ori" if in_ori else "Thumb",
                          "variant": variant, "suffix": suffix}
    return index


def _quality(info: dict) -> str:
    if info["dir"] == "Ori" and info["variant"] in ("", "0"):
        return "original"
    if info["dir"] == "Thumb":
        return "thumb"
    return "resized"


def _resolve_image(element, index: dict, media_out: Path, report: dict):
    report["total"] += 1
    direct = str(getattr(element, "imageFilePath", "") or "")
    if direct and direct.startswith("\\\\?\\"):
        direct = direct[4:]
    candidates = _md5_candidates(element)
    info = None
    for md5 in candidates:
        if md5 in index:
            info = index[md5]
            break
    if info is None and direct and Path(direct).is_file():
        info = {"path": Path(direct), "score": (9, 9, 9), "dir": "Direct",
                "variant": "0", "suffix": Path(direct).suffix.lower()}
    if info is None:
        report["missing"] += 1
        return None

    source = info["path"]
    ext = _magic_ext(source)
    if not ext:
        report["invalid"] += 1
        return None
    quality = _quality(info)
    try:
        media_out.mkdir(parents=True, exist_ok=True)
        md5 = candidates[0] if candidates else source.stem
        destination = media_out / ("%s_%s%s" % (md5, quality, ext))
        if not destination.is_file() or destination.stat().st_size != source.stat().st_size:
            shutil.copy2(source, destination)
    except OSError:
        report["missing"] += 1
        return None

    report["matched"] += 1
    if quality == "thumb":
        report["thumb_only"] += 1
    elif quality == "original":
        report["original"] += 1
    else:
        report["resized"] += 1
    return {"path": destination.name, "quality": quality}


def _collect_media(message, index: dict, media_out: Path, report: dict) -> list:
    media = []
    try:
        elements = message.elements.elements
    except Exception:
        return media
    for element in elements:
        if int(getattr(element, "type", 0) or 0) != 2:
            continue
        item = _resolve_image(element, index, media_out, report)
        if item:
            media.append(item)
    return media


def _new_report() -> dict:
    return {"total": 0, "matched": 0, "original": 0, "resized": 0,
            "thumb_only": 0, "missing": 0, "invalid": 0, "remote_only": 0}


def _load_db(db_root: Path):
    import db
    import db.models  # 触发 @DatabaseManager.register_model，必须先于 DatabaseManager 构造
    return db.DatabaseManager(db_root)


def _list_chats(dbman) -> dict:
    from sqlalchemy import func
    from db.models import C2cMessage, GroupMessage

    session = dbman.session
    chats = []
    try:
        rows = (session.query(C2cMessage.interlocutor_uid, func.max(C2cMessage.time))
                .group_by(C2cMessage.interlocutor_uid).all())
        for uid, last in rows:
            try:
                info = dbman.profile_info(uid)
            except Exception:
                info = None
            name = ""
            if info is not None:
                name = str(getattr(info, "remark", "") or getattr(info, "nickname", "") or
                           getattr(info, "qq_num", "") or uid)
            chats.append({
                "id": "qq:c2c:%s" % uid,
                "name": name or str(uid),
                "type": "private",
                "last_message_at": _iso(last),
            })
    except Exception:
        pass
    try:
        rows = (session.query(GroupMessage.mixed_group_num, func.max(GroupMessage.time))
                .group_by(GroupMessage.mixed_group_num).all())
        for group_num, last in rows:
            try:
                info = dbman.group_info(group_num)
            except Exception:
                info = None
            name = ""
            if info is not None:
                name = str(getattr(info, "remark", "") or getattr(info, "name", "") or group_num)
            chats.append({
                "id": "qq:group:%s" % group_num,
                "name": name or str(group_num),
                "type": "group",
                "last_message_at": _iso(last),
            })
    except Exception:
        pass
    chats.sort(key=lambda item: item.get("last_message_at") or "", reverse=True)
    return {"chats": chats[:300]}


def _export_chats(dbman, chat_ids: list, since: str, until: str,
                  pic_source: Path, media_out: Path) -> dict:
    from datetime import datetime as _dt
    from sqlalchemy import func
    from db.models import C2cMessage, GroupMessage
    from exporter.json.exporter import C2cJsonExporter, GroupJsonExporter

    session = dbman.session
    since_ts, until_ts = _ts(since), _ts(until, end=True)
    index = _build_image_index(pic_source)
    report = _new_report()
    conversations = []

    for chat_id in chat_ids:
        chat_id = str(chat_id)
        try:
            if chat_id.startswith("qq:c2c:"):
                uid = chat_id[len("qq:c2c:"):]
                try:
                    info = dbman.profile_info(uid)
                except Exception:
                    info = None
                name = str(getattr(info, "nickname", "") or getattr(info, "remark", "") or uid) if info else uid
                query = (session.query(C2cMessage)
                         .filter(C2cMessage.interlocutor_uid == uid)
                         .filter(C2cMessage.time >= since_ts, C2cMessage.time <= until_ts)
                         .order_by(C2cMessage.time))
                messages = []
                for message in query:
                    row = C2cJsonExporter(message).content_dict
                    text = _flatten(row.get("contents"))
                    if not text:
                        continue
                    sender = "我" if str(row.get("direction")) == "发" else name
                    media = _collect_media(message, index, media_out, report)
                    messages.append({"sender": sender, "time": row.get("time") or _iso(message.time),
                                     "text": text, "media": media})
                conversations.append({"id": chat_id, "name": name, "source": "QQ",
                                      "type": "私聊", "messages": messages})
            elif chat_id.startswith("qq:group:"):
                group_num = chat_id[len("qq:group:"):]
                try:
                    info = dbman.group_info(group_num)
                except Exception:
                    info = None
                name = str(getattr(info, "name", "") or getattr(info, "remark", "") or group_num) if info else group_num
                query = (session.query(GroupMessage)
                         .filter(GroupMessage.mixed_group_num == group_num)
                         .filter(GroupMessage.time >= since_ts, GroupMessage.time <= until_ts)
                         .order_by(GroupMessage.time))
                messages = []
                for message in query:
                    row = GroupJsonExporter(message).content_dict
                    text = _flatten(row.get("contents"))
                    if not text:
                        continue
                    media = _collect_media(message, index, media_out, report)
                    messages.append({"sender": str(row.get("sender") or "未知"),
                                     "time": row.get("time") or _iso(message.time),
                                     "text": text, "media": media})
                conversations.append({"id": chat_id, "name": name, "source": "QQ",
                                      "type": "群聊", "messages": messages})
        except Exception as exc:
            conversations.append({"id": chat_id, "name": chat_id, "source": "QQ",
                                  "type": "私聊", "messages": [],
                                  "error": "%s: %s" % (type(exc).__name__, exc)})
    return {"conversations": conversations, "media_report": report}


def _write(path: Path, data: dict):
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(path.suffix + ".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=2), encoding="utf-8")
    os.replace(tmp, path)


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description="QQNT local DB worker")
    parser.add_argument("--mode", choices=("list", "export"), required=True)
    parser.add_argument("--qq", required=True)
    parser.add_argument("--db-dir", required=True)
    parser.add_argument("--vendor", default=str(DEFAULT_VENDOR))
    parser.add_argument("--out", required=True)
    parser.add_argument("--since", default="")
    parser.add_argument("--until", default="")
    parser.add_argument("--chats-file", default="")
    parser.add_argument("--pic-source", default="")
    parser.add_argument("--media-out", default="")
    parser.add_argument("--work-dir", default="")
    parser.add_argument("--keep-temp", action="store_true")
    args = parser.parse_args(argv)

    vendor = Path(args.vendor).resolve()
    out = Path(args.out).resolve()
    work = Path(args.work_dir).resolve() if args.work_dir else \
        (out.parent / (".qqnt-work-" + uuid.uuid4().hex[:8]))
    pic_source = Path(args.pic_source).expanduser() if args.pic_source else \
        (Path(args.db_dir).parent / "nt_data" / "Pic")
    media_out = Path(args.media_out).resolve() if args.media_out else (out.parent / "media")

    _bootstrap(vendor)
    try:
        work.mkdir(parents=True, exist_ok=True)
        nt_msg = _decrypt(args.qq, args.db_dir, vendor, work)
        _repair(nt_msg, vendor)
        dbman = _load_db(nt_msg.parent)
        if args.mode == "list":
            result = _list_chats(dbman)
        else:
            chat_ids = []
            if args.chats_file:
                chat_ids = json.loads(Path(args.chats_file).read_text(encoding="utf-8"))
            if not isinstance(chat_ids, list) or not chat_ids:
                raise RuntimeError("export 模式需要 --chats-file（会话 id 数组）")
            result = _export_chats(dbman, chat_ids, args.since, args.until, pic_source, media_out)
        _write(out, result)
        print(json.dumps({"ok": True, "out": str(out),
                          "chats": len(result.get("chats") or []),
                          "conversations": len(result.get("conversations") or []),
                          "media": result.get("media_report") or {}}, ensure_ascii=False))
        return 0
    except Exception as exc:
        print(str(exc), file=sys.stderr)
        return 1
    finally:
        if not args.keep_temp:
            try:
                shutil.rmtree(work)
            except OSError:
                pass


if __name__ == "__main__":
    raise SystemExit(main())

# -*- coding: utf-8 -*-
"""API Key 本地存储。

Windows 下用 DPAPI（当前用户）加密；非 Windows/失败时才退回 base64 明文，
并在配置文件里明确标记 enc。任何接口都不返回完整 Key。
"""
from __future__ import annotations

import base64
import ctypes
import os
from ctypes import wintypes

from . import paths

FILE_NAME = "secrets.json"


class DATA_BLOB(ctypes.Structure):
    _fields_ = [
        ("cbData", wintypes.DWORD),
        ("pbData", ctypes.POINTER(ctypes.c_byte)),
    ]


def _blob(data: bytes):
    buffer = ctypes.create_string_buffer(data, len(data))
    return DATA_BLOB(len(data), ctypes.cast(buffer, ctypes.POINTER(ctypes.c_byte))), buffer


def _protect(text: str) -> str:
    if os.name != "nt":
        raise OSError("DPAPI 仅支持 Windows")
    crypt32 = ctypes.windll.crypt32
    crypt32.CryptProtectData.argtypes = [
        ctypes.POINTER(DATA_BLOB), wintypes.LPCWSTR, ctypes.POINTER(DATA_BLOB),
        ctypes.c_void_p, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(DATA_BLOB),
    ]
    crypt32.CryptProtectData.restype = wintypes.BOOL
    in_blob, keep = _blob(text.encode("utf-8"))
    out_blob = DATA_BLOB()
    ok = crypt32.CryptProtectData(
        ctypes.byref(in_blob), "chat-bridge", None, None, None, 0, ctypes.byref(out_blob)
    )
    if not ok:
        raise OSError("CryptProtectData 失败：%s" % ctypes.GetLastError())
    try:
        raw = ctypes.string_at(out_blob.pbData, out_blob.cbData)
        return base64.b64encode(raw).decode("ascii")
    finally:
        ctypes.windll.kernel32.LocalFree(out_blob.pbData)


def _unprotect(value: str) -> str:
    if os.name != "nt":
        raise OSError("DPAPI 仅支持 Windows")
    crypt32 = ctypes.windll.crypt32
    crypt32.CryptUnprotectData.argtypes = [
        ctypes.POINTER(DATA_BLOB), ctypes.POINTER(wintypes.LPWSTR), ctypes.POINTER(DATA_BLOB),
        ctypes.c_void_p, ctypes.c_void_p, wintypes.DWORD, ctypes.POINTER(DATA_BLOB),
    ]
    crypt32.CryptUnprotectData.restype = wintypes.BOOL
    raw = base64.b64decode(value.encode("ascii"))
    in_blob, keep = _blob(raw)
    out_blob = DATA_BLOB()
    ok = crypt32.CryptUnprotectData(
        ctypes.byref(in_blob), None, None, None, None, 0, ctypes.byref(out_blob)
    )
    if not ok:
        raise OSError("CryptUnprotectData 失败：%s" % ctypes.GetLastError())
    try:
        return ctypes.string_at(out_blob.pbData, out_blob.cbData).decode("utf-8")
    finally:
        ctypes.windll.kernel32.LocalFree(out_blob.pbData)


def _path():
    return paths.root() / FILE_NAME


def save_api_key(key: str) -> str:
    key = str(key or "").strip()
    path = _path()
    if not key:
        try:
            path.unlink()
        except OSError:
            pass
        return ""
    try:
        encoded = _protect(key)
        payload = {"version": 1, "enc": "dpapi", "api_key": encoded}
    except Exception:
        payload = {"version": 1, "enc": "plain",
                   "api_key": base64.b64encode(key.encode("utf-8")).decode("ascii")}
    paths.write_json(path, payload)
    return payload["enc"]


def load_api_key() -> str:
    data = paths.read_json(_path(), {}) or {}
    value = str(data.get("api_key") or "")
    if not value:
        return ""
    enc = str(data.get("enc") or "plain")
    try:
        if enc == "dpapi":
            return _unprotect(value)
        return base64.b64decode(value.encode("ascii")).decode("utf-8")
    except Exception:
        return ""


def has_api_key() -> bool:
    return bool(load_api_key())


def hint() -> str:
    key = load_api_key()
    if not key:
        return ""
    if len(key) <= 8:
        return "****"
    return key[:3] + "****" + key[-4:]


def clear_api_key() -> None:
    try:
        _path().unlink()
    except OSError:
        pass

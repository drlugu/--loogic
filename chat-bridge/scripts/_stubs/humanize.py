# -*- coding: utf-8 -*-
"""极简 humanize 兼容层：上游 exporter 只用到 naturalsize。"""
from __future__ import annotations


def naturalsize(value, binary=False, format="%.2f"):
    try:
        size = float(value or 0)
    except (TypeError, ValueError):
        return ""
    units = ["B", "KB", "MB", "GB", "TB"]
    base = 1024.0 if binary else 1000.0
    index = 0
    while size >= base and index < len(units) - 1:
        size /= base
        index += 1
    if index == 0:
        return "%d B" % int(size)
    return (format % size) + " " + units[index]

#!/usr/bin/env python3
"""资源死代码检查：app/src/main/res 里的 string/string-array/dimen/color 是否被引用。

用法：
    python tools/check-unused-strings.py

检查范围：
- `values/strings.xml`（含 string-array）与 `values/dimens.xml`、`values/colors.xml`（若存在）；
- 引用来源：`app/src/main` 下的 .kt 文件（`R.string.name` / `R.array.name` / `R.dimen.name` / `R.color.name`）
  与 .xml 文件（`@string/name` / `@array/name` / `@dimen/name` / `@color/name`）。

退出码：0 表示没有未引用资源；1 表示存在（输出清单）。
注意：本项目没有按名字动态取资源（getIdentifier）的写法，因此静态检查是可靠的。
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main")
RES = os.path.join(MAIN, "res")

RESOURCE_TYPES = {
    "string": ("R.string.", "@string/"),
    "string-array": ("R.array.", "@array/"),
    "dimen": ("R.dimen.", "@dimen/"),
    "color": ("R.color.", "@color/"),
}


def defined_names():
    found = {}
    values_dir = os.path.join(RES, "values")
    if not os.path.isdir(values_dir):
        return found
    for name in sorted(os.listdir(values_dir)):
        if not name.endswith(".xml"):
            continue
        path = os.path.join(values_dir, name)
        text = open(path, encoding="utf-8").read()
        for resource_type, pattern in (
            ("string", r"<string\s+name=\"([^\"]+)\""),
            ("string-array", r"<string-array\s+name=\"([^\"]+)\""),
            ("dimen", r"<dimen\s+name=\"([^\"]+)\""),
            ("color", r"<color\s+name=\"([^\"]+)\""),
        ):
            for match in re.findall(pattern, text):
                found[match] = resource_type
    return found


def referenced_names():
    used = set()
    for dirpath, _, files in os.walk(MAIN):
        for filename in files:
            if not (filename.endswith(".kt") or filename.endswith(".xml")):
                continue
            path = os.path.join(dirpath, filename)
            if path.startswith(os.path.join(RES, "values")):
                continue
            text = open(path, encoding="utf-8", errors="ignore").read()
            for resource_type, (kotlin_prefix, xml_prefix) in RESOURCE_TYPES.items():
                used.update(re.findall(re.escape(kotlin_prefix) + r"([A-Za-z0-9_]+)", text))
                used.update(re.findall(re.escape(xml_prefix) + r"([A-Za-z0-9_]+)", text))
    return used


def main():
    if not os.path.isdir(MAIN):
        print(f"未找到 {MAIN}")
        return 1
    defined = defined_names()
    used = referenced_names()
    unused = {name: kind for name, kind in defined.items() if name not in used}
    if unused:
        print(f"发现 {len(unused)} 个未引用资源：")
        for name, kind in sorted(unused.items()):
            print(f"  - {kind}: {name}")
        return 1
    print(f"资源引用检查通过：{len(defined)} 个资源全部有引用")
    return 0


if __name__ == "__main__":
    sys.exit(main())

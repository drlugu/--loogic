#!/usr/bin/env python3
"""材料一致性校验：

1. 测试数字：`docs/materials/*.md` 里的「N 次执行」「M 条唯一用例」必须等于当前测试结果；
2. 项目标识：六份材料都必须写明项目名「应诺」；
3. 作废口径：不得出现旧 B 方案（步骤级解题诊断）等已作废描述；
4. APK 大小：材料里的 debug APK 大小必须与 `app/build/outputs/apk/debug/*.apk` 实际大小一致（±0.3 MB）。

用法：
    python tools/check-materials.py

数据来源：各模块 build/test-results/**/TEST-*.xml（先运行 ./gradlew test 生成）。
只扫描 docs/materials/（开发日志保留历史数字，不参与校验）。
退出码：0 全部一致；1 有不一致；2 缺少测试结果。
"""

import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MATERIALS_DIR = os.path.join(ROOT, "docs", "materials")

# 六份参赛材料缺一不可（缺文件时数字校验会静默通过，所以单独断言存在性）
EXPECTED_MATERIALS = (
    "01-项目计划书.md",
    "02-技术研究报告.md",
    "03-设计及创新性分析报告.md",
    "04-项目开发文档.md",
    "05-项目测试文档.md",
    "06-AI辅助编程交互记录.md",
)

EXECUTIONS_PATTERN = re.compile(r"(\d+)\s*次执行")
UNIQUE_PATTERN = re.compile(r"(\d+)\s*条唯一用例")
APK_MB_PATTERN = re.compile(r"([0-9]+\.[0-9]+)\s*MB")

# 已作废的方案描述：旧 B 方案（步骤级解题诊断）不得出现在材料里
FORBIDDEN_PHRASES = ("B 方案", "步骤级解题诊断", "解题诊断")


def material_files():
    files = sorted(glob.glob(os.path.join(MATERIALS_DIR, "0*.md")))
    return files


def check_expected_materials(problems):
    checked = 0
    for name in EXPECTED_MATERIALS:
        checked += 1
        path = os.path.join(MATERIALS_DIR, name)
        if not os.path.isfile(path):
            problems.append(f"缺少材料文件：docs/materials/{name}")
    return checked


def collect_test_stats():
    """返回 (执行次数, 唯一用例数)。同一测试类在 debug/release 各跑一次时按类去重。"""
    per_class = {}
    for path in glob.glob(os.path.join(ROOT, "**", "build", "test-results", "**", "TEST-*.xml"), recursive=True):
        try:
            suite = ET.parse(path).getroot()
            name = suite.get("name") or path
            per_class.setdefault(name, []).append(int(suite.get("tests", "0")))
        except (ET.ParseError, ValueError):
            continue
    executions = sum(sum(counts) for counts in per_class.values())
    unique = sum(max(counts) for counts in per_class.values())
    return executions, unique


def check_test_numbers(files, executions, unique, problems):
    checked = 0
    for path in files:
        with open(path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, start=1):
                for match in EXECUTIONS_PATTERN.finditer(line):
                    checked += 1
                    if int(match.group(1)) != executions:
                        problems.append(
                            f"{os.path.relpath(path, ROOT)}:{line_number} 执行次数写 {match.group(1)}，实际 {executions}"
                        )
                for match in UNIQUE_PATTERN.finditer(line):
                    checked += 1
                    if int(match.group(1)) != unique:
                        problems.append(
                            f"{os.path.relpath(path, ROOT)}:{line_number} 唯一用例写 {match.group(1)}，实际 {unique}"
                        )
    return checked


def check_project_name(files, problems):
    ok = 0
    for path in files:
        with open(path, encoding="utf-8") as handle:
            text = handle.read()
        if "应诺" in text:
            ok += 1
        else:
            problems.append(f"{os.path.relpath(path, ROOT)} 未出现项目名「应诺」")
    return ok


def check_forbidden_phrases(files, problems):
    checked = 0
    for path in files:
        with open(path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, start=1):
                for phrase in FORBIDDEN_PHRASES:
                    if phrase in line:
                        checked += 1
                        problems.append(
                            f"{os.path.relpath(path, ROOT)}:{line_number} 出现已作废描述「{phrase}」"
                        )
    return checked


def check_apk_size(files, problems):
    apks = glob.glob(os.path.join(ROOT, "app", "build", "outputs", "apk", "debug", "*.apk"))
    if not apks:
        return -1  # 没有构建产物，跳过
    actual_mb = os.path.getsize(apks[0]) / (1024 * 1024)
    checked = 0
    for path in files:
        with open(path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, start=1):
                if "MB" not in line or ("APK" not in line and "debug" not in line.lower()):
                    continue
                match = APK_MB_PATTERN.search(line)
                if not match:
                    continue
                checked += 1
                claimed = float(match.group(1))
                if abs(claimed - actual_mb) > 0.3:
                    problems.append(
                        f"{os.path.relpath(path, ROOT)}:{line_number} APK 大小写 {claimed} MB，实际 {actual_mb:.2f} MB"
                    )
    return checked


def collect_module_stats():
    """按模块返回 {module: (executions, unique)}；module 为 TEST-*.xml 路径里 build 之前的相对目录。"""
    per_module = {}
    for path in glob.glob(os.path.join(ROOT, "**", "build", "test-results", "**", "TEST-*.xml"), recursive=True):
        rel = os.path.relpath(path, ROOT).replace("\\", "/")
        if "/build/" not in rel:
            continue
        module = rel.split("/build/")[0]
        try:
            suite = ET.parse(path).getroot()
        except ET.ParseError:
            continue
        name = suite.get("name") or path
        try:
            count = int(suite.get("tests", "0"))
        except ValueError:
            continue
        classes = per_module.setdefault(module, {})
        classes.setdefault(name, []).append(count)
    return {
        module: (sum(sum(counts) for counts in classes.values()), sum(max(counts) for counts in classes.values()))
        for module, classes in per_module.items()
    }


SUBTOTAL_PATTERN = re.compile(r"\|\s*\*\*小计\*\*\s*\|\s*\*\*(\d+)\*\*")
MODULE_TOTAL_PATTERNS = (
    ("core", re.compile(r"^\| core \| (\d+) \|", re.MULTILINE)),
    ("tools/evaluator", re.compile(r"^\| tools:evaluator \| (\d+) \|", re.MULTILINE)),
    ("tools/timebench", re.compile(r"^\| tools:timebench \| (\d+) \|", re.MULTILINE)),
    ("app", re.compile(r"^\| app（[^|]*） \| (\d+) \|", re.MULTILINE)),
)
GRAND_TOTAL_PATTERN = re.compile(r"^\| \*\*合计\*\* \| \*\*(\d+)\*\* \|", re.MULTILINE)


def check_module_totals(problems):
    """校验 05 文档里各模块「小计」与合计表：必须等于 XML 实际去重用例数。"""
    stats = collect_module_stats()
    if not stats:
        return 0
    path = os.path.join(MATERIALS_DIR, "05-项目测试文档.md")
    text = open(path, encoding="utf-8").read()
    checked = 0
    current = None
    for line in text.splitlines():
        if line.startswith("### "):
            if "（core）" in line:
                current = "core"
            elif "tools:evaluator" in line:
                current = "tools/evaluator"
            elif "tools:timebench" in line:
                current = "tools/timebench"
            elif "（app）" in line:
                current = "app"
            else:
                current = None
        match = SUBTOTAL_PATTERN.search(line)
        if match and current and current in stats:
            checked += 1
            expected = stats[current][1]
            if int(match.group(1)) != expected:
                problems.append(f"05-项目测试文档.md 「{current}」小计写 {match.group(1)}，实际 {expected}")
    for module, pattern in MODULE_TOTAL_PATTERNS:
        if module not in stats:
            continue
        for match in pattern.finditer(text):
            checked += 1
            expected = stats[module][1]
            if int(match.group(1)) != expected:
                problems.append(f"05-项目测试文档.md 合计表 {module} 写 {match.group(1)}，实际 {expected}")
    unique_total = sum(unique for _, unique in stats.values())
    for match in GRAND_TOTAL_PATTERN.finditer(text):
        checked += 1
        if int(match.group(1)) != unique_total:
            problems.append(f"05-项目测试文档.md 总合计写 {match.group(1)}，实际 {unique_total}")
    return checked


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass

    executions, unique = collect_test_stats()
    if executions == 0:
        print("未找到测试结果 XML，请先运行 ./gradlew test")
        return 2

    files = material_files()
    if not files:
        print("未找到 docs/materials/0*.md")
        return 1

    problems = []
    material_count = check_expected_materials(problems)
    number_count = check_test_numbers(files, executions, unique, problems)
    module_count = check_module_totals(problems)
    project_count = check_project_name(files, problems)
    forbidden_count = check_forbidden_phrases(files, problems)
    apk_count = check_apk_size(files, problems)

    print(f"当前测试结果：{executions} 次执行 / {unique} 条唯一用例")
    print(f"已校验材料文件 {material_count} 份；{number_count} 处数字声明；"
          f"{module_count} 处模块小计/合计；项目名 {project_count}/{len(files)} 份；"
          f"作废描述 {forbidden_count} 处；APK 大小声明 {apk_count} 处")
    if apk_count < 0:
        print("提示：未找到 debug APK，跳过大小校验（先运行 ./gradlew assembleDebug）")
    if problems:
        print("发现不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print("材料一致性校验通过 OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())

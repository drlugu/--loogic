#!/usr/bin/env python3
"""文档一致性校验：

1. 文档里的测试数字必须与当前测试结果一致（开发日志的待办池、m1 文档等）；
2. 「当前状态」类文档（roadmap 快照、最终验收核对清单）的执行/唯一用例数、模块小计、
   CI 文件引用数必须与最新一次全量测试/CI 配置一致（开发日志保留历史数字，不参与实时校验）；
3. CI 工作流里引用的工具脚本 / 数据集文件必须真实存在；
4. README、CHANGELOG、docs/ 下的相对 Markdown 链接必须指向存在的文件。

用法：
    python tools/check-docs.py

数据来源：各模块 build/test-results/**/TEST-*.xml（先运行 ./gradlew test 生成）。
退出码：0 一致；1 有不一致；2 缺少测试结果。
"""

import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 文档里允许出现的测试数字声明：模式 → 说明
TEST_NUMBER_PATTERNS = (
    (re.compile(r"统一为 (\d+) 条唯一用例"), "开发日志待办池"),
    (re.compile(r"当前 (\d+) 条唯一用例"), "m1 文档"),
)

# 「当前状态」类文档：这里的数字必须等于最新一次全量测试结果（不能保留历史值）。
STATE_SNAPSHOT_DOCS = (
    os.path.join(ROOT, "docs", "roadmap.md"),
    os.path.join(ROOT, "docs", "最终验收核对清单.md"),
)
STATE_EXEC_UNIQUE_PATTERN = re.compile(r"(\d+)\s*次?执行\s*/\s*(\d+)\s*条?唯一用例")
STATE_MODULE_PATTERN = re.compile(r"core (\d+)、evaluator (\d+)、timebench (\d+)、app (\d+)")
STATE_CI_PATTERN = re.compile(r"(\d+) 处 CI 文件引用")
STATE_MODULES = ("core", "evaluator", "timebench", "app")

LINK_PATTERN = re.compile(r"\[[^\]]*\]\(([^)\s]+)\)")
TOOL_PATTERN = re.compile(r"tools/[A-Za-z0-9_.\-]+\.py")
DATASET_PATTERN = re.compile(r"datasets/[A-Za-z0-9_./\-]+\.(?:jsonl|tsv|json|csv)")
WORKFLOW = os.path.join(ROOT, ".github", "workflows", "android-ci.yml")

# 材料里的数据集条数声明：文件名 → (正则, 期望数据源键)
DATASET_CLAIMS = (
    (r"corpus\.jsonl` 共 (\d+) 条", "time_corpus"),
    (r"时间解析 (\d+) 条合成语料", "time_corpus"),
    (r"抽取合成语料 \|\s*(\d+) 条", "extract_corpus"),
    (r"抽取 (\d+) 条合成语料", "extract_corpus"),
    (r"抽取语料 (\d+) 条", "extract_corpus"),
    (r"(\d+) 条\*\*合成\*\*样本", "sample_labels"),
)


def collect_test_stats():
    """返回 (执行次数, 唯一用例数, 各模块唯一用例数)。

    同一测试类在 debug/release 各跑一次时按类去重；模块按 `build/test-results` 之前的
    路径段推导（`tools/evaluator` → evaluator，`tools/timebench` → timebench）。
    """
    per_class = {}
    for path in glob.glob(os.path.join(ROOT, "**", "build", "test-results", "**", "TEST-*.xml"), recursive=True):
        try:
            suite = ET.parse(path).getroot()
        except (ET.ParseError, ValueError):
            continue
        name = suite.get("name") or path
        relative = os.path.relpath(path, ROOT)
        parts = relative.split(os.sep)
        module = parts[0]
        if module == "tools" and len(parts) > 2:
            module = parts[1]
        per_class.setdefault((module, name), []).append(int(suite.get("tests", "0")))
    executions = sum(sum(counts) for counts in per_class.values())
    unique = sum(max(counts) for counts in per_class.values())
    per_module = {}
    for (module, _), counts in per_class.items():
        per_module[module] = per_module.get(module, 0) + max(counts)
    return executions, unique, per_module


def check_state_snapshot_numbers(executions, unique, per_module, ci_count, problems):
    """校验「当前状态」文档里的数字：执行/唯一用例、模块小计、CI 引用数。"""
    checked = 0
    for path in STATE_SNAPSHOT_DOCS:
        if not os.path.isfile(path):
            continue
        relative = os.path.relpath(path, ROOT)
        text = _read_text(path)
        for match in STATE_EXEC_UNIQUE_PATTERN.finditer(text):
            checked += 1
            if int(match.group(1)) != executions or int(match.group(2)) != unique:
                problems.append(
                    f"{relative} 状态快照数字过期：「{match.group(0)}」"
                    f"应为 {executions} 次执行 / {unique} 条唯一用例"
                )
        for match in STATE_MODULE_PATTERN.finditer(text):
            checked += 1
            claimed = [int(group) for group in match.groups()]
            actual = [per_module.get(module, 0) for module in STATE_MODULES]
            if claimed != actual:
                problems.append(
                    f"{relative} 模块小计过期：「{match.group(0)}」"
                    f"应为 core {actual[0]}、evaluator {actual[1]}、timebench {actual[2]}、app {actual[3]}"
                )
        for match in STATE_CI_PATTERN.finditer(text):
            checked += 1
            if int(match.group(1)) != ci_count:
                problems.append(
                    f"{relative} CI 引用数过期：「{match.group(0)}」应为 {ci_count} 处"
                )
    return checked


def doc_files():
    files = [os.path.join(ROOT, "README.md"), os.path.join(ROOT, "CHANGELOG.md")]
    files += glob.glob(os.path.join(ROOT, "docs", "**", "*.md"), recursive=True)
    return sorted(f for f in files if os.path.isfile(f))


def check_test_numbers(unique, problems):
    checked = 0
    for path in doc_files():
        with open(path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, start=1):
                for pattern, label in TEST_NUMBER_PATTERNS:
                    for match in pattern.finditer(line):
                        checked += 1
                        if int(match.group(1)) != unique:
                            problems.append(
                                f"{os.path.relpath(path, ROOT)}:{line_number} {label}写 {match.group(1)}，实际 {unique}"
                            )
    return checked


def _read_text(path):
    with open(path, encoding="utf-8") as handle:
        return handle.read()


def expected_versions():
    """从构建配置读出真实版本，供材料版本声明比对。"""
    versions = {}
    toml = os.path.join(ROOT, "gradle", "libs.versions.toml")
    if os.path.isfile(toml):
        for line in _read_text(toml).splitlines():
            match = re.match(r'^(\w+)\s*=\s*"([^"]+)"', line.strip())
            if match:
                versions[match.group(1)] = match.group(2)

    gradle_version = None
    wrapper = os.path.join(ROOT, "gradle", "wrapper", "gradle-wrapper.properties")
    if os.path.isfile(wrapper):
        match = re.search(r"gradle-([\d.]+)-(?:bin|all)\.zip", _read_text(wrapper))
        if match:
            gradle_version = match.group(1)

    sdk = {}
    app_build = os.path.join(ROOT, "app", "build.gradle.kts")
    if os.path.isfile(app_build):
        build_text = _read_text(app_build)
        for key in ("compileSdk", "minSdk", "targetSdk"):
            match = re.search(rf"\b{key}\s*=\s*(\d+)", build_text)
            if match:
                sdk[key] = match.group(1)

    return {
        "agp": versions.get("agp"),
        "kotlin": versions.get("kotlin"),
        "robolectric": versions.get("robolectric"),
        "gradle": gradle_version,
        "minSdk": sdk.get("minSdk"),
        "compileSdk": sdk.get("compileSdk"),
    }


def prefix(version, parts=2):
    return ".".join(version.split(".")[:parts]) if version else None


def check_version_claims(problems):
    info = expected_versions()
    materials = os.path.join(ROOT, "docs", "materials")
    dev_doc = os.path.join(materials, "04-项目开发文档.md")
    test_doc = os.path.join(materials, "05-项目测试文档.md")
    checks = []

    if os.path.isfile(dev_doc):
        text = _read_text(dev_doc)
        if info["agp"]:
            checks.append((dev_doc, f"AGP {prefix(info['agp'])}", text))
        if info["kotlin"]:
            checks.append((dev_doc, f"Kotlin {info['kotlin']}", text))
        if info["gradle"]:
            checks.append((dev_doc, f"Gradle {prefix(info['gradle'])}", text))
        checks.append((dev_doc, "JDK 17", text))
        if info["minSdk"]:
            checks.append((dev_doc, f"API {info['minSdk']}", text))

    if os.path.isfile(test_doc) and info["robolectric"]:
        checks.append((test_doc, f"Robolectric {info['robolectric']}", _read_text(test_doc)))

    for path, needle, text in checks:
        if needle not in text:
            problems.append(f"{os.path.relpath(path, ROOT)} 版本声明缺失或与构建配置不一致：应包含「{needle}」")
    return len(checks)


def dataset_sizes():
    sizes = {}
    time_corpus = os.path.join(ROOT, "datasets", "time", "corpus.jsonl")
    if os.path.isfile(time_corpus):
        sizes["time_corpus"] = sum(
            1 for line in _read_text(time_corpus).splitlines() if line.strip().startswith("{")
        )
    extract_corpus = os.path.join(ROOT, "datasets", "extract", "corpus.tsv")
    if os.path.isfile(extract_corpus):
        sizes["extract_corpus"] = sum(
            1
            for line in _read_text(extract_corpus).splitlines()
            if line.strip() and not line.lstrip().startswith("#")
        )
    sample_labels = os.path.join(ROOT, "datasets", "labeling", "sample-labels.jsonl")
    if os.path.isfile(sample_labels):
        sizes["sample_labels"] = sum(
            1 for line in _read_text(sample_labels).splitlines() if line.strip() and not line.lstrip().startswith("#")
        )
    return sizes


def check_dataset_claims(problems):
    sizes = dataset_sizes()
    materials = glob.glob(os.path.join(ROOT, "docs", "materials", "*.md"))
    checked = 0
    for path in materials:
        text = _read_text(path)
        for pattern, key in DATASET_CLAIMS:
            if key not in sizes:
                continue
            for match in re.finditer(pattern, text):
                checked += 1
                if int(match.group(1)) != sizes[key]:
                    problems.append(
                        f"{os.path.relpath(path, ROOT)} 数据集条数声明不一致："
                        f"「{match.group(0)}」应为 {sizes[key]} 条"
                    )
    return checked


def check_ci_references(problems):
    if not os.path.isfile(WORKFLOW):
        problems.append(".github/workflows/android-ci.yml 不存在")
        return 0
    with open(WORKFLOW, encoding="utf-8") as handle:
        text = handle.read()
    checked = 0
    for pattern in (TOOL_PATTERN, DATASET_PATTERN):
        for match in pattern.finditer(text):
            relative = match.group(0)
            checked += 1
            if not os.path.isfile(os.path.join(ROOT, relative)):
                problems.append(f"CI 引用了不存在的文件：{relative}")
    return checked


def check_relative_links(problems):
    checked = 0
    for path in doc_files():
        base = os.path.dirname(path)
        with open(path, encoding="utf-8") as handle:
            for line_number, line in enumerate(handle, start=1):
                for match in LINK_PATTERN.finditer(line):
                    target = match.group(1)
                    if target.startswith(("http://", "https://", "mailto:", "#", "/")):
                        continue
                    resolved = os.path.normpath(os.path.join(base, target.split("#", 1)[0]))
                    checked += 1
                    if not os.path.exists(resolved):
                        problems.append(
                            f"{os.path.relpath(path, ROOT)}:{line_number} 链接指向不存在的文件：{target}"
                        )
    return checked


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8")
    except (AttributeError, ValueError):
        pass

    executions, unique, per_module = collect_test_stats()
    if executions == 0:
        print("未找到测试结果 XML，请先运行 ./gradlew test")
        return 2

    problems = []
    number_count = check_test_numbers(unique, problems)
    version_count = check_version_claims(problems)
    dataset_count = check_dataset_claims(problems)
    ci_count = check_ci_references(problems)
    link_count = check_relative_links(problems)
    snapshot_count = check_state_snapshot_numbers(executions, unique, per_module, ci_count, problems)

    print(f"当前测试结果：{executions} 次执行 / {unique} 条唯一用例")
    print(
        f"已校验 {number_count} 处文档数字、{version_count} 处版本声明、{dataset_count} 处数据集条数、"
        f"{ci_count} 处 CI 文件引用、{link_count} 个相对链接、{snapshot_count} 处状态快照数字"
    )
    if problems:
        print("发现不一致：")
        for problem in problems:
            print(f"  - {problem}")
        return 1
    print("文档一致性校验通过 OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())

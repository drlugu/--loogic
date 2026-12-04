"""把 docs/materials/*.md 转成 .docx（基础排版：标题/正文/表格/引用/代码块/列表）。

用法：
    python tools/materials/md2docx.py
输出：
    docs/materials/docx/<同名>.docx
"""

from __future__ import annotations

import re
from pathlib import Path

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.shared import Pt

ROOT = Path(__file__).resolve().parents[2]
SRC_DIR = ROOT / "docs" / "materials"
OUT_DIR = SRC_DIR / "docx"

HEADING = re.compile(r"^(#{1,6})\s+(.*)$")
TABLE_ROW = re.compile(r"^\|(.+)\|\s*$")
TABLE_SEP = re.compile(r"^\|[\s:|-]+\|\s*$")
BULLET = re.compile(r"^[-*]\s+(.*)$")
ORDERED = re.compile(r"^\d+\.\s+(.*)$")
QUOTE = re.compile(r"^>\s?(.*)$")


def add_quote(doc: Document, text: str) -> None:
    para = doc.add_paragraph()
    para.paragraph_format.left_indent = Pt(18)
    run = para.add_run(text)
    run.italic = True
    run.font.size = Pt(9)


def add_table(doc: Document, rows: list[list[str]]) -> None:
    if not rows:
        return
    cols = max(len(r) for r in rows)
    table = doc.add_table(rows=len(rows), cols=cols)
    table.style = "Table Grid"
    for i, row in enumerate(rows):
        for j in range(cols):
            cell = table.cell(i, j)
            cell.text = row[j] if j < len(row) else ""
            for p in cell.paragraphs:
                for run in p.runs:
                    run.font.size = Pt(9)


def convert(md_path: Path) -> Path:
    doc = Document()
    style = doc.styles["Normal"]
    style.font.name = "Microsoft YaHei"
    style.font.size = Pt(10.5)

    lines = md_path.read_text(encoding="utf-8").splitlines()
    table_buffer: list[list[str]] = []
    in_code = False
    code_lines: list[str] = []

    def flush_table() -> None:
        nonlocal table_buffer
        if table_buffer:
            add_table(doc, table_buffer)
            doc.add_paragraph()
            table_buffer = []

    for raw in lines:
        line = raw.rstrip()

        if line.startswith("```"):
            if in_code:
                para = doc.add_paragraph()
                para.paragraph_format.left_indent = Pt(12)
                run = para.add_run("\n".join(code_lines))
                run.font.name = "Consolas"
                run.font.size = Pt(9)
                code_lines = []
                in_code = False
            else:
                flush_table()
                in_code = True
            continue
        if in_code:
            code_lines.append(raw)
            continue

        if TABLE_ROW.match(line):
            if TABLE_SEP.match(line):
                continue
            cells = [c.strip() for c in line.strip("|").split("|")]
            table_buffer.append(cells)
            continue
        flush_table()

        if not line.strip():
            continue

        heading = HEADING.match(line)
        if heading:
            level = len(heading.group(1))
            doc.add_heading(heading.group(2).strip(), level=min(level, 3))
            continue

        quote = QUOTE.match(line)
        if quote:
            add_quote(doc, quote.group(1).strip())
            continue

        bullet = BULLET.match(line)
        if bullet:
            doc.add_paragraph(bullet.group(1).strip(), style="List Bullet")
            continue

        ordered = ORDERED.match(line)
        if ordered:
            doc.add_paragraph(ordered.group(1).strip(), style="List Number")
            continue

        para = doc.add_paragraph(line.strip())
        para.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY

    flush_table()
    doc.add_paragraph("—— 本文档由 docs/materials 下的 Markdown 底稿生成，正式提交前请按官方模板排版。")

    OUT_DIR.mkdir(parents=True, exist_ok=True)
    out = OUT_DIR / (md_path.stem + ".docx")
    doc.save(out)
    return out


def main() -> None:
    files = sorted(p for p in SRC_DIR.glob("*.md") if p.name != "README.md")
    for path in files:
        out = convert(path)
        print(f"{path.name} -> {out.relative_to(ROOT)} ({out.stat().st_size} B)")


if __name__ == "__main__":
    main()

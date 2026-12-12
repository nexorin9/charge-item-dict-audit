#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成取数层的共享样例与真实形态样例（可重跑、幂等）。

用法：python3 scripts/gen_ingest_samples.py

产出全部落在 tests/samples/：
  shared_catalog.json          四路共享样例（12 条，手工维护，本脚本只读取不覆盖）
  shared_catalog_his.json      HIS 接口分页响应样例
  shared_catalog_filedrop.xlsx 文件投递 xlsx（多表头 + 合并单元格）
  shared_catalog_filedrop.csv  文件投递 csv
  shared_catalog_official.xlsx 官方目录 xlsx（六列 + 映射列）
  gb18030_rare_chars.csv       GB18030 生僻字 csv
  multi_header_merged.xlsx     多表头 + 合并单元格 + 脏行 + 空行 + 重复表头
  missing_column.csv           缺「项目编码」列
  long_content.csv             超长项目内涵
  dirty_rows.csv               脏行计数
  official_catalog_snapshot.xlsx 8000 行官方目录快照（列值简短，控制文件体积）
  official_catalog_no_mapping.xlsx 缺映射列（E-CATALOG-MAP）
  official_catalog_version_conflict.xlsx 版本冲突（E-CATALOG-SCOPE）
"""

from __future__ import annotations

import csv
import json
import sys
from pathlib import Path

try:
    from openpyxl import Workbook
    from openpyxl.styles import Font
    from openpyxl.utils import get_column_letter
except ImportError as exc:  # pragma: no cover - 环境提示
    raise SystemExit("缺少 openpyxl，请先 pip install openpyxl：" + str(exc))

ROOT = Path(__file__).resolve().parent.parent
SAMPLES = ROOT / "tests" / "samples"
SHARED = SAMPLES / "shared_catalog.json"

FILEDROP_HEADERS = [
    "项目编码", "项目名称", "别名", "上级编码", "类别编码",
    "国家编码", "项目内涵", "状态", "价格", "版本",
]
OFFICIAL_HEADERS = [
    "项目编码", "名称", "别名", "上级编码", "类别编码", "国家编码",
    "项目内涵", "除外内容", "计价单位", "价格", "状态", "版本",
]
SIX_HEADERS = ["项目编码", "名称", "项目内涵", "除外内容", "计价单位", "价格"]
ALIAS_HEADER = "国家编码"


def load_shared() -> dict:
    with SHARED.open("r", encoding="utf-8") as handle:
        return json.load(handle)


def item_row(item: dict, official: bool = False) -> list[str]:
    base = [
        item["code"],
        item["name"],
        "、".join(item.get("aliases", [])),
        item.get("parent_code", ""),
        item.get("category_code", ""),
        item.get("official_code", ""),
        item.get("content", ""),
        item.get("status", "启用"),
        item.get("price", ""),
        item.get("source_version", "2024年版"),
    ]
    if not official:
        return base
    # 官方目录：在「项目内涵」后插入除外内容 / 计价单位，并补状态与版本
    return [
        item["code"],
        item["name"],
        "、".join(item.get("aliases", [])),
        item.get("parent_code", ""),
        item.get("category_code", ""),
        item.get("official_code", ""),
        item.get("content", ""),
        "无",
        "次",
        item.get("price", ""),
        item.get("status", "启用"),
        item.get("source_version", "2024年版"),
    ]


def write_csv(path: Path, headers: list[str], rows: list[list[str]], encoding: str = "utf-8") -> None:
    with path.open("w", encoding=encoding, newline="") as handle:
        writer = csv.writer(handle, lineterminator="\n")
        writer.writerow(headers)
        writer.writerows(rows)


def write_shared_xlsx(path: Path) -> None:
    shared = load_shared()
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "医疗收费项目目录"
    # 第 1 行分组标题（横向合并），第 2 行才是列名——检验多表头探测
    sheet.append(["医疗收费项目目录（2024年版）"] + [""] * 9)
    sheet.merge_cells(start_row=1, start_column=1, end_row=1, end_column=5)
    sheet.merge_cells(start_row=1, start_column=6, end_row=1, end_column=10)
    sheet.append(FILEDROP_HEADERS)
    for cell in sheet[2]:
        cell.font = Font(bold=True)
    for item in shared["items"]:
        sheet.append(item_row(item))
    # 合并「上级编码」列的两条同父子项行（第 4、5 行），检验向下回填且不改变原有父级
    sheet.merge_cells(start_row=4, start_column=4, end_row=5, end_column=4)
    for index in range(1, len(FILEDROP_HEADERS) + 1):
        sheet.column_dimensions[get_column_letter(index)].width = 24
    workbook.save(path)


def write_shared_official_xlsx(path: Path) -> None:
    shared = load_shared()
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "官方目录"
    sheet.append(OFFICIAL_HEADERS)
    for cell in sheet[1]:
        cell.font = Font(bold=True)
    for item in shared["items"]:
        sheet.append(item_row(item, official=True))
    for index in range(1, len(OFFICIAL_HEADERS) + 1):
        sheet.column_dimensions[get_column_letter(index)].width = 22
    workbook.save(path)


def write_multi_header_merged(path: Path) -> None:
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "真实导出形态"
    sheet.append(["院内收费价表 · 2024年版"] + [""] * 9)
    sheet.merge_cells(start_row=1, start_column=1, end_row=1, end_column=5)
    sheet.merge_cells(start_row=1, start_column=6, end_row=1, end_column=10)
    sheet.append(FILEDROP_HEADERS)
    rows = [
        ["010101001", "一般诊察费", "", "010101000", "0101", "010101001", "包括诊察、门诊病历书写等", "启用", "15.00", "2024年版"],
        ["010101002", "住院诊察费", "", "010101000", "0101", "010101002", "含住院查房与病情记录", "启用", "25.00", "2024年版"],
        ["020201001", "血常规检验", "血常规五分类", "020201000", "0202", "020201001", "含血细胞分析", "启用", "28.00", "2024年版"],
        ["040401001", "𬭸苗医体质辨识", "苗医体质辨识", "", "0404", "040401001", "含体质辨识与调养建议", "启用", "88.00", "2024年版"],
    ]
    for row in rows:
        sheet.append(row)
    # 合并「上级编码」列：子项行应回填 010101000
    sheet.merge_cells(start_row=3, start_column=4, end_row=4, end_column=4)
    sheet.append([])  # 空行，应跳过并计数
    sheet.append(FILEDROP_HEADERS)  # 重复表头行，应跳过并计数
    sheet.append(["", "缺编码脏行", "", "", "", "", "", "启用", "10.00", "2024年版"])
    workbook.save(path)


def write_snapshot(path: Path, rows: int = 8000) -> None:
    workbook = Workbook(write_only=True)
    sheet = workbook.create_sheet("公开目录")
    sheet.append(SIX_HEADERS)
    for index in range(rows):
        code = f"{100000000 + index:09d}"
        sheet.append([code, f"项目{index:04d}", "含常规操作", "无", "次", "10.00"])
    workbook.save(path)


def write_small_official(path: Path, *, mapping: bool, version: str) -> None:
    workbook = Workbook()
    sheet = workbook.active
    sheet.title = "官方目录"
    headers = list(SIX_HEADERS)
    if mapping:
        headers.append(ALIAS_HEADER)
    headers.append("版本")
    sheet.append(headers)
    for index in range(3):
        code = f"{200000000 + index:09d}"
        row = [code, f"目录项目{index}", "含内涵说明", "无", "次", "20.00"]
        if mapping:
            row.append(code)
        row.append(version)
        sheet.append(row)
    workbook.save(path)


def main() -> int:
    if not SHARED.is_file():
        raise SystemExit("共享样例不存在：" + str(SHARED))
    SAMPLES.mkdir(parents=True, exist_ok=True)
    shared = load_shared()
    items = shared["items"]

    # HIS 接口响应：带页码信息，供分页测试按 size 切片
    write_csv(
        SAMPLES / "shared_catalog_filedrop.csv",
        FILEDROP_HEADERS,
        [item_row(item) for item in items],
    )
    his_payload = {
        "code": 0,
        "message": "ok",
        "version": shared["version"],
        "total": len(items),
        "items": items,
    }
    (SAMPLES / "shared_catalog_his.json").write_text(
        json.dumps(his_payload, ensure_ascii=False, indent=2), encoding="utf-8"
    )

    write_shared_xlsx(SAMPLES / "shared_catalog_filedrop.xlsx")
    write_shared_official_xlsx(SAMPLES / "shared_catalog_official.xlsx")

    # GB18030 生僻字：UTF-8 严格解码必失败，GB18030 重试一次成功
    write_csv(
        SAMPLES / "gb18030_rare_chars.csv",
        FILEDROP_HEADERS,
        [
            ["040401001", "𬭸苗医体质辨识", "苗医体质辨识", "", "0404", "040401001", "含体质辨识", "启用", "88.00", "2024年版"],
            ["040401002", "龘靐动态心电监测", "", "", "0404", "040401002", "含24小时记录", "启用", "120.00", "2024年版"],
            ["040401003", "𰻞面食加工费", "", "", "0404", "040401003", "含加工", "启用", "6.00", "2024年版"],
        ],
        encoding="gb18030",
    )

    write_csv(
        SAMPLES / "missing_column.csv",
        ["甲列", "乙列", "丙列"],
        [["1", "无编码", "说明"]],
    )
    write_csv(
        SAMPLES / "long_content.csv",
        FILEDROP_HEADERS,
        [["060601001", "超长内涵项目", "", "", "0606", "060601001", "内涵" * 1200, "启用", "9.00", "2024年版"]],
    )
    write_csv(
        SAMPLES / "dirty_rows.csv",
        FILEDROP_HEADERS,
        [
            ["070701001", "正常项目", "", "", "0707", "070701001", "正常内涵", "启用", "10.00", "2024年版"],
            ["", "缺编码项目", "", "", "0707", "", "", "启用", "10.00", "2024年版"],
            ["070701002", "", "", "", "0707", "", "", "启用", "10.00", "2024年版"],
        ],
    )

    write_multi_header_merged(SAMPLES / "multi_header_merged.xlsx")
    write_snapshot(SAMPLES / "official_catalog_snapshot.xlsx")
    write_small_official(SAMPLES / "official_catalog_no_mapping.xlsx", mapping=False, version="2024年版")
    write_small_official(SAMPLES / "official_catalog_version_conflict.xlsx", mapping=True, version="2025年版")

    print("样例生成完成：" + str(SAMPLES))
    return 0


if __name__ == "__main__":
    sys.exit(main())

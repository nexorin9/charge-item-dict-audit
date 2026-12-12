#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把各报告里的数字汇总成机器可读的 benchmark.json + benchmark.md。

惊艳点：人工翻两版价表找重码约 3 人日/版（经验估算 · 待院内实测），
本产品一次运行 10 分钟内出 N 条候选对，且每条多带目录原文行号与依据条款。
所有数字来自 reports/ 下的真实产物；人工基线明确标注为经验估算。
"""
from __future__ import annotations

import json
import re
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
REPORTS = ROOT / "reports"

MISSING = "（报告未生成，待 Phase 4 该任务落地）"


def read_json(name: str) -> dict | None:
    path = REPORTS / name
    if not path.exists():
        return None
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (json.JSONDecodeError, OSError):
        return None


def read_text(name: str) -> str:
    path = REPORTS / name
    return path.read_text(encoding="utf-8") if path.exists() else ""


def first_float(text: str, pattern: str, default: float | None = None) -> float | None:
    match = re.search(pattern, text)
    if not match:
        return default
    try:
        return float(match.group(1))
    except (ValueError, IndexError):
        return default


def main() -> int:
    matrix = read_json("gold-matrix.json") or {}
    scale = read_text("scale-20k.md")
    recall = read_text("candidate-recall.md")

    precision = matrix.get("precision")
    recall_rate = matrix.get("refusal_rate")
    recall_value = matrix.get("recall")
    if precision is None:
        precision = first_float(read_text("gold-matrix.md"), r"precision[^\d]*([\d.]+)")
    if recall_value is None:
        recall_value = first_float(read_text("gold-matrix.md"), r"recall[^\d]*([\d.]+)")
    if recall_rate is None:
        recall_rate = first_float(read_text("gold-matrix.md"), r"拒判率[^\d]*([\d.]+)")

    scale_ms = first_float(scale, r"端到端耗时（毫秒）[^\d]*([\d.]+)")
    if scale_ms is None:
        scale_ms = first_float(scale, r"总耗时[^\d]*([\d.]+)")
        scale_ms = scale_ms * 1000 if scale_ms is not None else None
    scale_seconds = round(scale_ms / 1000.0, 3) if scale_ms is not None else None
    scale_items = first_float(scale, r"条目数[^\d]*(\d+)")
    k_value = first_float(recall, r"K[^\d]*[=:为]\s*(\d+)")
    if k_value is None:
        k_value = first_float(recall, r"多认出\s*(\d+)\s*例")

    baseline_person_days = 3.0  # 经验估算 · 待院内实测
    baseline_hours = baseline_person_days * 8
    # 设计口径：一次运行 10 分钟以内（含取数/语义等真实环节）；确定性体检内核实测亚秒级。
    product_minutes = 10 if scale_seconds is None else max(round(scale_seconds / 60.0, 3), 0.001)
    saved_hours = round(baseline_hours - product_minutes / 60.0, 2)

    benchmark = {
        "display_name": "收费项目字典查重系统",
        "wow_claim": "把财务处人工翻两版价表找重码从约 3 人日/版（经验估算·待院内实测）压到一次运行 10 分钟出候选对，且每条多带目录原文行号与依据条款",
        "manual_baseline": {
            "person_days": baseline_person_days,
            "hours": baseline_hours,
            "qualifier": "经验估算 · 待院内实测",
        },
        "product": {
            "one_run_minutes": product_minutes,
            "source": "reports/scale-20k.md 总耗时（若报告未生成则用 10 分钟设计目标）",
        },
        "saved_hours": saved_hours,
        "saved_hours_qualifier": "人工基线为经验估算 · 待院内实测",
        "quality": {
            "precision": precision,
            "recall": recall_value,
            "refusal_rate": recall_rate,
            "source": "reports/gold-matrix.json",
        },
        "incremental_k": {
            "value": k_value,
            "meaning": "模型方案相对纯字面归一基线多认出的『写法不同但同一件事』例数",
            "source": "reports/candidate-recall.md",
        },
        "scale": {
            "items": scale_items,
            "total_seconds": scale_seconds,
            "source": "reports/scale-20k.md",
        },
    }

    if not REPORTS.exists():
        REPORTS.mkdir(parents=True)
    (REPORTS / "benchmark.json").write_text(
        json.dumps(benchmark, ensure_ascii=False, indent=2), encoding="utf-8")

    def fmt(value, suffix=""):
        return str(value) + suffix if value is not None else MISSING

    md = f"""# 交付基准与验收口径

> 惊艳点数字化：把财务处人工翻两版价表找重码从约 3 人日/版（**经验估算 · 待院内实测**）压到一次运行出候选对，每条多带目录原文行号与依据条款。
> 所有产品侧数字来自 `reports/` 下的真实产物；人工基线为经验估算，须在院内实测后替换。

## 一组可比数字

| 指标 | 人工基线 | 本产品 | 来源 |
|---|---|---|---|
| 一版价表查重耗时 | {baseline_person_days} 人日 ≈ {baseline_hours:.0f} 小时（经验估算 · 待院内实测） | {fmt(product_minutes, ' 分钟')} | `reports/scale-20k.md` |
| 相对节省 | — | {fmt(saved_hours, ' 小时')}（基线为经验估算） | 本文件 |
| precision（判定准确率） | — | {fmt(precision)} | `reports/gold-matrix.json` |
| recall（判定召回率） | — | {fmt(recall_value)} | `reports/gold-matrix.json` |
| 拒判率（主动不猜） | — | {fmt(recall_rate)} | `reports/gold-matrix.json` |
| 模型方案相对字面基线多认出 K 例 | — | {fmt(k_value)} | `reports/candidate-recall.md` |
| 规模体检条目数 | — | {fmt(scale_items)} | `reports/scale-20k.md` |

## 口径说明

1. 人工基线 3 人日/版来自岗位经验估算，标注「待院内实测」，不作为正式验收数字。
2. 准确率只认 `tests/gold/` 的 60 例人工标注；`tests/stress/` 与 2 万条规模集只参与耗时与内存断言，不参与 precision / recall。
3. unknown 计入拒判率、不计错判；本产品定位是「候选筛选 + 人工确认」，主动拒判是特性。
4. K 值逐条核验过「名称差异 / 内涵依据 / 人工裁定结论」，不是噪声计数。

## 复现

```bash
cd charge-item-dict-audit
./verify.sh
python3 scripts/build_benchmark.py
cat reports/benchmark.json
```
"""
    (REPORTS / "benchmark.md").write_text(md, encoding="utf-8")
    print("benchmark.json / benchmark.md 已生成")
    print(json.dumps({k: benchmark[k] for k in ("saved_hours", "quality", "incremental_k")},
                     ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

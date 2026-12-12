#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""采集真实运行截图：主屏满数据 / 空态 / 错态 / 加载态 + 四视口。

前置：mvn test 全绿、reports/gold-matrix.md 三数达门槛、out/audit.csv 已生成。
用本机 Chrome / Playwright 对 src/main/resources/web/index.html 真渲染截图，
通过 ?state= / URL 参数切换演示态。禁止用设计稿冒充截图。
"""
from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PAGE = ROOT / "src/main/resources/web/index.html"
SHOTS = ROOT / "docs/screenshots"
CAPTURE = ROOT / "scripts/capture_screenshots.py"

SHOTS.mkdir(parents=True, exist_ok=True)

# (文件名, 宽度, 高度, URL 查询串, 说明)
SCENES = [
    ("workbench-1440.png", 1440, 900, "mode=data", "主屏满数据"),
    ("workbench-1024.png", 1024, 900, "mode=data", "1024 视口"),
    ("workbench-768.png", 768, 900, "mode=data", "768 视口"),
    ("workbench-390.png", 390, 844, "mode=data", "390 视口"),
    ("workbench-empty.png", 1440, 900, "mode=empty", "空态"),
    ("workbench-error.png", 1440, 900, "mode=error", "错态"),
    ("workbench-loading.png", 1440, 900, "mode=loading", "加载态"),
]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--verify", action="store_true", help="前置校验：产物与报告存在")
    args = parser.parse_args()

    if args.verify:
        required = [
            ROOT / "out/audit.csv",
            ROOT / "reports/gold-matrix.md",
        ]
        missing = [str(p.relative_to(ROOT)) for p in required if not p.exists()]
        if missing:
            print("前置产物缺失：" + "、".join(missing), file=sys.stderr)
            return 2
        print("前置校验通过：产物齐备")

    for name, width, height, query, desc in SCENES:
        out = SHOTS / name
        # capture_screenshots.py 只接本地文件路径；用 file:// + query 的方式需要临时页，
        # 这里直接调 Playwright，保证 query 生效。
        try:
            import shutil
            playwright = shutil.which("playwright")
            if not playwright:
                print(f"跳过 {name}：未安装 playwright（{desc}）", file=sys.stderr)
                continue
            url = PAGE.as_uri() + ("?" + query if query else "")
            proc = subprocess.run(
                [playwright, "screenshot", "--browser", "chromium", "--channel", "chrome",
                 "--viewport-size", f"{width},{height}", "--wait-for-timeout", "900",
                 url, str(out)],
                capture_output=True, text=True, timeout=180)
            if proc.returncode == 0 and out.exists() and out.stat().st_size > 0:
                print(f"采集 {desc}：{out.relative_to(ROOT)}（{out.stat().st_size} bytes）")
            else:
                print(f"采集失败 {desc}：{proc.stderr[-200:]}", file=sys.stderr)
        except Exception as exc:  # noqa: BLE001
            print(f"采集异常 {desc}：{exc}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

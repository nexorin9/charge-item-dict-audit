#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""对本地页面截图，落到 docs/screenshots/。

截图是真实渲染结果：页面加载的就是仓内的 tokens.css 与固化的 Lucide SVG，
不是设计稿，也不是「事后效果图」。

优先用 Playwright（视口尺寸精确，可指定本机 Chrome 通道）；没有 Playwright 时
退回 Chrome headless —— 注意 Chrome headless 会把窗口宽度钳到约 485px，
小于该值时窄屏截图会被裁掉，这种情况脚本会明确告警而不是假装拍到了。

    python3 scripts/capture_screenshots.py --page design-system/preview.html \
        --out docs/screenshots/tokens-preview-1440.png --width 1440 --height 1600

找不到任何渲染引擎时给出可操作的提示并以退出码 2 结束，不静默跳过。
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent

CHROME_CANDIDATES = [
    "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
    "/Applications/Chromium.app/Contents/MacOS/Chromium",
    "/Applications/Microsoft Edge.app/Contents/MacOS/Microsoft Edge",
    "/usr/bin/google-chrome",
    "/usr/bin/chromium",
    "/usr/bin/chromium-browser",
]


def find_chrome() -> "str | None":
    for candidate in CHROME_CANDIDATES:
        if Path(candidate).is_file():
            return candidate
    found = shutil.which("google-chrome") or shutil.which("chromium")
    return found


def capture_with_playwright(page: Path, out: Path, width: int, height: int) -> "str | None":
    """用 Playwright 精确设定视口截图；不可用时返回 None。"""
    playwright = shutil.which("playwright")
    if not playwright:
        return None
    cmd = [
        playwright, "screenshot",
        "--browser", "chromium",
        "--channel", "chrome",
        "--viewport-size", f"{width},{height}",
        "--wait-for-timeout", "1200",
        page.as_uri(), str(out),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
    if proc.returncode != 0 or not out.is_file() or out.stat().st_size == 0:
        return None
    return "playwright(chrome 通道)"


def capture_with_chrome(page: Path, out: Path, width: int, height: int, scale: int) -> "str | None":
    chrome = find_chrome()
    if not chrome:
        return None
    cmd = [
        chrome,
        "--headless",
        "--disable-gpu",
        "--no-sandbox",
        "--hide-scrollbars",
        "--force-device-scale-factor=%d" % scale,
        "--virtual-time-budget=4000",
        "--screenshot=%s" % out,
        "--window-size=%d,%d" % (width, height),
        page.as_uri(),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True, timeout=180)
    if not out.is_file() or out.stat().st_size == 0:
        return None
    if width < 485:
        print(
            "[告警] Chrome headless 会把窗口宽度钳到约 485px，%dpx 窄屏截图可能被裁掉；"
            "建议装 Playwright 后重拍。" % width,
            file=sys.stderr,
        )
    return "chrome headless"


def main(argv: "list[str] | None" = None) -> int:
    parser = argparse.ArgumentParser(description="本地页面截图（Playwright 优先，Chrome 兜底）")
    parser.add_argument("--page", required=True, help="相对项目根的 HTML 页面")
    parser.add_argument("--out", required=True, help="相对项目根的输出 PNG 路径")
    parser.add_argument("--width", type=int, default=1440)
    parser.add_argument("--height", type=int, default=900)
    parser.add_argument("--scale", type=int, default=2, help="设备像素比（仅 Chrome 兜底时生效）")
    args = parser.parse_args(argv)

    page = (PROJECT_ROOT / args.page).resolve()
    if not page.is_file():
        print(f"[错误] 页面不存在：{page}", file=sys.stderr)
        return 2
    out = (PROJECT_ROOT / args.out).resolve()
    out.parent.mkdir(parents=True, exist_ok=True)

    engine = capture_with_playwright(page, out, args.width, args.height)
    if engine is None:
        engine = capture_with_chrome(page, out, args.width, args.height, args.scale)
    if engine is None:
        print("[错误] 找不到 Playwright 或 Chrome，无法截图。", file=sys.stderr)
        return 2

    print(f"已截图 {out}（{args.width}x{args.height}，{engine}，{out.stat().st_size // 1024} KB）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

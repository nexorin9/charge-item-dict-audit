#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""核查工作台骨架的四档视口体检 + 真实截图。

做两件事：

1. 静态检查：styles.css 里必须出现的七态与动效写法（焦点可见、降级块、tabular-nums、
   粘性表头、三处动效时长令牌），少一条即失败。
2. 动态检查：真浏览器里打开 src/main/resources/web/index.html，逐档视口量
   —— 页面级横向溢出必须为 0、粘性表头必须生效、三区布局必须按断点折叠或叠放。

同时把每个视口的真实渲染截图落到 docs/screenshots/。

    python3 scripts/check_responsive.py

任何一条检查不通过，脚本以非 0 退出码结束并打印差异项。
"""

from __future__ import annotations

import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
WEB_DIR = PROJECT_ROOT / "src" / "main" / "resources" / "web"
PAGE = WEB_DIR / "index.html"
STYLES = WEB_DIR / "styles.css"
SHOT_DIR = PROJECT_ROOT / "docs" / "screenshots"

VIEWPORTS = [
    (1440, 900, "skeleton.png"),
    (1024, 900, "skeleton-1024.png"),
    (768, 900, "skeleton-768.png"),
    (390, 844, "skeleton-390.png"),
]

# 样式文件里必须出现的写法（令牌先行 + 七态 + 三处动效）
REQUIRED_CSS = [
    (":focus-visible", "焦点可见态"),
    ("prefers-reduced-motion", "动效降级块"),
    ("font-variant-numeric: tabular-nums", "数值列等宽数字"),
    ("position: sticky", "粘性表头"),
    ("translateY(1px)", "按钮按下位移 1px"),
    ("var(--dur-1)", "动效时长令牌 --dur-1"),
    ("var(--dur-3)", "动效时长令牌 --dur-3"),
    ("var(--dur-4)", "动效时长令牌 --dur-4"),
    ("--layout-focus-ring-width", "焦点环宽走令牌"),
]


def check_static() -> "list[str]":
    problems: "list[str]" = []
    text = STYLES.read_text(encoding="utf-8")
    for needle, label in REQUIRED_CSS:
        if needle not in text:
            problems.append("样式缺少「%s」（%s）" % (label, needle))
    return problems


def launch(playwright):
    """优先用本机 Chrome 通道；没有则退回 Playwright 自带的 Chromium。"""
    try:
        return playwright.chromium.launch(channel="chrome")
    except Exception:
        return playwright.chromium.launch()


def check_viewport(page, width: int, height: int) -> "list[str]":
    problems: "list[str]" = []
    page.set_viewport_size({"width": width, "height": height})
    page.goto(PAGE.as_uri())
    page.wait_for_selector("#candidate-body tr")
    # 等抽屉收起/展开的过渡跑完再量再截，否则拍到的是动画中间帧
    page.wait_for_timeout(500)

    metrics = page.evaluate(
        """() => {
          const doc = document.documentElement;
          const th = document.querySelector('.grid thead th');
          const summary = document.querySelector('.summary');
          const candidates = document.querySelector('.candidates');
          const drawer = document.querySelector('.drawer');
          const wrap = document.querySelector('.table-wrap');
          const rect = (el) => {
            const r = el.getBoundingClientRect();
            return {x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height)};
          };
          const headStyle = getComputedStyle(th);
          const drawerStyle = getComputedStyle(drawer);
          return {
            scrollWidth: doc.scrollWidth,
            clientWidth: doc.clientWidth,
            bodyScrollWidth: document.body.scrollWidth,
            innerWidth: window.innerWidth,
            stickyPosition: headStyle.position,
            headTop: headStyle.top,
            summary: rect(summary),
            candidates: rect(candidates),
            drawer: rect(drawer),
            drawerPosition: drawerStyle.position,
            wrapOverflowX: getComputedStyle(wrap).overflowX,
            wrapScrollWidth: wrap.scrollWidth,
            wrapClientWidth: wrap.clientWidth,
            rowCount: document.querySelectorAll('#candidate-body tr').length,
            metricCount: document.querySelectorAll('.metric').length,
            factCount: document.querySelectorAll('.fact').length,
            stateCells: document.querySelectorAll('.state-cell').length,
            drawerCollapsed: drawer.classList.contains('is-collapsed'),
            scrimHidden: document.querySelector('#drawer-scrim').hidden,
          };
        }"""
    )

    if metrics["scrollWidth"] > metrics["clientWidth"] + 1:
        problems.append(
            "视口 %d：页面级横向溢出，scrollWidth=%d > clientWidth=%d"
            % (width, metrics["scrollWidth"], metrics["clientWidth"])
        )
    if metrics["stickyPosition"] != "sticky":
        problems.append("视口 %d：表头未粘性，position=%s" % (width, metrics["stickyPosition"]))
    # 每页 50 行是分页规格（>200 行分页）；表格容器内部滚动，一屏可见 12–20 行。
    # 这里量的是 DOM 行数上限，不允许一次渲染超过一页。
    if metrics["rowCount"] < 12 or metrics["rowCount"] > 50:
        problems.append("视口 %d：候选表行数 %d 不在 12–50 行区间（每页 50）" % (width, metrics["rowCount"]))
    if metrics["metricCount"] > 10:
        problems.append("视口 %d：体检摘要指标位 %d 超过 10 个" % (width, metrics["metricCount"]))
    if metrics["factCount"] > 6:
        problems.append("视口 %d：证据抽屉事实位 %d 超过 6 个" % (width, metrics["factCount"]))

    # 三区折叠策略：宽屏三栏并排；≤1200 抽屉转浮层；≤1024 摘要栏退成横向条
    if width >= 1201:
        if not (metrics["summary"]["x"] < metrics["candidates"]["x"] < metrics["drawer"]["x"]):
            problems.append("视口 %d：三区未并排，摘要/候选/抽屉 x=%s/%s/%s"
                            % (width, metrics["summary"]["x"], metrics["candidates"]["x"], metrics["drawer"]["x"]))
    else:
        if metrics["drawerPosition"] != "fixed":
            problems.append("视口 %d：抽屉未转浮层，position=%s" % (width, metrics["drawerPosition"]))
    if width <= 1024:
        if metrics["summary"]["y"] >= metrics["candidates"]["y"]:
            problems.append("视口 %d：摘要栏未退到候选表上方" % width)
    if width <= 1200:
        # 浮层形态下抽屉默认收起，不能一进页面就盖住候选表
        if not metrics["drawerCollapsed"]:
            problems.append("视口 %d：浮层抽屉未默认收起，盖住候选表" % width)
        if not metrics["scrimHidden"]:
            problems.append("视口 %d：遮罩未随抽屉收起" % width)
    else:
        if metrics["drawerCollapsed"]:
            problems.append("视口 %d：宽屏抽屉不应收起" % width)

    # 宽屏时候选表必须整表可见（不靠横向滚动才看得见后几列），窄屏允许内部横向滚动
    if width >= 1024 and metrics["wrapScrollWidth"] > metrics["wrapClientWidth"] + 1:
        problems.append(
            "视口 %d：候选表出现横向滚动，%d > %d，后几列被挡住"
            % (width, metrics["wrapScrollWidth"], metrics["wrapClientWidth"])
        )

    return problems, metrics


def ensure_python_with_playwright() -> None:
    """默认 python3 可能没装 playwright；改用本机已装 playwright 的解释器重跑。"""
    try:
        import playwright.sync_api  # noqa: F401
        return
    except ImportError:
        pass
    if os.environ.get("WORKBENCH_PLAYWRIGHT_REEXEC") == "1":
        return
    candidates = [
        shutil.which("python3.10"),
        "/opt/homebrew/opt/python@3.10/bin/python3.10",
        shutil.which("python3.11"),
        shutil.which("python3.12"),
    ]
    for interp in candidates:
        if not interp or not Path(interp).is_file() or interp == sys.executable:
            continue
        probe = subprocess.run([interp, "-c", "import playwright.sync_api"], capture_output=True)
        if probe.returncode != 0:
            continue
        env = dict(os.environ, WORKBENCH_PLAYWRIGHT_REEXEC="1")
        os.execve(interp, [interp, str(Path(__file__).resolve())] + sys.argv[1:], env)


def main(argv: "list[str] | None" = None) -> int:
    parser = argparse.ArgumentParser(description="核查工作台骨架的四档视口体检")
    parser.add_argument("--no-shots", action="store_true", help="只检查，不截图")
    args = parser.parse_args(argv)

    if not PAGE.is_file() or not STYLES.is_file():
        print("[错误] 找不到 %s 或 %s" % (PAGE, STYLES), file=sys.stderr)
        return 2

    problems = check_static()
    for item in problems:
        print("[静态检查不通过] " + item)

    ensure_python_with_playwright()
    try:
        from playwright.sync_api import sync_playwright
    except ImportError:
        print("[错误] 未安装 playwright，无法做真实浏览器检查", file=sys.stderr)
        return 2

    SHOT_DIR.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as pw:
        browser = launch(pw)
        page = browser.new_page()
        console_errors: "list[str]" = []
        page.on("pageerror", lambda exc: console_errors.append(str(exc)))
        for width, height, name in VIEWPORTS:
            found, metrics = check_viewport(page, width, height)
            problems.extend(found)
            print(
                "视口 %4dx%-4d 行数=%-3d 摘要位=%-2d 事实位=%-2d 页面宽=%d/%d 表内滚=%d/%d 抽屉=%s"
                % (
                    width,
                    height,
                    metrics["rowCount"],
                    metrics["metricCount"],
                    metrics["factCount"],
                    metrics["scrollWidth"],
                    metrics["clientWidth"],
                    metrics["wrapScrollWidth"],
                    metrics["wrapClientWidth"],
                    metrics["drawerPosition"],
                )
            )
            if not args.no_shots:
                out = SHOT_DIR / name
                page.screenshot(path=str(out))
                print("  截图 %s（%d KB）" % (out.relative_to(PROJECT_ROOT), out.stat().st_size // 1024))
                if width == 1440:
                    full = SHOT_DIR / "skeleton-full.png"
                    page.screenshot(path=str(full), full_page=True)
                    print("  整页截图 %s（%d KB）" % (full.relative_to(PROJECT_ROOT), full.stat().st_size // 1024))
        if not args.no_shots:
            # 三态各留一张真实渲染截图（mode-switch 人工切换，方便复核）
            page.set_viewport_size({"width": 1440, "height": 900})
            page.goto(PAGE.as_uri())
            page.wait_for_selector("#candidate-body tr")
            for mode, name in (
                ("loading", "state-loading.png"),
                ("empty", "state-empty.png"),
                ("error", "state-error.png"),
            ):
                page.locator('.mode-switch__item[data-mode="%s"]' % mode).click()
                page.wait_for_timeout(300)
                out = SHOT_DIR / name
                page.screenshot(path=str(out))
                print("  三态截图 %s（%d KB）" % (out.relative_to(PROJECT_ROOT), out.stat().st_size // 1024))
        browser.close()

    if console_errors:
        problems.append("页面脚本报错：%s" % "; ".join(console_errors))

    if problems:
        print("")
        for item in problems:
            print("[不通过] " + item)
        return 1

    print("")
    print("四档视口（1440 / 1024 / 768 / 390）全部通过：页面无横向溢出、粘性表头生效、三区按断点折叠。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

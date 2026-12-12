#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""由 design-system/default/tokens.json 与 src/main/resources/icons/ 生成设计令牌速查页。

产出 design-system/preview.html：一页能看见全部色板、字号阶梯、间距栅格、圆角阴影、
动效时长、图标集与七态样例的速查表。页面颜色全部走 var(--…) 引用真实令牌，
取值文字由本脚本从 tokens.json 读出，避免与真源漂移。

    python3 scripts/build_preview.py
"""

from __future__ import annotations

import html
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from build_tokens import TOKENS_JSON, _collect  # noqa: E402

PROJECT_ROOT = Path(__file__).resolve().parent.parent
OUT_HTML = PROJECT_ROOT / "design-system" / "preview.html"
ICON_DIR = PROJECT_ROOT / "src" / "main" / "resources" / "icons"
NOTICE = ICON_DIR / "NOTICE.md"

COLOR_GROUPS = [
    ("bg", "底色"),
    ("text", "文字"),
    ("border", "描边"),
    ("primary", "主色（财务场景低饱和靛蓝）"),
    ("danger", "危险"),
    ("warning", "警告 / 待确认"),
    ("success", "成功 / 已闭环"),
    ("info", "信息"),
    ("row", "表格行态"),
    ("chart", "图表分组色"),
    ("", "其他"),
]


def _icons() -> "list[tuple[str, str]]":
    """从 NOTICE.md 取图标文件名与用途，图标本体直接引用固化的 SVG。"""
    if not NOTICE.is_file():
        return []
    pairs = []
    for line in NOTICE.read_text(encoding="utf-8").splitlines():
        if not line.startswith("| `"):
            continue
        cells = [c.strip() for c in line.strip().strip("|").split("|")]
        if len(cells) != 2:
            continue
        fname = cells[0].strip("`")
        if not fname.endswith(".svg"):
            continue
        pairs.append((fname, cells[1]))
    return pairs


def _color_group(css_name: str) -> str:
    """--color-bg-page → bg；--color-overlay → ''（无子分组）。"""
    parts = css_name.lstrip("-").split("-")
    return parts[1] if len(parts) > 2 else ""


def _swatch(css_name: str, value: str, desc: str) -> str:
    is_rgba = value.startswith("rgba")
    style = f"background: var({css_name});"
    if is_rgba:
        style = f"background: var({css_name});"
    return (
        '<div class="swatch">'
        f'<div class="chip" style="{style}"></div>'
        '<div class="swatch-body">'
        f'<code class="swatch-name">{html.escape(css_name)}</code>'
        f'<code class="swatch-value">{html.escape(value)}</code>'
        f'<span class="swatch-desc">{html.escape(desc)}</span>'
        "</div></div>"
    )


def render(tokens: "dict[str, object]") -> str:
    entries = _collect(tokens)
    colors = [(n, v, d) for n, v, d in entries if n.startswith("--color-")]
    sizes = [(n, v, d) for n, v, d in entries if n.startswith("--text-")]
    spaces = [(n, v, d) for n, v, d in entries if n.startswith("--space-")]
    radii = [(n, v, d) for n, v, d in entries if n.startswith("--radius-")]
    shadows = [(n, v, d) for n, v, d in entries if n.startswith("--shadow-")]
    durations = [(n, v, d) for n, v, d in entries if n.startswith("--dur-")]
    easings = [(n, v, d) for n, v, d in entries if n.startswith("--ease-")]

    parts: "list[str]" = []
    parts.append(
        '<!DOCTYPE html>\n<html lang="zh-CN">\n<head>\n<meta charset="utf-8">\n'
        '<meta name="viewport" content="width=device-width, initial-scale=1">\n'
        "<title>收费项目字典查重系统 · 设计令牌速查</title>\n"
        '<link rel="stylesheet" href="default/tokens.css">\n'
        '<link rel="stylesheet" href="preview.css">\n'
        "</head>\n<body>\n"
    )
    parts.append(
        '<header class="page-head">'
        '<div class="page-head-main">'
        "<h1>收费项目字典查重系统 · 设计令牌速查</h1>"
        '<p class="lead">本页由 <code>scripts/build_preview.py</code> 从 '
        "<code>design-system/default/tokens.json</code> 生成。色块取自真实令牌值，"
        "图标取自 <code>src/main/resources/icons/</code> 固化的 Lucide SVG（ISC）。</p>"
        "</div>"
        '<span class="badge">令牌先行 · 一屏一个主角 · 七态齐备</span>'
        "</header>"
    )

    # 色彩
    parts.append('<section class="block"><h2>色彩</h2>')
    for group_key, group_title in COLOR_GROUPS:
        items = [(n, v, d) for n, v, d in colors if _color_group(n) == group_key]
        if not items:
            continue
        parts.append(f'<h3 class="group-title">{html.escape(group_title)}</h3>')
        parts.append('<div class="swatch-grid">')
        for name, value, desc in items:
            parts.append(_swatch(name, value, desc))
        parts.append("</div>")
    parts.append("</section>")

    # 字号阶梯
    parts.append('<section class="block"><h2>字号阶梯</h2>')
    parts.append('<div class="type-list">')
    for name, value, desc in sizes:
        parts.append(
            f'<div class="type-row"><span class="type-tag">{html.escape(name)}</span>'
            f'<span class="type-sample" style="font-size: var({name})">收费项目字典体检</span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></section>")

    # 间距栅格
    parts.append('<section class="block"><h2>间距栅格（4 基数 / 8 主格）</h2>')
    parts.append('<div class="space-list">')
    for name, value, desc in spaces:
        parts.append(
            f'<div class="space-row"><span class="type-tag">{html.escape(name)}</span>'
            f'<span class="space-bar" style="width: var({name})"></span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></section>")

    # 圆角与阴影
    parts.append('<section class="block"><h2>圆角与阴影</h2><div class="two-col">')
    parts.append('<div class="card"><h4>圆角</h4><div class="radius-list">')
    for name, value, desc in radii:
        parts.append(
            f'<div class="radius-row"><span class="radius-box" style="border-radius: var({name})"></span>'
            f'<span class="type-tag">{html.escape(name)}</span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></div>")
    parts.append('<div class="card"><h4>阴影（三级：卡片 / 弹层 / 模态）</h4><div class="radius-list">')
    for name, value, desc in shadows:
        parts.append(
            f'<div class="radius-row"><span class="shadow-box" style="box-shadow: var({name})"></span>'
            f'<span class="type-tag">{html.escape(name)}</span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></div></div></section>")

    # 动效
    parts.append('<section class="block"><h2>动效（只三处，其余保持静态）</h2><div class="two-col">')
    parts.append('<div class="card"><h4>时长</h4><div class="radius-list">')
    for name, value, desc in durations:
        parts.append(
            f'<div class="radius-row"><span class="dur-bar" style="width: var({name})"></span>'
            f'<span class="type-tag">{html.escape(name)}</span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></div>")
    parts.append('<div class="card"><h4>缓动</h4><div class="radius-list">')
    for name, value, desc in easings:
        parts.append(
            f'<div class="radius-row"><span class="ease-dot" style="background: var(--color-primary-base)"></span>'
            f'<span class="type-tag">{html.escape(name)}</span>'
            f'<span class="type-meta">{html.escape(value)} · {html.escape(desc)}</span></div>'
        )
    parts.append("</div></div></div></section>")

    # 图标集
    icons = _icons()
    parts.append('<section class="block"><h2>图标集（Lucide · ISC · 禁 emoji）</h2>')
    parts.append(f'<p class="note">共 {len(icons)} 个固化 SVG，<code>stroke="currentColor"</code>，颜色随令牌走，SVG 内无色值字面量。</p>')
    parts.append('<div class="icon-grid">')
    for fname, purpose in icons:
        stem = fname.removesuffix(".svg")
        parts.append(
            f'<figure class="icon-cell"><img src="../src/main/resources/icons/{fname}" alt="{html.escape(stem)}" width="20" height="20">'
            f"<figcaption><code>{html.escape(stem)}</code><span>{html.escape(purpose)}</span></figcaption></figure>"
        )
    parts.append("</div></section>")

    # 七态
    parts.append(
        '<section class="block"><h2>七态齐备</h2>'
        '<p class="note">默认 / 悬停 / 按下 / 焦点可见 / 禁用 / 加载 / 空与错。'
        "核查类产品真实场景是「数据脏、网络抖、用户点错」，只做默认态等于只做了演示。</p>"
        '<div class="two-col">'
        '<div class="card"><h4>按钮</h4><div class="demo-row">'
        '<button class="btn btn-primary" type="button">提交调整单</button>'
        '<button class="btn btn-primary is-hover" type="button">悬停</button>'
        '<button class="btn btn-primary is-active" type="button">按下</button>'
        '<button class="btn btn-primary is-focus" type="button">焦点可见</button>'
        '<button class="btn btn-primary" type="button" disabled>禁用</button>'
        '<button class="btn btn-primary is-loading" type="button">加载中</button>'
        "</div></div>"
        '<div class="card"><h4>输入框</h4>'
        '<label class="field"><span class="field-label">价表文件</span>'
        '<input class="input" type="text" value="2026版价表_v3.xlsx" readonly></label>'
        '<label class="field is-error"><span class="field-label">官方项目编码</span>'
        '<input class="input" type="text" value="09010100" aria-invalid="true">'
        '<span class="field-error">编码不足 9 位，请核对「项目编码」列</span></label>'
        "</div></div>"
        '<div class="two-col">'
        '<div class="card"><h4>表格行态</h4><table class="demo-table"><thead><tr>'
        "<th>编码</th><th>项目名称</th><th>结论</th><th class=\"num\">行号</th>"
        "</tr></thead><tbody>"
        '<tr><td class="mono">ZL01010100</td><td>静脉采血</td>'
        '<td><span class="tag tag-warning">疑似重复</span></td><td class="num">128</td></tr>'
        '<tr class="is-selected"><td class="mono">ZL01010200</td><td>静脉采血（另开）</td>'
        '<td><span class="tag tag-success">已确认</span></td><td class="num">131</td></tr>'
        '<tr><td class="mono">ZL01020100</td><td>粪便常规检查</td>'
        '<td><span class="tag tag-danger">层级成环</span></td><td class="num">204</td></tr>'
        "</tbody></table></div>"
        '<div class="card"><h4>空态与错态</h4>'
        '<div class="state-card"><img src="../src/main/resources/icons/circle-x.svg" alt="" width="20" height="20">'
        '<div><strong>这一版价表没有命中疑似重复</strong>'
        "<p>共核对 1842 个收费项目，同码、层级挂错均未命中。</p>"
        '<button class="btn btn-secondary" type="button">导出体检表</button></div></div>'
        '<div class="state-card is-error"><img src="../src/main/resources/icons/circle-alert.svg" alt="" width="20" height="20">'
        '<div><strong>价表读取失败</strong>'
        "<p>第 3 行缺「项目编码」列，无法判定编码是否重复。</p>"
        '<button class="btn btn-secondary" type="button">换文件重试</button></div></div>'
        "</div></div></section>"
    )

    parts.append(
        '<footer class="page-foot">'
        "生成自 design-system/default/tokens.json · 图标来自 Lucide（ISC）· "
        "硬约束 uis/UI_BASELINE.md</footer>"
    )
    parts.append("</body>\n</html>\n")
    return "\n".join(parts)


def main() -> int:
    if not TOKENS_JSON.is_file():
        print(f"[错误] 找不到令牌真源：{TOKENS_JSON}", file=sys.stderr)
        return 2
    tokens = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    OUT_HTML.parent.mkdir(parents=True, exist_ok=True)
    OUT_HTML.write_text(render(tokens), encoding="utf-8")
    print(f"已生成 {OUT_HTML}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

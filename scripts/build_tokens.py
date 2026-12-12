#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""由 design-system/default/tokens.json 生成 tokens.css。

tokens.json 是设计令牌的唯一真源（W3C DTCG 格式）；tokens.css 是给界面用的
CSS 自定义属性投影。两者不同步会导致「改了令牌界面没变」，所以提供 --check：

    python3 scripts/build_tokens.py            # 生成（设计稿副本 + 运行时副本）
    python3 scripts/build_tokens.py --check    # 校验两份投影与真源一致

生成两份投影：
  design-system/default/tokens.css      —— 设计稿与令牌速查页用
  src/main/resources/web/tokens.css      —— 运行时副本，随 jar 打包，本地工作台随页面一起加载

命名映射（JSON 路径 → CSS 变量）：

    color.<组>.<项>   → --color-<组>-<项>
    color.<项>        → --color-<项>
    font.family.<项>  → --font-<项>
    font.weight.<项>  → --font-weight-<项>
    fontSize.<项>     → --text-<项>
    lineHeight.<项>   → --line-height-<项>
    space.<项>        → --space-<项>
    radius.<项>       → --radius-<项>
    shadow.<项>       → --shadow-<项>
    duration.<项>     → --dur-<项>
    easing.<项>       → --ease-<项>
    layout.<项>       → --layout-<项>
    zIndex.<项>       → --z-<项>
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from pathlib import Path

PROJECT_ROOT = Path(__file__).resolve().parent.parent
TOKENS_JSON = PROJECT_ROOT / "design-system" / "default" / "tokens.json"
TOKENS_CSS = PROJECT_ROOT / "design-system" / "default" / "tokens.css"
# 运行时副本：工作台页面（src/main/resources/web/）随 jar 一起打包，必须自带一份
# 同样的投影，否则本地工作台打开时拿不到令牌。两份都由本脚本从真源生成，不手改。
RUNTIME_TOKENS_CSS = PROJECT_ROOT / "src" / "main" / "resources" / "web" / "tokens.css"

# 顶层组 → CSS 变量名前缀与分组标题
GROUPS: "list[tuple[str, str, str]]" = [
    ("color", "--color", "色彩"),
    ("font", "", "字体"),
    ("fontSize", "--text", "字号阶梯（rem）"),
    ("lineHeight", "--line-height", "行高"),
    ("space", "--space", "间距栅格（4 基数 / 8 主格）"),
    ("radius", "--radius", "圆角"),
    ("shadow", "--shadow", "阴影（三级）"),
    ("duration", "--dur", "动效时长"),
    ("easing", "--ease", "缓动"),
    ("layout", "--layout", "布局尺寸"),
    ("zIndex", "--z", "层级"),
]

# 特殊路径：JSON 路径 → CSS 变量名（覆盖默认拼接规则）
EXPLICIT: "dict[str, str]" = {
    "font.family.sans": "--font-sans",
    "font.family.mono": "--font-mono",
    "font.weight.regular": "--font-weight-regular",
    "font.weight.medium": "--font-weight-medium",
    "font.weight.semibold": "--font-weight-semibold",
}

_CAMEL_RE = re.compile(r"(?<!^)(?=[A-Z])")


def _kebab(name: str) -> str:
    return _CAMEL_RE.sub("-", name).lower()


def _collect(node: "dict[str, object]", prefix: str = "") -> "list[tuple[str, str, str]]":
    """把 DTCG 树摊平成 (css 变量名, 取值, 说明) 列表，保持书写顺序。"""
    out: "list[tuple[str, str, str]]" = []
    for key, value in node.items():
        if key.startswith("$"):
            continue
        path = f"{prefix}.{key}" if prefix else key
        if isinstance(value, dict) and "$value" in value:
            css_name = EXPLICIT.get(path)
            if css_name is None:
                top = path.split(".")[0]
                group_prefix = next((p for g, p, _ in GROUPS if g == top), "--" + _kebab(top))
                tail = path.split(".")[1:]
                if top == "font":
                    # font.family.x → --font-x；font.weight.x → --font-weight-x
                    css_name = "--" + "-".join(_kebab(part) for part in tail)
                else:
                    css_name = group_prefix + "".join("-" + _kebab(part) for part in tail)
            out.append((css_name, str(value["$value"]), str(value.get("$description", ""))))
        elif isinstance(value, dict):
            out.extend(_collect(value, path))
    return out


def _section_of(css_name: str) -> str:
    for group, _, title in GROUPS:
        if group == "color" and css_name.startswith("--color-"):
            return title
        if group == "font" and css_name.startswith(("--font-", "--font-weight-")):
            return title
        if group == "fontSize" and css_name.startswith("--text-"):
            return title
        if group == "lineHeight" and css_name.startswith("--line-height-"):
            return title
        if group == "space" and css_name.startswith("--space-"):
            return title
        if group == "radius" and css_name.startswith("--radius-"):
            return title
        if group == "shadow" and css_name.startswith("--shadow-"):
            return title
        if group == "duration" and css_name.startswith("--dur-"):
            return title
        if group == "easing" and css_name.startswith("--ease-"):
            return title
        if group == "layout" and css_name.startswith("--layout-"):
            return title
        if group == "zIndex" and css_name.startswith("--z-"):
            return title
    return "其它"


def render(tokens: "dict[str, object]") -> str:
    entries = _collect(tokens)
    lines = [
        "/* 收费项目字典查重系统 · 设计令牌",
        " *",
        " * 本文件由 scripts/build_tokens.py 从 design-system/default/tokens.json 生成。",
        " * 请改 tokens.json 后重新生成，不要手改本文件。",
        " * 硬约束：uis/UI_BASELINE.md（令牌先行 / 一屏一个主角 / 七态齐备）。",
        " *",
        " * 规则：界面代码里除 0、1px、100% 外不得出现裸色值、裸字号、裸间距，一律走令牌。",
        " */",
        "",
        ":root {",
    ]
    current = None
    for css_name, value, desc in entries:
        section = _section_of(css_name)
        if section != current:
            if current is not None:
                lines.append("")
            lines.append(f"  /* === {section} === */")
            current = section
        comment = f"  /* {desc} */\n" if desc else ""
        lines.append(f"{comment}  {css_name}: {value};")
    lines.append("}")
    return "\n".join(lines) + "\n"


def main(argv: "list[str] | None" = None) -> int:
    parser = argparse.ArgumentParser(description="由 tokens.json 生成 tokens.css")
    parser.add_argument("--check", action="store_true", help="只校验同步，不写文件")
    args = parser.parse_args(argv)

    if not TOKENS_JSON.is_file():
        print(f"[错误] 找不到令牌真源：{TOKENS_JSON}", file=sys.stderr)
        return 2
    tokens = json.loads(TOKENS_JSON.read_text(encoding="utf-8"))
    rendered = render(tokens)

    if args.check:
        for target in (TOKENS_CSS, RUNTIME_TOKENS_CSS):
            if not target.is_file():
                print(f"[错误] 找不到 {target}", file=sys.stderr)
                return 1
            current = target.read_text(encoding="utf-8")
            if current != rendered:
                print(
                    "[不一致] %s 与 tokens.json 不同步，请运行 python3 scripts/build_tokens.py"
                    % target.relative_to(PROJECT_ROOT),
                    file=sys.stderr,
                )
                return 1
        print("tokens.css 与 tokens.json 一致（含运行时副本 src/main/resources/web/tokens.css）")
        return 0

    count = rendered.count(": ")
    for target in (TOKENS_CSS, RUNTIME_TOKENS_CSS):
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(rendered, encoding="utf-8")
        print(f"已生成 {target.relative_to(PROJECT_ROOT)}（{count} 个令牌）")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

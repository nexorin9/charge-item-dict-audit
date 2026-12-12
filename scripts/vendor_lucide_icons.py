#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把 Lucide 图标固化为独立 SVG 文件，落到 src/main/resources/icons/。

来源：lucide-react 发行包内的图标节点数据（上游 https://github.com/lucide-icons/lucide，
许可 ISC）。固化的 SVG 采用 Lucide 官方独立 SVG 模板：`stroke="currentColor"`、
`fill="none"`，不含任何色值字面量，图标颜色由界面令牌（--color-*）决定。

用法：
    python3 scripts/vendor_lucide_icons.py --lucide-dir <lucide-react>/dist/esm/icons

产物已随仓提交，重新固化只为扩图标集时使用。
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import sys
from pathlib import Path

# 界面用到的图标集：文件名 -> 用途说明（同时写入 icons/NOTICE.md）
ICON_SET: "dict[str, str]" = {
    "scan-search": "体检扫描（跑一次价表体检）",
    "list-checks": "疑似重复候选清单",
    "list-tree": "层级挂接树",
    "triangle-alert": "疑似重复 / 待确认告警",
    "circle-check": "已确认 / 通过",
    "circle-alert": "错误态",
    "circle-x": "空态 / 无结果",
    "info": "依据说明",
    "file-text": "价表文件与原文行",
    "file-check-2": "字典调整单",
    "git-branch": "父子层级关系",
    "network": "目录本体图",
    "refresh-cw": "重跑体检",
    "folder-open": "文件投递取数",
    "database": "只读数据库视图取数",
    "plug": "院内正式接口取数",
    "book-open": "官方价格目录对照",
    "download": "导出台账",
    "send": "提交调整单",
    "undo-2": "撤回勾选",
    "shield-check": "依据条款核对",
    "history": "批次历史",
    "copy": "复制行号",
    "filter": "筛选候选",
    "chevron-down": "展开分组",
    "chevron-right": "折叠分组",
    "loader-circle": "加载中",
    "rows-3": "表格视图",
}

_ATTR_RE = re.compile(r"([A-Za-z][A-Za-z0-9_-]*)\s*:\s*(\"[^\"]*\"|'[^']*'|-?\d+(?:\.\d+)?)")
_KEY_RE = re.compile(r"\bkey\s*:\s*\"[^\"]*\"\s*,?\s*")
_ELEMENT_RE = re.compile(r"\[\s*\"([a-z]+)\"\s*,\s*\{(.*?)\}\s*\]", re.S)
_REEXPORT_RE = re.compile(r"export\s*\{\s*default\s*\}\s*from\s*'\./([^']+)'")


def _parse_attrs(blob: str) -> "dict[str, object]":
    """把 JS 对象字面量片段转成可 json 化的 dict（去掉 React 的 key 字段）。"""
    cleaned = _KEY_RE.sub("", blob)
    pairs = []
    for name, value in _ATTR_RE.findall(cleaned):
        if value[:1] in "\"'":
            value = json.dumps(value[1:-1])
        pairs.append(f'"{name}": {value}')
    return json.loads("{" + ",".join(pairs) + "}")


def _load_icon(lucide_dir: Path, name: str) -> "dict[str, object]":
    """读取单个图标定义；别名文件会自动跟随 re-export 找到真正的定义。"""
    path = lucide_dir / f"{name}.mjs"
    if not path.is_file():
        raise FileNotFoundError(f"图标不存在：{path}")
    text = path.read_text(encoding="utf-8")

    redirect = _REEXPORT_RE.search(text)
    if redirect and "__iconData" not in text:
        return _load_icon(lucide_dir, redirect.group(1).removesuffix(".mjs"))

    start = text.find("__iconData = ")
    if start < 0:
        raise ValueError(f"{path} 里找不到 __iconData 定义")
    start += len("__iconData = ")
    end = text.find("__iconData.node;", start)
    if end < 0:
        end = text.find("\n};", start) + 3
    literal = text[start:end]

    node_start = literal.find("node: [")
    if node_start < 0:
        raise ValueError(f"{path} 里找不到 node 数组")
    node_start += len("node: ")
    depth = 0
    idx = node_start
    while idx < len(literal):
        if literal[idx] == "[":
            depth += 1
        elif literal[idx] == "]":
            depth -= 1
            if depth == 0:
                break
        idx += 1
    node_text = literal[node_start: idx + 1]

    elements = []
    for tag, blob in _ELEMENT_RE.findall(node_text):
        elements.append((tag, _parse_attrs(blob)))
    if not elements:
        raise ValueError(f"{path} 里解析不出图标节点")
    return {"name": name, "elements": elements}


def _render_svg(icon: "dict[str, object]") -> str:
    lines = [
        "<svg",
        '  xmlns="http://www.w3.org/2000/svg"',
        '  width="24"',
        '  height="24"',
        '  viewBox="0 0 24 24"',
        '  fill="none"',
        '  stroke="currentColor"',
        '  stroke-width="2"',
        '  stroke-linecap="round"',
        '  stroke-linejoin="round"',
        ">",
    ]
    for tag, attrs in icon["elements"]:  # type: ignore[index]
        rendered = " ".join(f'{k}="{v}"' for k, v in attrs.items())
        lines.append(f"  <{tag} {rendered} />")
    lines.append("</svg>")
    return "\n".join(lines) + "\n"


def main(argv: "list[str] | None" = None) -> int:
    parser = argparse.ArgumentParser(description="固化 Lucide 图标为独立 SVG")
    parser.add_argument("--lucide-dir", required=True, help="lucide-react 的 dist/esm/icons 目录")
    parser.add_argument("--out", default=None, help="输出目录（默认 src/main/resources/icons）")
    args = parser.parse_args(argv)

    project_root = Path(__file__).resolve().parent.parent
    out_dir = Path(args.out) if args.out else project_root / "src" / "main" / "resources" / "icons"
    lucide_dir = Path(args.lucide_dir)
    if not lucide_dir.is_dir():
        print(f"[错误] lucide 图标目录不存在：{lucide_dir}", file=sys.stderr)
        return 2

    out_dir.mkdir(parents=True, exist_ok=True)
    written = 0
    for name, purpose in sorted(ICON_SET.items()):
        try:
            icon = _load_icon(lucide_dir, name)
        except (FileNotFoundError, ValueError) as exc:
            print(f"[跳过] {name}：{exc}", file=sys.stderr)
            continue
        (out_dir / f"{name}.svg").write_text(_render_svg(icon), encoding="utf-8")
        written += 1

    notice = [
        "# 图标来源与许可",
        "",
        "本目录下的 SVG 全部来自 **Lucide**（https://github.com/lucide-icons/lucide，许可 ISC）。",
        "",
        "| 项 | 说明 |",
        "|---|---|",
        "| 上游项目 | Lucide Icons |",
        "| 许可 | ISC（见本目录 LICENSE 文件） |",
        "| 固化脚本 | `scripts/vendor_lucide_icons.py` |",
        "| 固化来源 | `lucide-react` 发行包内的图标节点数据 |",
        "| 颜色 | 一律 `stroke=\"currentColor\"`，由界面令牌决定，SVG 内无色值字面量 |",
        "| 尺寸 | 24×24 视窗，实际显示尺寸跟字号走（14 / 16 / 20） |",
        "",
        "## 图标清单",
        "",
        "| 文件 | 用途 |",
        "|---|---|",
    ]
    for name, purpose in sorted(ICON_SET.items()):
        notice.append(f"| `{name}.svg` | {purpose} |")
    (out_dir / "NOTICE.md").write_text("\n".join(notice) + "\n", encoding="utf-8")

    # lucide-dir 形如 <pkg>/dist/esm/icons，向上三级才是发行包根目录
    license_src = lucide_dir.parent.parent.parent / "LICENSE"
    if license_src.is_file():
        shutil.copyfile(license_src, out_dir / "LICENSE")
    else:
        print("[提示] 未找到上游 LICENSE 文件，请手工补入。", file=sys.stderr)

    print(f"已固化 {written} 个图标到 {out_dir}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

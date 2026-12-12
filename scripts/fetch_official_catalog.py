#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""公开价项目录抓取与缓存：可重跑、sha256 校验、断网回落快照。

用法：
  python3 scripts/fetch_official_catalog.py --url https://.../catalog.xlsx --out data/official_catalog/official_catalog.xlsx
  python3 scripts/fetch_official_catalog.py --if-missing                 # 已存在且校验通过就跳过
  python3 scripts/fetch_official_catalog.py --force --url http://127.0.0.1:1/x.xlsx  # 断网自测

产物：
  <out>                 目录文件（原子落盘）
  <out 同目录>/manifest.json  条目数 / 六列字段清单 / sha256 / 来源 online|snapshot

断网或校验不通过时回落到 tests/samples/official_catalog_snapshot.xlsx，
退出码仍为 0，并在输出与 manifest 里标明本次用的是快照而不是在线下载。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import sys
import tempfile
import urllib.request
from pathlib import Path

try:
    from openpyxl import load_workbook
except ImportError as exc:  # pragma: no cover - 环境提示
    raise SystemExit("缺少 openpyxl，请先 pip install openpyxl：" + str(exc))

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_SNAPSHOT = ROOT / "tests" / "samples" / "official_catalog_snapshot.xlsx"
DEFAULT_OUT = ROOT / "data" / "official_catalog" / "official_catalog.xlsx"
SIX_COLUMNS = ["项目编码", "名称", "项目内涵", "除外内容", "计价单位", "价格"]
TIMEOUT_SECONDS = 10
MIN_BYTES = 1024


def sha256_of(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def atomic_write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, temp_name = tempfile.mkstemp(prefix=".fetch-", dir=str(path.parent))
    try:
        with os.fdopen(fd, "wb") as handle:
            handle.write(data)
            handle.flush()
            os.fsync(handle.fileno())
        os.replace(temp_name, path)
    finally:
        if os.path.exists(temp_name):
            os.unlink(temp_name)


def inspect_workbook(data: bytes) -> tuple[int, list[str]]:
    """返回（条目数, 已见列名）；缺六列时抛 ValueError。"""
    import io

    workbook = load_workbook(io.BytesIO(data), read_only=True, data_only=True)
    try:
        sheet = workbook.worksheets[0]
        rows = sheet.iter_rows(values_only=True)
        try:
            header = next(rows)
        except StopIteration:
            raise ValueError("目录文件没有表头")
        seen = [str(value).strip() for value in header if value is not None and str(value).strip()]
        missing = [column for column in SIX_COLUMNS if column not in seen]
        if missing:
            raise ValueError("目录文件缺少六列字段：" + "、".join(missing))
        count = 0
        for row in rows:
            if any(value is not None and str(value).strip() for value in row):
                count += 1
        return count, seen
    finally:
        workbook.close()


def build_manifest(
    data: bytes, source: str, rows: int, columns: list[str], fallback_reason: str | None
) -> dict:
    manifest = {
        "source": source,
        "file": Path(DEFAULT_OUT).name,
        "sha256": sha256_of(data),
        "bytes": len(data),
        "rows": rows,
        "columns": [column for column in SIX_COLUMNS if column in columns],
    }
    if fallback_reason:
        manifest["fallback_reason"] = fallback_reason
    return manifest


def write_manifest(manifest_path: Path, manifest: dict) -> None:
    # 不写时间戳：重复运行产物 sha256 必须一致
    text = json.dumps(manifest, ensure_ascii=False, sort_keys=True, indent=2) + "\n"
    atomic_write(manifest_path, text.encode("utf-8"))


def read_existing_manifest(manifest_path: Path) -> dict | None:
    if not manifest_path.is_file():
        return None
    try:
        return json.loads(manifest_path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


def existing_is_valid(out: Path, data: bytes, expected_sha: str | None, min_bytes: int) -> bool:
    if not out.is_file():
        return False
    if len(data) < min_bytes:
        return False
    if expected_sha and sha256_of(data) != expected_sha:
        return False
    try:
        inspect_workbook(data)
        return True
    except (ValueError, OSError, KeyError, IndexError):
        return False


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="获取公开价项目录并写入 manifest")
    parser.add_argument("--url", default=os.environ.get("OFFICIAL_CATALOG_URL", ""), help="下载源 URL")
    parser.add_argument("--out", type=Path, default=DEFAULT_OUT, help="输出 xlsx 路径")
    parser.add_argument("--manifest", type=Path, default=None, help="manifest 路径，默认与 out 同目录")
    parser.add_argument("--snapshot", type=Path, default=DEFAULT_SNAPSHOT, help="断网回落快照")
    parser.add_argument("--if-missing", action="store_true", help="已存在且校验通过则跳过下载")
    parser.add_argument("--force", action="store_true", help="忽略已有文件，强制重新下载")
    parser.add_argument("--sha256", default=None, help="可选：期望的下载文件 sha256")
    parser.add_argument("--min-bytes", type=int, default=MIN_BYTES, help="最小文件大小，默认 1024")
    args = parser.parse_args(argv)

    out = args.out.resolve()
    manifest_path = (args.manifest or out.parent / "manifest.json").resolve()
    existing_manifest = read_existing_manifest(manifest_path)
    previous_source = existing_manifest.get("source", "online") if existing_manifest else "online"

    if args.if_missing and not args.force and out.is_file():
        data = out.read_bytes()
        if existing_is_valid(out, data, args.sha256, args.min_bytes):
            rows, columns = inspect_workbook(data)
            manifest = build_manifest(data, previous_source, rows, columns,
                                      existing_manifest.get("fallback_reason") if existing_manifest else None)
            manifest["file"] = out.name
            write_manifest(manifest_path, manifest)
            print("已有文件校验通过，跳过下载：" + str(out))
            print("条目数=%d 来源=%s sha256=%s" % (rows, manifest["source"], manifest["sha256"]))
            return 0

    downloaded = None
    if args.url.strip():
        try:
            with urllib.request.urlopen(args.url.strip(), timeout=TIMEOUT_SECONDS) as response:
                payload = response.read()
            if len(payload) < args.min_bytes:
                raise ValueError("下载文件过小（%d 字节 < %d）" % (len(payload), args.min_bytes))
            if args.sha256 and sha256_of(payload) != args.sha256:
                raise ValueError("下载文件 sha256 与期望值不符")
            inspect_workbook(payload)  # 六列校验
            downloaded = payload
        except Exception as exc:
            print("在线下载不可用（%s），回落到仓内快照。" % type(exc).__name__, file=sys.stderr)
            reason = "下载或校验失败，已回落仓内快照"
    else:
        print("未配置下载源（--url / OFFICIAL_CATALOG_URL），回落到仓内快照。", file=sys.stderr)
        reason = "未配置下载源，已回落仓内快照"

    if downloaded is not None:
        data = downloaded
        source = "online"
        fallback_reason = None
    else:
        if not args.snapshot.is_file():
            print("回落快照不存在：" + str(args.snapshot), file=sys.stderr)
            return 2
        data = args.snapshot.read_bytes()
        try:
            inspect_workbook(data)
        except Exception as exc:
            print("仓内快照六列校验失败：" + str(exc), file=sys.stderr)
            return 2
        source = "snapshot"
        fallback_reason = reason

    atomic_write(out, data)
    rows, columns = inspect_workbook(data)
    manifest = build_manifest(data, source, rows, columns, fallback_reason)
    manifest["file"] = out.name
    write_manifest(manifest_path, manifest)

    print("目录文件：" + str(out))
    print("条目数=%d 六列=%s 来源=%s sha256=%s" % (rows, "、".join(SIX_COLUMNS), source, manifest["sha256"]))
    if fallback_reason:
        print("回落原因：" + fallback_reason)
    print("manifest：" + str(manifest_path))
    return 0


if __name__ == "__main__":
    sys.exit(main())

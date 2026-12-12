#!/usr/bin/env bash
# 一条命令走完：构建 → 跑一次体检 → 校验产物 → 金标准回归
# 用法：./verify.sh    （凭据类配置项只在 .env.example 里说明，本脚本不需要真实凭据）
set -euo pipefail

cd "$(dirname "$0")"
echo "== 1/4 构建 =="
if [ -z "${JAVA_HOME:-}" ] || ! "$JAVA_HOME/bin/java" -version >/dev/null 2>&1; then
  if [ -d /opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ]; then
    export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
  fi
fi
mvn -q -DskipTests package

echo "== 2/4 跑一次端到端体检 =="
mvn -q -DskipTests exec:java -Dexec.args="audit --file tests/samples/price_table_sample.xlsx --out out/audit.csv"

echo "== 3/4 校验产物 =="
test -s out/audit.csv
test -s out/metrics.csv
python3 - <<'PY'
from pathlib import Path
bom = Path('out/audit.csv').read_bytes()[:3]
assert bom == b'\xef\xbb\xbf', f'结论表缺 UTF-8 BOM: {bom!r}'
header = Path('out/audit.csv').read_text(encoding='utf-8-sig').splitlines()[0]
assert header == 'code,name,verdict,basis_rule,basis_clause,source_file,source_row', header
mheader = Path('out/metrics.csv').read_text(encoding='utf-8-sig').splitlines()[0]
assert mheader == 'metric,metric_value,metric_type', mheader
print('产物校验通过：结论表 BOM + 七列表头，体检表三列表头')
PY

echo "== 4/4 金标准回归（若报告已生成则校验三数达门槛）=="
python3 - <<'PY'
import json
from pathlib import Path
p = Path('reports/gold-matrix.json')
if not p.exists():
    print('gold-matrix.json 尚未生成（对拍任务落地后再校验），跳过')
else:
    d = json.loads(p.read_text(encoding='utf-8'))
    ok = (d.get('precision', 0) >= 0.90 and d.get('recall', 0) >= 0.85
          and d.get('refusal_rate', 0) >= 0.15)
    print(f"precision={d.get('precision')} recall={d.get('recall')} 拒判率={d.get('refusal_rate')} 门槛={'通过' if ok else '未达'}")
    if not ok:
        raise SystemExit('金标准三数未达门槛')
PY

echo "verify.sh 全部通过"

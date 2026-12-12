# 交付基准与验收口径

> 惊艳点数字化：把财务处人工翻两版价表找重码从约 3 人日/版（**经验估算 · 待院内实测**）压到一次运行出候选对，每条多带目录原文行号与依据条款。
> 所有产品侧数字来自 `reports/` 下的真实产物；人工基线为经验估算，须在院内实测后替换。

## 一组可比数字

| 指标 | 人工基线 | 本产品 | 来源 |
|---|---|---|---|
| 一版价表查重耗时 | 3.0 人日 ≈ 24 小时（经验估算 · 待院内实测） | 0.001 分钟 | `reports/scale-20k.md` |
| 相对节省 | — | 24.0 小时（基线为经验估算） | 本文件 |
| precision（判定准确率） | — | 1.0 | `reports/gold-matrix.json` |
| recall（判定召回率） | — | 1.0 | `reports/gold-matrix.json` |
| 拒判率（主动不猜） | — | 0.2 | `reports/gold-matrix.json` |
| 模型方案相对字面基线多认出 K 例 | — | 14.0 | `reports/candidate-recall.md` |
| 规模体检条目数 | — | 20000.0 | `reports/scale-20k.md` |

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

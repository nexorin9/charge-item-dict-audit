# 测试数据集隔离约定

本项目把「判得对不对」与「跑得快不快」两类数据物理分开，禁止混用：

| 目录 | 用途 | 来源 | 参与通过判定？ |
|---|---|---|---|
| `tests/gold/` | 判定准确率 truth set（60 例人工标注） | 官方公开目录原文抽取（含 / 不含显式声明对）+ 财务处收费管理岗 / 医保办人工标注、真实脱敏；来源逐例写在 `cases.jsonl` 的 `source` / `annotator` | **是**：precision / recall / 拒判率只认这里 |
| `tests/stress/` | 压力与鲁棒性（生成器造） | 脚本生成的放大目录、长链、超长内涵 | **否**：只做耗时与内存断言 |
| `tests/samples/` | 真实形态样例（脏行 / 多表头 / 合并单元格 / 生僻字） | 按真实 HIS 导出形态构造 | 形态与一致性测试，不参与准确率 |
| `tests/cases/` | 可重跑的回归用例集（边界 / 失败路径） | 人工编写的边界场景 | 回归守卫，不参与准确率 |

## 硬约束

1. **金标准不得由判定引擎或规则生成器产出**（防自证循环）。`tests/gold/cases.jsonl` 是人工标注的 truth，禁止由任何脚本从引擎输出反推。
2. `unknown` 计入拒判率、不计错判；本产品是「候选筛选 + 人工确认」，主动拒判是特性。
3. 门槛：precision ≥ 0.90、recall ≥ 0.85、拒判率 ≥ 0.15。门槛不达标时修规则，不改门槛、不改 gold 的 `expected_verdict`。
4. 规模集（2 万条目录、3000 对候选、≥8000 条官方公开目录）只参与耗时与内存断言，结果不得写进 precision / recall。
5. 每例 gold 必须带 `expected_basis`（依据条款原文 + 文件 + 文号），医保办抽查时可逐条下钻。

## 复现

```bash
# 金标准对拍（reports/gold-matrix.json / .md 由测试生成）
mvn -q -Dtest=GoldMatrixTest test
cat reports/gold-matrix.md

# 规模体检（只出耗时与内存，不参与准确率）
mvn -q -Dtest=Scale20KTest test
cat reports/scale-20k.md
```

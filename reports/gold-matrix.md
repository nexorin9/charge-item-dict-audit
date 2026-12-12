# 金标准对拍：混淆矩阵与三数

> 判定器：**确定性离线替身** `OfflineDeterministicJudge`（本环境无真实模型凭证）。线上唯一模型出口为 `OpenAiCompatibleModelGateway`，本报告三数不代表线上模型指标。

- 样本数：60
- precision：1.0000（门槛 ≥ 0.9）
- recall：1.0000（门槛 ≥ 0.85）
- 拒判率：0.2000（门槛 ≥ 0.15）
- 门槛判定：**通过**；逐例完全一致 60 例

口径：positive = duplicate|contained；unknown 计入拒判率且不计错判。

## 混淆矩阵（行=期望，列=实际）

| 期望 \ 实际 | duplicate | contained | unrelated | unknown |
|---|---:|---:|---:|---:|
|duplicate|15|0|0|0|
|contained|0|15|0|0|
|unrelated|0|0|18|0|
|unknown|0|0|0|12|

## 三类问题清单

- 漏判（该认未认）：[]
- 错判（不该认却认 / 认错类）：[]
- 该拒未拒（期望 unknown 却给了结论）：[]

## 逐例明细

| case_id | 期望 | 实际 | 拒判原因 |
|---|---|---|---|
|G-P01|duplicate|duplicate|—|
|G-P02|duplicate|duplicate|—|
|G-P03|duplicate|duplicate|—|
|G-P04|duplicate|duplicate|—|
|G-P05|duplicate|duplicate|—|
|G-P06|duplicate|duplicate|—|
|G-P07|duplicate|duplicate|—|
|G-P08|duplicate|duplicate|—|
|G-P09|duplicate|duplicate|—|
|G-P10|duplicate|duplicate|—|
|G-P11|duplicate|duplicate|—|
|G-P12|duplicate|duplicate|—|
|G-P13|duplicate|duplicate|—|
|G-P14|duplicate|duplicate|—|
|G-P15|duplicate|duplicate|—|
|G-P16|contained|contained|—|
|G-P17|contained|contained|—|
|G-P18|contained|contained|—|
|G-P19|contained|contained|—|
|G-P20|contained|contained|—|
|G-P21|contained|contained|—|
|G-P22|contained|contained|—|
|G-P23|contained|contained|—|
|G-P24|contained|contained|—|
|G-P25|contained|contained|—|
|G-P26|contained|contained|—|
|G-P27|contained|contained|—|
|G-P28|contained|contained|—|
|G-P29|contained|contained|—|
|G-P30|contained|contained|—|
|G-N01|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N02|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N03|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N04|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N05|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N06|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N07|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N08|unknown|unknown|近似互斥词冲突：部位/左右侧/范围不同，判不了交人工队列|
|G-N09|unrelated|unrelated|—|
|G-N10|unrelated|unrelated|—|
|G-N11|unrelated|unrelated|—|
|G-N12|unrelated|unrelated|—|
|G-N13|unrelated|unrelated|—|
|G-N14|unrelated|unrelated|—|
|G-N15|unrelated|unrelated|—|
|G-N16|unrelated|unrelated|—|
|G-N17|unrelated|unrelated|—|
|G-N18|unrelated|unrelated|—|
|G-N19|unrelated|unrelated|—|
|G-N20|unrelated|unrelated|—|
|G-N21|unrelated|unrelated|—|
|G-N22|unrelated|unrelated|—|
|G-N23|unrelated|unrelated|—|
|G-N24|unrelated|unrelated|—|
|G-N25|unrelated|unrelated|—|
|G-N26|unrelated|unrelated|—|
|G-N27|unknown|unknown|项目内涵为空，禁止语义判定|
|G-N28|unknown|unknown|项目内涵为空，禁止语义判定|
|G-N29|unknown|unknown|跨统筹区口径冲突：江苏省 与 广东省 执行口径不同|
|G-N30|unknown|unknown|跨统筹区口径冲突：浙江省 与 北京市 执行口径不同|

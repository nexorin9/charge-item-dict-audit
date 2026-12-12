# 规则版本守卫报告

- 规则集版本：v1
- 规则条数：7
- 变更摘要：首版，R7 标经验推断
- 静态校验错误数：0
- 边界用例结论数：22
- 基线签名：eb8fcccc1ac55d6a62938a041d521471f38bc9230358b5204926b1e9635710f9
- 当前签名：eb8fcccc1ac55d6a62938a041d521471f38bc9230358b5204926b1e9635710f9
- 守卫结论：通过

## 规则与依据留痕

| 规则 | 算子 | 依据定位 | 经验推断 | 版本 |
|---|---|---|---|---|
| R1 | groupBy(code).count>1 | 《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 第三十八条第（三）项/§3.3 | 否 | v1 |
| R2 | tarjanSCC.cyclePath | 《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 第三十八条第（三）项 | 否 | v1 |
| R3 | parent.status=disabled OR parent.missing | 医保结算清单字段规范；domain/dictionaries/医保结算清单字段规范.md §3.3 | 否 | v1 |
| R4 | category != officialCodePrefix | 医保结算清单字段规范；domain/dictionaries/医保结算清单字段规范.md §1 医疗收费信息98项 | 否 | v1 |
| R5 | model.judge(duplicate|contained|unrelated|unknown) | 《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 第三十八条第（三）项 | 否 | v1 |
| R6 | derivedFrom(contained) + 含/包括/不含 | 《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 第三十八条第（三）项 | 否 | v1 |
| R7 | count(parent_code)>1 | （经验推断）院内口径未见官方文件 待确认 | 是 | v1 |

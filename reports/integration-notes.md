# 出站对接说明

**测试替身仅用于测试层；最终对接方是院内 HIS 字典维护接口，字段规范见 spec.md §2。**

## 真实调用

- 唯一正式出站写：`POST {HIS_DICT_BASE_URL}/api/v1/charge-item-dict/changes`
- 凭据：`Authorization: Bearer $HIS_DICT_TOKEN`，只从环境变量读取；缺失时请求发出前即报中文错，不发空凭据请求，也不静默跳过。
- 幂等：`Idempotency-Key: sha256(batch_id|action|code|target_code|rule_id)`；HTTP 409 复用原回执号。
- 响应四字段：`receipt_no / status / review_url / accepted_at`，缺字段即报错不猜。

## 测试替身边界

- 单测中的本地 stub 服务器 / 注入的假 HttpClient 只存在于 `src/test/java`，用于断言真实请求形状与错误分流；不进入产品代码，不改变路径、请求头、body 字段与回执解析规则。
- 产品代码中无硬编码端点或口令字面量；测试用的端点地址只写在测试配置里。
- 本产品只提交待审单（状态到 `pending_review`），不接管 HIS、不改写生产字典。

## 契约落盘

- 出站字段 JSON Schema：`src/main/resources/change-order-schema.json`
- xlsx 导出表头与出站 body 同源：`ChangeOrderExport.HEADERS`
- 十种答复与处置动作：`reports/submit-error-matrix.md`（与 `SubmitErrorMatrix` 同源）

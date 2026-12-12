# 协议兼容性与供应商可替换测试

测试替身只在测试层：同一套 StubHttpClient 以两个不同 base_url 各跑一遍协议测试，业务层只依赖 ModelGateway，不 import 厂商 SDK。

## 协议点一览

- http://127.0.0.1:19101：/v1/chat/completions 形状、messages、JSON Schema、四值结论与两条依据行 —— 通过
- http://127.0.0.1:19102：/v1/chat/completions 形状、messages、JSON Schema、四值结论与两条依据行 —— 通过
- 401：映射 E-AUTH-401，退避后判 unknown —— 通过
- 429：映射 E-SUBMIT-429，退避重试 2 次后判 unknown —— 通过
- 500：映射 E-SUBMIT-500，重试后判 unknown —— 通过
- 超时：映射 E-NET-TIMEOUT，重试次数由 MODEL_MAX_RETRIES 决定 —— 通过
- 响应截断 / 空内容：本地 schema 校验拦下，重试 1 次后 unknown —— 通过
- schema 不合格（依据行不足两条）：本地校验拦下并判 unknown —— 通过

结论：换 base_url 即换供应商，全部协议点通过。

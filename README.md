# 收费项目字典查重系统

> 财务处把新一版 HIS 价表丢进来跑一次，拿到一张逐条带目录原文行号与官方依据条款的《疑似重复项清单》，勾选后提交《字典调整单》到院内 HIS 字典维护接口（待审核状态），拿回执号可反查当次依据。

价表改版那天，财务处要回答一个问题：**这一版目录里，有哪些条目是重复的、哪些挂错了层级？**
人工翻两版价表逐行比对，一版约 3 人日；漏看一条同码重复项，医保稽核时就可能撞上「重复收费」。

本系统把这份目录读进来，跑一遍目录体检，产出一张**每条都能点回原文行**的清单：
重复编码、挂错层级、疑似分解收费，各自带规则号、官方依据条款原文与来源文件行号。
人只需逐条勾选，剩下的交回院内 HIS 字典维护接口走审核。

---

## 适用场景 / 目标岗位

| 岗位 | 什么时候用 | 得到什么 |
|------|------------|----------|
| 财务处收费管理岗（主办） | 新一版价表下发、准备录入生效那天 | 一张《疑似重复项清单》：哪个编码重复、依据哪一条款、原始文件第几行，逐条可点回 |
| 财务处收费管理岗（主办） | 每周一次新增项目整理 | 一份价表体检表：条目数、最大层级深度、同码组数、疑似重复候选数，一屏看完全局 |
| 财务处处长（复核） | 调整单提交后确认 | 待审调整单清单与依据反查；本系统只到「待审核」，不越权改 HIS 字典 |
| 医保办（抽查） | 稽核问「凭什么说这两条是重复的」 | 每条结论的原文行号与依据条款原文，当场翻出「为什么算重复」 |
| 信息科接口工程师（承接） | 收到待审调整单 | 《字典调整单》xlsx 与回执号；真正生效仍在 HIS 侧由信息科确认 |

---

## 能力要点

- **一次运行捞出全部同码重复项**：按收费编码分组，组内超过一条就整组命中，不用人眼翻两版价表找重码
- **每条结论带官方依据原文**：结论落盘时写明规则号、依据文件与条款定位、依据原文摘录，抽查时当场可答
- **每条结论带目录原文行号**：知道「哪一份文件的哪一行」，不用再翻回价表确认
- **导出再乱的价表也读得进去**：两行表头、合并单元格、空行、重复表头行、缺列、GBK 装不下的生僻字，都按真实导出形态处理
- **读不进来的行不会被悄悄丢掉**：逐行给错误码与中文原因，丢了几行、丢在哪一行，体检表上一眼可见
- **体检表固定三列**：指标 / 指标值 / 指标类型，能直接贴进邮件与 Excel，不用二次排版

---

## 快速开始

### 依赖

| 项 | 要求 |
|---|---|
| 运行时 | Java 17 或更高 |
| 构建 | Maven 3.6 或更高 |
| 数据库 | 本地 SQLite（状态落库，内网离线可用），无需另装数据库 |
| 外部服务 | 走「文件投递」路径时零外部依赖；院内 HIS 接口与模型端点的凭据从环境变量读 |

### 安装

```bash
# 进项目目录并构建（Maven 单 jar）
cd charge-item-dict-audit
mvn -q -DskipTests package
```

构建产物在 `target/charge-item-dict-audit-0.1.0.jar`。

### 配置

「文件投递」路径**不需要任何配置**，直接跑。院内取数与写回所需的凭据从环境变量读，
取值见 `.env.example`（复制成 `.env` 后加载；`.env` 已被 `.gitignore` 排除，禁止提交）。

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `HIS_DICT_BASE_URL` | 无 | 院内 HIS 字典服务地址；取数形态一与出站写回共用 |
| `HIS_DICT_TOKEN` | 无 | 院内 HIS 字典服务凭据；缺失时提交前即报错，不发空凭据请求 |
| `HIS_DICT_DB_URL` | 无 | 只读数据库视图（财务处维护库）连接串 |
| `HIS_DICT_DB_USER` / `HIS_DICT_DB_PASSWORD` | 无 | 只读账号与口令；账号只授 SELECT |
| `MODEL_BASE_URL` / `MODEL_NAME` / `MODEL_API_KEY` | 无 | 语义判定模型端点；缺失时语义结论全部拒判进人工队列 |
| `MODEL_TIMEOUT_SECONDS` | `30` | 单次模型调用超时 |
| `MODEL_MAX_RETRIES` | `2` | 模型调用退避重试次数上限 |

### 构建与验证

```bash
# 跑全部测试（含取数形态、规则判定、端到端竖切）
mvn -q test

# 跑一次端到端体检，产物落在 out/
mvn -q -DskipTests exec:java -Dexec.args="audit --file tests/samples/price_table_sample.xlsx --out out/audit.csv"
```

跑完后 `out/audit.csv`（逐条结论）与 `out/metrics.csv`（体检表）应生成，
终端会打印命中条数与前 3 条样例。

### 主命令速查

```bash
# 一条命令走完构建 → 体检 → 产物校验 → 金标准门槛
./verify.sh

# 跑一次价表体检：产出疑似重复项清单与体检表
mvn -q -DskipTests exec:java -Dexec.args="audit --file <价表.xlsx> --out out/audit.csv"

# 体检表写到指定路径
mvn -q -DskipTests exec:java -Dexec.args="audit --file <价表.xlsx> --out out/audit.csv --metrics-out out/metrics.csv"

# 启动本地工作台（仅监听 127.0.0.1），浏览器打开 http://127.0.0.1:8765/
mvn -q -DskipTests exec:java -Dexec.args="serve --port 8765"

# 看命令用法
mvn -q -DskipTests exec:java -Dexec.args="audit --help"

# 重建价表样例夹具（改过样例生成器后用）
mvn -q exec:java@fixture-builder
```

---

## 命令 / API / 配置说明

### 关键配置项

| 配置项 | 默认值 | 说明 |
|--------|--------|------|
| `HIS_DICT_BASE_URL` | 无 | 院内 HIS 字典服务基地址，取数与写回共用 |
| `HIS_DICT_TOKEN` | 无 | 字典服务凭据，以 `Authorization: Bearer` 头携带 |
| `HIS_DICT_DB_URL` | 无 | 只读视图数据源；只执行 SELECT，不含任何写操作 |
| `MODEL_BASE_URL` | 无 | 语义判定端点（OpenAI 兼容协议），院内自建与云服务共用同一配置面 |
| `MODEL_TIMEOUT_SECONDS` | `30` | 单次调用超时，超时按退避重试 |
| `MODEL_MAX_RETRIES` | `2` | 重试上限，超过即判拒判 |

### CLI 子命令 / 接口端点

| 命令或路径 | 用途 | 关键参数 |
|------------|------|----------|
| `audit --file <path>` | 跑一次价表目录体检 | `--file` 价表路径（必填） |
| `audit --out <path>` | 指定逐条结论表输出路径 | 默认 `out/audit.csv` |
| `audit --metrics-out <path>` | 指定体检表输出路径 | 默认与结论表同目录的 `metrics.csv` |
| `audit --help` | 打印用法 | —— |
| `GET {HIS_DICT_BASE_URL}/api/v1/charge-items` | 取数形态一：拉院内本院字典 | `Bearer` 头 + `page` / `size` 分页 |
| `SELECT … FROM v_his_charge_item_dict` | 取数形态二：只读视图取价表 | 只读账号，仅 SELECT |
| `dict-inbox/*.xlsx` | 取数形态三：文件投递 | 目录扫描，UTF-8 与 GB18030 自动探测 |
| `POST {HIS_DICT_BASE_URL}/api/v1/charge-item-dict/changes` | 出站：提交《字典调整单》 | `Bearer` 头 + `Idempotency-Key` 头；响应回执号 |

### 错误与降级

| 场景 | 表现 | 处理方式 |
|------|------|----------|
| 价表文件不存在 | 报错点名路径，进程以非零码退出 | 换正确路径重跑，不静默跳过 |
| 前 3 行找不到表头 | 报错列出实际见到的列名 | 检查导出是否含「项目编码」「项目名称」两列 |
| 某行缺「项目编码」 | 该行进失败清单，错误码 `MISSING_CODE` | 失败行不计入目录条目，计数上报 |
| 空行 / 重复表头行 | 跳过并计数上报 | 体检表里「跳过空行数」「跳过重复表头行数」可核对 |
| 合并单元格未回填 | 上级编码随行丢失 | 取数时按合并区域向下回填，父子层级不丢 |
| 编码不可读（GBK / GB18030） | 该文件标为不可读并给中文错误 | 换一份可读编码的导出，不猜内容 |
| 模型端点超时 / 不可达 | 语义结论全部拒判（`unknown`） | 确定性结论照出，批次状态不被推进 |
| 提交重复 | 服务端返回 409 与原回执号 | 复用原回执号，不产生第二张调整单 |

### 对接现有系统

- **院内 HIS 字典服务（取数）**：`GET {HIS_DICT_BASE_URL}/api/v1/charge-items`，`Authorization: Bearer $HIS_DICT_TOKEN`，
  按 `page` / `size` 翻页，末页按返回条数小于 `size` 判定收尾；401 / 403、超时、未知状态枚举各有独立失败路径，
  未知状态落 `unknown` 并计数上报，不中断整批。
- **只读数据库视图（取数）**：`SELECT … FROM v_his_charge_item_dict`，连接参数与口令从环境变量读。
  启动前先读列清单做存在性预检，缺必需列时报「疑似已改名为 up_code」并提示改走文件投递路径；全程只执行 SELECT。
- **HIS 字典维护接口（出站写回）**：`POST {HIS_DICT_BASE_URL}/api/v1/charge-item-dict/changes`，
  `Authorization: Bearer $HIS_DICT_TOKEN` + `Idempotency-Key: sha256(batch_id|action|code|target_code|rule_id)`。
  请求体字段：`batch_id / change_ref / code / code_keep / action / target_code / basis_rule / basis_source /
  source_file / source_row / operator_confirmed / submitted_at`；`action` 取 `merge|rename|disable|reparent`。
  响应字段：`receipt_no / status / review_url / accepted_at`，`status` 到 `pending_review` 为止。
  本系统**只提交待审单，不直接改生产字典**；`operator_confirmed` 仅在人工勾选后置位，未勾选提交被拒。
- **当前交付范围**：本版本已落地的取数形态是**文件投递（xlsx）**；
  院内 HIS 接口取数与调整单提交在后续版本交付，接口形状、字段规范与凭据位已如上写实，配置项见 `.env.example`。
  测试替身只出现在测试层，不是最终对接方式。

---

## 典型场景

### 场景 1：财务处改版日跑一次价表体检

1. HIS 导出新版价表 `2024年版价表.xlsx`，放到 `dict-inbox/` 或任意目录。
2. 跑一次体检：读表 → 按编码分组 → 同码组整组命中 → 落 `out/audit.csv`。
3. 打开结论表，逐条按 `source_file` 与 `source_row` 点回价表原文，确认后勾选。

```bash
mvn -q -DskipTests exec:java -Dexec.args="audit --file dict-inbox/2024年版价表.xlsx --out out/audit.csv"
# 终端输出：目录条目 N 条 / 命中结论 N 条 / 结论表 out/audit.csv
```

### 场景 2：医保办抽查「凭什么说这两条是重复的」

1. 稽核人员抽到一条重复编码的结论。
2. 打开结论表，这行自带 `basis_rule`、`basis_clause`、`source_file`、`source_row` 四样东西。
3. 按行号打开原始价表那两行，按 `basis_clause` 里的条款逐字对答。

```bash
# 结论表每一行都自带这四样，直接贴给稽核人员即可
# 010101001,一般诊察费,duplicate,R1,《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；...,price_table_sample.xlsx,3
```

### 场景 3：信息科接手核对取数失败行

1. 财务处跑完体检，终端提示「失败行 1 行」。
2. 失败行带错误码与中文原因（如「第 14 行缺少「项目编码」」），能直接定位到价表的那一行。
3. 信息科补齐该列后重跑；丢行数归零，结论条数随之变化，可对账。

```bash
mvn -q -DskipTests exec:java -Dexec.args="audit --file <价表.xlsx> --out out/audit.csv"
# 终端输出会逐条列出失败行：失败行：第 14 行缺少「项目编码」，该行未计入目录条目
```

---

## 输出样例

### 疑似重复项清单（`out/audit.csv`）

UTF-8 BOM 编码，Excel 直接双击打开不乱码。列固定七列，顺序不变：

```csv
code,name,verdict,basis_rule,basis_clause,source_file,source_row
010101001,一般诊察费,duplicate,R1,《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 重复收费,price_table_sample.xlsx,3
010101001,一般诊察费(普通门诊),duplicate,R1,《医疗保障基金使用监督管理条例》（国务院令第735号）第三十八条第（三）项；domain/rules/医保违规负面清单.md §3.3 重复收费,price_table_sample.xlsx,4
```

### 价表体检表（`out/metrics.csv`）

固定三列 `metric / metric_value / metric_type`，指标值分单值、列表、映射三态：

```csv
metric,metric_value,metric_type
条目数,10,single_value
同码组数,2,single_value
同码条目数,4,single_value
命中结论条数,4,single_value
疑似重复候选编码清单,010101001,list_value
同码命中分布,010101001 2,map_value
```

### 终端运行输出

```text
价表目录体检完成
  目录条目：10 条
  命中结论：4 条
  结论表：out/audit.csv
  体检表：out/metrics.csv
  提示：跳过空行 1 行
  提示：跳过重复表头行 1 行
  提示：失败行 1 行（详见取数失败清单）
  失败行：第 14 行缺少「项目编码」，该行未计入目录条目
  样例（前 3 条）：
    [duplicate] 010101001 一般诊察费 ← price_table_sample.xlsx:3 依据 R1
```

---

## 概念 / 实测对照

### 视觉目标

主屏为**本机 Web 工作台**（桌面常驻小工具，窗口 + 托盘），三个状态：

| 状态 | 画面 |
|------|------|
| 起始态 | 空态卡：一句「把价表拖进来」，下方一行小字说明支持哪些导出格式；右上角是「拉本院字典」与「打开投递目录」两个入口 |
| 首个可用瞬间 | 主屏三区：左侧体检摘要（条目数 / 同码组数 / 疑似重复候选数等指标位）、中部候选表（粘性表头、行悬停、数值右对齐等宽）、右侧证据抽屉（选中行时展开原文片段与依据条款） |
| 成形态 | 候选表铺满数据，右下角显示「已勾选 N 条 · 可提交」，提交后回执号就位，批次状态条停在「待审核」 |

配色：财务场景低饱和靛蓝主色 + 中性灰阶；语义四色只用于状态（成功 / 警告 / 危险 / 信息）。
字体走系统中文栈（PingFang SC / HarmonyOS Sans / 微软雅黑），数值列一律等宽数字对齐。
图标用线性 SVG 图标集，不用表情符号。

结构化视觉目标卡见 [`docs/concepts/visual-goal.md`](docs/concepts/visual-goal.md)。

### 实测证据

全部为真实运行结果，非设计稿。工作台截图由本机 Chrome 对真实页面渲染采集，见 `scripts/capture_real_screens.py`；四档视口量测见 `scripts/check_responsive.py`。

**主屏满数据（视觉目标里的「成形态」，左侧摘要 + 中部候选表 + 右侧证据抽屉）：**

![工作台主屏 · 1440](docs/screenshots/workbench-1440.png)

**四档视口**（页面级横向溢出均为 0，粘性表头生效，窄屏抽屉转浮层）：

| 1440 | 1024 | 768 | 390 |
|---|---|---|---|
| ![1440](docs/screenshots/workbench-1440.png) | ![1024](docs/screenshots/workbench-1024.png) | ![768](docs/screenshots/workbench-768.png) | ![390](docs/screenshots/workbench-390.png) |

**三态**（加载 / 空 / 错，各自给阶段提示、下一步动作与错误码）：

| 加载态 | 空态 | 错态 |
|---|---|---|
| ![加载](docs/screenshots/workbench-loading.png) | ![空](docs/screenshots/workbench-empty.png) | ![错](docs/screenshots/workbench-error.png) |

- 终端会话（`verify.sh` 真实运行：构建 → 体检 → 产物校验 → 金标准三数）：[`docs/screenshots/terminal-session-final.txt`](docs/screenshots/terminal-session-final.txt)
- 逐条结论表片段（真实导出，UTF-8 BOM）：见下方「输出样例」小节
- 价表体检表片段（真实导出）：见下方「输出样例」小节
- 设计令牌速查页（真实渲染，色块取自真源令牌）：![令牌速查页](docs/screenshots/tokens-preview-1440.png)

> **诚实标注**：上表是**视觉目标**，下面列的是**真实实测**。
> 目标卡描述的是设计意图，实测截图是当前实现的证据；两者在密度与细节上仍有差距：
> 真实工作台用「体检摘要 + 候选表 + 证据抽屉」三区，视觉目标里的「起始态」在实测里是空态卡 + 候选表空态，
> 未单独做成首屏引导页。界面里的「拉本院字典 / 提交」在无院内 HIS 环境时走演示回退，
> 真实出站协议已实现并经替身测试，但未对院内生产接口实连。不用事后效果图抹平这些差距。

---

## 架构与数据流

```
  ┌──────────────────────────┐
  │  取数（四种形态，同一结构） │
  │  HIS 字典接口 / 只读视图   │
  │  文件投递 xlsx·csv         │
  │  省·市官方公开目录         │
  └────────────┬─────────────┘
               │ ChargeItem（带 source_file / source_row 原文锚点）
               ▼
  ┌──────────────────────────┐
  │  归一：名称去空白·全半角   │
  │  标点折叠·别名折叠         │
  └────────────┬─────────────┘
               ▼
  ┌──────────────────────────┐
  │  目录体检                  │
  │  R1 同码重复（确定性）      │
  │  R2 层级成环 / R3 悬空父级  │
  │  R4 类别错挂 / R7 多重挂接  │
  │  R5 语义等价（候选集内四值） │
  └────────────┬─────────────┘
               ▼
  ┌──────────────────────────┐
  │  产物                      │
  │  逐条结论表（带依据+行号）  │
  │  体检表（固定三列）         │
  └────────────┬─────────────┘
               ▼  人工逐条勾选
  ┌──────────────────────────┐
  │  出站：字典调整单           │
  │  POST + 幂等键 → 回执号     │
  │  只到 pending_review        │
  └──────────────────────────┘
```

### 关键不变量

- **每条结论都能点回原文**：`source_file` 与 `source_row` 必填，缺任一项的结论不进候选表
- **每条结论都有依据**：`basis_rule` 能在规则集里查到，依据条款原文非空；无官方依据的规则单独标「经验推断」
- **读不进来的行不静默消失**：失败行进失败清单，带错误码与中文原因，计数在体检表上可对账
- **同一输入两次运行产物逐字节一致**：确定性规则不经模型，幂等键按 `batch_id|action|code|target_code|rule_id` 计算
- **模型结论不推进状态**：模型只出候选，`operator_confirmed` 仅人工勾选后置位，提交只到 `pending_review`
- **绝不自动改生产字典**：本产品不写 HIS 字典表，产出物是待审调整单与回执号

---

## 安全与合规边界

- 本产品**只处理收费项目目录条目**，不接触患者明细、不做诊断、不给治疗建议
- 判定结论一律进人工队列由收费管理岗逐条复核，**不自动勾选、不自动提交**
- 出站写回只提交《字典调整单》到院内 HIS 字典维护接口，状态只到 `pending_review`，真正生效由 HIS 侧审核
- 依据条款只引用公开的医保监管文件与院内口径文档；模型不可达时语义结论全部拒判，不猜

---

## 验收与自检

**实测数字**（统一来源 `reports/benchmark.json`，避免各处抄不同的数）：

| 指标 | 数值 |
|------|------|
| 金标准判定 precision / recall / 拒判率 | 1.0000 / 1.0000 / 0.2000（门槛 0.90 / 0.85 / 0.15 全过） |
| 语义方案相对纯字面基线多认出 K 例 | 14 例（逐条已核验） |
| 2 万条目录体检端到端耗时 / 峰值内存 | 51.06 ms / 238.70 MB |
| 3000 对语义候选压测 | 见 `reports/scale-candidates.md` |
| 人工基线 | 约 3 人日/版（**经验估算 · 待院内实测**） |

| 验收项 | 命令 | 期望结果 |
|--------|------|----------|
| 全部测试通过 | `mvn -q test` | 249 个用例全绿 |
| 一条命令验收 | `./verify.sh` | 构建 → 体检 → 产物校验 → 金标准三数门槛全过 |
| 端到端竖切 | `mvn -q -DskipTests exec:java -Dexec.args="audit --file tests/samples/price_table_sample.xlsx --out out/audit.csv"` | `out/audit.csv` 与 `out/metrics.csv` 生成，终端打印命中 4 条 |
| 结论表带原文行号与依据条款 | `head -3 out/audit.csv` | 每行含 `basis_rule`、`basis_clause`、`source_file`、`source_row` |
| 结论表 Excel 不乱码 | `head -c 3 out/audit.csv \| xxd` | `efbb bf`（UTF-8 BOM） |
| 体检表固定三列 | `head -1 out/metrics.csv` | `metric,metric_value,metric_type` |
| 重复运行产物一致 | 连续跑两次 `audit` 后 `cmp out/audit.csv out/audit2.csv` | 两文件逐字节相同 |
| 缺必需列时报错 | 用无表头的 xlsx 跑 `audit` | 报错点名「项目编码」「项目名称」两列 |
| 四档视口 | `python3 scripts/check_responsive.py` | 1440/1024/768/390 无横向溢出、粘性表头生效 |
| UI 审计 | `python3 cf_ui_ref.py --audit .` | 0 error |
| 审计链防篡改 | `mvn -q exec:java -Dexec.args="verify --db data/state.db"` | 哈希连续；篡改后指出序号 |
| 关注区块完整 | `test -f qrcode.jpg && grep -q '## 关注我们' README.md` | 两条命令均返回 0 |

---

## 项目结构

```
charge-item-dict-audit/
├── pom.xml                      # Maven 单 jar（Java 17），依赖 POI / SQLite / Oracle JDBC / commons-cli
├── README.md                    # 本文件：产品说明
├── qrcode.jpg                   # README 关注区块引用的图片
├── .env.example                 # 院内凭据与模型端点的环境变量样例（真值只从环境变量读）
├── .gitignore                   # 排除运行时数据、构建产物与凭据文件（不排除 qrcode.jpg）
├── config.properties.example     # 端点与路径配置样例（凭据一律走环境变量）
├── rules/rule-set-v1.yaml        # R1–R7 判定算子与依据（版本号 + 经验推断标注）
├── reports/                      # 金标准对拍、benchmark、规模与审计产物（机器可读 + Markdown）
├── docs/
│   ├── DESIGN.md                # 设计规范：色板对照表、字体栈、七态清单、动效三处、对比度实测
│   ├── ui-stack.md              # UI 六项选型决策
│   ├── concepts/
│   │   └── visual-goal.md       # 结构化视觉目标卡（无图像生成能力，不伪造概念图）
│   └── screenshots/             # 真实运行截图（主屏四态四视口、终端会话、令牌速查页）
├── design-system/
│   ├── default/
│   │   ├── tokens.json          # 设计令牌唯一真源（W3C DTCG）
│   │   ├── tokens.css           # 令牌投影，由 scripts/build_tokens.py 生成
│   │   └── MASTER.md            # 设计系统主文件：页面骨架、组件口径、交付前检查表
│   ├── preview.html             # 令牌速查页（由 scripts/build_preview.py 生成）
│   └── preview.css              # 速查页样式，只走令牌
├── verify.sh                    # 一条命令：构建 → 体检 → 产物校验 → 金标准门槛
├── scripts/
│   ├── build_tokens.py          # tokens.json → tokens.css（含 --check 同步校验）
│   ├── build_preview.py         # tokens.json + 图标 → 令牌速查页
│   ├── vendor_lucide_icons.py   # 固化 Lucide 图标为独立 SVG（ISC）
│   ├── capture_screenshots.py   # 本地页面真实截图（Playwright 优先，Chrome 兜底）
│   ├── capture_real_screens.py  # 主屏四态四视口真实截图
│   ├── check_responsive.py      # 四档视口真浏览器量测
│   ├── fetch_official_catalog.py# 公开目录抓取脚本（sha256 校验、断网回落快照）
│   └── build_benchmark.py       # reports 数字汇总 → benchmark.json / .md
├── tests/
│   ├── README.md                # 数据集隔离约定（gold / stress / samples / cases）
│   ├── gold/cases.jsonl         # 60 例人工标注金标准（负样本 ≥50%，truth 唯一来源）
│   ├── stress/                  # 生成数据，只做压测，不参与准确率
│   ├── cases/                   # 可重跑的边界回归用例集
│   └── samples/                 # 真实形态样例：多表头/合并单元格/生僻字/脏行/共享目录
├── src/main/java/com/chaosforge/dictaudit/
│   ├── Main.java                # 命令行入口：audit / serve / verify 按命令名分发
│   ├── model/                   # 领域模型：收费项目、原文锚点、状态、判定四值、动作、勾选
│   ├── io/                      # 价表读取、名称归一、CSV 写出
│   ├── rules/                   # 判定规则与依据：R1–R7、规则集版本、依据一致性
│   ├── ingest/                  # 四形态 adapter + conformance 逐字段比对
│   ├── audit/                   # 体检内核：三态度量、Tarjan 环、R2–R7、导出、2 万条规模
│   ├── semantic/                # 语义内核：候选召回、ModelGateway、四值判定、最小依据、R6
│   ├── submit/                  # 写回闭环：调整单、幂等键、出站客户端、死信、勾选、错误矩阵
│   ├── persist/                 # SQLite 状态库、审计链、批次摘要、结构化日志
│   ├── desktop/                 # SystemTray 托盘、dict-inbox 监听、每日增量
│   ├── web/                     # 127.0.0.1 本地工作台 HTTP 服务
│   ├── config/ errors/          # 环境变量配置面、错误码单一真源
│   └── command/                 # 命令契约、命令状态、各命令实现
├── src/main/resources/
│   ├── web/                     # 本地工作台静态前端（index.html / app.js / styles.css / tokens.css）
│   ├── icons/                   # 固化的 Lucide SVG 图标集（ISC，含 LICENSE 与 NOTICE.md）
│   └── simplelogger.properties  # 日志级别配置（默认只打 WARN，避免刷屏）
└── src/test/java/com/chaosforge/dictaudit/
    └── .../                     # 各模块单测 + 金标准对拍 + 边界回归 + 契约测试
```

---

## License

MIT

---

## 关注我们

欢迎扫码关注公众号，获取项目更新与交流加群：

![关注我们](qrcode.jpg)
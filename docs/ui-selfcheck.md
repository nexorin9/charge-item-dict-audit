# 界面自检清单（task 52 / 53 / 54）

范围：`src/main/resources/web/{index.html, app.js, styles.css}`。基线：`uis/UI_BASELINE.md`。

## 一、每屏一个主角

| 屏 | 主角 | 主动作 | 同权重按钮检查 |
|---|---|---|---|
| 核查工作台 | 候选表（中栏，占最大视觉宽度与高度） | 「提交调整单」（唯一主按钮） | 通过：顶栏只有 1 个 `btn--primary`；「导出体检表」为 ghost，「重新体检」为 secondary，「批量勾选同类 / 取消勾选」为 sm；摘要与抽屉无按钮竞争 |
| 提交回执页 | 回执卡（回执号 + 待审核状态） | 「返回工作台」 | 通过：回执页仅 1 个主操作按钮，重放与标记生效为 sm，不存在两个同权重主按钮 |
| 七态样例区 | 七态网格（说明性，不是任务屏） | 无主动作 | 通过：不承载业务动作，不与工作台同屏争夺注意力（位于页尾） |

结论：每屏一个主角，通过。

## 二、粘性表头与表格纪律

- [x] `.grid thead th { position: sticky; top: 0; z-index: var(--z-sticky) }`，四档视口实测 `position === sticky`。
- [x] 数值列 `.col-num` 右对齐且 `font-variant-numeric: tabular-nums`；风险分、原文行号、分页页码均不抖。
- [x] 行悬停与选中态分离：`.row-hover` 浅灰 / `.is-selected` 靛蓝底 + 左侧 2px 主色内阴影。
- [x] 长文本 `title` 全文 + `text-overflow: ellipsis`。
- [x] 超过 200 行分页：`PAGE_SIZE = 50`、`PAGINATE_THRESHOLD = 200`，分页器显示总数与页数；DOM 一次最多渲染 50 行，容器内部滚动。
- [x] 空态给动作（把价表放进 `dict-inbox/` / 「拉本院字典」），错态给文件 / 列 / 原因 / 错误码。

## 三、动效不超过三处

| 处 | 触发 | 时长令牌 | 实现 |
|---|---|---|---|
| 1 | 按钮按下 | `var(--dur-1)` = 120ms | `.btn:active { transform: translateY(1px) }` |
| 2 | 证据抽屉进出 | `var(--dur-3)` = 240ms | `.drawer { transition: opacity/transform var(--dur-3) }` |
| 3 | 批次切换 | `var(--dur-4)` = 320ms | `.workbench.is-switching { opacity: 0 }` + JS `BATCH_FADE_MS` |

- [x] 没有第四处 transform / opacity 交互动效；hover 只改背景色与边框色，属于状态色变化而非动效。
- [x] `spinner` 与骨架 `skeleton-pulse` 是加载反馈（基线第五节要求 >400ms 给即时反馈），不是装饰动效。
- [x] `@media (prefers-reduced-motion: reduce)`：全部时长降为 0.01ms，并把 `.btn:active` / `.drawer.is-collapsed` / skip-link 的 `transform` 强制为 `none`，只保留透明度变化。

结论：三处，通过。

## 四、焦点可见与七态

- [x] 全局 `:focus-visible { outline: var(--layout-focus-ring-width) solid var(--color-ring); outline-offset: var(--layout-focus-ring-offset) }`；可交互元素（button / a / input / select / `tr[tabindex]` / `th[data-sort][tabindex]`）均可聚焦。
- [x] 表格行 `tabindex=0`，Enter / Space 展开依据；表头 Enter / Space 排序。
- [x] 禁用态用 `disabled` 属性：未勾选时提交按钮 disabled + `title` 原因；回执「标记生效」在待审核时 disabled + `title` 原因。
- [x] 七态样例区覆盖默认 / 悬停 / 按下 / 焦点可见 / 禁用 / 加载 / 空与错。

## 五、令牌纪律与图标

- [x] `styles.css` / `app.js` / `index.html` 中裸色值 0 命中（允许 0 / 1px / 100%）。
- [x] 字号全走 `--text-*`（rem），间距全走 `--space-*`，无裸 px 字号。
- [x] 图标全部 Lucide SVG 内联，无 emoji。
- [x] 原文片段用原生 `<dialog>`，Esc 关闭、焦点陷阱、关闭后焦点回到触发按钮。

## 六、验证命令结果

```
cd charge-item-dict-audit
python3 ../cf_ui_ref.py --audit .        -> 0 error（全部通过）
python3 scripts/build_tokens.py --check  -> 一致（含运行时副本）
python3 scripts/check_responsive.py      -> 1440 / 1024 / 768 / 390 全通过
grep -rEn '#[0-9A-Fa-f]{3,8}' web/...    -> 0 命中
python3 -m http.server + curl            -> index.html / app.js / styles.css / tokens.css 均 200
```

截图证据（`docs/screenshots/`）：四视口 `skeleton*.png` + 三态 `state-loading.png` / `state-empty.png` / `state-error.png`，均由 `check_responsive.py` 用真实浏览器渲染生成。

说明：在 round 根目录直接跑 `--audit .` 会报 2 error（QT_NO_QSS / NO_VISUAL_EVIDENCE），来源是 `cf_shape_ledger.py` 的 Qt 关键字误判与 round 根自身没有截图目录，另有 `cf_ui_ref.py` 自身的 13 处裸色值警告；这些文件不在本次改动范围，工作台项目目录本身审计为 0 error。

## 七、真实实现与演示回退边界

| 能力 | 状态 |
|---|---|
| 筛选 / 排序 / URL 同步 / popstate / 分页 / CSV 导出 | 真实实现（纯前端） |
| 勾选 / 批量勾选（跳过语义） / 提交回执 SPA / 非法状态拒绝 | 真实实现（纯前端状态机） |
| 依据抽屉 / 原文只读片段 / 复制 | 真实实现，原文内容取自数据的 `excerpt` 字段 |
| 加载 / 空 / 错三态与 mode-switch | 真实实现，数据由 `window.DictAuditUI` 注入 |
| 候选数据 / 指标 / 批次 / 回执内容 | 未注入时回退到确定性演示占位数据并显示提示条 |
| 「拉本院字典」按钮 | 演示回退：给出提示并重跑体检，未接 HIS 接口 |
| 提交写回 HIS | 演示回退：只生成本地回执号，不发出网络请求 |

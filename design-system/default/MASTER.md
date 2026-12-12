# Design System Master File

**Project:** 收费项目字典查重系统
**Stack:** web（Java 内嵌 127.0.0.1 本地工作台 + 托盘壳）
**Token truth:** `design-system/default/tokens.json` → 由 `scripts/build_tokens.py` 生成 `tokens.css`
**Hard constraint:** `uis/UI_BASELINE.md`（冲突时以基线为准）
**Full spec:** `docs/DESIGN.md`

> 本文件只放「看一眼就知道怎么用」的部分。色值、字号、间距、时长的完整清单在
> `tokens.css`；语义、对比度实测、七态、图标清单在 `docs/DESIGN.md`。

---

## 一、产品调性

**类别里最好的团队会怎么做**：像 Antd Pro 那种中后台控制台——信息密度高、分层靠 hairline
而非大色块、表格是主角、状态用图标加文字而非只靠颜色。

**本产品自己的那一下**：每一条结论都能**点回原文行**（文件名 + 行号 + 原文片段），
右侧证据抽屉随手展开就能看到「凭什么这么判」；同时把「疑似重复」和「已确认」在视觉上
彻底分开——待确认用 warning 图标 + 浅黄底，已确认用 success 图标 + 浅绿底，
颜色和图标一起承载状态，不靠颜色单打独斗。

参考参照：`uis/primer-css` 的克制层级 + `uis/vue-vben-admin` 的左侧栏 240px 骨架。

## 二、页面骨架

```
┌──────────┬────────────────────────────────────────┬──────────────┐
│          │  页头：批次号 + 价表版本 + 单一主按钮     │              │
│  左侧栏   ├────────────────────────────────────────┤  右侧证据抽屉  │
│  240px   │                                        │   320px       │
│          │        候选表（主角，粘性表头）           │              │
│  体检摘要 │        8-11 列 · 行高 36px             │  原文行片段    │
│  ≤10 指标 │        数值列右对齐 + tabular-nums     │  依据条款      │
│          │                                        │  ≤6 事实片段   │
└──────────┴────────────────────────────────────────┴──────────────┘
```

- 一屏一个主角：**候选表**。主按钮全屏只允许一个（「提交调整单」）。
- 左侧栏 240px 固定，内容区自适应，最大宽 1280px 居中。
- 证据抽屉用 `<dialog>` 或 aside + 焦点陷阱，Esc 关闭，关闭后焦点回到触发行。

## 三、令牌速查

| 组 | 令牌 | 值 |
|---|---|---|
| 主色 | `--color-primary-base` | `#3C4C8C` 财务场景低饱和靛蓝 |
| 主色按下 / 焦点环 | `--color-primary-active` `--color-ring` | `#2B3972` |
| danger | `--color-danger-base` | `#B42318` |
| warning | `--color-warning-base` | `#B54708` |
| success | `--color-success-base` | `#067647` |
| info | `--color-info-base` | `#175CD3` |
| 页面底 / 卡片底 | `--color-bg-page` `--color-bg-card` | `#F7F8F8` `#FFFFFF` |
| 正文 / 次要 | `--color-text-primary` `--color-text-secondary` | `#1A1F24` `#5B6670` |
| 分隔线 | `--color-border-default` | `#E3E7EA` |
| 字号 | `--text-base` / `--text-sm` / `--text-xs` | 0.875rem / 0.8125rem / 0.75rem |
| 间距 | `--space-1` … `--space-10` | 0.25rem … 2.5rem（4 基数 / 8 主格） |
| 圆角 | `--radius-sm/md/lg` | 4px / 6px / 10px |
| 阴影 | `--shadow-1/2/3` | 卡片 / 弹层 / 模态 |
| 时长 | `--dur-1/2/3/4` | 120ms / 180ms / 240ms / 320ms |

## 四、组件口径

| 组件 | 口径 |
|---|---|
| 按钮 | 高 32/36/44，圆角 `--radius-md`；每屏一个 primary；按下位移 1px + 阴影收紧 |
| 焦点 | `outline: 2px solid var(--color-ring); outline-offset: 2px`，禁止 `outline: none` 了事 |
| 表格 | 粘性表头；行高 36/32/44；数值列右对齐 + tabular-nums；超 200 行分页；空态给下一步动作 |
| 表单 | label 常驻上方；错误提示就近，写清「错在哪、怎么改」 |
| 弹窗 | 原生 `<dialog>`，Esc 关闭、焦点陷阱、焦点回归 |
| 图标 | Lucide 固化 SVG，`stroke="currentColor"`；**禁 emoji** |
| toast | 同一时刻最多一个，4 秒自动消失 |
| 进度 | >400ms 给反馈，>2s 给进度条，>10s 给分步日志 |

## 五、七态

默认 / 悬停 / 按下 / 焦点可见 / 禁用 / 加载 / 空与错——逐项写法见 `docs/DESIGN.md` §4。

## 六、动效（只三处）

按钮按下 `--dur-1`（120ms）· 证据抽屉进出 `--dur-3`（240ms）· 批次切换 `--dur-4`（320ms）。
降级块 `@media (prefers-reduced-motion: reduce)` 把时长归零、保留透明度。

## 七、Icon

Lucide（ISC）固化的 28 个 SVG 在 `src/main/resources/icons/`，
清单与用途见同目录 `NOTICE.md`，许可全文见 `LICENSE`。

## 八、Pre-Delivery Checklist

- [ ] 令牌文件存在且 `python3 scripts/build_tokens.py --check` 通过
- [ ] 源码裸色值 0 处（令牌文件与图标除外）
- [ ] 没有 emoji 充当图标
- [ ] 每个可交互元素有 `:focus-visible` 焦点环
- [ ] 有 `prefers-reduced-motion` 降级块
- [ ] 表格数值列 `tabular-nums`
- [ ] 七态各有可见样例
- [ ] 截图齐备：1440 / 1024 / 768 / 390 四视口，加空态、错态、加载态各一张
- [ ] 对比度抽检：正文与按钮文字均达 4.5:1（实测见 `docs/DESIGN.md` §1.4）
- [ ] README 的「概念 / 实测对照」引用的是真实截图，不是设计稿

机检：

```bash
python3 cf_ui_ref.py --audit charge-item-dict-audit/
```

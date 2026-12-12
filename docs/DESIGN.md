# 设计规范 · 收费项目字典查重系统

> 界面是给财务处收费管理岗用的**核查工作台**：一屏一个主角（候选表），左侧是体检摘要，右侧是证据抽屉。
> 本文件是界面实现的依据，硬约束是 `uis/UI_BASELINE.md`；两者冲突时以基线为准。

## 0 · 令牌怎么用

| 文件 | 角色 | 说明 |
|---|---|---|
| `design-system/default/tokens.json` | **唯一真源** | W3C DTCG 格式，改样式改这里 |
| `design-system/default/tokens.css` | 界面投影 | 由 `python3 scripts/build_tokens.py` 生成，**不要手改** |
| `design-system/preview.html` + `preview.css` | 令牌速查页 | 由 `python3 scripts/build_preview.py` 从真源生成，色块与图标取真实值 |
| `src/main/resources/icons/*.svg` | 图标集 | Lucide 固化产物，`stroke="currentColor"`，颜色随令牌走 |

同步校验（CI / 收尾时跑）：

```bash
python3 scripts/build_tokens.py --check   # tokens.css 与 tokens.json 不一致时退出码 1
```

### 0.1 令牌速查页与实测截图

速查页把全部 42 个色彩令牌、9 级字号、8 档间距、圆角阴影、动效时长、28 个图标与七态样例
摆在同一页上，方便信息科与开发对着同一份口径改样式：

```bash
python3 scripts/build_preview.py                                    # 生成速查页
python3 scripts/capture_screenshots.py --page design-system/preview.html \
    --out docs/screenshots/tokens-preview-1440.png --width 1440 --height 1500
```

截图工具优先用 Playwright（本机 Chrome 通道，视口尺寸精确）；没有 Playwright 时退回
Chrome headless——注意 Chrome 会把窗口宽度钳到约 485px，窄于该值时截图会被裁掉，
脚本会就此告警，不会假装拍到了。

已有的真实渲染截图：

| 文件 | 视口 | 内容 |
|---|---|---|
| `docs/screenshots/tokens-preview-1440.png` | 1440 × 1500 | 完整色板 + 字号阶梯 + 间距栅格 |
| `docs/screenshots/tokens-preview-390.png` | 390 × 1800 | 窄屏单列折叠，无横向溢出 |
| `docs/screenshots/tokens-preview-full.png` | 1440 × 5400 | 整页：色板 → 字号 → 间距 → 圆角阴影 → 动效 → 图标 → 七态 |

七态在速查页上是**静态样例**（`.is-hover` / `.is-active` / `.is-focus` / `:disabled` /
`.is-loading` 五个并排按钮 + 输入框错误态 + 表格行态 + 空态卡 / 错态卡），
用于证明令牌在七种状态下都能落到具体取值上。

**红线**：界面代码里除 `0`、`1px`、`100%` 外不得出现裸色值、裸字号、裸间距。
令牌文件本身只放语义变量与尺寸，不写业务数值（条目数、条数阈值等归业务代码）。

当前令牌总量 **96 个**，分组：色彩 40 / 字体 5 / 字号 9 / 行高 4 / 间距 8 / 圆角 4 / 阴影 3 / 时长 4 / 缓动 3 / 布局 9 / 层级 5。

## 1 · 色板与语义色对照表

### 1.1 中性色（任何界面先建立这一层）

| 令牌 | 值 | 用在哪 |
|---|---|---|
| `--color-bg-page` | `#F7F8F8` | 页面底色，比纯白柔和，长时间看不刺眼 |
| `--color-bg-card` | `#FFFFFF` | 卡片底色，靠 hairline + 轻阴影分层 |
| `--color-bg-subtle` | `#F1F4F5` | 表头、次级区块底色 |
| `--color-bg-muted` | `#E9EDEF` | 分隔填充、禁用态底色 |
| `--color-text-primary` | `#1A1F24` | 正文，不用纯黑 |
| `--color-text-secondary` | `#5B6670` | 说明、时间、来源 |
| `--color-text-placeholder` | `#98A2AC` | **仅** placeholder 与禁用态 |
| `--color-border-default` | `#E3E7EA` | 1px 分隔线 |
| `--color-border-strong` | `#CFD6DA` | 输入框边框、强调分隔 |
| `--color-row-hover` | `#F4F6F7` | 表格行悬停 |
| `--color-row-selected` | `#EDF0F8` | 已勾选行底色 |

### 1.2 主色（财务场景低饱和靛蓝）

| 令牌 | 值 | 用在哪 |
|---|---|---|
| `--color-primary-base` | `#3C4C8C` | 主按钮、选中态、关键数据；**只此一处主色** |
| `--color-primary-hover` | `#334380` | 主按钮悬停 |
| `--color-primary-active` | `#2B3972` | 主按钮按下；也是焦点环色 |
| `--color-primary-subtle` | `#EDF0F8` | 选中行底、浅底标签 |
| `--color-primary-border` | `#B9C3DF` | 主色描边 |
| `--color-primary-on` | `#FFFFFF` | 主色上的文字 |

选色理由：财务场景要求克制，主色饱和度按 HSL 约 40%（≤ 60% 门槛），明度 39%，
在 `#FFFFFF` 上做主按钮文字对比度 8.06:1。**不给主色配大面积背景**。

### 1.3 语义四色（状态专用，不得挪作装饰）

| 语义 | 实心 | 浅底 | 描边 | 文字色 | 场景 |
|---|---|---|---|---|---|
| danger | `#B42318` | `#FEF3F2` | `#FDA29B` | `#B42318` | 违规、失败、必须处理 |
| warning | `#B54708` | `#FFFAEB` | `#FEC84B` | `#B54708` | 待确认、临界、疑似重复 |
| success | `#067647` | `#ECFDF3` | `#A6F4C5` | `#067647` | 通过、已闭环、已确认 |
| info | `#175CD3` | `#EFF8FF` | `#B2DDFF` | `#175CD3` | 提示、说明、口径说明 |

**颜色不得单独承载含义**（WCAG 1.4.1）：四种状态在界面上必须同时带
图标或文字——红绿在色盲视角下不可分，只靠底色区分等于没区分。

### 1.4 对比度实测（WCAG 2.2 实算，非目测）

| 配对 | 对比度 | 门槛 | 结论 |
|---|---|---|---|
| 正文 `#1A1F24` on 卡片 `#FFFFFF` | 16.60 | 4.5 | 通过 |
| 正文 `#1A1F24` on 页面底 `#F7F8F8` | 15.60 | 4.5 | 通过 |
| 次要文字 `#5B6670` on `#FFFFFF` | 5.87 | 4.5 | 通过 |
| 次要文字 `#5B6670` on 表头底 `#F1F4F5` | 5.31 | 4.5 | 通过 |
| 主按钮文字 `#FFFFFF` on `#3C4C8C` | 8.06 | 4.5 | 通过 |
| 主按钮悬停 `#FFFFFF` on `#334380` | 9.31 | 4.5 | 通过 |
| 主按钮按下 `#FFFFFF` on `#2B3972` | 10.88 | 4.5 | 通过 |
| danger 文字 `#FFFFFF` on `#B42318` | 6.57 | 4.5 | 通过 |
| warning 文字 `#FFFFFF` on `#B54708` | 5.43 | 4.5 | 通过 |
| success 文字 `#FFFFFF` on `#067647` | 5.69 | 4.5 | 通过 |
| info 文字 `#FFFFFF` on `#175CD3` | 5.99 | 4.5 | 通过 |
| 语义色字 on 对应浅底（四色） | 5.20 ~ 6.05 | 4.5 | 全部通过 |
| 焦点环 `#2B3972` on `#FFFFFF` | 10.88 | 3.0 | 通过 |
| 焦点环 `#2B3972` on 页面底 `#F7F8F8` | 10.22 | 3.0 | 通过 |
| 占位文字 `#98A2AC` on `#FFFFFF` | 2.59 | — | **例外**：按基线取值，仅用于 placeholder 与禁用态（WCAG 豁免禁用控件），不得用于正文 |

## 2 · 字体与排版

```
--font-sans: -apple-system, BlinkMacSystemFont, "PingFang SC", "HarmonyOS Sans SC",
             "Source Han Sans SC", "Microsoft YaHei", system-ui, sans-serif;
--font-mono: ui-monospace, "SF Mono", Menlo, Consolas, "Liberation Mono", monospace;
```

- 中文落到苹方 / 鸿蒙 / 思源黑 / 微软雅黑，**不引入需要联网加载的字体**（院内网通常出不去）。
- 等宽 `--font-mono` **只**用于收费编码、版本号、源行号，不用作正文。
- 字重只用 400 / 500 / 600（`--font-weight-regular|medium|semibold`）。700 以上中文会糊。

### 2.1 字号阶梯

| 令牌 | 值 | 用途 |
|---|---|---|
| `--text-2xs` | 0.6875rem（11px） | 辅助标记、单位、图表轴标签 |
| `--text-xs` | 0.75rem（12px） | 表头、辅助说明、标签 |
| `--text-sm` | 0.8125rem（13px） | 表格正文、紧凑列表 |
| `--text-base` | 0.875rem（14px） | 正文、表单、按钮 |
| `--text-lg` | 1rem（16px） | 区块标题、强调正文 |
| `--text-xl` | 1.25rem（20px） | 页面内小节标题 |
| `--text-2xl` | 1.5rem（24px） | 页面主标题 |
| `--text-3xl` | 1.625rem（26px） | 概览数字 |
| `--text-4xl` | 2rem（32px） | 大屏标题 |

- 全部用 `rem`，不写 `font-size: 14px`。
- 正文不小于 12px；表头 12px 是下限。
- 行高：标题 1.25（`--line-height-tight`）、正文 1.5（`--line-height-normal`）、
  表格 1.35（`--line-height-table`）、数字卡片 1.1（`--line-height-figure`）。
- 层级 ≥ 4 级：页面标题（24）→ 区块标题（16/20）→ 正文（14/13）→ 辅助文字（12/11）。

### 2.2 数字对齐（tabular-nums 适用范围）

**适用范围：全部数值列**。凡是用等宽数字呈现的列，一律加
`font-variant-numeric: tabular-nums`，否则数字宽度跳动，一眼就像随手写的。

| 场景 | 列 | 对齐 |
|---|---|---|
| 候选表 | 命中条数、疑似重复候选数、层级深度 | 右对齐 + tabular-nums |
| 候选表 | 收费编码（9 位官方码 / 院内码） | 左对齐 + `--font-mono` + tabular-nums |
| 体检摘要 | 各指标数值 | 右对齐 + tabular-nums |
| 证据抽屉 | 源行号、版本号 | 左对齐 + `--font-mono` + tabular-nums |
| 批次记录 | 条数、耗时（秒） | 右对齐 + tabular-nums |

日期时间统一 `YYYY-MM-DD HH:mm`。金额 / 数量列右对齐。

## 3 · 图标集

**禁 emoji 当图标。** 全部使用 Lucide 固化的独立 SVG，颜色随令牌走。

| 项 | 值 |
|---|---|
| 上游 | Lucide Icons（https://github.com/lucide-icons/lucide） |
| 许可 | **ISC**（全文见 `src/main/resources/icons/LICENSE`） |
| 固化脚本 | `scripts/vendor_lucide_icons.py` |
| 清单与用途 | `src/main/resources/icons/NOTICE.md`（28 个图标逐个列用途） |
| 颜色 | 一律 `stroke="currentColor"`，SVG 内**无任何色值字面量** |
| 尺寸 | 24×24 视窗，实际显示尺寸跟字号走（14 / 16 / 20） |

图标与文字并排留 `--space-1`（4px）。界面代码里出现 emoji 直接判不合格。

## 4 · 七态清单

每个交互元素都要覆盖下列七态，少一态即未完成。核查类产品的真实场景是
「数据脏、网络抖、用户点错」，只做默认态等于只做了演示。

| 状态 | 实现要点 | 本产品具体表现 |
|---|---|---|
| 默认 | 令牌取色，不写裸值 | 候选表行白底、主按钮靛蓝底 |
| 悬停 | `--dur-2` 过渡，`--color-row-hover` 底色 | 表格行浅灰底、图标按钮底色变化 |
| 按下 | 位移 1px + 阴影收紧，`--dur-1` | 按钮 `translateY(1px)`，`--shadow-2` → `--shadow-1` |
| 焦点可见 | `outline: 2px solid var(--color-ring); outline-offset: 2px` | 键盘可达，每个可交互元素都有；**禁止 `outline: none` 了事** |
| 禁用 | `--color-text-placeholder` + `--color-bg-muted` | 未勾选时「提交调整单」按钮禁用，并给出可读原因 |
| 加载 | 骨架屏 / `--loader-circle` 旋转 | 跑体检时候选表显示骨架行，批次状态写「体检中」 |
| 空与错 | 空态给文案 + 下一步动作；错态给说明 + 重试 | 空态：「这一版价表没有命中疑似重复」+「导出体检表」；错态：「价表读取失败：第 3 行缺「项目编码」列」+「换文件重试」 |

补充：破坏性操作（撤回勾选、覆盖导出）二次确认；写操作完成给 toast，同一时刻最多一个，4 秒自动消失。

## 5 · 动效（三处，其余保持静态）

超过三处就是装饰。

| 位置 | 时长令牌 | 效果 |
|---|---|---|
| 按钮按下 | `--dur-1`（120ms） | 位移 1px + 阴影收紧 |
| 证据抽屉进出 | `--dur-3`（240ms） | 位移 ≤ 24px + 透明度 0→1 |
| 批次切换 | `--dur-4`（320ms） | 过渡 + 透明度 |

- 悬停与展开用 `--dur-2`（180ms）；缓动入场 `--ease-out`，出场 `--ease-in`，位移 `--ease-inout`。
- 动 `transform` 与 `opacity`，**不**动 `width` / `height` / `top` / `left`。
- **禁止**无限循环的装饰性动效；加载态的旋转是状态反馈，不算装饰。

### 5.1 prefers-reduced-motion 降级

Web 端必须有降级块，把时长归零、只保留透明度变化：

```css
@media (prefers-reduced-motion: reduce) {
  *, *::before, *::after {
    animation-duration: 0.01ms !important;
    animation-iteration-count: 1 !important;
    transition-duration: 0.01ms !important;
    scroll-behavior: auto !important;
  }
}
```

降级后抽屉与批次切换仍然出现，只是没有位移与渐变——信息不丢。

## 6 · 组件要点

- **一屏一个主角**：主屏主角是候选表。左侧体检摘要 ≤ 10 个指标位，右侧证据抽屉 ≤ 6 个事实片段位。
  一屏只允许一个主按钮（「提交调整单」），其余是次级或文字按钮。
- **表格**（核查类产品的核心组件）：表头粘性固定（`position: sticky`，`--z-index-sticky`）；
  行高 36px（紧凑 32px、可点击 44px），表头 40px；行悬停高亮；选中态与悬停态可区分；
  数值列右对齐 + tabular-nums；长文本截断 + `title`；**超过 200 行分页**。
- **表单**：label 常驻在输入框上方，不用 placeholder 当 label；错误提示就近显示在字段下方，
  写清「错在哪、怎么改」，不只标红。
- **弹窗**：优先原生 `<dialog>`，支持 Esc 关闭、焦点陷阱、关闭后焦点回到触发元素。
- **提示**：同一时刻最多一个 toast，4 秒自动消失。
- **进度**：超过 400ms 的操作必须给即时反馈，超过 2s 给进度条，超过 10s 给分步日志——
  跑一次体检可能几十秒，没有进度就是「看起来死了」。

## 7 · 通用生成结果的改写对照

`design-system/default/MASTER.md` 是自动生成的通用稿（深色靛蓝 + Inter + Hero + Testimonials
落地页模式），与医院基线冲突，逐条改写如下：

| 项 | 通用生成 | 本项目取值 | 状态 |
|---|---|---|---|
| 主色 | `#4338CA` 高饱和靛紫 | `#3C4C8C` 低饱和靛蓝（HSL 饱和度约 40%） | 已改写 |
| 强调色 | `#7C3AED` 亮紫 | **取消**：主色只一个，告警一律走语义四色 | 已删除 |
| 背景 | `#0F172A` 深色 OLED | `#F7F8F8` 页面底 + `#FFFFFF` 卡片 | 已改写 |
| 正文色 | `#FFFFFF` | `#1A1F24`（不用纯黑） | 已改写 |
| 字体 | Inter + Google Fonts 联网加载 | 中文系统字体栈，零联网依赖 | 已改写 |
| 语义色 | 仅 destructive | 四色齐全，各带实心 / 浅底 / 描边三档 | 已改写 |
| 字号 | 16px 起 | 基数 14px，阶梯 11/12/13/14/16/20/24/26/32 | 已改写 |
| 间距 | 4/8/16/24 | 4 基数 / 8 主格，表格行高 36/32/44 三档 | 已改写 |
| 圆角 | 8px / 12px / 16px | 4 / 6 / 10，按钮默认 6px | 已改写 |
| 阴影 | 四档（sm/md/lg/xl） | 三档（卡片 / 弹层 / 模态），禁止超过三级 | 已改写 |
| 动效 | 300-450ms + GSAP 交错 | 120/180/240/320 四档，只用三处 | 已改写 |
| 页面模式 | Hero + Testimonials + CTA | 左侧栏 240px + 主内容区 + 右侧证据抽屉 | 已改写 |
| 组件示例 | 裸 `#7C3AED` / `#E2E8F0` / `outline: none` | 一律走令牌；焦点环改 `outline: 2px solid var(--color-ring)` | 已改写 |
| 反模式 | — | 禁 emoji 图标、禁布局位移式 hover、禁低对比文字、禁不可见焦点 | 已写入 |

### 7.1 两处与任务书的偏差（保留基线做法，说明理由）

| 偏差 | 任务书 | 实际做法 | 理由 |
|---|---|---|---|
| 页面主标题字号 | 阶梯 12/13/14/16/20/24 | 额外保留 `--text-3xl`（26px）与 `--text-4xl`（32px），主标题用 24px | 基线的 26/32 供概览数字与大屏标题；密集型核查工作台的页面主标题用 24px 更克制，两者不冲突 |
| 阴影档数 | 1 档 | 3 档（`--shadow-1/2/3`） | 基线明确要求卡片 / 弹层 / 模态三级且「禁止超过三级」，1 档无法区分抽屉与模态 |

## 8 · 验收

```bash
# 令牌同步
python3 scripts/build_tokens.py --check

# 界面体检（error 必须清零）
python3 cf_ui_ref.py --audit charge-item-dict-audit/

# 资源目录无裸色值
grep -rEn '#[0-9A-Fa-f]{3,8}' charge-item-dict-audit/src/main/resources
```

## 9 · 依据

| 来源 | 取用点 |
|---|---|
| `uis/UI_BASELINE.md` | 令牌先行、一屏一个主角、七态齐备、字号阶梯、间距栅格、语义四色、动效四档、验收清单 |
| `uis/ant-design/components/theme/themes/seed.ts` | 三层令牌（seed → map → alias）的分层思路 |
| `uis/material-web/tokens/` | 组件级令牌与 elevation 层级 |
| `uis/radix-colors/src/light.ts` | 语义四色各带浅底 / 描边档的取法 |
| `uis/open-props/src/index.css` | 按维度切分的 CSS 变量族命名 |
| `uis/modern-web-guidance/` | 焦点态、表格、弹窗、空态错态的具体写法 |
| WCAG 2.2 | 1.4.1 不靠颜色、1.4.3 对比度、2.4.7 焦点可见、1.4.12 文本间距 |

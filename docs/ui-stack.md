# UI 技术选型 · 六项决策

> 收费项目字典查重系统 · 本地 Web 工作台（桌面托盘常驻）。硬约束见 round 根 `uis/UI_BASELINE.md`。

## 1. 渲染栈

**本地 Web 工作台**：Java 内嵌 `com.sun.net.httpserver.HttpServer`（JDK 自带，仅监听 127.0.0.1）+ 静态前端（HTML/CSS/JS 原生，无框架）。托盘由 `java.awt.SystemTray` 常驻，`Desktop.browse()` 打开本机浏览器到 `http://127.0.0.1:<port>/`。

否决 JavaFX（CSS 不支持自定义属性，拿不到 `prefers-reduced-motion`）、Electron/Tauri（另起 Node/Rust 运行时，违背语言跟源走）。127.0.0.1 服务只是窗口渲染载体，不是入站集成面。

## 2. 视觉基线

`uis/UI_BASELINE.md`：令牌先行、一屏一个主角、七态齐备、表格是核查主角（粘性表头 + 行悬停 + 数值右对齐 tabular-nums + 超 200 行分页）、动效不超过三处、Lucide SVG 禁 emoji、四档视口 1440/1024/768/390。机检 `python3 cf_ui_ref.py --audit .` 零 error。

## 3. 设计令牌

权威真源 `design-system/default/tokens.json`（W3C DTCG）→ `scripts/build_tokens.py` 生成两份 `tokens.css`（设计稿 + 运行时副本随 jar 打包），`--check` 校验一致。界面代码除 `0` / `1px` / `100%` 外无裸值。当前 100 个令牌（色彩/字体/字号/行高/间距/圆角/阴影/时长/缓动/布局/层级）。字号 rem，根字号 100%。

## 4. 主色与语义色

主色 `#3C4C8C`（低饱和靛蓝，医院财务场景）；语义四色 danger `#B42318` / warning `#B54708` / success `#067647` / info `#175CD3`，各带实心/浅底/描边三档。中性色：页面底 `#F7F8F8`、卡片 `#FFFFFF`、分隔 `#E3E7EA`、主文字 `#1A1F24`。色不单独承载含义，状态同时带图标与文字。对比度实算见 `docs/DESIGN.md` §对比度表。

## 5. 字体与图标

中文系统字体栈（PingFang SC / HarmonyOS Sans SC / Microsoft YaHei），不联网加载字体。字号阶梯 11/12/13/14/16/20/24/26/32，表格正文 13px，全部 rem。图标 = 28 个本地 vendor 的 Lucide SVG（`stroke="currentColor"`，ISC 许可留痕 `NOTICE.md`），内联 path data 以走令牌取色，禁 emoji。

## 6. 动效与降级

只三处：按钮按下位移 1px（`--dur-1` 120ms）、依据抽屉进出（`--dur-3` 240ms）、批次切换淡出淡入（`--dur-4` 320ms）。`@media (prefers-reduced-motion: reduce)` 把三处降为 0.01ms 只保留透明度。超过 400ms 的操作给阶段进度，超过 2s 给分步日志（托盘 + 工作台加载态「正在体检 N 条」）。

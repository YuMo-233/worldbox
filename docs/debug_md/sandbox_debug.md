# 沙盘 · 世界盒子 M1 调试手册

> 模块范围：沙盘维度（`worldbox:sandbox`）、上帝相机与 `/worldbox enter|leave|god on|off|info` 指令。
> 基线：M1 施工中（工单 `specs/worldbox-m1-sandbox.md`），**入口尚未合入 master**。
> 通用方法（环境准备 / 观察闭环 / 卡住判定）见 `common_debug.md`。

> ⚠️ 本文件在功能合入前是**计划态**：下面的锚点来自工单与规格，未经实测。合入后必须把「工单约定」改成实测锚点，并补 §4 的真实采样值。

---

## 1. 入口

| 入口 | 路径 |
|---|---|
| 进沙盘世界 | 标题界面 → 单人游戏 → `_debug_sandbox`（M1 交付时按约定建的调试世界）；或用指令 `/worldbox enter`（待核实是否已实现为自动建世界） |
| 离开沙盘 | `/worldbox leave`（回到上一个世界 / 标题界面） |
| 上帝相机开关 | `/worldbox god on` / `god off`；`god on` 时打开世界地图界面，鼠标控制沙盘视角 |

## 2. 锚点

### 2.1 指令（工单约定，未实测）
- `/worldbox enter` `/worldbox leave`
- `/worldbox god on` `/worldbox god off` `/worldbox info`
- 权限等级 2（普通玩家默认不可用；调试时先 op 自己）

### 2.2 界面锚点
- 世界地图界面（`god on` 打开）是模组自定义 Screen：按钮文本以合入后的 `/api/screen/ui` dump 为准。
- 沙盘内可见：1 格 = 1 方块；默认棋盘 512×512（配置 `sandbox.size`，只在新建世界生效）。

## 3. 关键行为（流程级，工单约定）

- 沙盘是独立维度 `worldbox:sandbox`；进沙盘时自动分帧强制加载（每 tick ≤32 区块），日志打 `[worldbox] sandbox chunks force-loaded: <n>`。
- 地形垂直压缩：山不超 y=95，水面约 y=66，地表 60–100（G5 采样验收依据）。
- 边界外是虚空，边缘 1 格石砖镶边；踩出边界应掉入虚空（待核实是否按预期处理）。
- 上帝相机下不能操作游戏本身（鼠标只控视角）——这是设计约束，不是 bug。

## 4. 缺口 TODO（合入后补）

- [ ] 实测 `/worldbox enter` / `leave` / `god on|off` / `info` 的真实行为与返回
- [ ] 世界地图界面的按钮锚点文本与坐标采样值（GUI 缩放 2、窗口 1280×720 下）
- [ ] 边界掉落行为验证（掉下去会不会死、怎么回来）
- [ ] `sandbox.size` 改配置后重新建世界，棋盘实际尺寸与区块数
- [ ] GameTest 用例清单（维度非 null / 中心地表高度 / 8 点采样高差 ≥3）

## 5. 卡住判定

见 `common_debug.md` §4。沙盘特有：
- 进沙盘后 `run/logs/latest.log` 没有 `force-loaded` 行 → 强制加载没生效。
- 玩家位置超出 `sandbox.size` 对应的区块范围 → 检查世界尺寸配置。
- `god on` 后鼠标点界面没反应 → 先确认当前 Screen 是不是世界地图界面（`/api/state.screen`）。

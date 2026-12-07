# Item 140：放置确认云端场景

实测日期：2026-12-07。场景属「UI 交互逻辑」档：用合成点击驱动真实按钮，断言只读游戏状态与探针读数，不读像素。

## 场景入口

- 场景脚本：`ci/visual/scenario/worldbox/place-confirm.sh`（`worldbox/place-confirm`）
- 判据入口：`ci/visual/scenario/worldbox/place-confirm-gate.sh`
- 复跑：

  ```bash
  gh workflow run visual.yml --ref <分支> -f scene=worldbox/place-confirm \
    -f gate_script=ci/visual/scenario/worldbox/place-confirm-gate.sh
  ```

- 产物：artifact 里的 `place-confirm-assertions.txt`（逐条读数）、`place-confirm-summary.md`、四张 PNG（只存盘，不回看）。
- 断言全读 `/worldbox view place info` 的第一行（选点/预览/落点/合法/城数）与第二行（放置按钮 来源 / 确定rect / 取消rect / guiScale）。

## 实测结果（run 47812275607，head 27cc365，success）

十一条断言全 PASS：

| 断言 | 实得 |
|---|---|
| 选点模式开启 | 是 |
| 单击后预览=是 | 是 |
| 单击后城数不变 | 0 |
| 确定后城数+1 | 1 |
| 确定后预览=否 | 否 |
| 再次单击后预览=是 | 是 |
| 取消后城数不变 | 1 |
| 取消后预览=否 | 否 |
| 强制后来源=兜底 | 兜底 |
| 兜底确定后城数+1 | 1 |
| 兜底确定后预览=否 | 否 |

`/api/input/tap` 全部返回 `mode=hook`：点击走的是模组经 `InjectionHooks` 反射注册的注入回调，不是世界点击兜底。

## 两轮失败的真实根因（都是场景问题，不是产品 bug）

1. **小数坐标被脚手架拒**：AUI 包围盒中心是 `185.50/177.00`，`/api/input/tap` 的 `intOf` 只收整数，返回
   `{"ok":false,"error":"param x must be int, got number"}`，点击从未发生。
   修法：`rect` 中心四舍五入成整像素再发，小数只留在日志里；`tap` 返回与 `/api/screen/state` 一起进日志。
2. **一人只能投一次部落**：兜底轮在 AUI 轮已建城的同一世界里再确定，服务端回
   `你已经投过部落了，想重来请房主 /worldbox setup reset`；客户端已发包、预览已清，但城不会建。
   修法：兜底轮之前先 `srv '/worldbox setup reset'`，再重开选点，城数从 0 起算，两轮各断言各的。
   「城数+1」这条没有放宽。

## 点击注入链路

- `PlacementInjectHook.install()`（`WorldBoxModClient` 初始化时调用）在 `ModList.isLoaded("aiscaffold")` 时反射调用
  `InjectionHooks.register`，把 `PlacementInput.handleClick(guiX, guiY, button)` 接进 scaffold 的合成点击路径。
- 没装脚手架时静默跳过，不影响正常客户端。
- `/worldbox view place click|confirm|cancel|info` 与真实鼠标走同一条放置判定口，场景用它们取证。

## 重复确认段（供 hasPlaced 补丁分支验证）

位置：AUI 轮确定建城之后、城数为 1 时。独立断言，名字带「重复确认」，不改已有十一条的语义。

- 背景：画面图标线的修复是服务端按玩家推 `SetupGridPayload.off()`，补丁生效后客户端连预览都进不去。
- 判据：
  - 点地面后 `预览=否`、`城数不变`；
  - `place info` 第二行 `确定rect=(无)`、`取消rect=(无)`——rect 不存在才算新行为成立，rect 还在即使读数全对也算没覆盖到；
  - 并记录客户端「放置确认 已发包」行数（旧行为会照发包、被服务端拒）。
- 本分支没有 hasPlaced 补丁：旧行为下点击仍出预览、rect 还在，这几条会照实记 FAIL；真正生效以补丁分支的 run 为准。

## 已知边界

- 只在云端软件渲染验证；本机窗口槽全程未占用。
- 判据依赖 `place info` / `place rect` 的输出格式，格式变了断言会红——这是有意的，读数就是契约。
- 时间冻结在 `setup` 之后执行（`setup`/`sim` 会把速度改回去），否则同场景两轮亮度不可比。

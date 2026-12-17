# Item 373 Phase 3：战略图层与急报先机

## 结论

- 云端三档构建/游戏测试全绿；视觉场景判据 PASS。PR 只开不合：https://github.com/YuMo-233/worldbox/pull/237。
- 接口面四项读数不变：sim 对外类型 40、对外方法 527、反向依赖边 0、sim 依赖的生产侧出站文件 0。
- **GATES.md 说明**：本仓库已把 `GATES.md` 移出 git（commit 79a23018，磁盘文件本机维护、不随仓库分发），本工作区也没有它的磁盘副本，因此门禁条目无法按旧约定追加到 `GATES.md`；本条门禁的完整真实命令与输出落在这里，供人工抄录。

## 做了什么

- **急报先机（sim）**：日结在 `replenishTroops` 之后扫描战略据点 —— 驻军偏薄的城按战略价值排序（人口/4 + 档位×10 + 城墙×5 + 驻军缺口），取最高且 ≥40 的城发一条 `STRATEGIC_ALERT`，冷却 7 天、窗口 5 天；窗口内且攻方为玩家政体时该城城防 ×0.5。冷却、窗口、价值门槛、折扣系数都是 `SimRules` 的 `public static final` 常量（字段不算方法），扫描器是包私有类 `sim/StrategicAlertScanner`，故对外方法数不变。
- **战略图层（client）**：`/worldbox view maplayer strategic`，`cycle` 走 王国→联盟→战争→战略→王国。图例列出据点名册（都城/前线/粮仓，最多 8 条，名字带战略价值），客户端日志打 `[map-layer] mode=strategic points=N` 与逐点 `point id/kind/name/x/z/value`。

## 门禁读数（真实命令与输出）

### G179-1 接口面计数

```text
$ python -X utf8 tools/sim_surface_report.py
sim_public_type_count=40
sim_public_method_count=527
reverse_edge_count=0
sim_production_outbound_file_count=0
```

### G179-2 语言键配平

```text
$ python -X utf8 tools/check_i18n.py
468 keys（zh_cn / en_us 配平，无缺失）
```

### G179-3 游戏测试（云端 build.yml 三档）

```text
$ gh run view 50169671179 --log
build               Build with Gradle        completed success
game-test (sandbox=512)                       completed success
game-test (sandbox=1024)                      completed success
[worldbox-gametest] PASS strategic_alert_fires_for_weak_city          （两档各一次，共 10 条 PASS）
[worldbox-gametest] PASS strategic_alert_weakens_defense_inside_window
[worldbox-gametest] PASS strategic_alert_expires_after_window
[worldbox-gametest] PASS strategic_alert_cooldown_is_seven_days
[worldbox-gametest] PASS strategic_alert_text_keys_resolve
```

- 字面数字断言：窗口内打弱城 攻方损失 2、守方损失 10、破城；第 7 天窗口过期 攻方损失 10、守方损失 2、未破城；7 天冷却内急报恰 1 条。
- 平衡零漂移：`GamePaceProbeTest` 的黄金读数回到原值，`[pace] 科技到顶 第 2174 天；第 5000 天总人口 131316；第 7200 天总人口 131012`（急报折扣只对玩家政体生效，纯 AI 世界不受影响）。

### G179-4 视觉场景（云端 visual.yml）

```text
$ gh workflow run visual.yml -f scene=worldbox/item373-strategic -f seed=20261206 -f gate_script=ci/visual/scenario/worldbox/item373-strategic-gate.sh --ref YuMo-233/lugworm
$ gh run view 50169663858 --log
DATA strategic_points_line=[22:12:55] [Render thread/INFO] [co.yu.wo.WorldBoxMod/]: [map-layer] mode=strategic points=4
DATA strategic_points=4
DATA strategic_point_count=4
DATA strategic_point_names=Dev的城,白泉港5,金沙城6,雷鸣堡7
points=4 逐点行=4
verdict=PASS
结论：success
```

门禁脚本 `tools/item373_strategic_gate.py` 判据：`points >= 3`，每条逐点行的名字非空且价值为数字，静态校验 `worldbox.log.strategic_alert` 与 `worldbox.layer.strategic` 在 zh_cn/en_us 双份都在、`MapLayerMode` 有 STRATEGIC 档、`ViewCommands` 接了 strategic 子命令。

## 云端踩坑（流程级，可复用）

- `/worldbox view` 这类视图指令必须走客户端通道（场景里的 `cli` 即 `vb_cmd`）；走服务端 `vb_server_cmd` 会因等客户端回执而 10 秒超时（exit 127 表象之下是超时）。
- 用 `gh workflow run ... --ref <分支>` 触发，否则云端 checkout 默认分支拿不到本分支新增的场景脚本。
- `gh run view <id> --json a --jq b` 的 jq 表达式不能含空格，含空格会被 shell 拆成多参数报 `accepts at most 1 arg(s)`。
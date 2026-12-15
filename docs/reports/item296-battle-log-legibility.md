# Item 296 战斗与日志可读性（画面侧）

## 结论

- 面板：选中城/军时新增三行读数（`sel-attack` 折算、`sel-factors` 倍率明细、`sel-report` 战报），算式与 `SandboxSim.resolveBattle` 同源，唯一差别是不掷扰动、给区间（`SimRules.COMBAT_JITTER = 0.20`）。算法在 `client/ui/BattleFolding.java`，面板接线在 `SelectionPanel.applyBattle`。
- 日志：每行左边补 `where-N`（`城名 · 国A 打 国B`，野外 / 空城各走语言键），参数里 `worldbox.` 开头的键先翻再套模板；标题行两个过滤 chip（战争 / 我的国）；点一行调 `SandboxInputHandler.focusCity` 把相机飞过去。
- 沙盘事件参数不再传裸枚举：`SandboxSim.speciesKey` / `raidOutcomeKey` 传语言键，`zh_cn`/`en_us` 各补 25 个键。
- 野兽在近景像素层和远景精灵层都画色点（羊 `#EDEDED` / 狼 `#6E6E6E`，上限 512），取点口 `CreatureDotSource`，绘制 `CreaturePixelLayer`。注意：`/worldbox sim creatures spawn` 只写沙盘野兽表，镜头附近才实体化，所以场景脚本用 `as @a at @s` 把坐标钉在玩家脚下。
- 名牌挤不下时整个牌不画（不留叠字），但退化成一个纹章点（王国色 5×5 方块 + 名字首字），`NameplateOverlay.badges` 每帧由 `NameplateRenderer` 全量替换。门禁不靠「三块牌恰好撞上」这种运气：`probeCrowdBadges(10)` 拿本帧真屏幕框复制 10 份同点叠放，真跑 `avoidOverlaps`，被挤掉的走渲染同一条 `badgesForDropped` 下发，读的是真路径。

## 门禁

- 场景 `ci/visual/scenario/worldbox/item296.sh`，判据 `item296-gate.sh`（5 行 + `verdict=`），读数来源 `/worldbox probe296 panel|select|log|filter|click|camera|creatures|badges` 打的 `[probe296]` 行。
- 本地合成读数自测（`build/item296-selftest/{pre,post}.txt`，不入库）：改前行为 `verdict=FAIL fails=5`，改后行为 `verdict=PASS`。
- 云端（run 49657376423，分支 `item296-legible`，head `e703daec`）：

```
PASS G0 每条决定性命令都打出了自己的读数 — MISSING=0
PASS G1 面板给了折算过程和倍率 — 折算=def 22 (18~27) ｜ 明细=walls x1.30 - policy x1.00 - alliance x1.00 - jitter +-20%
PASS G2 日志每行带城名国名、正文是人话 — 行数=24 空where=0 裸key=0
PASS G3 点日志行相机飞到点名的城 — hit=1 before=512.5,512.5 after=480.5,768.5
PASS G4 羊/狼在远景有各自的色点 — sheep=8 wolf=5
PASS G5 挤不下的牌退化成纹章点 — 接线=7 当帧活点=3 挤掉=3 无王色或无名=0
verdict=PASS
```

## 已知

- 色点读数只算「这一帧真发出去画、且没被 NDC 裁掉」的点：`CreaturePixelLayer.build()` 跳过 `clip.w<=0.05` 与画布外的四边形，`lastSheepDots/lastWolfDots` 只在 draw 之后置位。调用链每帧都走、不按档位门：`SandboxPixelRenderer.render:301` → `drawTerritory:395` → `CreaturePixelLayer.render:411`（`Probe296:246` 打 `CREATURE-DOT`）。所以探针机位必须把羊/狼框进画面：开局 `tp @s ~ ~12 ~ 0 30` 时野兽落在脚下正下方，仰角约 -80°，读数必然 `sheep=0 wolf=0`（run 49649789511 的 G4 红即此，快照里 13 头活物齐全）。场景现在先 `tp @s ~ ~ ~-40 0 0` 退后平视再读数，读完挪回原机位。

- 云端一次跑的语言是英语（客户端 options 决定），所以判据里的「裸 key」只认 `worldbox.` 前缀与大写枚举，不认 `sheep`/`wolf` 这种同时在英文文案里出现的词。
- 固定机位下三块城牌不自撞是常态；G5 判的是「`badgesForDropped` 真接线 + 真的挤掉了（`PLATE-CROWD dropped>=1`）+ 挤出来的点有王色和首字」。`PLATE-BADGE-SAMPLE` 只是样本，不计入活点。

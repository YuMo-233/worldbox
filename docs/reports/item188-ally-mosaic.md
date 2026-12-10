# Item 188 同盟拼图云端证据（2026-12-10）

**结论**：同盟名牌的「盟友头像拼图」在云端跑出画面证据，判据 `verdict=GREEN`。
同盟城的首都牌有 **1** 个盟友小格，结盟前的同一座城 **0** 个；拼图带像素差 `changed_ratio 0.5542` /
`mean_abs 40.23`，同机位连拍噪声基线 `0.0 / 0.0`。判据常量一个没放宽。

- 分支 `YuMo-233/item188-ally-mosaic`（从 master `851e0c8` 起，未开 PR、未合）
- 云端 run [48466555557](https://github.com/YuMo-233/worldbox/actions/runs/48466555557)（head `86ce4bd`，artifact `visual-worldbox-239`）
- 首跑 run [48464321511](https://github.com/YuMo-233/worldbox/actions/runs/48464321511) 判据红两条，两条的根因都在取证工具侧（见 §4 末尾），判据常量最终一字未动。

## 1. 为什么必须两个真人玩家

拼图只在「盟友政体的 `playerUuid` 非空」时才画：`src/main/java/com/yumo233/worldbox/client/ui/NameplateRenderer.java`
的 `allyUuids(...)` 跳过 playerUuid 为空或空白的政体（AI 王国恒为空）。
`allyPolityIds` 来自 `SimSnapshot.alliesOf`（`view.stance(self, other) == ALLIANCE`），结盟是对称的 ⇒ 两边牌都出格。
所以：**AI 王国 + 结盟 ⇒ 一格都画不出来**，必须两个真人玩家。

## 2. 两个玩家怎么造、盟怎么结

基建全部复用主线 Item 122 的双人云端（PR #75 已合）：`runClient2`（Alex，`:25600`）、
`runServerMp`（专用服，`:25601`）、`prep-two-player.sh`、`two-player/server.properties`。
`ci/visual/scenario/worldbox/prep-item188-ally.sh` 只是薄壳（调 `prep-two-player.sh`，再补窗口与种子），
**没有第二份 prep**；本场景的 prep 只做三件事：窗口 1536×864、`guiScale:1`、专用服 `level-seed=20261206`。

流程（全部由 `ci/visual/scenario/worldbox/item188-ally.sh` 在专用服控制台执行，玩家不手打命令）：

| 步 | 命令 | 依据 |
|---|---|---|
| 1 | `worldbox enter`（两人，A 走界面直连、B 由 `--quickPlayMultiplayer` 自动进） | — |
| 2 | `worldbox setup three 20261206` → 从日志抠 3 组合法落点 | `SetupSites.planTriangle`，日志 `setup three 完成：seed … 3 城 …` |
| 3 | `worldbox game rule wildAiPolities 0` → `worldbox game start` | `start` 会把 mode 设回 `MANUAL`，比 `setup three` 留下的 `THREE` 能落子 |
| 4 | `execute as Dev run worldbox game place 480 768` / `execute as Alex run … 1000 24` | `game place` 取 `source.getPlayer()`，控制台发会回「这条指令要玩家来执行」 |
| 5 | `worldbox sim tick 60` | 声望每天 +1（`SimRules.RENOWN_PER_DAY`），结盟门槛 `ALLIANCE_RENOWN_MIN=60`，无命令可直改 |
| 6 | `execute as Dev run worldbox diplo send ALLIANCE 2` → 抠 `信 #N` | `DiplomacyOffice.send` 要求声望 ≥ 60 |
| 7 | `execute as Alex run worldbox diplo respond <N> accept` | `accept` 内部 `sim.setStance(from,to,ALLIANCE)` |
| 8 | `worldbox diplo alliance list` | 控制台是 op，看全服 |

实测回执（原文）：`diplo 回执（成功）：Dev 向 Alex 递了结盟信 #1`、`diplo 回执（成功）：已结盟：联盟#1 Dev联盟 Lv1 成员[1, 2]`、
`diplo：全服联盟（1 个）： 联盟 #1 Dev联盟 等级1 … 成员 #1 Dev、#2 Alex`。

## 3. 取景与冻结

- 相机：`worldbox travel city <id>` 量 y（旁观者落点 = 地面顶 + 30），机位 = 城坐标 **+40 / −10**、`yaw 76`、`pitch 14`（与 item188 近景帧同构），
  发两次 `tp` 后用 `expect_camera` 自证实际落点（容差 6）。
- 结盟前后**同一机位**：两帧诊断行都是 `相机 521/102/759 俯仰14° 偏航76°`，判据里硬校验这条。
- 冻结：`doDaylightCycle/doWeatherCycle false`、`time set 6000`、`weather clear`、全员落定后立刻 `worldbox sim speed 0`
  （`globalSpeed` 规则只收 1/2/4/8，拦不住 `beginRunning` 起速，只能落定后按住）。
- `guiScale:1` 让设备像素 = GUI 像素，诊断行里的牌面矩形可直接当设备像素用，拼图带换算不带取整误差。

## 4. 判据读数（`item188-ally-gate.sh`，全文在 artifact）

```
【达标】① 同盟帧 首都牌盟友格数 = 1 ≥ 1
【达标】② 对照帧（结盟前） 首都牌盟友格数 = 0
【达标】④ 两帧机位一致：相机 521/102/759 俯仰14° 偏航76°
【达标】截图 1536×864（没有退化成小窗口）
【达标】③ 同盟帧 vs 对照帧 拼图带差异达标，且高于连拍噪声基线（退出码 0）
verdict=GREEN
```

拼图带（`tools/item188_ally_band.py`，牌 `693,495 149x25` → 带 `822,520 ~ 838,535`，240 像素）：

| 量 | 同盟帧 vs 对照帧 | 同机位连拍（噪声基线） | 门槛 |
|---|---|---|---|
| `changed_ratio` | 0.5542（133 px） | 0.0 | ≥ 0.35 |
| `mean_abs` | 40.23 | 0.0 | ≥ 8.0 |

旁证（不算判）：两帧 `labels off` 在同一带子 `changed_ratio 0.0 / mean_abs 0.02` ⇒ 差异确实来自名牌层，不是地形或光照抖动。

**首跑为什么红**（run 48464321511，两条都查清了，都不是产品问题）：
1. `tools/item188_ally_band.py` 的 `band_rect()` 把带子锚在「牌中心 − 偏移」，而渲染器是从牌**右边缘**往回算
   （`rightEdge = hw − RIGHT_PAD`）⇒ 裁到了中心左侧 75 px 的空地，255 像素只变 9 个。改成 `center + w/2 − RIGHT_PAD·u` 后，
   同一批 PNG 离线复跑即 0.4875 / 28.48。
2. 只改 `options.txt` 的 `overrideWidth/Height` 无效，窗口由 FML early window 先建 ⇒ 截图仍 854×480，撞「必须 1536×864」。
   要写 `run/config/fml.toml` 的 `earlyWindowWidth/Height`（prep 里写，prep 在起客户端之前跑）。

## 5. 已知限制（实话）

- **两个玩家的头像长得一样**：两个离线 UUID 都走 `ResidentSkin.texture` 的兜底 `DefaultPlayerSkin.getDefaultTexture()`，
  取的是同一张默认皮肤，没有按 UUID 分皮肤。每块牌只画 1 格（2 人局只有 1 个盟友），所以画面里也看不出「两个不同的人」。
  这一条**没有**用调色/贴图造假，就是同一张默认皮肤。
- **多格形态（≥2 格、`MAX_ALLY_CELLS=5`、溢出画「+N」）没有云端取证**，只有单测覆盖。
- `worldbox travel city` 的落点 y 这次没抠到（`execute as <玩家>` 的反馈进玩家聊天，不进专用服日志）⇒
  相机 y 退用默认 95，机位正确性由 `expect_camera` 自证；要修就改成从客户端日志里读。
- 云端是 Xvfb + llvmpipe 软件渲染，只代表结构不代表最终观感；人眼观感仍需本机。
- 场景依赖 PR #75 的双人基建（已合进主线）。若将来 `prep-two-player.sh` 的目录/端口约定变了，本场景的 `srv()`（`:25601`）要跟着改。

## 6. 复跑

```bash
gh workflow run visual.yml -R YuMo-233/worldbox --ref YuMo-233/item188-ally-mosaic \
  -f scene=worldbox/item188-ally -f seed=20261206 \
  -f prep_script=ci/visual/scenario/worldbox/prep-item188-ally.sh \
  -f gate_script=ci/visual/scenario/worldbox/item188-ally-gate.sh \
  -f timeout_minutes=90
```

单测/编译由该 workflow 的「构建调用方项目」步骤覆盖（本机零 JVM）。

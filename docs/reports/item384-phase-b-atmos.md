# Item 384 Phase B：大气（云影 / 晨昏色调 / 距离雾）+ 后处理（高光软压缩 / 移轴景深）

## 结论

- PR [#262](https://github.com/YuMo-233/worldbox/pull/262)（base master），分支 `item384-phase-b-atmos`，head `f317e751`。只开不自合。
- 云端视觉 run [`50360830225`](https://github.com/YuMo-233/worldbox/actions/runs/50360830225)：`atmos_gate verdict=PASS`，24 条判据全 PASS（含帧时间）。
- 旧门禁 post-fx / pixel-bands **在 master 上本来就红**，不是本 PR 回归；对照证据见下文「旧门禁 master 对照」。
- 截图在 artifact `visual-worldbox-*` 的 `worldbox/atmos/shots/`（6 张，只存盘不回看）。

## 改了什么

- `Config.java`：新增 5 个开关，全部默认 false —— `sandbox.atmosCloudShadow` / `sandbox.atmosTimeTint` / `sandbox.atmosHaze` / `sandbox.postTonemap` / `sandbox.postDof`。
- `ViewFx.java`：对应 5 个 override 读取口 + `statusLine()` 加 haze/cloud/tint/tonemap/dof 字段（云端拍图靠这行核对开关真的生效）。
- `ViewCommands.java`：`/worldbox view fx atmos <cloud|tint|haze> <on|off>` 与 `/worldbox view fx post <tonemap|dof> <on|off>`。
- `PostFxLayer.java`：把 5 个 uniform 喂给 post chain（`shaders/post/sandbox_post.json` → `sandbox_fx`）。
- `sandbox_fx.fsh` / `sandbox_fx.json`：距离雾（屏幕空间径向抖动混雾色）、晨昏色调（世界时间三段插值）、高光软压缩（只对高光段 `x/(x+k)`）、移轴景深（中心带清晰、上下带 4 抽模糊）。
- `SandboxPixelRenderer.java`：云影（量化之后叠，世界锁）；云图 CPU 侧烘成 512×512 可平铺纹理，着色器只采一次。
- `sandbox_post.fsh` / `sandbox_post.json`：云影块 + 新 sampler `CloudTex`。
- `ci/visual/scenario/worldbox/atmos{.sh,-gate.sh}` 与 `atmos_gate.py`：视觉场景 + 24 条判据门禁。

开关全关时逐像素路径与 master 一致：`sandbox_fx.fsh` 里 tint 关闭时乘回原值 `vec3(1.04, 1.0, 0.94)`，其余效果都在 `if (xxx > 0.5)` 里。

## 视觉读数原文（run 50360830225）

```
atmos_gate verdict=PASS
PASS 两图尺寸一致: 854x480
PASS 画面非黑: 非黑=1.000
PASS 读数 haze=1 / cloud=1 / tint=1 / tonemap=1 / dof=1（fx-readings 全含）
PASS 云影 陆地掩膜: terrain px=384971
PASS 云影 压暗像素占比: clouded=74375 (0.193) 未压暗=0.720
PASS 云影 平均压暗: mean diff=6.86
PASS 云影 空间不均: 未压暗占比=0.720
PASS 色调 红蓝比移位: ratio_off=1.7723 ratio_on=1.6021 相对=0.9040 移位=0.0960
PASS 雾 中心不受影响: center meanAbsDiff=0.00 changed=0.000
PASS 雾 外圈有变化: ring meanAbsDiff=36.26
PASS 雾 外圈改像素占比: changed=0.305 center=0.000
PASS 雾 外圈向雾色变亮: lum shift=+18.92
PASS 雾 外圈强于中心: ring=0.305 center=0.000
PASS 软压缩 峰值下降: max off=247.4 on=154.5
PASS 软压缩 均值不升且降≤15%: mean off=84.24 on=81.15 降=3.67%
PASS 软压缩 硬边仍在: 强边保留=0.991 (强边 31478)
PASS 景深 中心带清晰: 中心带方差 off=454.10 on=454.10 变化=0.00%
PASS 景深 上下带有细节: 上下带方差 off=1382.15
PASS 景深 上下带模糊: 上下带方差 off=1382.15 on=1150.69 降=16.75%
PASS fps 开销可控: off=50.04ms tonemap=50.93ms 增量=0.89ms 上限=15.01ms
```

帧时间（各档最小 frameMs，软件渲染）：off 50.04 / cloud 49.76 / tint 49.48 / haze 50.40 / tonemap 50.93 / dof 50.60。判据取最贵的一档，增量 0.89ms，上限 max(30%×off, 8ms)=15.01ms。

## 两个性能坑（都是软件渲染放大出来的，真机 GPU 上不会是这个量级）

1. **云影噪声逐像素算太贵**：3 阶值噪声每像素 12 次哈希，实测帧时间 53ms → 106ms。改成 CPU 侧烘一张 512×512 可平铺纹理（格坐标按格数取模，整张地图 = 一个平铺周期），着色器只采一次。
2. **双线性采样在 llvmpipe 上是每像素 4 次取**：换成上一步的纹理后仍然 +53ms，因为 llvmpipe 没有纹理缓存、双线性要 4 次依赖取。改 NEAREST（只取 1 次）后回到噪声级。512 texel 摊到 1024 格、屏上一格约 1.8 像素，云块本来就带像素画的粗颗粒感。
3. **距离雾的抖动哈希用了 `sin()`**：llvmpipe 的超越函数走 libm 慢路径，全屏 41 万像素实测 +44ms。换成 Hoskins 纯乘加哈希（无超越函数）。

换哈希前用同一套 uv / 半径公式离线算过分布：均值 0.500、min 0、max 1，环内覆盖率 0.3050（sin 版 0.3028），所以「雾 外圈改像素占比」判据的读数几乎没动。

## 旧门禁 master 对照（既有失败，非本 PR 回归）

post-fx 在 master 上跑（[run 50352257799](https://github.com/YuMo-233/worldbox/actions/runs/50352257799)）：

```
post-fx 判据1 暗角：四角8x8均值=114.85 中心40x40均值=90.07 比值=1.2751（要 ≤0.85）
post-fx 判据2 中心区提升：平静=90.07 交战=106.11 提升=+17.81%（要 ≤ +5%）
post-fx 失败项：暗角比值 1.2751 > 0.85
post-fx 失败项：中心区提升 +17.81% > +5%
post-fx verdict=FAIL
```

pixel-bands 在 master 上跑（[run 50352266392](https://github.com/YuMo-233/worldbox/actions/runs/50352266392)）：

```
[FAIL] near 回字不是方框：环带/中缝水色差 -4.9 < 20.0；中缝有点是水（1/8 个点在水色线以上）；四角不够水（角上没挖穿，直角不成立）；直边水带没贯通到 |x|≥22（圆弧环只跨 ±15.5，这是圆环的典型特征）
[FAIL] mid 回字不是方框：中缝有点是水（8/8 个点在水色线以上）
[FAIL] far 回字不是方框：中缝有点是水（8/8 个点在水色线以上）
```

这两条门禁在我改之前就红了，本 PR 没动它们，也没修。

## 备注

- **场景 vhh 必须 > 259.2 才进 MID 档**：`PixelBand.raw` 是 vhh≤240 NEAR、≤400 MID，带 8% 滞回（NEAR→MID 要 vhh>259.2）。NEAR 段画布是屏幕坐标、没有地图 uv，云影 uniform 只能给 0，所以 `atmos.sh` 用 `VHH=270`。
- 云影和时间这两个 uniform 现在**每帧都设**（原来放在 `if (locked != null)` 块里，近段会沿用上一帧的旧值）；近段直接给 0。
- 云图纹理只在 `ViewFx.atmosCloudShadow()` 为真时懒生成并绑定，关闭路径不生成、不采样；`reset()` 里销毁。
- 不动 Iris / `LevelRendererMixin`（另一工人在 zander worktree 上做）。

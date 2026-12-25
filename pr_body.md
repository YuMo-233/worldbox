## 改了什么

没有原版模型的三个物种不再硬借原版模型层，改成永远朝向玩家的平面 sprite（emoji billboard），像火球 / 雪球那样：蝗虫 🦗、鼠 🐀、野猪 🐗。

- `CreatureProfiles` 加 `billboard` 字段。羊 / 狼 / 强盗 = `false`，3D 原版模型 + 原版贴图配对**一点没动**（PR #343 现状）；蝗虫 / 鼠 / 野猪 = `true`，`modelLayer` 置 `null`，贴图改本模组 `worldbox:textures/entity/creature/*.png`。
- 新增 `CreatureBillboardRenderer`：`entityRenderDispatcher.cameraOrientation()` 让 sprite 永远正对相机，`RenderType.entityCutoutNoCull` + 全亮画一张 quad，UV 与四角一一对应（emoji 正立、不镜像）。
- 删掉只为「借层」存在的 `CreatureChickenModel` / `CreatureRabbitModel`（全文已无引用）。
- emoji 素材取 Noto Emoji 的 PNG（Apache-2.0），缩到 64×64 保 alpha，署名见 `NOTICE-noto-emoji.md`。

## 紫黑棋盘（缺贴图）怎么防的

郁酱实测反馈过紫色马赛克，那是 MC 缺贴图的经典表现。这一轮从三处堵：

1. 贴图落在 `src/main/resources/assets/worldbox/textures/entity/creature/`，路径与 `ResourceLocation` 逐字对应；纪律测试用测试类加载器按 `/assets/worldbox/...` 真取一次，取不到判红（= 没随 jar 打包 / 路径指错）。
2. 静态判据：三张 PNG 必须存在、正方形、边长 ≥32、非透明像素 ≥3%，且不透明像素里不许有紫黑棋盘像素。
3. 视觉判据新增 `billboard_check.py`，一对照（在 / 不在）+ 一张源图判三件事：掩膜区紫黑像素占比 ≤2%、掩膜区均值 RGB 与源图不透明像素均值的欧氏距离 ≤45、掩膜 bbox 宽高比与字形 bbox 宽高比相对差 ≤30%。真渲染成紫黑棋盘时三条会同时红（本地已用合成图验证：正常图 GREEN、紫黑棋盘图 RED）。

## 判据没有放松

已有阈值一个没动（`mask_ratio_min` / `diff_frac_min` / `stability_frac_max` / `presence_min` / `colorfulness_min` / `diff_stability_frac_max`），只在 `creatures-all-gate.sh` 末尾**追加** billboard 专项。纪律测试是把「6 对原版层-贴图配对」改成「3 对原版配对 + 3 条 billboard 硬约束（无模型层、worldbox 贴图、PNG 真在 jar 里）」，属于收紧，没有删测试。

## 验收

- build / game-test：workflow 里跑
- 云端 visual：`scene=worldbox/creatures-all`，跑完逐张核对近景图（蝗虫 / 鼠 / 野猪 能看出 emoji、不是紫黑；羊 / 狼 / 强盗 仍是 3D 正常）

不自己合并，等郁酱亲眼看完图。
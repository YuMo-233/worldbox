## 概要

ArchiGenX 接管房屋生成后，补一组云端拍图的房屋视觉证据。复用既有 `worldbox/city-plan` 场景，不新增场景：

- `tier1` 城（人口 40，模板 timber）与 `tier4` 城（人口 900，模板 azalea）各拍俯瞰、街道、首栋房近景；tier4 另拍一张斜俯视远景。
- `tools/city_plan_scene.py`：等待铺设上限 45s → 240s（ArchiGenX 盖 tier4 房屋约 110s，45s 会早退导致 `growth_final={}`）；按 `build info` 首栋房「门朝」摆三个近景候选机位（低位斜视 / 高位斜视 / 正上方俯拍）；tier4 加远景机位（沿用 build-grow 已验收机位）。
- 新增门禁 `ci/visual/scenario/worldbox/archigenx-houses-gate.py` / `.sh`：
  1. 两城铺满判据不放宽：road/wall/house 显示率均 ≥ 0.99，已铺 == 规划总数；
  2. build info：房数、规划方块数、首栋房可解析；
  3. 每张图 字节/非黑比例/平均亮度/色彩桶 达 city-plan 原阈值；每城三个近景候选中至少一张达标（阈值不放宽，其余候选只记录读数）；
  4. `client.log` 中 `[archigenx]` 生成行 ≥ 10、失败行 0、模板覆盖 timber 与 azalea、不同种子 ≥ 8。

## 云端运行

- 最新成功运行：[Visual (云端拍图) run 50970104067](https://github.com/YuMo-233/worldbox/actions/runs/50970104067)（run number 1106，artifact `visual-worldbox-1106`），门禁 0 条失败。
- 同分支先前两轮：run 50958794109（WAIT_GROW 太短，已修）、run 50960981374（成功，artifact `visual-worldbox-1091`，但街道图拍到门楼没拍到房屋，于是补了近景机位）。

## 读数（run 50970104067 / artifact visual-worldbox-1106）

| 图 | non_black | mean_lum | bytes | 色彩桶 |
| --- | --- | --- | --- | --- |
| city-plan-tier1-overview.png | 0.9661 | 79.66 | 145423 | 226 |
| city-plan-tier1-street.png | 0.8432 | 50.02 | 428760 | 56 |
| city-plan-tier1-house.png | 0.8162 | 61.56 | 568194 | 256 |
| city-plan-tier1-house-high.png | 0.8237 | 52.10 | 1074158 | 242 |
| city-plan-tier1-house-top.png | 0.8463 | 57.31 | 1105915 | 197 |
| city-plan-tier4-overview.png | 0.9819 | 118.00 | 216909 | 311 |
| city-plan-tier4-street.png | 0.9107 | 84.84 | 497858 | 303 |
| city-plan-tier4-house.png | 0.6090 | 27.10 | 140635 | 115 |
| city-plan-tier4-house-high.png | 0.8888 | 71.83 | 913076 | 288 |
| city-plan-tier4-house-top.png | 0.8693 | 70.90 | 1013638 | 253 |
| city-plan-tier4-distant.png | 0.8057 | 79.85 | 721968 | 290 |

`[archigenx]` 生成行 43 条，模板分布 `{timber: 4, default: 7, azalea: 32}`，不同种子 43，失败行 0。
两城 `growth_final` 均 `placed == total`、road/wall/house ≥ 0.99。

## 说明 / 限制

- 近景构图：tier1 低位机位门口村民占满、tier4 低位机位落入树冠（亮度 27.1，为候选记录项）；可读的房屋图是高位斜视与正上方俯拍两张。
- 画面底部有客户端聊天回显（`界面 panel: 关` / `已将 Dev 传送至 ...`），顶部有城市名牌 HUD，属客户端 HUD，不是渲染异常。
- 未做「替换前后」对照：本轮只交替换后的视觉证据。
- 图只落盘不进仓库（artifact 内），本地解包路径见协调器回报。
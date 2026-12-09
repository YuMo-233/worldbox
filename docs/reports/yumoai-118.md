# 升 yumoai 1.1.8（照片按原图比例）交付报告

## 顶部

> 范围：worldbox 依赖 1.1.7 → 1.1.8（yumoai main `6f656e3368b20913ab0da8e7b7e07fe2387dcd48`，PR #27 合入点，该提交 `gradle.properties mod_version=1.1.8`）。
> 1.1.8 让聊天里的照片按 PNG 固有宽高写显式盒尺寸，不再被压成 36 GUI px 的扁条。
> 业务代码一行不动；把「照片比例对不对」从人眼观感变成云端可跑的像素判据（G271），门禁落 G406 ~ G407。
> 分支：`YuMo-233/yumoai-1-1-8`；HEAD `198ebbc`。

## 改动清单

| 文件 | 改动 |
|---|---|
| `build.gradle:198` | `com.yumo233:yumoai:1.1.7` → `1.1.8` |
| `.github/workflows/build.yml:34` | `YUMOAI_REF: 08e13c56…` → `6f656e3368b20913ab0da8e7b7e07fe2387dcd48`，env 块注释同步 |
| `.github/workflows/build.yml:88,135` | 「确认 yumoai 制品就位」的 `ls -l ~/.m2/…/yumoai/1.1.7/` → `1.1.8/`。**不改必红**：目录不存在时 `ls` 退出码 2，build / game-test 两个 job 直接失败 |
| `.github/workflows/visual-spike.yml:44,47,136` | spike 存档照抄 `build.yml` 的注释、ref 与制品路径，跟着换 1.1.8 |
| `ci/visual/bubble_fill.py` | 新增 `photo_region` / `photo_aspect`：量气泡框里照片本体的宽高比（逐行最长连续非底色段） |
| `ci/visual/scenario/worldbox/photo-pin-gate.sh` | 新增 G271（照片比例 + img 盒高）；G270 的「img 宽/气泡框宽 ≥0.95」改只记不判 |
| `GATES.md`（主检出） | 追加 G406（版本钉全链）、G407（云端 photo-pin 比例全绿） |
| `docs/reports/yumoai-118.md` | 本报告 |

`ci/visual` 其余部分、`visual.yml`、`prep-yumoai.sh` 未改：版本由脚本从 `build.gradle` 抠、ref 由脚本从 `build.yml` 读，两边对不上脚本会自己失败。

## 1.1.8 为什么比例能对

- `PngSize.read` 只读 PNG 头 24 字节拿固有宽高，不解码全图。
- `PhotoSizing.box()` 是纯函数夹紧：`scale = min(1, maxW/原宽, maxH/原高)`；宽上限 = 日志内容宽 × 68%（`ChatLogHtml.BUBBLE_WIDTH_RATIO`），高上限 = 日志可视高 × 60%（`LOG_HEIGHT_RATIO`）。比例不变，小图不放大。
- `ChatLogHtml` 输出 `<img class="ya-photo" style="width:Wpx;height:Hpx">`；`chat.css` 删掉 `height:auto` 与 36/48 的 min 尺寸，只留 16/16 占位和 `object-fit:contain` 兜底。
- 照片落盘 `YumoAiScreenshot.MAX_EDGE = 1024`：1280×800 窗口的照片长边缩到 1024 → 1024×640（比例 1.6）。**所以判据不能写死任务书里的 854×480/1.78**，要从实际照片 PNG 头动态读比例。

## 判据（G271）与两次误红

1. 第一次 run 48233152856：1.1.8 的高上限先命中，img 盒 144×90 比气泡框 173×116 窄 → 旧 G270 的「img 宽/气泡框宽 ≥0.95」红。结论：这条判据在 1.1.8 不再是正确布局的特征（气泡宽被说明条撑开，图片高被日志区夹住），改**只记不判**；1.1.6 那种「宽气泡 + 中间小图」仍由 `flat_ratio ≤ 0.55` 兜底（1.1.6 实测 0.82）。
2. 同一 run 里 `bubble_fill` 的种子绿色连通域成了「相框」——1.1.8 绿底围着照片一整圈，`photo_band=0`，量不到比例。新增 `photo_region`：在气泡框内逐行找最长连续非底色段，段长 = 照片宽、连续行数 = 照片高。
3. 第二次 run 48234397381 仍红：`photo_region` 用 min/max 取左右边界，被气泡圆角/边框的 1~2 px 非绿撑到全宽 346 → 宽高比 1.922。改成逐行「最长连续段」后，同一张实图量出 288×180 = 1.600。

教训：像素量照片不能用 min/max 包整行，边框、阴影、圆角都会把盒撑大；要用最长连续段。

## 读数

run [48235560521](https://github.com/YuMo-233/worldbox/actions/runs/48235560521) / artifact `visual-worldbox-146` / head `198ebbc` / seed 20261206，1280×800 窗口、GUI 640×400、scale 2。

| 项 | 1.1.7 基线（run 48222461795） | 1.1.8（本单） |
|---|---|---|
| 源照片 PNG | 1280×800（1.600） | 1024×640（1.600） |
| DOM img 盒（GUI px） | 173×36（扁条） | **144×90** |
| 像素照片本体 | 346×67 ≈ 5.2:1 | **288×180 = 1.600** |
| 照片框（GUI px） | 173×62 | 173×116 |
| 面板（GUI px） | 356×246 | 356×246 |
| flat_ratio | 0.3615 | 0.3434 |
| 门禁 | G270（填满气泡） | G271（比例 + 盒高） |

判据原文：

```
源照片 PNG：1024x640（固有比例 1.600）
[PASS] 照片宽高比 1.6 ≈ 源图 1.600（差 0.000 ≤ 0.15，照片不再被压扁）
[PASS] img 盒高 90 GUI px ≥ 60（1.1.7 旧盒高 36，扁条已修）
== 汇总：PASS 38 / FAIL 0 ==
```

DOM 样式实证（AUI 把 1.1.8 写死的 px 真落进了布局）：

```
03 缩略图样式：width: 144px;height: 90px;min-width: 16px;min-height: 16px;max-width: 100%;…
```

## 结论

**游戏里比例对了**：源图 1024×640（1.600），游戏里 img 盒 144×90（1.600），像素照片本体 288×180（1.600），差 0.000；盒高从 1.1.7 的 36 GUI px 涨到 90 GUI px，不再是扁条。

遗留：云端只证布局/比例，软件渲染不代表最终画质；观感仍要本机人眼看 `03-photo-reply.png`。

## 指针

- 云端 run：<https://github.com/YuMo-233/worldbox/actions/runs/48235560521>，artifact `visual-worldbox-146`。
- 图：artifact 内 `worldbox/photo-pin/shots/01-chat-buttons.png` … `05-burst.png`（03 为 249495 字节、1280×800、nonblack 1.0000）；本机抄本 `docs/debug_shots/yumoai-118/`（gitignored，不入库）。
- 门禁：`GATES.md` G406 ~ G407（G401 ~ G405 被并行像素任务先占，故顺延）。
- 判据：`ci/visual/scenario/worldbox/photo-pin-gate.sh` 的 G271；`ci/visual/bubble_fill.py` 的 `photo_region`。
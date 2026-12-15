# item247 远景装饰层 C 段判据：量尺修复与结论

## 一句话

item252 的修生效了：C 段不再静默 SKIP，三次读数都真量出来了。
但量出来之后暴露的是**判据本身不成立**——全屏 `mean_abs_diff < 0.01` 对活着的客户端要求做不到。

## 三轮读数（同一工单分支）

| run | 结论 | C1 | C2 | C3 absent→kept |
|---|---|---|---|---|
| 49188616228（量尺坏） | PASS 29 / FAIL 15 / SKIP 3 | 测不出 | 测不出 | 测不出→测不出 |
| 49197392973 | PASS 30 / FAIL 14 / SKIP 3 | 2.461027 | 1.453919 | 3.615544 → 0.524922 **PASS** |
| 49200055025 | PASS 30 / FAIL 15 / SKIP 2 | 0.020596 | 1.555321 | 4.828768 → 0.247723 **PASS** |

门禁判据阈值：C1/C2 要求 `< 0.01`，C3 要求 absent `> 0.01`。

## 为什么原来一条都量不出来

`ci/visual/frame_diff.py` 顶层 `import numpy`；云端 reuseable workflow 只做 `actions/setup-python`，没有任何 `pip install`，
所以 `python3 frame_diff.py` 直接 ImportError；`diff_mean()` 又把 stderr 丢进 `2>/dev/null`，
调用方只看到空字符串，于是全判成「测不出」。**不是产品问题，是量尺坏了。**

## 改了什么

1. `ci/visual/png_stats.py` 加 `--diff`：复用文件里已有的纯标准库 PNG 解码器，算
   `mean_abs_diff / frac_gt_12 / frac_gt_30 / mean_a / mean_b`，口径与 `frame_diff.py` 对齐；
   读不了图或尺寸不同 → 原因打到 stderr 并退 2。
2. `god-panel.sh` 的 `diff_mean()` 改走 `png_stats.py --diff`，失败时打印 `ERR:<首行原因>` 而不是空串。
3. 门禁 `G529` 原去找 `C2 两帧像素差 mean_abs_diff=`，而场景侧只有
   `C2 时间证据：refreshes A→B；两帧像素差 mean_abs_diff=X` → 永远空 → 永远 SKIP。
   改为从时间证据那行提数字，测不出才 SKIP。

## 关键结论：判据要重新定标

C1 三次读数 0.748 / 2.461 / 0.021，**跨两个量级**；C2 稳定在 1.41~1.56。
残差不是远景装饰层在重算（`far status` 的 `refreshes` 全程未变、`pending=0 busy=false`），
而是云、水面、天光这类每帧都在动的元素。软件渲染下全屏逐像素差永远不为 0。

两条路，二选一：

- **A（推荐）** 用 `png_stats.py` 已有的 `--band`，只比远景装饰层覆盖带，别比全屏。量尺对准被测对象，阈值才有意义。
- **B** 拍 C 段图前冻结画面动画（关云、关天气、固定世界时间），全屏差为 0 才成立。

阈值直接放宽到「实测 + 余量」不推荐：C1 的抖动量级自己就不稳定（0.02~2.5），放宽到几等于放弃这条门禁。

## 红线

`grep -cE 'Server Watchdog|ServerChunkCache|getChunk'` 三轮全为 0。
C 段是判据/量尺问题，**不是产品退化**。

## 环境提示

本机 `python3` 是应用商店占位（`exit=9009`），本地校验必须显式用
`C:\Users\Administrator\AppData\Local\Programs\Python\Python312\python.exe`。

## 补记：C3 覆盖色判据改「火痕定向差分」（第 4 轮，PR #144）

C3 三轮里前两轮都 PASS，第三轮（run 49475599033）FAIL：整图 `kept-diff=4.84`，`absent-diff=6.65`，
比值 0.73。整图那条判据（`kept <= absent*0.25`）在软件渲染下做不到，先查清了它的噪声来源再改判据。

### 噪声来源（取证结论）

- **不是机位**：两帧平移搜索 ±4px 最优仍在 (0,0)；网格 LOD 三次都是 `V=4、四边形 122454`（几何完全一致）。
- **不是覆盖色丢失**：按「烧前 vs 烧后」的差选出被火改过的 12164 个像素，在这批像素上
  `烧后 vs 重进 = 23.1`，而 `烧前 vs 重进 = 84.9` —— 重进首帧跟**烧后**那张几乎一样，覆盖色确实抄回来了。
- **噪声是像素风着色器**：Moss 调色板 + bayer 抖动 + 量化会把小色差吸到不同档上；
  重进一次远景网格重建后整图多出 4~5% 的杂乱差（事件日志面板、名牌、树梢都在变），
  把火那点信号（整图 2%）盖掉。差异图里可见成块的杂点，不是整体偏移。

### 改了什么

1. 新增 `ci/visual/scenario/worldbox/fire_mask_diff.py`（纯标准库，复用 `png_stats.py` 的解码器）：
   先按「烧前 vs 烧后」阈值 20 选出火改过的像素，再在这批像素上出三条数
   （`mask_px / on_mask_before_burned / on_mask_burned_reenter / on_mask_before_reenter`）。
2. 场景 C3 加这四条读数，PASS 判据改四条同时成立：
   火痕像素 ≥500（证明火真落了下子）、火信号 ≥30（证明选出来的是被火改的）、
   `on_mask_burned_reenter <= on_mask_before_reenter * 0.5`（覆盖色抄回来）。
   整图那两条降级为参考读数，不再当判据（三张图如果一样，火痕像素会≈0，①直接判不过，掩不住）。
3. 门禁追加 `G531`（G530 保持原语义，消息里带上火痕定向的四条读数）。

判据阈值取自第三轮实测（0.27 倍留 1.8 倍余量），不是拍脑袋放宽。

### 第 5 轮：真因是「冻结抢在覆盖色缓存补完之前」

run 49481149526 用新判据仍然 FAIL，而且这次是**覆盖色真丢了**：火痕像素上
`烧后 vs 重进=47.7`、`烧前 vs 重进=59.6`，三帧均值 `before(117,144,99) / burned(157,174,124) /
reenter(118,150,96)` —— 重进首帧回到了烧前的草地色，焦黑没了。

链路：火把地表那一格换成 `coal_block` → `DisasterService` 报 markRect →
`SandboxHeightmapSender.invalidateSurfaceOverrides` 把这片缓存**作废** →
下一次远景重发（最小间隔 1s）才真读一格方块、把 COAL 补回缓存。
重进走 `mapWithoutWorldReads`，**只抄缓存**。而场景在 `fire_idle` 之后立刻 `freeze_world`，
冻结停 tick → 补缓存的重发再也不会发生 → 缓存里还是 NONE → 重进后焦黑变回草地。

所以这是**测试时序**问题，不是产品缺陷（真人玩时火灭到按离开键之间必然过了好几秒）。
修法：烧后先 `sleep 5` 让作废后的几轮重发跑完，再 `far_idle`，并把 `far status` 的
`refreshes/pending/busy` 记进读数当证据，然后才冻结拍「烧后」那张。

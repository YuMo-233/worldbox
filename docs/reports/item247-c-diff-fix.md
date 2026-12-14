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

# 758 下沉交接取证

本场景只在独立合成局采样。复现基线为 `e6b40aaae9f5246beda3c5151509d21de4b925f2`。叠加后用最终提交派发，探针编译时嵌入该提交，运行时逐帧对照。仅协调器在授权后派发。

```bash
gh workflow run visual.yml --ref "$REVIEWED_BRANCH" -f scene=worldbox/descent758 -f seed=20261206 -f lang=zh_cn -f scaffold_ref=visual-v5 -f prep_script=ci/visual/scenario/worldbox/prep-descent758.sh -f gate_script=ci/visual/scenario/worldbox/descent758-gate.sh
```

语言是 `$1`，默认准备脚本提供中文选项。请求与实际语言不符就失败。未指定专用准备脚本时探针缺席，场景失败。仅使用单客户端，脚手架负责创局、进沙盘、固定正午晴天和控制权。入局前原生鼠标向下，入局后用公开右键拖动指令移到目标上方。全程不用传送调机位。

## 原样输入与判读

同种子新局各一次，先 `time` 后 `film`。每轮干地、固定水、草坡、同一草坡各下沉 10 格滚轮、上升 11 格滚轮，最后在草坡下沉 6 格后快速反向 6 格。每轮 96 次，正向为滚轮向上。`route.py` 固定次序，按相机实际响应推进。每局首份高度图独立选取三列，两轮坐标须一致。选错地表即失败，不另挑样本。新地点不保证区块冷载，`alreadyReady` 标记起点已经就绪。

采样时间为 JVM 单调纳秒。交换返回表示应用已交帧，不能证明显示器扫描完成。`run.json` 外部投递时间只用于排序，两种时钟不能直接相减。最长帧取首个输入起到收尾整图前的最大相邻交换间隔。保留该区间渲染线程的采样栈，无法据此断定耗时根因。计时轮没有读像素，仍含探针、写盘和采栈开销。只按输入序号与采图轮对齐，不能视为同一帧。

在 `ci-visual-out/worldbox/descent758/` 核对以下文件。

- `descent758/run.json` 记录请求、版本、种子、选点、投递与完成状态。`summary.json` 列出每段时刻、峰值、帧号、栈、首末图名和错误。`frames.jsonl.gz` 保留实际输入、相机、投影、区段就绪、地表、中心颜色与深度读数。
- `shots/film.<地点>.<动作>.{start,end}.png` 共 18 张。`descent758/<帧号>-{pre,far,final,back}.png` 为合成前、合成后、世界晚画结束和交帧前的 24×24 局部。前三层同名 `.f32` 为小端浮点深度，左下起行。保留峰值、对应输入、来源变化和异常附近帧。原始探针记录位于 `VB_RUN_DIR/descent758/`，不归档。
- 778 对照 `46e4c679` 的晚画水拒画和 `b041e377` 的同投影实面保留，查同列合成前后与晚画后的深度、颜色及方块真值。784 对照 `6a17e6cf` 的公共边空点和 `f560ae20` 的侧墙残点，查折返与网格档位。命中仅是复核线索，不能靠蓝色或单点把动态异常归为同一根因。仅覆盖取样列，过渡合成可能再混入旧帧。

## 轻量复验

离线仅运行 `python -B ci/visual/scenario/worldbox/descent758/test_offline.py -v`。内存反例不生成实测回执。云端通过后，本机按项目手册取槽，在全新隔离的开发运行目录按专用准备脚本的 `-I` 命令构建探针并仅放入该目录的 `mods/`，与同提交客户端和 visual-v5 一起启动。仅 Windows 前台合成局或独占 X11 显示器。先指明该端口 `VB_PORT`、运行目录 `VB_RUN_DIR`、新输出目录 `VB_OUT_DIR` 和 `VB_SHOT_DIR`（输出目录下的 `shots`），种子 `VB_WORLD_SEED=20261206`。Windows Python 使用原生绝对路径。

```bash
python -B ci/visual/scenario/worldbox/descent758/drive.py zh_cn --local-time
python -B ci/visual/scenario/worldbox/descent758/check.py
```

本机单轮只复核时序，不能代替配对验收。结束关闭该端并释放槽位。

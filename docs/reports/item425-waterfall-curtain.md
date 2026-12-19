# Item 425 世界域边缘水幕瀑布（Waterfall Curtain）

## 概述
世界域（棋盘外的海环外边界）四条边向下垂落一层连续的薄层曲面水幕，从海面
（seaLevel-0.5）向下坠落，像桌布被掀开垂下。与盘外海环连续过渡、无接缝。支持向下
滚动的丝状水纹、alpha 随落差递减（顶浓底淡）、菲涅尔反射与太阳高光。**默认关闭**；
关闭时与现状逐像素一致（渲染器首行早退，零 GL 调用、零 GPU 状态改动）。

## 几何（far/WaterfallCurtain.java）
- 四条边：北 z=lo、南 z=hi、西 x=lo、东 x=hi（lo/hi = SandboxParams.worldMin/MaxBlock）。
- 每条边竖向分段（15 行），横向按 16 格一列；竖直段外扩 SHOULDER_RADIUS=12 形成
  肩口弧面，从海面圆滑过渡到垂下；alpha 从 232 线性降到 16（0.91→0.06）。
- 顶点色 = (alpha<<24) | (VoxelFarColors.water() 的 RGB)，带格心 t（0=幕顶→1=幕底）
  与列伪随机，喂给着色器做水纹相位与法线。
- 输出 FarGeometry（positions/colors/quadVerts/cellCenters/cellHashes），
  由 VanillaMeshUploader 上传为 GPU mesh。

## 渲染（client/render/WaterfallRenderer.java + shaders/core/waterfall.{json,vsh,fsh}）
- 关闭时首行 return，不碰任何 GL（保证逐像素一致）。
- 开启时：alpha 混合、LEQUAL 深度、关闭深度写入与背面剔除；uniforms 传入
  BoardSize/SeaLevel/ShoulderRadius/DropDepth/Time/CameraPos。
- 着色器：按落差算下垂法线（肩口圆化 + 垂面竖直），水纹 = 沿列滚动的正弦丝状条纹
  （phase = t*10 - Time*0.8，随时间下滚），菲涅尔 + 太阳高光与远体水面一致。
- 挂载点：SandboxPixelRenderer 在合成到主帧缓冲之后、UI 之前画（水幕半透明，
  不进艺术缓冲以免 alpha 被合成丢弃）。随 FarTerrainClient.upload/release 一起
  上传/释放。

## 开关
- Config: `sandbox.waterfall`（默认 false）。
- ViewFx: `waterfall()` 门控 + 运行期 override；ViewCommands: `/worldbox view fx
  waterfall on|off`。状态栏 `waterfall=%d`。

## 单元测试（far/WaterfallCurtainTest.java）
9 个用例：顶点/四边形计数、四边外扩、幕顶贴海/幕底坠深、alpha 逐列严格递减、
竖直段外扩=ShoulderRadius、格心 t 单调、列伪随机一致、buildIndices 长度。纯几何，
不依赖 GL。

## 视觉门禁（ci/visual/scenario/worldbox/waterfall.sh + waterfall_gate.py）
- 场景：俯瞰 + 3D 近景两套机位（相机贴近世界域北边内侧），各拍 off/on/flow-a/
  flow-b/off-end，flow 两张间隔 2s 看竖纹下滚。
- 判据：图齐/非黑/尺寸一致；fx-readings 有 `waterfall=1` 与收尾 `waterfall=0`；
  关开关 off 与 off-end 逐像素一致（maxAbsDiff==0）；on/off 差分定位水幕区存在；
  竖纹下滚差异；近景 alpha 随落差按屏行分带单调递减；近景高光提亮；源码守卫
  （默认 false、门控、早退、挂载点、几何常数、shader uniform 声明）；--selftest
  三条合成反例（报开却全关/竖纹静止/alpha 不递减）必须判红。
- 旧对照（无瀑布）判红：反例 A 把 on 帧换成 off 帧，水幕区判据必红。

## 文件清单
- 新增：far/WaterfallCurtain.java、far/WaterfallCurtainTest.java、
  client/render/WaterfallRenderer.java、client/WaterfallShaders.java、
  resources/assets/worldbox/shaders/core/waterfall.{json,vsh,fsh}、
  ci/visual/scenario/worldbox/waterfall.sh、waterfall-gate.sh、waterfall_gate.py
- 改动：Config.java、client/ViewFx.java、client/ViewCommands.java、
  client/FarTerrainClient.java、client/pixel/SandboxPixelRenderer.java

## 验证
- 单元测试与编译在云端 CI（build.yml：build + game-test 512/1024）执行。
- 视觉门禁在云端 visual.yml（worldbox/waterfall）执行；首轮截图用于标定机位与
  alpha 常数。
- 本地不跑 JVM（遵守 no-local-jvm），仅做 Python 门禁脚本的语法与自检测试。

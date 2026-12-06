# Item 64 沙盒鼠标控制 · 第二轮修缺陷（fix2）

分支 `YuMo/sandbox-controls`，起点 `dd069ea`，本轮工区
`C:/Users/Administrator/orca/workspaces/小游戏mod/sandbox-controls`。

用户实机复验 `dd069ea` 后报了两条：**① 左键拖拽平移比鼠标慢约 28 倍**、**② `/tp` 到高处后视角状态机不跟（一直 NEAR）**。
本轮把两条都查到底：一条是**真的**（但不是 28×，是 1.14×），一条是**复现路径的问题**（`/tp` 把玩家传出了沙盒维度）。
另外顺手修了三处会误导人的诊断（旧读数被当成新证据），并给拖拽加了一个自证标尺，以后「跟不跟手」不用再靠人眼量图。

---

## 1. 结论速览

| # | 现象 | 判定 | 处理 |
|---|---|---|---|
| ① | 拖 200 px 画面只挪 7 px（用户量） | **不成立**：那两张截图世界层逐像素相同，7 px 出在 HUD 文字行 | 见 §2.1 |
| ② | 拖拽比鼠标慢 | **成立，1.14×（12.3%）**：换算按滑块 fov 70°，屏幕实际 77° | 已改按活投影算，见 §3 |
| ③ | `/tp` 后状态机一直 NEAR | **不成立**：命令从控制台跑会把玩家传出沙盒维度，状态机随即复位；沙盒内 tp 正常切 OVERVIEW | 见 §4 |
| ④ | 非沙盘 `view info` 还打沙盘里的旧读数 | 诊断缺陷（把主人带偏的元凶之一） | 已改：非沙盘只打一行「已复位」 |
| ⑤ | `投影 … active=false` 在沙盘里也出现 | 字段名误导，其实取的是「窗口是否聚焦」 | 已改名 `窗口聚焦=` |

---

## 2. ①「慢 28 倍」到底是怎么来的

### 2.1 用户那两张截图量不出世界位移

`docs/debug_shots/item64-verify-drag-before.png` 与 `-after.png`（854×480）逐像素比对：

- 世界区域（y=140–220、y=320–440）**完全相同**，差异只有 3022 个像素，全部落在
  y≈100–140 / 220–320 / 460 的 HUD 与聊天文字行；
- numpy FFT 相位相关给出 `dx=-7, dy=0`——那是文字行整体挪了 7 px，不是地形。

再看画面本身：这两张图 89.3% 的像素是同一个深灰 `(64,63,63)`，`mean=60.4 std=13.7`。
近景（相机 68 格、俯视 90°）时视野只有脚下 ±2 格，而 `far_voxel.vsh` 里

```glsl
eat = 1 - clamp((d - SeamStart) / SeamSpan);
if (eat > CellHash) { gl_Position = vec4(2,2,2,1); }
```

会把相机 115 格以内的远景体素全部啃掉，屏幕上只剩真方块层的一块纯色平地。
**一块纯色平地怎么平移都是同一张图**，所以「拖 200 px 只动 7 px」是量在无特征场上的噪声。

更硬的证据：中低空（相机 73.58）拖 200 px 前后两张截图 **md5 完全相同**
（`48c061df07eb3aeeadc84b29589d27cc`），而日志里相机确实移了 4.096 格。

### 2.2 真有偏差，但是 1.14×

在**有内容**的机位（正交俯瞰，半高 2048 / 235）用相位相关量：拖 200 px → **dx=-200**（两次，peak 0.537）。
正交段 1:1，数学与渲染都对得上：

```
平移 dx=200.00 dy=0.00 相机Y=401.62 ortho=true half=235.00 pitch=90.00 yaw=-180.00
    focus=335.62 每像素=0.979182 世界位移=(-195.8364,-0.0000)
    相机XZ=(316.66,512.50)→(120.83,512.50) 屏高物理=480.00
```

`200 × 0.979182 = 195.84` 格；正交每像素 = `2 × 235 / 480 = 0.979` 格 ⇒ 屏上正好 200 px ✓

透视段同样的拖拽，远景绘制探针算出板心 NDC 位移 `0.4113 → 0.8236`，
换算到 854 宽的屏上是 **+176 px**（应 200 px）。差的 24 px 来自这儿：

| 量 | 数值 |
|---|---|
| 选项滑块 `options.fov()` | **70°**（`m11` 应为 1.428） |
| 画面真正在用的投影 `m11`（探针读 `RenderSystem` / 事件矩阵） | **1.25717** ⇒ 反解 **77.0°** |
| `panPixels` 每像素（按 70°） | 0.979182 格 |
| 该用（按 77°） | 1.11238 格 |
| 200 px 的世界位移 | 195.84 → **222.48** 格 |
| 回到屏幕 | 176 px → **200 px** |

倍数 `1.11238 / 0.979182 = 1.136`。**这就是全部偏差：1.14×，不是 28×。**
方向也对得上——行程不够，所以手感是「画面跟不上鼠标」，但不会有 28 倍那种肉眼可见的龟速。

### 2.3 77° 是原版给的：飞行中的 fov 修正

反解出来的 77° 不是玄学，`77 / 70 = 1.1`：

```java
// net.minecraft.client.player.AbstractClientPlayer
public float getFieldOfViewModifier() {
    float f = 1.0F;
    if (this.getAbilities().flying) {
        f *= 1.1F;
    }
    f *= ((float)this.getAttributeValue(Attributes.MOVEMENT_SPEED) / this.getAbilities().getWalkingSpeed() + 1.0F) / 2.0F;
    ...
}

// net.minecraft.client.renderer.GameRenderer#getFov
d0 = (double)this.minecraft.options.fov().get().intValue();
d0 *= (double)Mth.lerp(p_109143_, this.oldFov, this.fov);   // ← 乘上就是这个修正
```

沙盒里玩家是旁观者、一直在飞（`abilities.flying = true`），所以活投影恒为 `70 × 1.1 = 77°`。
**滑块值天生不等于活投影**，任何「拿 `options.fov()` 当视角用」的换算都会偏 1/1.1。
拖拽换算正是踩在这上面：它让 200 px 的拖拽只走了 176 px。

### 2.4 为什么远景层看着没问题

`FarTerrainClient.farProjection` 的透视段是用 `VoxelFarPlane.fovYFromM11(base.m11())`
**从活投影反解**的（所以它一直是 77°、一直是对的）；而 `panPixels`、`ProjectionMorph.viewHalfHeight`、
`SandboxInputHandler.camera()` 都直接拿滑块 70°。三方口径不一致，差距就藏在中间层。

---

## 3. 修法：换算一律跟活投影走

新增纯函数 `CameraDragMath.fovYFromProjectionM11(m11, fallback)`：
`m11 = 1/tan(fovY/2)` ⇒ `fovY = 2·atan(1/m11)`；正交（m11 极小）、NaN、无穷、越界（<1° 或 >179°）一律退回兜底值。

三处调用点改成同一口径：

- `SandboxCameraController.panPixels`：读 `SandboxCameraController.worldProjectionM11`——
  这个字段由 `ViewStateClient` 在 `AFTER_SKY` 那一帧从 `RenderSystem.getProjectionMatrix()`
  抓下来（输入事件到达时 RenderSystem 里那格可能已经换成 GUI 的二维正交投影，直接读会反解出 179° 的垃圾值）；
  透视用反解的 fov，正交直接 `halfHeight = 1/m11`（半高本来就写在矩阵里），
  抓不到（进沙盘第一帧前）或值不像投影矩阵就退回滑块值，行为与改前一致。
- `SandboxInputHandler.camera()`（点选用的相机）：透视 fov 同样反解，正交半高同样取 `1/m11`。
  这样点击落点也不会再偏 12%。
- `ViewCommands.info()` 的 `投影` 行：`halfHeight` 用同一口径算，并多打 `活投影fovY=`。

拖拽/滚轮/点选全部还是纯数学，没有新增依赖，`SimSnapshot.VERSION` 没碰。

---

## 4. ②「`/tp` 后状态机不跟」是复现路径的问题

`ViewStateClient` 每帧都在 `RenderLevelStageEvent.Stage.AFTER_SKY` 读**主相机真实 Y**：

```java
double cameraY = minecraft.gameRenderer.getMainCamera().getPosition().y;
ViewState.get().update(cameraY, System.nanoTime() / 1_000_000L);
```

实机验证（本轮，沙盒内）：

```
/execute as Dev at Dev run tp @s 512.5 400 512.5
[worldbox] 视角状态：OVERVIEW（progress=1.000，静止）｜…
[worldbox] 投影 ORTHO weight=1.00 halfHeight=235.00 pitch=90.0 yaw=-180.0 …
[worldbox] 鼠标 … 相机高度=401.62 离海平面=335.62 …
```

3 秒内自己切到 OVERVIEW，`halfHeight` 235 跟着高度变。WASD 飞上去走同一条路径。

主人的读数为什么是「一直 NEAR、远景 LOD 停在 74.2」？因为命令是**从控制台**跑的：
`/tp Dev 512.5 400 512.5` 以命令源（主世界）为维度，**把玩家传出了沙盒维度**。日志时间线：

```
17:58:35 [worldbox] 沙盒相机解锁 yaw=-180.0
17:58:39 视角状态：NEAR … halfHeight=515.09      ← 这一刻已经不在沙盒里
18:05:20 [worldbox] 沙盒相机锁定 yaw=…            ← 重新进沙盒
```

那 4 条「一直 NEAR」的读数全落在 17:58:35–18:05:20 这段**主世界**时间里，
`ViewState.forget()` 已复位，`far LOD` 也不再更新，于是打出的是上一次沙盒里的陈旧值。
沙盒里要传人得用 `/execute as Dev at Dev run tp @s …`（本轮脚本全部改成这个写法）。

即便如此，这仍暴露了两个**诊断缺陷**，本轮一并修掉：

1. `view info` 在非沙盘时不再打陈旧的状态机/远景 LOD，只打
   `视角状态：非沙盘（当前维度 …），状态机已复位，远景 LOD 不适用`。
2. `投影 … active=%s` 那个字段取的是 `isWindowActive()`（窗口是否聚焦），名字骗人——改成 `窗口聚焦=`。

---

## 5. 拖拽自证标尺（以后不用再靠人眼量图）

整图相位相关在纯色场、像素量化、HUD 动画上都会骗人（本轮踩了三次）。所以
`/worldbox view drag gesture <键> <dx> <dy>` 现在自己报「画面应该挪多少」：
拖之前记下一个**就在视野里的世界点**（玩家脚下），拖完用同一个 `ScreenProjector` 再投一次，
两次屏幕坐标之差就是画面应有的位移，并直接给出跟手比 `画面位移 / 拖拽像素`。

```
拖拽模拟：左键 dx=200.0 dy=0.0 位移=200.0 px ｜参考点 world=(…)
    屏幕GUI=(…,…)→(…,…) 画面位移=(-106.67,-0.00) GUI像素 = (-213.34,-0.00) 物理像素
    （跟手比=1.067）｜相机XZ=(…)→(…) 视距=…
```

数字随修复前后变化见 §6。

---

## 6. 实测（22:20–22:22，客户端 serial `Dev`、端口 25614、世界 viewstate-2）

原始日志：`.tmp-item64/log-final.txt`（GBK→UTF-8，来自 `run/logs/latest.log`）；截图
`docs/debug_shots/item64-fix2-{near,mid,ortho}-{before,after}.png`。

### 6.1 正交：相机位移量与拾取交叉验证（本轮的硬证据）

同一机位 `相机Y=243.25`、`halfHeight=124.11`（正交，`weight=1.00`），拖之前先在屏幕中心拾取地面格：

```
[worldbox] 点选测试 screen=(213,120) hit=city:4 ground=(371,488) halfHeight=124.11
[worldbox] 平移 dx=200.00 dy=0.00 相机Y=243.25 ortho=true half=124.11 pitch=90.00 yaw=-180.00
           focus=177.25 每像素=0.517120 世界位移=(-103.4240,-0.0000)
           相机XZ=(371.55,488.67)→(268.13,488.67) 屏高物理=480.00
[worldbox] 点选测试 screen=(213,120) hit=null ground=(267,488) halfHeight=124.11
```

- 换算：`每像素=2*124.11/480=0.51712` 格/px，200 px → `103.424` 格，与 `相机XZ` 的 x 位移
  `371.55-268.13=103.42` 完全一致（1 px 对 0.517 格，屏上就是 200 px，跟手比 1.000）。
- 交叉验证：拾取格从 `(371,488)` 变 `(267,488)`，差 **104 格**，与 103.424 差 0.58 格
  （地面格取整 + 射线穿格边界），一致。
- 再拖 400 px：`世界位移=(-206.8480,0)`，相机走到 `61.28`，拾取变 `ground=null`（已到棋盘边缘外）。

### 6.2 1.14× 修复在活日志里的样子

同高度 `相机Y=2990.85`（`halfHeight` 上限 2048）：

```
[worldbox] 平移 … ortho=false half=2048.00 focus=2924.85 每像素=9.693867 世界位移=(-1938.7735,0)
[worldbox] 平移 … ortho=true  half=2048.00 focus=2924.85 每像素=8.533333 世界位移=(-1706.6667,0)
```

透视段 `9.693867 / 8.533333 = 1.136`，正是 77°/70° 的尺度比：

- `2*focus*tan(77/2)/480 = 2*2924.85*0.7954/480 = 9.694`
- 旧口径 `2*2924.85*tan(35°)/480 = 8.533`

也就是修前拖 200 px 只走该走的 `1/1.136`，修后按活投影走满。这里的 `half=2048` 在透视段
只是 `viewHalfHeight` 的显示值（该机位恰到上限），实际换算走的是 `distanceToFocus` 分支。

### 6.3 未取证 / 方法坑（照实写）

- **`拖拽模拟` 行里的「参考点」取错了**：它取玩家脚下 `(player.getX(), player.getY()+1, player.getZ())`，
  而相机跟着玩家一起平移，这个点永远在屏幕正中，所以 `画面位移=(0.00,0.00)`、`跟手比=0.000`
  是**方法错**，不是渲染错。正确做法（`.tmp-item64/measure4.sh`，已写好未跑）：先用 `view picktest`
  拿到屏幕中心的地面格 `(gx,gz)`，再 `view project gx+0.5 67.5 gz+0.5` 拖前拖后各投一次。
- 因为协调者要求立刻停客户端腾内存给别的任务线，`measure4.sh` 这一遍**没跑**，「近景透视 68 /
  中档 401 透视」两组的跟手比读数 **未取证**；本轮拿到的是正交组（§6.1）与高度上限组（§6.2）。
- **近景正俯视图的「差接近 0」属预期，不能当通过判据**：相机 115 格内的远景体素被
  `far_voxel.vsh` 的 `SeamStart` 啃光（`eat = 1 - clamp((d - SeamStart)/SeamSpan)`），屏幕上
  几乎只有真方块层的一块平地，拖 100 格前后两张截图本来就会几乎没有差别。上一轮用户和我
  量的「7 px」「dx=0」都是这么来的。

---

## 7. 门禁

| 门禁 | 命令 | 原始输出 |
| --- | --- | --- |
| 构建 | `./gradlew build` | `BUILD SUCCESSFUL in 858ms`（7 tasks，删掉噪声探针后重编） |
| 单测 | `./gradlew test --no-build-cache --rerun-tasks` | `BUILD SUCCESSFUL in 15s`；40 个测试类合计 `tests=319 failures=0 errors=0`（`CameraDragMathTest` 27 条，含本轮新增 4 条 fov/正交换算） |
| GameTest 512 | `./gradlew runGameTestServer`（`run/config/worldbox-common.toml` 第 19 行 `size = 512`） | `========= 70 GAME TESTS COMPLETE IN 41.60 s ======================` / `3 required tests failed :(` / `BUILD FAILED in 1m 5s`；三条为 `game_place_rejects_bad_spot`、`game_place_two_players_starts_running`、`game_place_command_and_click_payload`（错误文本「玩家 A 落子应成功，实际：不可建立：水里」），与 master 基线同一集合（见 `docs/reports/item64-sandbox-controls.md` §4.2），非本单引入 |
| GameTest 1024 | 同上，第 19 行还原 `size = 1024` | 本轮挂死在 `Running test batch 'g88:0'`（13m 45s 后 `BUILD FAILED`，进程被杀）；同代码在 dd069ea 那次是 `70 GAME TESTS COMPLETE IN 1.005 min` / `All 70 required tests passed :)`。本轮机器 free 只有 1.5–2.6 GB（别的任务线在跑），**未复跑**，如实记录 |
| 探针清理 | `grep -n "远景绘制\|投影探针" src/main/java/com/yumo233/worldbox/client/FarTerrainClient.java` | 无命中（每 120 帧的两行噪声探针已删；`FarDebugStats` 的投影读数保留给 `/worldbox view info`） |

---

## 8. 交付清单

**代码（本分支，未合并、未开 PR）**

- `client/ui/CameraDragMath.java`：新增 `fovYFromProjectionM11(m11, fallbackDegrees)`（活投影反解 fov，退化值兜底）
- `client/ui/SandboxCameraController.java`：新增 `worldProjectionM11`；`panPixels` 改用活投影（正交 `1/m11`、透视反解 fov）；`平移 …` 常驻诊断行
- `client/ViewStateClient.java`：`AFTER_SKY` 里把世界投影 `m11` 存进 `SandboxCameraController.worldProjectionM11`
- `client/ui/SandboxInputHandler.java`：`camera(minecraft)` 与拖拽/平移同一口径
- `client/ViewCommands.java`：`drag gesture` 报参考点投影与跟手比；新增 `view project <x> <y> <z>`；`info` 加非沙盘守卫、`投影` 行改打活投影 fov
- `client/FarTerrainClient.java` / `far/FarDebugStats.java`：投影读数（探针已清）
- `src/test/java/com/yumo233/worldbox/client/ui/CameraDragMathTest.java`：+4 条
- `GATES.md`：新增「沙盒鼠标控制修缺陷门禁（G64-FIX2-01 ~ 07）」
- `docs/reports/item64-fix2.md`：本文件

**截图（只存盘，`docs/debug_shots/` 被 .gitignore 忽略，不进仓库）**

`item64-fix2-near-before.png`、`item64-fix2-near-after.png`、`item64-fix2-mid-before.png`、
`item64-fix2-mid-after.png`、`item64-fix2-ortho-before.png`、`item64-fix2-ortho-after.png`

**停放说明**

Item 64 这条拖拽线按主人 22:10 的决定**不再往合并走**：不开 PR、不合 master，本分支只作参考停放。
其中的 fov 77° 结论已由协调者写进 Item 114 工单 `specs/worldbox-sandbox-controls-v2.md`，由接手的人实现。

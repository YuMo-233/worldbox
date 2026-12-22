# Item 426 世界域边缘立体瀑布（多层幕体 + 海缘白沫 + 落点水花雾气）

## 概述
把 Item 425 的「平桌布水幕」升级为立体、有雾气水花、层层递进的真实感瀑布：
水从海面翻过世界域边缘（肩口翻腾白沫），分三层扇开幕体坠入雾中，落点炸开水花、
腾起水雾。**默认关闭**；关闭时与 Item 425 的早退保证一致——渲染器首行 return、
零 GL 调用（WaterfallRenderer / WaterfallParticlesRenderer 门控未动）。

## 三层幕体几何（far/WaterfallCurtain.java）
- `build()` 委托 `buildLayer(seaLevel, boardSize, 0)`，**层 0 与 Item 425 逐字节一致**
  （扇开量 0、alpha 系数 1.0、哈希偏移 0），现有 WaterfallCurtainTest 全部不用改。
- 层参数：LAYER_FAN={0, 3.5, 7.0}、LAYER_ALPHA_MUL={1.0, 0.55, 0.30}、
  LAYER_SPEED={1.0, 1.35, 1.7}、LAYER_HASH_SHIFT={0, 7919, 15833}、FAN_EXP=1.3。
- 剖面：前 7 行肩口圆弧三层完全一致（触海面无缝）；后 8 行竖直段外扩量
  `o = SHOULDER_RADIUS + LAYER_FAN[layer] * u^1.3`（u=行进度），越落越往外扇开，
  三层叠出扇形体积；层 0 fan=0，竖直段仍在精确 R（原门禁不变）。
- 顶点 alpha = round(alphaAtDrop(d/DROP_DEPTH) * alphaMul)，外层更透；
  列哈希按层错相，三层水纹互不同步。

## 渲染（WaterfallRenderer + shaders/core/waterfall.{json,vsh,fsh}）
- 三 handle 按 0→1→2 顺序叠画；每层设 LayerFan/LayerSpeed uniform（alpha 已烘进顶点色）。
- vsh：法线加扇开坡度项（LayerFan*1.3*u^0.3/fallSpan），光照跟得上扇形；
  顶点波动沿外法线双频正弦起伏，振幅 0.45*t（顶行零振幅，海面无缝）。
- fsh：细丝纹（高次正弦）+ 粗值噪声纹双频下滚；海缘翻涌区白沫最重
  （foam 集中在上半段）；水体色从均匀混白（桌布感根源）改为深蓝白；
  幕底 alpha 被噪声撕出毛边，与落点水花/雾气衔接。

## 粒子（far/WaterfallParticles.java 等）
- 新增 TYPE_CREST（海缘浪冠白沫）：贴着肩口弧面生成（o∈1.5..11），受重力，
  死亡护栏 topY-30；发射预算 4/帧。EMIT：splash 6 + mist 8 + streak 8 + crest 4 = 26/帧
  （Python 复刻池仿真验证：100 帧恰打满 2000、稳态贴上限，原两条池测试仍绿）。
- 尺寸放大：SPLASH 0.5→0.75、MIST 4.5×3.0→6.5×4.5、CREST 0.6。
- 水雾双区：40% 肩口喷雾（贴弧面上方慢外飘）+ 60% 落点雾。
- 渲染器 rgb：crest=0xFFFFFF、mist 0xF0D7BE→0xE8F0F8；结构读数加 crest={}。
- 粒子 fsh 加 crest 分支（亮白核+快速闪烁）、mist 更柔加微颤；varying 契约未变。

## 门禁与机位
- waterfall-particles.sh：保留 Item 426 打回后验证过的亮段机位六帧序列
  （非黑 ≥0.99 不变），新增两张**全景英雄机位**帧（z=-594 抬头 10.6°，肩口白沫→
  三层幕面→落点水花/雾气整条瀑布）：p-hero-curtain / p-hero。
- waterfall_particles_gate.py：结构读数正则加 crest 并要求 >0；新增「英雄帧粒子区存在」
  「英雄帧水花雾气提亮」判据；英雄帧非黑单独下限 0.85（落点区背景是盘外虚空，
  亮段六帧仍 ≥0.99）；反例 C 同步改「结构读数四层齐全」。
- waterfall.sh / waterfall_gate.py（Item 425 门禁）未动，靠实拍验证仍绿。

## 单元测试
- WaterfallCurtainTest 加 `multiLayerFansOutwardAndDims`：三层顶点数一致、肩口弧面三层
  重合、竖直段外层更外扩、外层顶行 alpha 逐层更低且层内仍严格递减。
- WaterfallParticlesTest：`allThreeTypesSpawn` → `allFourTypesSpawn`（加 crest 断言）。

## 验收证据
（云端视觉门禁跑完后回填：verdict、read_image 近远景图、build.yml 绿。）
## Item 426 返工（2026-12-22）：多层翻滚粒子立体瀑布

### 根因（上一版为何被判「看不出瀑布」）

1. 立体感全部由片元 shader 画的竖丝条纹（20 / 34 / 48 rad/block 三正弦）承担，本质是**贴在幕面上的贴图纹理**，没有体积、没有下落方向感；
2. 竖丝周期落到 1~10 px 带，与像素栅格混叠成摩尔纹；近景机位实测超高频（波长 ≤4 px）能量占比 0.107~0.254，人眼读作「织纹地毯 / 放射状条纹」；
3. 粒子只有落点水花、水雾、丝束、海缘白沫四类，在水幕垂面上不叠加，撑不起瀑布主体。

### 改法

1. **新增第 5 类粒子 `TYPE_SHEET`（多层翻滚水幕块）**：5 层，层内下落速度 16 / 18 / 20 / 22 / 24 格每秒，各层沿幕面外法向错开 11.5~20 格 → 垂面上有体积；每块带自转角速度（0.55~1.8 rad/s，奇偶层反向）→ 像风滚草一样边落边翻滚；发射按秒累积（90 块/秒，与帧率解耦，云端 8fps 下也不爆）。
2. **镜头对焦**：`WaterfallParticles.setCamera(x, z, fx, fz)` 由渲染器从 modelView 反推相机位置与水平前向；水幕块只在对镜头的那条边、镜头正对的 u 窗（±135 格，三角分布中间密）内发射 → 近景/英雄帧里水幕正好在画面里，空镜头/俯瞰退化成均匀铺满四边。
3. **渲染器旋转广告牌**：`angleAt(i)` 对相机右/上基向量做二维旋转后再取四角，翻滚角直接作用到屏幕朝向。
4. **`waterfall.fsh` 去掉全部 u 向条纹与量化**：只留低频起伏（cell 25 格）、低频白沫与底部水雾；体积与纹理改由粒子承担，幕面不再有高频细节 → 摩尔纹源头消失。
5. **`waterfall_particles.fsh` 给 `TYPE_SHEET` 加水团轮廓**：圆头（v 负端）+ 拖尾（v 正端）+ 低频团块，内部最多 1 个周期起伏，绝不画细条纹；rim 高光仍只给水花/水雾。
6. 场景：`waterfall.sh` 的 on / off / flow 帧同时带 `waterfall-particles`；`waterfall-particles.sh` 修 `setup diplo` 单引号 `$SEED` 未展开的老 bug（建城选点框与「不可建立：超出沙盘」提示不再进交付图）。

### 门禁（判据不放宽，只加严）

- 既有 8 帧黑场 / 差值 / 高光 / alpha 落差 / 结构读数 / 反例 A~D 全部保留；
- 结构读数扩为五类齐全：`sheet>0 && layers>=2`（日志串加 `sheet=`、`layers=`）；
- 新增摩尔纹判据：四张水幕帧（`p-curtain` / `p-on` / `p-hero-curtain` / `p-hero`）去均值 + Hanning 窗后 2D FFT，径向归一化频率 `r ≥ 0.5`（波长 ≤4 px）能量占非 DC 总能量的比例 ≤ 0.08；
- 新增源码守卫：`TYPE_SHEET` / `SHEET_LAYERS` / `angleAt` 存在、渲染器确实用 `angleAt` 旋转、`waterfall.fsh` 不再含 `u * 20.0` / `u * 48.0` 高频竖丝；
- 新增反例 E：向干净水幕帧注入 2 px 周期高频竖丝（`cos(x*pi)`，幅度 18）必须判红，证明判据不是摆设。

### 单元测试

`WaterfallParticlesTest`：`allFourTypesSpawn` → `allFiveTypesSpawn`（加 `TYPE_SHEET` 断言）；新增 `sheetsTumbleAndFocusNearCamera`（镜头对焦 u 窗 + 翻滚角随 dt 推进 + 层号非负）。`MAX_PARTICLES = 2000`、池满复用、同种子同序列等既有测试不变。

### 验收证据

（云端视觉门禁 verdict、摩尔纹占比数字、近景 / 英雄 / 远景三张图、build & GameTest 结果，跑完后回填。）

## Item 426 返工（2026-12-22 第二版）：原版像素水

主人打回：「水幕还是一块平滑贴图，浪花是自己手搓的软边径向广告牌（球状高斯糊）」。本版把整条水幕 / 水花链路改成**原版水的像素风**：不再用 shader 捏平滑渐变，而是把 Minecraft 自带的水纹素、水花精灵真读进来贴。

### 实现

- **新增 client/render/PixelWaterTextures.java**：启动后第一次绘制时，用 ResourceManager + ImageIO 读 textures/block/water_still.png 第一帧（16x16）与 textures/particle/splash_0..3.png（各 8x8），上传成自己的 GL 贴图。GL_NEAREST 双线性关、**不生成 mipmap**、GL_CLAMP，于是每格都是硬边的原版像素；资源读不到时退回同色兜底贴图，永远返回可用 id。
- **waterfall.fsh 重写**：删掉 sin() 竖纹、vnoise / hash21 值噪声、菲涅尔边缘光。改为按**屏幕像素格**铺砖——每格至少 6 个屏幕像素，取原版 16x16 水纹素里对应的一个纹素，落差方向按整格下滚（不做亚像素滑移）。alpha 沿用 425 的落差曲线但乘 3 抬到近不透明，低于阈值整格 discard，得到硬边、无黑边。
- **waterfall_particles.fsh 重写**：水花不再手搓软边径向高斯，改为采样原版水花精灵（2x2 四帧轮播，8x8 像素硬 alpha 块）；水幕块采样原版水纹素按 8x8 像素格铺开。同样低 alpha discard。
- **WaterfallRenderer**：绘制前 RenderSystem.setShaderTexture(0, water())；depthMask(false) → depthMask(true)——幕体抬到近不透明后写深度，**背后地形不再从水幕里透出来**（depth test LEQUAL 不变）。
- **WaterfallParticlesRenderer**：绘制前绑 setShaderTexture(0, splash()) / setShaderTexture(1, water())。
- **waterfall.json / waterfall_particles.json** 各加 samplers 声明（Sampler0，粒子再加 Sampler1）。开关语义、默认关、关开关首行 return 的零 GL 早退**一律不动**。

### 判据改动（逐条说明：改了哪条、为什么）

1. **shader uniform 全部声明（两个门禁）**：原来按 ^uniform \w+ (\w+) 收集 GLSL uniform 名，现在 sampler2D Sampler0 会让该判据误报未声明。改为按 uniform <type> <name> 解析并**跳过 sampler2D**（sampler 本来就走 json 的 samplers 段），其余 uniform 的判据不变、未放松。
2. **底幕无竖丝纹理（源码） → 底幕采样原版水纹素（源码）**：原判据锁的是「fsh 里只剩低频起伏、不再有 u*20 / u*48 竖丝」，那是上一个平滑方案的判据。新方案连低频起伏都没有，改成锁真正要的东西：**必须采样 Sampler0、必须用 floor() 做像素格量化、且不含 vnoise / hash21**——这才是「像素水、不是平滑渐变」的源码保证。
3. **新增 像素水块状读感**：对 p-curtain / p-on 两张近景帧，统计水幕区域内的**硬边率**（与右邻或下邻差 >2 的像素占比）。像素水是按屏幕像素格铺开的原版纹素，画面必然是硬边小方块；平滑渐变几乎没有硬边。**云端真图标定**：p-curtain=0.63、p-on=0.63；同一批真帧高斯模糊 3px 后 0.11，合成线性渐变 0.00，区域外背景 0.04 → 取下限 0.25（真图 2.5 倍余量，平滑对照 2 倍以上间隔）。配套反例 F：把真帧糊成平滑渐变时这一项必须判红，防回退。
   > 为什么不用「同色率」：第一版用相邻像素**完全同色**占比、下限 0.35，云端真图只测到 0.22。原因是水幕 alpha 沿落差逐行渐变，同一格内颜色逐行变一点就永远不「完全同色」——它测的是完全相等，不是有没有方块，属于标定错误，已弃用。
4. **新增 水幕比海亮（原版亮水）**：原版水是亮蓝白，瀑布落在海面上应该比海面更亮；把 p-curtain 水幕区域平均亮度与 p-off 同区域比，下限 1.20。第一版幕面被压成深蓝墙（实测 30.9 / 107.3 = 0.29）就靠这条判红。配套反例 G：把幕面整体压暗时这一项必须判红。
5. 其余判据（竖纹下滚、alpha 随落差递减、近景高光、摩尔纹超高频占比、图片齐全 / 尺寸一致 / 亮段非黑 / 英雄帧非黑 / 开关读数 / 池硬上限 / 粒子区 ≥150 / 收尾关残留）**一律未动**，期望新实现继续满足：水幕仍随落差下滚、近景仍要提亮、像素块不产生 ≤4px 周期的摩尔纹。

### 自检（出图前逐条过）

- **像素颗粒自检**：本机没有 JVM、跑不了真实渲染。第一版用离线复现着色器逻辑标定「同色率」得到 0.937 / 0.930，但**离线图与真实渲染不一致**（真图 0.22），该离线结论作废、不作交付依据；现只在**云端真图**上标定：run 51045374352 的 8 张 854×480 帧实测硬边率 0.63 / 0.63（平滑对照 0.11 / 0.00）。离线图只用于验证判据的判别力（糊成平滑必红），数字不作依据。
- **水幕亮度自检**：run 51055364813 的 p-curtain / p-on 实测硬边率 0.64 / 0.64、摩尔纹 0.046 / 0.050；第一版幕面被压成深蓝墙（幕面 30.9 vs 海面 107.3，比值 0.29），shader 已把水色按原版水色向亮水提亮、幕顶加泡沫亮带，并新增「水幕比海亮」判据（下限 1.20，反例 G 防回退）。最终亮度的实证数字由这条真图门禁回填。
- **穿模自检**：幕体 alpha 在 425 的落差曲线上抬 3 倍、低于阈值整格丢弃；叠加 depthMask(true) 写深度后，幕体变成近不透明、后面的地形不再透出，代码路径与 WaterfallRenderer.draw 的 finally 恢复核对过（depthMask(true) 在 finally 里恢复，开关关闭路径零 GL 改动）。
- **黑边自检**：两条渲染链都用 NEAREST + 无 mipmap + 硬 alpha cut，不存在双线性插值与软渐变，没有低 alpha 糊边的来源；像素风实现里 alpha 是 4 档量化，不会出现半透明插值黑边。
- **单元测试自检**：WaterfallCurtainTest 的 alphaAtDrop 严格递减、WaterfallParticlesTest 的五类粒子 / SHEET_LAYERS / 池上限 / sizeAt>0 全部未动，alphaAtDrop、build、angleAt、typeAt 等被门禁源码守卫引用的 API 名称一字未改。
- **未自检项**：本机无 JVM，**真实游戏内截图尚未取得**，最终画面色彩 / 透出 / 颗粒的实证数字必须由云端视觉门禁回填；alpha 量化档数与色相在真实调色下可能需要微调。

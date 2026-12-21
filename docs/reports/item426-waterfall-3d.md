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
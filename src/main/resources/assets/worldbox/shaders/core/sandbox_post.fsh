#version 150

// 沙盘远景层的「像素风」后处理：把低分辨率缓冲里的颜色按 Ink Studio 的 PixelLook 规则
// 量化到调色板 + 4x4 有序抖动，并把远景层自己的深度写回去，让主画面的深度缓冲完成遮挡。
//
// 对应 Ink Studio 源码（src/pixel-look.js）里的 PixelLook.toneIndex(prepared, r, g, b, x, y)：
//   luma 权重 0.30 / 0.55 / 0.15、cutoff 重映射、stops 阶梯查找、share >= threshold、
//   threshold = 0.5 + (rank - 0.5) * amount、rank = (bayer[y&3][x&3] + 0.5) / 16。
// 差别只有一处：Ink 的 luma 是绝对亮度，我们沙盘的地形色是「基色 x 0.62~1.10 的受光系数」，
// 所以这里先把颜色按方向归类到 7 个基色（地形 6 + 海面 1），再用长度比还原出受光系数当 value，
// 阶梯的每一级落到调色板上相邻的槽位（基色槽 -1 / 基色槽 / 基色槽 +1）。

uniform sampler2D ArtColor;   // 艺术分辨率的颜色（远景层）
uniform sampler2D ArtDepth;   // 艺术分辨率的深度（GL_DEPTH_COMPONENT32F）
// 领土层（填充 / 边界 / 城市光束）：单独一张同尺寸缓冲，量化之后才叠上来，所以半透明王国色
// 不会被调色板量化吃掉（ADR 0012：领土和精灵层同一条「不做量化」规则）。
uniform sampler2D TerritoryColor;

uniform vec2 ArtSize;         // 艺术分辨率（像素）
// ---- 世界锁死画布（item167）----
// 中远 / 最远段的画布宽高 = 地图格数（一格一像素），内容是一张正北朝上的世界地图；
// 合成时按相机 yaw / 位置把屏幕像素映射回地图 uv，所以相机平移缩放时像素格粘在世界上、不抖。
// WorldLocked = 0 时退化成旧路径：画布铺满屏幕，uv 就是 vUv。
uniform float WorldLocked;    // 0 = 画布铺满屏幕（近段 / 旧路径），1 = 世界锁死
uniform vec2 CanvasOrigin;    // 画布 uv(0,0) 对应的世界 (x, z)
uniform vec2 CanvasSpan;      // 画布覆盖的世界宽高（格）
uniform vec2 CameraXZ;        // 相机世界 (x, z)
uniform vec2 YawCS;           // (cos yaw, sin yaw)，yaw 是相机水平朝向（度）
uniform float HalfHeight;     // 正交视野半高（世界格）
uniform float Aspect;         // 屏幕宽 / 高
uniform float LockedUpScale;  // 世界锁死画布：屏幕纵向在世界平面上的缩放 1/sin(pitch)（正俯 = 1）
uniform float LockedUpShift;  // 世界锁死画布：相机射线落到参考平面时的纵向平移（格，正俯 = 0）
uniform int TerrainCount;     // 分类基色数量（地形 6 + 海面 1 + 覆盖色 2 = 9）
uniform float TerrainColors[27];  // 9 个基色，RGB 归一化：地形 6 + 海面 + 焦黑/病斑
uniform float TerrainSlots[9];    // 每个基色对应的调色板槽位
uniform float TerrainSlotLo[9];   // 每个基色抖动能到的最暗槽位
uniform float TerrainSlotHi[9];   // 每个基色抖动能到的最亮槽位
uniform int RampMax;          // 阶梯能爬到的最亮槽位（Moss 前 5 个槽，后 3 个是红色点缀，不许碰）
uniform float ShadeMin;       // 受光系数归一化窗口下限（0.62）
uniform float ShadeMax;       // 上限（1.61，标定过的，不是 shadeNodes 的 1.10）
uniform int ToneCount;        // 调色板颜色数量
uniform float ToneCutoff;     // PixelLook 的 cutoff
uniform float ToneAmount;     // PixelLook 的 amount（抖动强度）
uniform int StopCount;        // 阶梯 stops 的数量（恒为 3）
uniform float AtmosCloudShadow;  // Item 384 Phase B：云影（默认 0）
uniform float AtmosTime;         // 世界昼夜时间（tick）
// Item 384 Phase C：交战命中火花（默认关）。锚点是命中点的世界 (x, z)，强度 Spark 由
// PostFxState 给（比白色暗角晚 320ms，两个亮效不叠）。关掉时下面的块整段跳过。
uniform float SparkParticles;    // 1 = 画火花，0 = 不画
uniform float Spark;             // 当前火花强度 0..1
uniform vec2 SparkXZ;            // 命中点世界坐标（格）
uniform sampler2D CloudTex;     // Item 384 Phase B：烘好的 512×512 可平铺云图（3 阶值噪声，R 通道）
// 阶梯位置拆成三个标量：小长度数组（count 2..4）在 1.21.1 的 Uniform 上传链上会变成 vecN
// 走 glUniformN，实测 ToneStops[3] 传不到 GPU（量到恒为 0，害得 share 除零）。标量最稳。
uniform float Stop0;
uniform float Stop1;
uniform float Stop2;
uniform float ToneColors[24]; // 调色板颜色，RGB 归一化
uniform int DebugMode;        // 调试输出：0 正常，1 原样输出艺术缓冲，2 输出分类结果（排查用）
// 量化强度 0..1（由视角状态机的 progress 给）：0 = 完全不量化、直出艺术缓冲原色（近景段）；
// 1 = 完整调色板量化 + 抖动（俯瞰段，与交付 A 逐像素一致）；中间值线性收窄抖动阈值并把结果和原色混回去。
uniform float Quantize;
// 本遍是不是精灵层（居民点 / 城市点 / 纸片）。精灵层是<b>标记</b>不是地形：它的颜色要原样出，
// 不能被下面的地形分类 + 调色板映射接走。以前只靠 Quantize=0 区分，可 q=0 那条路算的是
// mix(color, avg*dithered, 0) = color —— 看着一样，其实是巧合：地形基色表里没有的颜色
// （居民点是亮灰白，表里最接近的是米白）照样会被类到某个基色上，明明是原色直出，
// 只要哪天基色表或抖动系数一变，白点就变成和地形同色的格子，差分和内眼都认不出。
uniform int SpritePass;       // 1 = 精灵层（原色直出，只叠领土），0 = 地形层
// Item 297 ③-3：最远段（一格不足 1 像素，已改平滑采样）关掉拜耳明暗抖动。
// 4x4 抖动图案在屏幕上已缩到亚像素，只剩噪点；关掉后盘内地形落在基色平均色上，
// 与盘外那片不抖的平色海一致，③-3 的相邻像素抖动才能收敛。
uniform int DitherOff;        // 1 = 关抖动（最远段亚像素档），0 = 正常抖动

// 海陆由地形画布的材质位区分。调试分类时陆地跳过海面槽，避免把夜色当成水。
uniform int SeaIndex;
uniform vec3 SeaLight;        // 海的亮档
uniform vec3 SeaDark;         // 海的暗档

in vec2 vUv;
out vec4 fragColor;

// 阶梯第 i 级的位置
float stopAt(int i) {
    if (i <= 0) {
        return Stop0;
    }
    return i == 1 ? Stop1 : Stop2;
}

// Item 437：世界锁死画布的屏幕像素 → 水平世界 (x, z)。
// 正俯时等价于沿相机 yaw 的两条世界轴做正交反投影；倾角生效时正交视野沿屏幕「上」方向拉伸
// 1/sin(pitch)，并平移 (cameraY − planeY) × cot(pitch)（两个量在 Java 侧按相机 pitch 算好）。
// pitch = 90° 时 scale = 1、shift = 0，逐像素回到改动前。
vec2 worldLockedWorld(vec2 ndc) {
    // 正交俯视时屏幕「右」「上」对应的世界方向（和 SpriteMath.uprightBasis 同一套）
    vec2 dirRight = vec2(-YawCS.x, -YawCS.y);
    vec2 dirUp = vec2(-YawCS.y, YawCS.x);
    return CameraXZ
            + dirRight * (ndc.x * HalfHeight * Aspect)
            + dirUp * (ndc.y * HalfHeight * LockedUpScale + LockedUpShift);
}

// Item 384 Phase B 云影：世界锁 2D 值噪声。
// 云影的 3 阶值噪声烘在 CPU 侧（见 SandboxPixelRenderer.cloudShadowTexture），这里不再逐像素算。

void main() {
    // 采样坐标：近段画布铺满屏幕，uv 就是 vUv；中远 / 最远段画布跟世界锁死（一格一像素、
    // 正北朝上），要把屏幕像素按相机 yaw / 位置换算回地图 uv —— 这样格子粘在世界上，
    // 相机平移或缩放时不会像贴屏幕的像素格那样整体滑移。
    vec2 uv = vUv;
    if (WorldLocked > 0.5) {
        vec2 ndc = vUv * 2.0 - 1.0;
        vec2 world = worldLockedWorld(ndc);
        // 画布是正北朝上的地图：u 沿世界 +X，v 沿世界 -Z（北在上）
        uv = vec2((world.x - CanvasOrigin.x) / CanvasSpan.x,
                  (CanvasOrigin.y + CanvasSpan.y - world.y) / CanvasSpan.y);
        if (uv.x < 0.0 || uv.x > 1.0 || uv.y < 0.0 || uv.y > 1.0) {
            // 屏幕这块落在棋盘外：画布没有内容，让主画面（海面）露出来
            discard;
        }
    }

    vec4 art = texture(ArtColor, uv);
    if (art.a < 0.5) {
        // 这一格远景层没画东西（天空、或者被别的东西挡住的空白）：整块丢掉，保留主画面
        discard;
    }

    // 颜色仍可平滑采样，地形的交接和水面标记只取最近的原始格，不能随颜色插值。
    // 主缓冲 LEQUAL 下深度 1 只补未画到的像素。后画的半透明水仍能通过深度测试。
    int flags = 0;
    if (SpritePass == 0) {
        ivec2 size = textureSize(ArtColor, 0);
        ivec2 cell = clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1);
        float tag = DitherOff == 1 ? texelFetch(ArtColor, cell, 0).a : art.a;
        flags = int(floor((1.0 - tag) * 8.0 + 0.5));
    }
    bool handoff = (flags & 2) != 0;
    gl_FragDepth = handoff ? 1.0 : texture(ArtDepth, uv).r;

    // PixelLook 的 4x4 bayer 矩阵（行优先，[y * 4 + x]）。放在函数里初始化，兼容性最好。
    const int BAYER[16] = int[16](0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5);

    // 抖动的采样点必须是「艺术分辨率」的像素坐标，左上原点
    ivec2 pix = ivec2(floor(uv * ArtSize));
    pix = clamp(pix, ivec2(0), ivec2(ArtSize) - 1);
    int flipY = int(ArtSize.y) - 1 - pix.y;
    int bayerIndex = (pix.x & 3) + ((flipY & 3) << 2);

    vec3 color = art.rgb;
    float len = length(color);

    if (DebugMode == 1) {
        // 排查用：原样输出低分辨率缓冲里的颜色，用来确认远景网格本身的顶点色对不对
        fragColor = vec4(color, 1.0);
        return;
    }

    float q = clamp(Quantize, 0.0, 1.0);
    if (SpritePass == 1) {
        // 精灵层：颜色原样贴上去（像素点就是标记，不走地形的分类 / 抖动），末尾照旧叠领土。
        vec2 spriteUv = WorldLocked > 0.5 ? uv : vUv;
        vec4 spriteTerritory = texture(TerritoryColor, spriteUv);
        fragColor = vec4(spriteTerritory.rgb + color * (1.0 - spriteTerritory.a), 1.0);
        return;
    }

    int baseSlot = 0;
    int best = 0;
    float shade = 0.0;
    bool darkVoid = false;
    if (len < 0.02) {
        // 虚空面 / 棋盘外的纯黑：直接压到最暗一档，且最终色保持近黑本身
        // （best 恒为 0，不能套上 TerrainColors[0] 那块最亮基色）
        baseSlot = 0;
        shade = 0.0;
        darkVoid = true;
    } else {
        // 1) 归类到最像的地形基色（只看颜色方向，不看亮度）
        vec3 dir = color / len;
        float bestDot = -2.0;
        for (int i = 0; i < TerrainCount; i++) {
            if (i == SeaIndex && (flags & 1) == 0) continue;
            vec3 base = vec3(TerrainColors[i * 3], TerrainColors[i * 3 + 1], TerrainColors[i * 3 + 2]);
            float d = dot(dir, normalize(base));
            if (d > bestDot) {
                bestDot = d;
                best = i;
            }
        }
        baseSlot = int(TerrainSlots[best]);

        // 2) 长度比还原受光系数，再归一化到 0..1
        vec3 base = vec3(TerrainColors[best * 3], TerrainColors[best * 3 + 1], TerrainColors[best * 3 + 2]);
        shade = (len / length(base) - ShadeMin) / (ShadeMax - ShadeMin);
        shade = clamp(shade, 0.0, 1.0);
    }

    // 3) PixelLook.toneIndex 的阶梯查找 + 抖动
    float value = 0.0;
    if (shade > ToneCutoff) {
        value = (shade - ToneCutoff) / (1.0 - ToneCutoff);
    }
    int low = 0;
    while (low < StopCount - 2 && value > stopAt(low + 1)) {
        low++;
    }
    float lo = stopAt(low);
    float hi = stopAt(low + 1);
    float share = (value - lo) / max(hi - lo, 0.000001);

    float rank = (float(BAYER[bayerIndex]) + 0.5) * 0.0625;
    // 量化强度越小，抖动阈值越收窄（q=0 时恒为 0.5，等于不抖）
    float threshold = 0.5 + (rank - 0.5) * ToneAmount * q;
    int step = low + (share >= threshold ? 1 : 0);

    if (DebugMode == 3) {
        // 排查用：R = bayerIndex/16，G = threshold，B = share
        fragColor = vec4(float(bayerIndex) / 16.0, threshold, share, 1.0);
        return;
    }
    if (DebugMode == 4) {
        // 排查用：确认 ArtSize 这两个 uniform 真的传进来了（R = x/1024，G = y/512）
        fragColor = vec4(ArtSize.x / 1024.0, ArtSize.y / 512.0, 0.0, 1.0);
        return;
    }

    if ((flags & 1) != 0) {
        // Item 297：盘内盘外统一到同一套原水色，两条路径都是 water x 受光系数 f 直出：
        //   盘内（这里）：顶点色就是 VoxelFarColors.water() x f，f 含深度分层与太阳因子，原样直出；
        //   盘外：OceanPlane 的顶点色同样来自 VoxelFarColors.water()（far_voxel 原样输出）。
        // 以前这里还要再乘一次 SeaLight/SeaDark 两档原版水色 + bayer 抖动，等于把已经带过 f 的
        // 颜色又平方一次，盘内比盘外亮一截，棋盘边界上就是一条明暗断口。
        fragColor = vec4(color, 1.0);
        return;
    }

    // 阶梯的中间一级就是基色自己的槽位，所以 step-1 是偏移
    int slot = baseSlot + step - 1;
    // 只许在本类地形的窗口里抖：沙/雪往下抖一格会变绿，草地往上抖一格会变米白
    int slotLo = max(0, int(TerrainSlotLo[best]));
    int slotHi = min(min(RampMax, ToneCount - 1), int(TerrainSlotHi[best]));
    slot = clamp(slot, slotLo, slotHi);

    if (DebugMode == 2) {
        // 排查用：R = 基色槽，G = 最终槽，B = value
        fragColor = vec4(float(baseSlot) / 8.0, float(slot) / 8.0, value, 1.0);
        return;
    }

    vec3 tone = vec3(ToneColors[slot * 3], ToneColors[slot * 3 + 1], ToneColors[slot * 3 + 2]);
    if (DebugMode == 5) {
        // 排查用：当前槽位在调色板里的颜色（顺带保住 ToneColors uniform 不被编译器裁掉）
        fragColor = vec4(tone, 1.0);
        return;
    }
    // 俯瞰段（q=1）最终落在<b>方块贴图平均色</b>上（TerrainColors 就是平均色 × tint；
    // 焦黑/病斑是表里单独两档，avg 就是覆盖色本身），抖动只在这个基色上做一点明暗
    // （0.86 / 1.0 / 1.12），不再把地形映射到写死的调色板槽；
    // 近景段（q=0）直出艺术缓冲原色。中间值从原色直接线性过渡到最终平均色，
    // 不经过 tone（否则过渡到一半会先染上中间槽的绿色再褪回去）。
    // Item 372：逐格群系 tint 已经烘焙进顶点色 color（草=贴图平均色×群系草色/255），
    // 不能再拿固定的 TerrainColors[best] 把它盖掉，否则俯瞰段会把群系色差抹平。
    // 取 avg = color，抖动系数固定 1.0，俯瞰段原样输出带群系 tint 的格子色。
    vec3 avg = color;
    float dithered = 1.0;
    // 近黑像素（darkVoid）在这里也保持原色：俯瞰段不换成地形平均色，后面的领土叠加照旧
    vec3 base = darkVoid ? color : mix(color, avg * dithered, q);

    // Item 384 Phase B：云影（量化之后叠，世界锁）。3 阶值噪声烘成一张可平铺的 512×512 云图
    // （整张地图 = 一个平铺周期，CloudTex 的 R 通道），这里只采一次：逐像素算 3 阶噪声在软件
    // 渲染下要吃一倍帧时间（实测 53ms → 106ms）。覆盖约 0.35、漂移 0.4 格/秒、乘 0.80~1.0。
    if (AtmosCloudShadow > 0.5) {
        // 噪声格坐标口径是 uv*256，漂移按同一口径换算回 uv（除以 256 格/张）
        vec2 cuv = uv + vec2(AtmosTime * 0.02, AtmosTime * 0.012) / 256.0;
        float n = texture(CloudTex, cuv).r;
        float cover = smoothstep(0.55, 0.9, n);
        base *= 1.0 - cover * 0.20;
    }

    // Item 384 Phase C：交战命中火花（世界锚定，量化之后叠、领土之前）。6 个固定方向的小暖点
    // 按 Spark 往外炸开（半径 3~8 像素），最亮处约 0.85 不透明度 + 一个中心核。
    // 都只用常量方向表和 smoothstep，不调 sin / 不采纹理；只画在俯瞰（世界锁）且不是精灵层时。
    if (SparkParticles > 0.5 && SpritePass == 0 && WorldLocked > 0.5 && Spark > 0.01) {
        vec2 ndc = vUv * 2.0 - 1.0;
        vec2 wpos = worldLockedWorld(ndc);
        vec2 wpp = CanvasSpan / max(ArtSize, vec2(1.0));   // 世界格 / 画布像素
        vec2 dp = (wpos - SparkXZ) / wpp;                   // 相对锚点的像素位移
        vec2 keys[6] = vec2[6](vec2(1.0, 0.0), vec2(0.5, 0.87), vec2(-0.5, 0.87),
                vec2(-1.0, 0.0), vec2(-0.5, -0.87), vec2(0.5, -0.87));
        float rad = 3.0 + 5.0 * Spark;
        float lit = 1.0 - smoothstep(0.6, 1.8, length(dp));
        for (int i = 0; i < 6; i++) {
            vec2 o = keys[i] * rad * (0.6 + 0.13 * float(i));
            lit = max(lit, 1.0 - smoothstep(0.6, 1.6, length(dp - o)));
        }
        base = mix(base, vec3(1.0, 0.82, 0.42), clamp(lit, 0.0, 1.0) * 0.85 * clamp(Spark, 0.0, 1.0));
    }

    // 领土层最后叠：量化只作用于地形，领土的 30% 王国色按原样混在成品上。
    // 领土层是预乘 alpha（画进透明缓冲时颜色已乘过覆盖度），合成用 src + dst*(1-a)。
    // 领土层和地形共用同一套采样坐标：近段画布铺满屏幕，直接采 vUv；世界锁死时采世界映射后的 uv
    vec4 territory = WorldLocked > 0.5
            ? texture(TerritoryColor, uv)
            : texture(TerritoryColor, vUv);
    fragColor = vec4(territory.rgb + base * (1.0 - territory.a), 1.0);
}

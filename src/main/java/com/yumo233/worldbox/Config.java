package com.yumo233.worldbox;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

// An example config class. This is not required, but it's a good idea to have one to keep your config organized.
// Demonstrates how to use Neo's config APIs
public class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

        // ---- 沙盘（WorldBox M1）----
    // 沙盘边长：只在世界创建时读一次，改这个数字不会重生成已有世界的棋盘。
    public static final ModConfigSpec.IntValue SANDBOX_SIZE = BUILDER
            .comment("沙盘边长（方块），默认 1024 -> 1024x1024 的棋盘。范围 128 ~ 2048。",
                    "Sandbox side length in blocks (default 1024 -> a 1024x1024 board). Range 128 ~ 2048.",
                    "只在新建世界时生效，改大小不会重生成已有世界。",
                    "Only applied when a world is created; changing it does not regenerate existing worlds.")
            .defineInRange("sandbox.size", 1024, 128, 2048);

    // 上帝工具捏地形的高度夹紧区间（M5）。生成器出来的地表在 40..95 之间（M1 门禁：最高不超过 95），
    // 捏的时候也不许把这个棋盘捏穿或捏到天上。
    public static final ModConfigSpec.IntValue SANDBOX_MIN_SURFACE_Y = BUILDER
            .comment("上帝工具捏地形允许的最低地表高度（y），默认 40。范围 1 ~ 250。",
                    "Lowest terrain surface height (y) the M5 god tools may sculpt to (default 40).")
            .defineInRange("sandbox.minSurfaceY", 40, 1, 250);

    public static final ModConfigSpec.IntValue SANDBOX_MAX_SURFACE_Y = BUILDER
            .comment("上帝工具捏地形允许的最高地表高度（y），默认 95（与 M1 生成地形上限一致）。范围 1 ~ 250。",
                    "Highest terrain surface height (y) the M5 god tools may sculpt to (default 95).")
            .defineInRange("sandbox.maxSurfaceY", 95, 1, 250);

    // ---- 模拟核心（WorldBox M2，纯数据层）----
    // 新城之间的最小间距：沙盘上两座城之间至少隔多少格。太小城挤成一团，太大世界太空。
    public static final ModConfigSpec.IntValue SIM_SETTLE_MIN_DISTANCE = BUILDER
            .comment("新城之间的最小间距（格），默认 100。范围 20 ~ 500。",
                    "Minimum spacing between cities, in blocks (default 100). Range 20 ~ 500.",
                    "与 SandboxSim 的 MIN/MAX_SETTLE_DISTANCE 一致，改错了建城会被拒。",
                    "Must stay inside SandboxSim.MIN/MAX_SETTLE_DISTANCE or city founding is refused.")
            .defineInRange("sim.settleMinDistance", 100, 20, 500);

    // 世界生成时除了玩家部落之外，再放几个野生 AI 王国。0 = 只有你一个部落，方便调试。
    public static final ModConfigSpec.IntValue SIM_AI_POLITIES = BUILDER
            .comment("世界生成时额外放置的野生 AI 王国数量，默认 2。范围 0 ~ 8。0 = 只有玩家部落。",
                    "How many wild AI kingdoms to place at world generation, on top of the player's (default 2). 0 = player only.")
            .defineInRange("sim.aiPolities", 2, 0, 8);

    // 开局每个王国的初始人口。工单要求 15 ~ 25。
    public static final ModConfigSpec.IntValue SIM_START_POPULATION = BUILDER
            .comment("开局每个王国的初始人口，默认 20。范围 1 ~ 500。工单要求 15 ~ 25。",
                    "Starting population of each kingdom's first city (default 20). Range 1 ~ 500.")
            .defineInRange("sim.startPopulation", 20, 1, 500);

    // 科技达到这个值之后粮食产出 +10%。对应 SimRules.TECH_FOOD_THRESHOLD。
    public static final ModConfigSpec.IntValue SIM_TECH_FOOD_THRESHOLD = BUILDER
            .comment("科技达到这个值之后粮食产出 +10%，默认 100。",
                    "Tech level at which food production gains +10% (default 100).")
            .defineInRange("sim.techFoodThreshold", 100, 1, 10000);

    // 军队每天走几格。对应 SimRules.MARCH_SPEED_*。100 格默认城距 → 25 天接敌。
    public static final ModConfigSpec.IntValue SIM_MARCH_SPEED = BUILDER
            .comment("军队每天走几格（格/天），默认 4。范围 1 ~ 16。越大接敌越快。",
                    "How many blocks an army marches per day (default 4). Range 1 ~ 16.")
            .defineInRange("sim.marchSpeedBlocksPerDay", 4, 1, 16);

    // ---- 城市建造（WorldBox M3）----
    // 单 tick 铺方块的时间预算。6000 格/L 一刀切在真机上能让一帧涨到 780 ms（原版每格 setBlock
    // 要维护光照和高度图，50~90 µs/格），玩家能明显感到卡顿；所以真正的闸是时间，花完就排队到下一 tick。
    public static final ModConfigSpec.IntValue BUILD_TICK_BUDGET_MILLIS = BUILDER
            .comment("城市建造单 tick 铺方块的时间预算（毫秒），默认 8。范围 1 ~ 50。",
                    "每 tick 最多花这么多毫秒铺方块，花完剩下的排队到下一 tick；另有一条 6000 格/tick 的硬上限。",
                    "极端情况下会略超：单次 setBlock 不可打断，碰上区块边界要同步算邻块光照，个别帧会顶出几十毫秒。",
                    "Per-tick time budget for placing city blocks, in milliseconds (default 8, range 1-50).",
                    "Remaining blocks are queued for later ticks. A hard cap of 6000 blocks/tick also applies,",
                    "A single setBlock cannot be interrupted, so frames that hit a chunk border can run some tens of ms over.")
            .defineInRange("build.tickBudgetMillis", 8, 1, 50);

    // ---- 沙盘俯瞰段的像素档位（WorldBox item167）----
    // 俯瞰（正交）段按「正交视野半高 viewHalfHeight」分近 / 中远 / 最远三档，切点照原版 WorldBox 的
    // 240 / 400 格。三档各自怎么画见 client.pixel.PixelBand 与 SandboxPixelRenderer 的类注释。
    public static final ModConfigSpec.DoubleValue PIXEL_BAND_NEAR_MAX = BUILDER
            .comment("沙盘俯瞰段像素档位的「近段」上限：正交视野半高 vhh（世界格）不超过它就是近段，默认 240。范围 8 ~ 2048。",
                    "近段：画布 = 屏幕分辨率 / 4（一格 4 物理像素），和改动前一致。",
                    "Near band upper bound of the ortho pixel bands: vhh in world blocks (default 240, range 8-2048).",
                    "Near: canvas = screen resolution / 4, i.e. four device pixels per art pixel (unchanged).")
            .defineInRange("sandbox.pixelBandNearMax", 240.0, 8.0, 2048.0);

    public static final ModConfigSpec.DoubleValue PIXEL_BAND_MID_MAX = BUILDER
            .comment("沙盘俯瞰段像素档位的「中远段」上限：vhh 超过近段上限但不大于它就是中远段，默认 400。范围 8 ~ 2048。",
                    "中远段：画布跟世界锁死 —— 宽高 = 地图格数（1024 棋盘就是 1024×1024），一格一像素，精灵照画。",
                    "最远段：vhh 再往上，同一张世界锁死画布，但精灵不画；一格投影不足 1 屏幕像素时改平滑采样。",
                    "Mid band upper bound (default 400): canvas is world-locked to the map (one pixel per cell), sprites still drawn.",
                    "Far band above it: same world-locked canvas, sprites off, smoothed when one cell projects to less than one screen pixel.")
            .defineInRange("sandbox.pixelBandMidMax", 400.0, 8.0, 2048.0);

    public static final ModConfigSpec.DoubleValue PIXEL_BAND_HYSTERESIS = BUILDER
            .comment("像素档位的相对迟滞带，默认 0.08（8%）。范围 0 ~ 0.5；0 = 不带迟滞，按切点硬切。",
                    "往外走要越过「切点 × (1 + 这个值)」，往回走要低于「切点 × (1 - 这个值)」，相机在切点附近小抖就不会翻档。",
                    "Relative hysteresis band for the pixel bands (default 0.08, range 0-0.5; 0 = hard thresholds).")
            .defineInRange("sandbox.pixelBandHysteresis", 0.08, 0.0, 0.5);

    // ---- 沙盘俯瞰画面质感（Item 384 Phase A）----
    // 高度视差 / 水体着色 / 质量档。默认全部关闭：旧场景（pixel-bands / post-fx）零回归，
    // 新场景用 /worldbox view fx ... 显式打开。开时的推荐值见
    // docs/reports/sandbox-view-render-quality-research.md §7。
    public static final ModConfigSpec.DoubleValue SANDBOX_VIEW_PARALLAX = BUILDER
            .comment("俯瞰段高度视差强度（0 = 关，推荐开值 0.00088，范围 0 ~ 0.0020）。",
                    "Height parallax strength for the overhead view (0 = off, recommended 0.00088, range 0-0.0020).",
                    "只改顶点投影（screen-space radial lift）：Δpx ≈ 强度 × 高出海平面格数 × 屏幕半径。",
                    "Vertex-only radial lift; scenes must enable it explicitly.")
            .defineInRange("sandbox.viewParallax", 0.0, 0.0, 0.0020);

    // ---- 俯瞰相机视角倾角（Item 423）----
    // 俯瞰正交相机在「锁 yaw + 正俯 90°」之上叠加的视角旋转（改 view matrix，不是 2D 图像旋转）。
    // 整个俯瞰段生效（Item 437 起中远 / 最远段的世界锁死画布也把 pitch 带进采样，画布跟着倾斜不错位）。
    // 倾角 0 = 逐像素回到改动前。
    public static final ModConfigSpec.DoubleValue OVERVIEW_TILT_PITCH = BUILDER
            .comment("俯瞰相机视角倾角：在正俯（pitch 90°）基础上「抬头」多少度，默认 15，范围 0 ~ 60。",
                    "0 = 正俯（和改动前逐像素一致）；正值 = 抬头，能看到方块侧面/立面，产生立体感。",
                    "Overhead ortho camera tilt: degrees to raise the view from straight-down (default 15, range 0-60).",
                    "0 = straight down (pixel-identical to before); positive = raise. Applies in all overhead pixel bands.")
            .defineInRange("sandbox.overviewTiltPitch", 15.0, 0.0, 60.0);

    public static final ModConfigSpec.DoubleValue OVERVIEW_TILT_YAW = BUILDER
            .comment("俯瞰相机 yaw 偏移：在锁定 yaw 基础上往右转多少度，默认 -10（= 往左 10°），范围 -180 ~ 180。",
                    "正 = 从正上方看顺时针（往右），负 = 逆时针（往左）。",
                    "Overhead ortho camera yaw offset from the locked yaw (default -10 = 10 degrees left, range -180..180).",
                    "Positive = clockwise seen from above (right); negative = counter-clockwise (left).")
            .defineInRange("sandbox.overviewTiltYaw", -10.0, -180.0, 180.0);

    public static final ModConfigSpec.BooleanValue SANDBOX_WATER_RIPPLE = BUILDER
            .comment("水面波纹扰动法线 + 太阳高光（默认关；需要质量档 MID 及以上）。",
                    "Water ripple normal perturbation + sun glints (default off; requires MID quality or above).")
            .define("sandbox.waterRipple", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_LOD_WATER = BUILDER
            .comment("LOD 水面材质（Item 522，默认开）：程序法线 + Blinn-Phong 高光 + 天光反射 + 城市倒影 RT，不再依赖水波纹开关。",
                    "LOD water material (Item 522, default on): procedural normal + Blinn-Phong specular + sky reflection + city reflection RT.")
            .define("sandbox.lodWater", true);

    public static final ModConfigSpec.DoubleValue SANDBOX_REFLECTION_STRENGTH = BUILDER
            .comment("城市倒影强度 0~1（Item 522，默认 0.5；调低或归零可关倒影省性能）。",
                    "City reflection strength 0..1 (Item 522, default 0.5; lower or zero to disable reflection for performance).")
            .defineInRange("sandbox.reflectionStrength", 0.5, 0.0, 1.0);

    public static final ModConfigSpec.BooleanValue SANDBOX_WATER_DEPTH = BUILDER
            .comment("水面深浅渐变（默认关；深度档在生成网格时写进水面顶点 alpha，着色器按档着色）。",
                    "Water depth shading (default off; depth tier is baked into water vertex alpha at mesh build time).")
            .define("sandbox.waterDepth", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_WATER_FOAM = BUILDER
            .comment("岸线泡沫白边（默认关；需要质量档 HIGH）。",
                    "Shoreline foam (default off; requires HIGH quality).")
            .define("sandbox.waterFoam", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_WATERFALL = BUILDER 
        .comment("世界域边缘水幕瀑布（默认关；打开后棋盘四条边向下垂落水幕，与海面连续过渡）。",
                "World-edge waterfall curtain (default off; drapes down from the four board edges, continuous with the sea).")
        .define("sandbox.waterfall", false);

    /** Item 426：世界域边缘瀑布的粒子层（落点水花 / 水雾 / 丝状水束；默认开，随水幕开关生效，粒子池硬上限 2000）。 */
    public static final ModConfigSpec.BooleanValue SANDBOX_WATERFALL_PARTICLES = BUILDER 
        .comment("世界域边缘瀑布粒子层（默认开；随水幕开关生效：落点水花 / 水雾 / 丝状水束，粒子池硬上限 2000）。",
                "World-edge waterfall particles (default on; gated by the waterfall curtain: splash / mist / streak, pool capped at 2000).")
        .define("sandbox.waterfallParticles", true);

    public static final ModConfigSpec.IntValue SANDBOX_QUALITY = BUILDER
            .comment("画面质量档：0=LOW、1=MID（默认）、2=HIGH。LOW = 基础；MID 才能开水面波纹；HIGH 才能开岸线泡沫。",
                    "Visual quality tier: 0=LOW, 1=MID (default), 2=HIGH. MID enables water ripple; HIGH enables shoreline foam.")
            .defineInRange("sandbox.quality", 1, 0, 2);

    // ---- 沙盘大气 + 后处理质感（Item 384 Phase B）----
    // 距离雾 / 云影 / 晨昏色调 / tonemap / 移轴景深。默认全部关闭：旧场景（post-fx / pixel-bands 默认关）
    // 零回归；新场景用 /worldbox view fx atmos/post ... 显式打开。推荐值见
    // docs/reports/sandbox-view-render-quality-research.md §4/§5。
    public static final ModConfigSpec.BooleanValue SANDBOX_ATMOS_HAZE = BUILDER
            .comment("距离雾（近地平化）：sandbox_fx.fsh 屏幕空间径向把外圈往雾色混（默认关）。",
                    "Distance haze for the overhead view (default off).")
            .define("sandbox.atmosHaze", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_ATMOS_CLOUD_SHADOW = BUILDER
            .comment("云影：sandbox_post.fsh 量化之后按地图 uv 叠世界锁云影（默认关；需要 MID 及以上）。",
                    "Cloud shadow applied after quantization in sandbox_post.fsh (default off; needs MID+).")
            .define("sandbox.atmosCloudShadow", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_ATMOS_TIME_TINT = BUILDER
            .comment("晨昏色调：sandbox_fx.fsh 按世界时间做昼/暮/夜三段插值（默认关，回到旧固定暖调）。",
                    "Time-of-day tint: three-segment day/dusk/night interpolation (default off, old warm tint).")
            .define("sandbox.atmosTimeTint", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_POST_TONEMAP = BUILDER
            .comment("tonemap：sandbox_fx.fsh 只对高光段做软压缩 x/(x+k)（默认关，保留硬边）。",
                    "Tonemap: soft-highlight compression x/(x+k) on the bright end (default off).")
            .define("sandbox.postTonemap", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_POST_DOF = BUILDER
            .comment("移轴景深：sandbox_fx.fsh 屏幕中心带清晰、上下边缘模糊（默认关；需要 MID 及以上）。",
                    "Tilt-shift depth of field: sharp center band, blurred top/bottom edges (default off; needs MID+).")
            .define("sandbox.postDof", false);

    // ---- Item 384 Phase C 粒子层 + 体积光（4 个开关，全部默认关）----
    public static final ModConfigSpec.BooleanValue SANDBOX_FX_WATER_PARTICLES = BUILDER
            .comment("水体浪缘水花：far_voxel.fsh 在靠岸的一圈水面上点细碎水花点（默认关）。",
                    "Shoreline water specks on the water surface in far_voxel.fsh (default off).")
            .define("sandbox.waterParticles", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_FX_DUST_PARTICLES = BUILDER
            .comment("浮尘微粒：sandbox_fx.fsh 屏幕空间稀疏暖白尘点，数量有上限（默认关）。",
                    "Sparse floating dust motes in sandbox_fx.fsh, hard-capped count (default off).")
            .define("sandbox.dustParticles", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_FX_SPARK_PARTICLES = BUILDER
            .comment("交战命中火花：sandbox_post.fsh 在世界锚点附近点少量暖色火花，与白色暗角错开时序（默认关）。",
                    "Small warm hit sparks anchored in the world, staggered from the white shock vignette (default off).")
            .define("sandbox.sparkParticles", false);

    public static final ModConfigSpec.BooleanValue SANDBOX_FX_GOD_RAYS = BUILDER
            .comment("体积光：sandbox_fx.fsh 屏幕空间几束弱光柱，纯乘加条纹、不采纹理（默认关）。",
                    "Volumetric light shafts in sandbox_fx.fsh, multiply-add bands with no texture fetch (default off).")
            .define("sandbox.godRays", false);

    // ---- 居民实体层（Item 110 B4 / G211-9）----
    // 模拟名册可以有几千人，真身只在这一档半径内的活跃集里生成；超上限就不再生成，出半径就回收。
    public static final ModConfigSpec.IntValue RESIDENT_ENTITY_CAP = BUILDER
            .comment("实体层上限：一个玩家周围同时存在的居民真实体最多几个，默认 64。范围 0 ~ 512；0 = 关掉实体层（只画纸片）。",
                    "改大：同屏人更多、real 实体跟纸片的对得上，但服务端 tick 和客户端渲染一起变贵（每 20 tick 一次的全量扫描 + 寻路）。",
                    "改小：更稳、更省，但近处会有纸片和实体交接时的『人突然冒出来』感。",
                    "Hard cap on materialised resident mobs around players (default 64, range 0-512; 0 = entity layer off).",
                    "Larger means more mobs on screen and more server tick + client render cost; smaller is cheaper but shows pop-in.")
            .defineInRange("residentEntityCap", 64, 0, 512);

    public static final ModConfigSpec.IntValue RESIDENT_ENTITY_RADIUS = BUILDER
            .comment("实体层半径（格）：离玩家这么近的居民才生成真实体，默认 64。范围 8 ~ 256；回收半径比它多 4 格，避免边缘反复生灭。",
                    "改大：远处也是真身（能被打、会寻路），但实体数和 tick 一起涨。",
                    "改小：近处才实体化，远处只剩纸片轮廓；太小（<32）会让玩家看到头顶纸片和实体穿帮。",
                    "Radius in blocks around a player where residents become real mobs (default 64, range 8-256).",
                    "Recycling uses radius + 4 blocks so mobs do not flicker in and out at the edge.")
            .defineInRange("residentEntityRadius", 64, 8, 256);

    // ---- 野兽层（ADR 0024）----
    // 羊与狼是常驻野兽，强盗只由袭城事件生成。表上限 / 真身上限 / 活跃半径三档与居民的实体层同一套口径。
    public static final ModConfigSpec.IntValue SIM_CREATURE_ROSTER_CAP = BUILDER
            .comment("野兽表总上限，默认 128。范围 0 ~ 1024；0 = 关掉野兽层（不再补种，也不生成真身）。",
                    "改大：世界里能同时存在更多羊与狼；改小：世界更空。强盗袭城的队伍也占这张表。",
                    "Maximum number of creatures in the sim table (default 128, range 0-1024; 0 = creature layer off).",
                    "Larger means more sheep and wolves; smaller means a quieter world.")
            .defineInRange("sim.creatureRosterCap", 128, 0, 1024);

    public static final ModConfigSpec.IntValue SIM_CREATURE_ENTITY_CAP = BUILDER
            .comment("同屏野兽真身上限，默认 48。范围 0 ~ 256；0 = 只跑模拟不画（纯读数验证用）。",
                    "改大：镜头周围真身更多，服务端 tick 与渲染一起变贵；改小：远处只剩位置近似。",
                    "Hard cap on materialised creature mobs around players (default 48, range 0-256; 0 = sim only).")
            .defineInRange("sim.creatureEntityCap", 48, 0, 256);

    public static final ModConfigSpec.IntValue SIM_CREATURE_ENTITY_RADIUS = BUILDER
            .comment("野兽真身的活跃半径（格），默认 64。范围 8 ~ 256；回收半径比它多 4 格，避免边缘反复生灭。",
                    "比居民的 96 格更小：野兽只要「在镜头附近看得见」，远处不需要真身。",
                    "Radius in blocks around a player where creatures become real mobs (default 64, range 8-256).")
            .defineInRange("sim.creatureEntityRadius", 64, 8, 256);

    public static final ModConfigSpec.IntValue SIM_CREATURE_AI_PERIOD_TICKS = BUILDER
            .comment("野兽个体多久决策一次（tick），默认 8。范围 1 ~ 40。",
                    "改大更省、动作更迟钝；改小更灵敏、开销更高。这是我们的预算，不是任何外部作品的数字。",
                    "How often one creature makes a decision, in ticks (default 8, range 1-40).")
            .defineInRange("sim.creatureAiPeriodTicks", 8, 1, 40);

    public static final ModConfigSpec.IntValue SIM_CREATURE_RESPAWN_PER_DAY = BUILDER
            .comment("羊与狼每天各补种几头，默认 2。范围 0 ~ 32；0 = 不补种（只死不生）。",
                    "到 sim.creatureRosterCap 就停。这是替代繁殖链的最便宜的节奏参数。",
                    "Sheep and wolves spawned per day, per species (default 2, range 0-32; 0 = no respawn).")
            .defineInRange("sim.creatureRespawnPerDay", 2, 0, 32);

    public static final ModConfigSpec.BooleanValue SIM_BANDIT_RAID_ENABLED = BUILDER
            .comment("强盗袭城开关，默认开。关掉之后只有常驻的羊与狼，世界不会自己发起袭击。",
                    "Whether the bandit raid event can fire (default on).")
            .define("sim.banditRaidEnabled", true);

    public static final ModConfigSpec.IntValue SIM_BANDIT_RAID_MIN_DAY = BUILDER
            .comment("第一次袭城最早在第几天，默认 30。范围 1 ~ 1000。改小：世界一开局就可能被打。",
                    "Earliest sim day a raid may start (default 30, range 1-1000).")
            .defineInRange("sim.banditRaidMinDay", 30, 1, 1000);

    public static final ModConfigSpec.IntValue SIM_BANDIT_RAID_INTERVAL_DAYS = BUILDER
            .comment("两次袭城之间的最小间隔（天），默认 60。范围 1 ~ 1000。改大：袭击更稀。",
                    "Minimum days between two raids (default 60, range 1-1000).")
            .defineInRange("sim.banditRaidIntervalDays", 60, 1, 1000);

    // ---- 名牌距离淡出（Item 188）----
    // 近景（透视）段按相机到城中心的欧氏距离给整块牌配透明度：near 内全实、far 外最虚。
    // 沙盘俯瞰（正交）段不做衰减，恒 1.0（主人 2026-12-10 定），过渡期按相位线性混合。
    public static final ModConfigSpec.DoubleValue NAMEPLATE_FADE_NEAR_BLOCKS = BUILDER
            .comment("名牌距离淡出的起始距离（格），默认 60。范围 8 ~ 512。",
                    "相机到城/军队中心的距离不超过它就是全实（alpha 1.0）。",
                    "只在近景（透视）段生效；沙盘俯瞰段不衰减。",
                    "Distance where nameplates start fading out, in blocks (default 60, range 8-512).",
                    "Plates closer than this are fully opaque; only applies to the near (perspective) view.")
            .defineInRange("nameplateFadeNearBlocks", 60.0, 8.0, 512.0);

    public static final ModConfigSpec.DoubleValue NAMEPLATE_FADE_FAR_BLOCKS = BUILDER
            .comment("名牌距离淡出的终止距离（格），默认 160。范围 8 ~ 1600。",
                    "从 nameplateFadeNearBlocks 到这里线性变虚，到这里之后恒为 nameplateFadeMinAlpha。",
                    "Distance where nameplates reach their minimum opacity, in blocks (default 160, range 8-1600).",
                    "Opacity decreases linearly from nameplateFadeNearBlocks to here, then stays at the minimum.")
            .defineInRange("nameplateFadeFarBlocks", 160.0, 8.0, 1600.0);

    public static final ModConfigSpec.DoubleValue NAMEPLATE_FADE_MIN_ALPHA = BUILDER
            .comment("名牌最虚时的透明度，默认 0.25（保留四分之一，不完全消失）。范围 0.05 ~ 1.0；1.0 = 关掉淡出。",
                    "Minimum nameplate opacity (default 0.25, range 0.05-1.0; 1.0 disables fading).")
            .defineInRange("nameplateFadeMinAlpha", 0.25, 0.05, 1.0);

    // ---- 居民行为层 IDLE 防站桩（ADR 0023 决定第 3 节）----
    // 无目标时必须自己动起来：低频随机位移 + 随机转身。间隔都是 tick 数，做成上下沿随机取。
    // 总口径：改大更静止、改小更躁动。关掉位移（把位移间隔拉到很大）时转身仍然生效。
    public static final ModConfigSpec.IntValue IDLE_MOVE_INTERVAL_MIN = BUILDER
            .comment("IDLE 随机位移的最短间隔（tick），默认 60（3 秒）。范围 1 ~ 12000。",
                    "IDLE 时每隔一段随机时间挑一个附近的小目标点走过去（几格内、不寻路、失败即放弃）。",
                    "改大更静止、改小更躁动；把上下沿都拉到很大等于关掉位移（转身仍生效）。",
                    "Minimum interval between idle random steps, in ticks (default 60 = 3s, range 1-12000).",
                    "Larger = calmer, smaller = fidgetier; pushing both bounds very high disables stepping (turning still works).")
            .defineInRange("residentIdle.moveIntervalMinTicks", 60, 1, 12000);

    public static final ModConfigSpec.IntValue IDLE_MOVE_INTERVAL_MAX = BUILDER
            .comment("IDLE 随机位移的最长间隔（tick），默认 160（8 秒）。范围 1 ~ 12000，且不小于最短间隔。",
                    "实际间隔在 [最短, 最长] 之间按居民确定性随机取。",
                    "Maximum interval between idle random steps, in ticks (default 160 = 8s, range 1-12000).")
            .defineInRange("residentIdle.moveIntervalMaxTicks", 160, 1, 12000);

    public static final ModConfigSpec.IntValue IDLE_MOVE_MAX_DISTANCE = BUILDER
            .comment("IDLE 随机位移的最大距离（格），默认 4。范围 1 ~ 32。",
                    "只在这么近的范围内挑目标点，不做寻路；走不到就放弃，等下一个间隔。",
                    "改大：一次挪得更远、更活；改小：只挪一点点。",
                    "Max distance of an idle random step, in blocks (default 4, range 1-32). No pathfinding; give up if blocked.")
            .defineInRange("residentIdle.moveMaxDistance", 4, 1, 32);

    public static final ModConfigSpec.IntValue IDLE_TURN_INTERVAL_MIN = BUILDER
            .comment("IDLE 随机转身的最短间隔（tick），默认 80（4 秒）。范围 1 ~ 12000。",
                    "IDLE 期间随机改变朝向，不依赖移动——这是「不直愣」的直接解法。",
                    "改大更少转头、改小更频繁转头；关掉位移时这条仍然生效。",
                    "Minimum interval between idle random turns, in ticks (default 80 = 4s, range 1-12000).",
                    "Turning does not depend on moving; it still works when stepping is disabled.")
            .defineInRange("residentIdle.turnIntervalMinTicks", 80, 1, 12000);

    public static final ModConfigSpec.IntValue IDLE_TURN_INTERVAL_MAX = BUILDER
            .comment("IDLE 随机转身的最长间隔（tick），默认 200（10 秒）。范围 1 ~ 12000，且不小于最短间隔。",
                    "实际间隔在 [最短, 最长] 之间按居民确定性随机取。",
                    "Maximum interval between idle random turns, in ticks (default 200 = 10s, range 1-12000).")
            .defineInRange("residentIdle.turnIntervalMaxTicks", 200, 1, 12000);

    static final ModConfigSpec SPEC = BUILDER.build();

    // ---- 客户端（只管画面，服务端不读）----
    private static final ModConfigSpec.Builder CLIENT_BUILDER = new ModConfigSpec.Builder();

    // 沙盘远景层的像素缩放：艺术分辨率 = 窗口分辨率 / N。N 越大像素格越粗。
    public static final ModConfigSpec.IntValue SANDBOX_PIXEL_SCALE = CLIENT_BUILDER
            .comment("沙盘远景层的像素风缩放系数：艺术分辨率 = 窗口分辨率 / N，放大用最近邻。",
                    "Sandbox far-layer pixel look: art resolution = window resolution / N, upscaled with nearest-neighbour.",
                    "0 = 跟随视角状态机（近景 1、俯瞰 4，见 specs/worldbox-view-state.md）；1 ~ 6 = 手动固定档位。",
                    "0 = follow the view state machine (1 near, 4 overview); 1-6 pins a fixed scale.")
            .defineInRange("client.sandboxPixelScale", 0, 0, 6);

    // 远景建筑与树的像素精灵层（ADR 0010）：关掉就是改动前的样子（远近都不画精灵）。
    public static final ModConfigSpec.BooleanValue FAR_SPRITES = CLIENT_BUILDER
            .comment("沙盘远景的建筑与树是否画像素精灵层（ADR 0010）。",
                    "关掉之后远景只剩地形体素：城和树都不画，拍对照图用。",
                    "Sandbox far layer: draw pixel sprites for buildings and trees (ADR 0010).",
                    "When off, the far layer shows terrain voxels only; useful for before/after shots.")
            .define("client.farSprites", true);

    // 光影包启用时国界 / 领土填色改走屏幕层（Item 384 Phase D）。
    // 默认开；关掉 = 回到旧世界层画法（光影下黑线、无填色），拿来做对照帧。
    public static final ModConfigSpec.BooleanValue IRIS_TERRITORY_SCREEN_SPACE = CLIENT_BUILDER
            .comment("光影包（Iris）启用时，国界与领土填色改在屏幕层画（默认开）。",
                    "关掉 = 回到旧世界层画法：光影下只剩黑线、不填色，拍对照帧用。",
                    "Draw territory borders and fill in screen space while an Iris shaderpack is active (default on).",
                    "When off, the legacy world-layer path is used (black lines, no fill under a shaderpack).")
            .define("client.irisTerritoryScreenSpace", true);

    // 屏幕层边界线的 additive 发光强度：0 = 完全关掉发光，默认 0.25 克制一点。
    public static final ModConfigSpec.DoubleValue IRIS_TERRITORY_GLOW = CLIENT_BUILDER
            .comment("屏幕层国界线的 additive 发光强度，默认 0.25；0 = 关掉发光。",
                    "只叠加一层低强度亮边，不改变底下的王国色。",
                    "Additive glow strength for the screen-space borders, default 0.25 (0 = off).")
            .defineInRange("client.irisTerritoryGlow", 0.25, 0.0, 1.0);

    // ---- 像素化后处理（item 446 渲染拆分单）----
    // 像素化后处理总开关。开着的时候，下面两种情况都做像素化：
    // 不开光影包 = 现有的像素管线（低分辨率离屏缓冲 + 最近邻放大 + 调色板量化 + 抖动，
    // 见 SandboxPixelRenderer 的类注释）；开光影包 = 光影处理完画面之后，由后期链的
    // 最后一遍把整屏压成像素格（shaders/program/sandbox_pixel，作为最后一步接入）。
    // 关掉 = 两种模式下都不做像素化：不开光影时回到无像素风的直画路径；光影下是纯光影画面。
    // 开关每帧读取，来回切换只影响后续帧，不重建渲染资源、无残留。
    public static final ModConfigSpec.BooleanValue PIXEL_POST_FX = CLIENT_BUILDER
            .comment("像素化后处理总开关，默认开。",
                    "开：不开光影时走现有像素管线；开光影时，在光影处理完画面之后、作为最后一步把整屏压成像素格。",
                    "关：光影下不再叠加像素后处理（纯光影画面）；不开光影时回到无像素风的直画路径。",
                    "可反复开关对比效果：切换只影响后续帧，不重建渲染资源、无残留。")
            .define("client.pixelPostFx", true);

    static final ModConfigSpec CLIENT_SPEC = CLIENT_BUILDER.build();
}
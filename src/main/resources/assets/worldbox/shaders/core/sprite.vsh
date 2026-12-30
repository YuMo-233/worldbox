#version 150

// 像素精灵：几何是一张躺在 XZ 平面上的贴地四边形（不是 billboard），顶点里存的是「图内坐标」——
//   Position.x = 图内朝右，Position.y = 图内朝远（图片上边那一侧）。
// 朝向跟着<b>当前相机 yaw</b> 转（ADR 0014 2026-12-06 修订）：pitch 恒 90° 俯视时屏幕「上」就是相机的
// 水平朝向，屏幕「右」是它的右手法线，所以精灵在任意 yaw 的画面里都正着朝屏幕上方。世界方向用
// {@code YawCS = (cos yaw, sin yaw)} 现场算，不在 GLSL 里做三角函数：
//   右 = (-cos yaw, -sin yaw)，上 = (-sin yaw, cos yaw)。
// yaw = 180° 时正好退化为旧世界轴映射（右 = +X、上 = -Z）；ADR 0013「沙盒不转头」的旧前提是错的，
// yaw 自由，所以世界轴钉死只在 yaw = 180 成立，已废弃。
// 每张精灵的投影像素太小（< MinPixels）或太靠近相机（近景那段让给真方块）时，整张一起丢，
// 判定只看 Anchor（4 个顶点共用），不会出现“半张精灵”。
in vec3 Position;
in vec2 UV0;
in vec4 Anchor;   // xyz = 世界锚点，w = 世界边长（格）

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 CameraPos;
uniform vec2 YawCS;   // (cos(yaw), sin(yaw))，yaw 是相机水平朝向（度）
uniform float PixelsPerBlock;  // 屏幕高度 / (2 tan(fovY/2))
uniform float OrthoPixelsPerBlock; // >0：正交投影下一格投多少艺术像素（画布高 / (2×正交视野半高)）；0=透视
uniform float MinPixels;       // 屏幕投影小于这么多像素就不画
uniform float MaxPixels;
uniform float AtlasInset;
uniform float NearCullRadius;  // >0：水平距离在这个圈内的精灵让给真方块 / 真建筑；<0 表示不剔
uniform float MinSpritePixels; // >0：投影比这还小的精灵按锚点等比放大到这么大（俯瞰档居民纸片用）；0=不放大
uniform float DebugMode;       // 0=正常走路；>0 是渲染探针，只在排查时由 /worldbox debug sprite debug 打开

out vec2 vUv;

void main() {
    vUv = UV0;
    if (Position.z >= 0.0) {
        int tile = int(Position.z);
        vec2 cell = vec2(float(tile % 4), float(tile / 4));
        vUv = (cell + AtlasInset + UV0 * (1.0 - 2.0 * AtlasInset)) / vec2(4.0, 6.0);
    }

    // 探针 3：完全不看任何顶点属性，按 gl_VertexID 在裁剪空间铺一块半屏洋红。
    // 只要它还出不来，问题就不在几何数据上，而是「绘制调用 / 着色器 / 片元」这条路本身。
    if (DebugMode > 2.5) {
        int vi = gl_VertexID & 3;
        float sx = (vi == 1 || vi == 2) ? 1.0 : -1.0;
        float sy = (vi < 2) ? 1.0 : -1.0;
        gl_Position = vec4(sx * 0.5, sy * 0.5, 0.0, 1.0);
        return;
    }

    // 图内 (右, 上) → 世界 XZ：屏幕「右」= (-cos yaw, -sin yaw)，屏幕「上」= (-sin yaw, cos yaw)。
    vec2 local = vec2(Position.x, Position.y);
    vec2 right = vec2(-YawCS.x, -YawCS.y);
    vec2 up = vec2(-YawCS.y, YawCS.x);

    // 整张精灵一个结论（4 个顶点共用同一个 Anchor）；探针 1/2 关掉剔除，看几何到底在不在屏幕上
    float dist = max(length(Anchor.xyz - CameraPos), 1.0);
    // 正交投影里「一格投多少像素」由视野半高定死，跟距离无关：再按透视公式除 dist，远处的人会被
    // 越拉越大（item 294 的「正交段人比房子大 1.3–1.7 倍」就是这么来的）。OrthoPixelsPerBlock > 0
    // 时直接乘，锚点高度 × 每格像素 = 固定屏幕尺寸。
    float px = OrthoPixelsPerBlock > 0.0
            ? Anchor.w * OrthoPixelsPerBlock
            : Anchor.w * PixelsPerBlock / dist;
    float dxz = length(Anchor.xz - CameraPos.xz);
    if (DebugMode < 0.5 && (px < MinPixels || px >= MaxPixels
            || (NearCullRadius > 0.0 && dxz < NearCullRadius))) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    // 俯瞰档一个人只有一两个艺术像素（画出来是脏点）。这里按锚点等比放大到 MinSpritePixels：
    // 锚点（脚底）不动，只把贴图铺得更大 —— 画面读作「一张皮肤纸片」，不是一坨噪点。
    if (MinSpritePixels > 0.0 && px < MinSpritePixels) {
        local *= MinSpritePixels / max(px, 1.0e-4);
    }
    vec3 world = vec3(Anchor.x + local.x * right.x + local.y * up.x,
                      Anchor.y,
                      Anchor.z + local.x * right.y + local.y * up.y);
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}

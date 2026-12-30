#version 150

// 合成像素画布的颜色、领土和深度。
uniform sampler2D ArtColor;   // 艺术分辨率的颜色（远景层）
uniform sampler2D ArtDepth;   // 艺术分辨率的深度（GL_DEPTH_COMPONENT32F）
uniform sampler2D TerritoryColor; // 预乘 alpha 的领土填色和边界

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
uniform int SpritePass;       // 1: 精灵或地图标记，0: 地形

in vec2 vUv;
out vec4 fragColor;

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

    // 颜色可线性过滤；最近格的原始 alpha 携带交接和水面标记。
    int flags = 0;
    if (SpritePass == 0) {
        ivec2 size = textureSize(ArtColor, 0);
        ivec2 cell = clamp(ivec2(uv * vec2(size)), ivec2(0), size - 1);
        float tag = texelFetch(ArtColor, cell, 0).a;
        flags = int(floor((1.0 - tag) * 8.0 + 0.5));
    }
    // LEQUAL 下深度 1 只填真实场景尚未画到的像素。
    bool handoff = (flags & 2) != 0;
    gl_FragDepth = handoff ? 1.0 : texture(ArtDepth, uv).r;

    // 精灵、地图标记和水面直接使用画布颜色。
    if (SpritePass == 1 || (flags & 1) != 0) {
        fragColor = vec4(art.rgb, 1.0);
        return;
    }

    vec4 territory = texture(TerritoryColor, uv);
    fragColor = vec4(territory.rgb + art.rgb * (1.0 - territory.a), 1.0);
}

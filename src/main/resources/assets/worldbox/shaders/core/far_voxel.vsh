#version 150

// 地形先完整光栅化。距离和视角只决定哪些格子应让位，真正的交接看这一帧的主深度。
in vec3 Position;
in vec4 Color;
in vec2 CellCenter;
in float CellHash;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec2 CameraXZ;
uniform float SeamStart;   // 过渡带起点（格）
uniform float SeamSpan;    // 过渡带宽度（格）
uniform float SinkDepth;   // 带内最多下压多少格
uniform int OceanPass;
uniform float NearWeight;  // 0 俯瞰，1 近景，不和关闭接缝的极值插值
uniform float ViewParallax; // 俯瞰高度视差强度（Item 384 Phase A；0 = 关）
uniform float SeaLevel;     // 海平面高度（视差基线）

uniform vec2 WaterPadClip;   // Item 422：近景水格屏幕外扩（裁剪空间每边像素数）；世界锁死档为 0
out vec4 vColor;
out vec3 vWorld;
out float vOcean;
flat out float vHandoff;
flat out float vAnnotation;

void main() {
    float d = length(CellCenter - CameraXZ);
    float p = clamp((d - SeamStart) / max(SeamSpan, 1.0), 0.0, 1.0);
    float nearCell = (1.0 - p) * NearWeight;
    vec3 pos = Position;
    bool annotation = CellHash >= 2.0;   // 2.0 是「注记」哨兵：不进接缝带、不下压、不当海（见 SeamMask.ANNOTATION）
    bool ocean = CellHash < 0.0;
    vOcean = ocean && OceanPass != 0 ? 1.0 : 0.0;
    vAnnotation = annotation ? 1.0 : 0.0;
    vHandoff = 0.0;
    if (!ocean && !annotation) {
        // 水格的 1.5 是材质哨兵。它和陆地一样保留完整覆盖，只让已有真实深度的像素接手。
        float threshold = CellHash > 1.0 ? fract(dot(CellCenter, vec2(0.75487766, 0.56984029))) : CellHash;
        vHandoff = nearCell > threshold ? 1.0 : 0.0;
        pos.y -= SinkDepth * (1.0 - p);
    }
    vColor = Color;
    vWorld = pos;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    // Item 384 Phase A（方案 A）：以投影原点为心的径向抬升。高出海平面的顶点放大 clip.xy，
    // pos.y - SeaLevel = 0 的海面完全不动；只能乘在投影后，和纹理/光照/顶点色无关。
    float lift = ViewParallax * max(pos.y - SeaLevel, 0.0) * (1.0 - nearCell);
    if (lift > 0.0) {
        gl_Position.xy *= 1.0 + lift;
    }
    // Item 422：近景亚像素水格外扩。near 画布一格才 ~0.4 艺术像素，水方块亚像素、
    // 光栅化会随机掉格，直边水带碎成断段。给水格（顶点色 alpha<1，只有 emitLayer
    // 的水方块带非满 alpha；地形/海环 alpha=255）沿「相对格心的方向」把每个顶点外推
    // WaterPadClip 个裁剪像素，让每格盖满 >=1 像素、相邻格重叠、覆盖确定。
    // WaterPadClip 只在近景档由 Java 设非零；世界锁死档为 0，此步恒等，mid/far 零回归。
    if (WaterPadClip.x > 0.0 && Color.a < 0.95 && CellHash >= 0.0 && CellHash < 2.0) {
        vec4 centerClip = ProjMat * ModelViewMat * vec4(CellCenter.x, pos.y, CellCenter.y, 1.0);
        vec2 centerNdc = centerClip.xy / centerClip.w;
        vec2 ndc = gl_Position.xy / gl_Position.w;
        vec2 outDir = sign(ndc - centerNdc);
        gl_Position.xy = (ndc + outDir * WaterPadClip) * gl_Position.w;
    }
}

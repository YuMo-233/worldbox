#version 150

// 远景体素：顶点色直出，另外在显卡里按距离做两件事——
//   1) 过渡带内按每格固定的伪随机值把整格啃掉（一格 4 个顶点共用同一个值，整片一致消失，不闪）；
//   2) 没被啃掉的整体下压一点，让同高度的真方块在深度上稳赢，不漏风。
// 只看水平距离，不看投影，正交相机上线也不用改。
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
uniform float ViewParallax; // 俯瞰高度视差强度（Item 384 Phase A；0 = 关）
uniform float SeaLevel;     // 海平面高度（视差基线）

out vec4 vColor;
out vec3 vWorld;
out float vOcean;

void main() {
    float d = length(CellCenter - CameraXZ);
    float p = clamp((d - SeamStart) / max(SeamSpan, 1.0), 0.0, 1.0);
    // 啃得狠的是「靠近相机」那一侧：p 小的地方整格让给真方块（那一圈区块必然已加载，不漏风），
    // 到视距线（p=1）上一个都不啃——视距线以外区块没加载，远景体素必须顶上，不然漏出天空。
    // 早先写成 p > hash 往远处啃，俯瞰时全盘都超出视距 → 整盘被啃光只剩海，已翻过来。
    float eat = 1.0 - p;
    vec3 pos = Position;
    bool annotation = CellHash >= 2.0;   // 2.0 是「注记」哨兵：不进接缝带、不下压、不当海（见 SeamMask.ANNOTATION）
    bool ocean = CellHash < 0.0;
    vOcean = ocean ? 1.0 : 0.0;
    if (!ocean && !annotation) {
        if (eat > CellHash) {
            // 啃掉：丢到裁剪空间外，四个顶点同时消失，不会留半个四边形
            gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
            vColor = vec4(0.0, 0.0, 0.0, 0.0);
            vWorld = pos;
            return;
        }
        pos.y -= SinkDepth * eat;
    }
    vColor = Color;
    vWorld = pos;
    gl_Position = ProjMat * ModelViewMat * vec4(pos, 1.0);
    // Item 384 Phase A（方案 A）：以投影原点为心的径向抬升。高出海平面的顶点放大 clip.xy，
    // pos.y - SeaLevel = 0 的海面完全不动；只能乘在投影后，和纹理/光照/顶点色无关。
    // 接缝带乘 p（俯瞰段 p 恒 1），近景段自然淡出；ViewParallax = 0 时这一步是恒等变换。
    float lift = ViewParallax * max(pos.y - SeaLevel, 0.0) * p;
    if (lift > 0.0) {
        gl_Position.xy *= 1.0 + lift;
    }
}

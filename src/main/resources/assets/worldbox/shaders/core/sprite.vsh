#version 150

// 像素精灵：几何是一张躺在 XZ 平面上的贴地四边形（不是 billboard），顶点里存的是「图内坐标」——
//   Position.x = 图内朝右，Position.y = 图内朝远（图片上边那一侧）。
// 朝向<b>固定在世界上</b>（ADR 0014）：图内「右」= 世界 +X（东）、图内「上」= 世界 -Z（北），
// 所以这里只做「锚点 + 偏移 + 抬升」，不吃任何相机朝向。沙盒里相机不转头（ADR 0013），
// 屏幕右永远是世界东、屏幕上方永远是世界北，所有精灵同一套朝向。
// 每张精灵的投影像素太小（< MinPixels）或太靠近相机（近景那段让给真方块）时，整张一起丢，
// 判定只看 Anchor（4 个顶点共用），不会出现“半张精灵”。
in vec3 Position;
in vec2 UV0;
in vec4 Anchor;   // xyz = 世界锚点，w = 世界边长（格）

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 CameraPos;
uniform float PixelsPerBlock;  // 屏幕高度 / (2 tan(fovY/2))
uniform float MinPixels;       // 屏幕投影小于这么多像素就不画
uniform float NearCullRadius;  // >0：水平距离在这个圈内的精灵让给真方块 / 真建筑；<0 表示不剔
uniform float DebugMode;       // 0=正常走路；>0 是渲染探针，只在排查时由 /worldbox sprite debug 打开

out vec2 vUv;

void main() {
    vUv = UV0;

    // 探针 3：完全不看任何顶点属性，按 gl_VertexID 在裁剪空间铺一块半屏洋红。
    // 只要它还出不来，问题就不在几何数据上，而是「绘制调用 / 着色器 / 片元」这条路本身。
    if (DebugMode > 2.5) {
        int vi = gl_VertexID & 3;
        float sx = (vi == 1 || vi == 2) ? 1.0 : -1.0;
        float sy = (vi < 2) ? 1.0 : -1.0;
        gl_Position = vec4(sx * 0.5, sy * 0.5, 0.0, 1.0);
        return;
    }

    // 图内 (右, 上) → 世界 XZ：右 = +X（东），上 = -Z（北）。不再乘任何相机朝向矩阵（ADR 0014）。
    vec2 local = vec2(Position.x, Position.y);
    vec3 world = vec3(Anchor.x + local.x, Anchor.y, Anchor.z - local.y);

    // 整张精灵一个结论（4 个顶点共用同一个 Anchor）；探针 1/2 关掉剔除，看几何到底在不在屏幕上
    float dist = max(length(Anchor.xyz - CameraPos), 1.0);
    float px = Anchor.w * PixelsPerBlock / dist;
    float dxz = length(Anchor.xz - CameraPos.xz);
    if (DebugMode < 0.5 && (px < MinPixels || (NearCullRadius > 0.0 && dxz < NearCullRadius))) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    gl_Position = ProjMat * ModelViewMat * vec4(world, 1.0);
}

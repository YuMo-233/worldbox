#version 150

// 像素精灵：几何是一张躺在 XZ 平面上的贴地四边形（不是 billboard），顶点里存的是「图内坐标」——
//   Position.x = 图内朝右，Position.y = 图内朝远（离相机更远的那一侧）。
// 真正的世界坐标在这里按相机偏航转出来：相机转圈时顶点一个都不用重传，
// 而且图片「上边」永远朝远处、「右边」永远朝屏幕右，看上去总是一张平铺在地上的原图（不镜像）。
// 每张精灵的投影像素太小（< MinPixels）或太靠近相机（近景那段让给真方块）时，整张一起丢，
// 判定只看 Anchor（4 个顶点共用），不会出现“半张精灵”。
in vec3 Position;
in vec2 UV0;
in vec4 Anchor;   // xyz = 世界锚点，w = 世界边长（格）

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 CameraPos;
uniform float YawCos;          // -fz（f = 相机水平朝向，已归一化）
uniform float YawSin;          //  fx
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

    vec2 local = vec2(Position.x, Position.y);
    // 图内 (右, 远) → 世界 XZ。推导见 FarSpriteRenderer 类注释。
    vec2 rot = vec2(local.x * YawCos + local.y * YawSin,
                    local.x * YawSin - local.y * YawCos);
    vec3 world = vec3(Anchor.x + rot.x, Anchor.y, Anchor.z + rot.y);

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

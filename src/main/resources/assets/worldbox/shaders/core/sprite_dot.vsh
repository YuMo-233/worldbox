#version 150

// DOT 档（工单 §4.2）：屏幕投影 < 12 艺术像素的精灵只画「一个艺术像素的点」。
//
// 点在<b>顶点着色器</b>里成形，不在 CPU 算世界尺寸：
//   1. 把精灵中心投到裁剪空间，再换算到艺术像素坐标（ArtSize = 艺术缓冲的宽高）；
//   2. 取整到艺术像素格 —— 不管相机怎么摆，点都正好压在网格上（G60 像素格统一）；
//   3. 铺一块正好 1 个艺术像素的方块（放大后就是 4×4 设备像素，G61）；
//   4. 深度沿用精灵中心的裁剪 z，于是近景真方块、房子、树照常按深度遮挡。
//
// 这样「点的世界尺寸」根本不需要存在顶点里：它永远是 1 个艺术像素，相机怎么动都不用重建（G58）。
in vec3 Position;   // 世界坐标（格）
in vec4 Color;      // 归一化 RGBA
in float Anchor;    // 精灵世界边长（格），只用来判档

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;
uniform vec3 CameraPos;
uniform float PixelsPerBlock;  // 艺术缓冲上一个世界格多少像素
uniform float OrthoPixelsPerBlock;
uniform float DotMaxPixels;    // 投影小于这么多艺术像素才画点（= 12）
uniform float NearCullRadius;  // >0：这个水平距离以内的让给真方块；<0 不剔
uniform vec2 ArtSize;          // 艺术缓冲宽高（艺术像素）
uniform float DebugMode;

out vec4 vColor;

void main() {
    vColor = Color;

    float dist = max(length(Position - CameraPos), 1.0);
    float px = Anchor * (OrthoPixelsPerBlock > 0.0 ? OrthoPixelsPerBlock : PixelsPerBlock / dist);
    float dxz = length(Position.xz - CameraPos.xz);
    vec4 clip = ProjMat * ModelViewMat * vec4(Position, 1.0);

    // 整颗点一个结论（4 个顶点共用同一份 Position）：够大就交给图标批、太近就让给真方块
    if (DebugMode < 0.5
            && (px >= DotMaxPixels || clip.w <= 0.0 || (NearCullRadius > 0.0 && dxz < NearCullRadius))) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }

    vec2 art = (clip.xy / clip.w * 0.5 + 0.5) * ArtSize;
    vec2 cell = floor(art - 0.5) + 0.5;   // 取整到艺术像素中心
    int vi = gl_VertexID & 3;
    // 四角：0=左上 1=右上 2=右下 3=左下（和 CPU 侧的索引顺序 0,1,2 / 2,3,0 对得上）
    vec2 corner = vec2((vi == 1 || vi == 2) ? 0.5 : -0.5, (vi < 2) ? -0.5 : 0.5);
    vec2 snapped = (cell + corner) / ArtSize * 2.0 - 1.0;
    gl_Position = vec4(snapped * clip.w, clip.z, clip.w);
}

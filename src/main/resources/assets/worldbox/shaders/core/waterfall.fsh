#version 150

// Item 426 返工（2026-12-22 打回「一块平滑贴图」）：水幕改成原版水的像素风。
// 采样源是 Minecraft 自带的 block/water_still 纹素（Sampler0，NEAREST、无 mipmap），
// 按屏幕像素格铺砖：每一格至少 6 屏幕像素、取原版水贴图里对应的一个纹素，
// 于是画面里是成片的硬边小方块，而不是正弦条纹 / 值噪声 / 菲涅尔那种平滑渐变。

in vec4 vColor;
in vec3 vWorld;
in vec3 vNormal;
in vec2 vFlow;
in float vHash;

uniform sampler2D Sampler0;
uniform float DropDepth;
uniform float Time;
uniform float LayerSpeed;

out vec4 fragColor;

void main() {
    // 一个屏幕像素在世界里有多大（格）：整面用同一套格距，远近都是同一档像素颗粒。
    float pxWorld = max(length(dFdx(vWorld)), length(dFdy(vWorld)));
    float cell = max(pxWorld * 6.0, 1.0 / 16.0);

    // 落差坐标（格）：沿边方向 + 向下滚落（水往下流，整格跳，不做亚像素滑移）。
    vec2 grid = vec2(vFlow.x, vFlow.y * DropDepth + Time * 8.0 * LayerSpeed);
    vec2 cellIndex = floor(grid / cell);

    // 取原版水贴图的纹素：格索引对 16 取模 → 原版 16x16 水纹素铺满整面。
    vec2 texel = mod(cellIndex, 16.0);
    vec3 water = texture(Sampler0, (texel + 0.5) / 16.0).rgb;

    // 每列取两档明暗之一（保持像素感），避免整面像一块印出来的布。
    float shade = 0.92 + 0.08 * step(0.5, fract(vHash * 7.0));

    // 原版水贴图本身是灰的（水色来自群系 tint），直接乘 vColor.rgb 会变成一堵深蓝墙
    // （真图第一版：幕面亮度 30.9，海面 107.3，比值 0.29，海比瀑布还亮）。
    // 这里直接用和海面同族的亮水色，纹理明暗由 water 纹素调制。
    vec3 tint = vec3(0.52, 0.66, 0.95);
    // 系数压在不过曝范围内：高亮纹素一旦裁到纯白，整面会被冲成灰白（真图第二版实测过）。
    // 系数标定：幕面实际平均 alpha 约 0.6，低于 1 时背景（黑）会把亮度吃掉约四成，
    // 所以色阶要按「过曝不可、比海面亮」的区间定：目标 (95,150,215)，比海面 (68,112,194) 亮。
    float body = 0.62 + 0.9 * water.r;
    // 幕顶一格加一条原版泡沫亮带：整格 step，不做渐变。
    float crest = 1.0 - step(0.03, vFlow.y);
    vec3 col = tint * body * shade + crest * vec3(0.10, 0.11, 0.12);

    // alpha：沿用 425 的落差曲线（vColor.a），乘 3 抬到近不透明 ——
    // 「后面的地形从瀑布里透出来」的根因就是幕面太透。抬起后整块丢掉低 alpha，
    // 得到硬边、无黑边（NEAREST + 硬剪裁，没有软渐变可糊）。
    float a = clamp(vColor.a * 5.0, 0.0, 1.0);
    if (a < 0.34) {
        discard;
    }
    a = floor(a * 4.0 + 0.5) / 4.0;

    fragColor = vec4(min(col, vec3(1.0)), a);
}

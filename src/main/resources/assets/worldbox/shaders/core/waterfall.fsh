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

    // 色相/饱和度优先，亮度其次：原版水是蓝的、不是灰的。tint 取饱和水蓝（B/R≈2.37）。
    // 关键：body 按 1/tint.b 封顶，蓝通道永不裁到 1.0 —— 上一版蓝通道被 min(col,1) 裁平、
    // 红通道还在，B/R 从 1.83 塌到 1.12，色调映射再把高亮压灰，换来「更亮更灰」。
    // 现在蓝通道留足余量，色调映射不压饱和度；body≥1.25 兜底保证幕面仍比海面亮。
    vec3 tint = vec3(0.30, 0.50, 0.71);
    float body = min(1.25 + 0.30 * water.r, 1.0 / tint.b);
    // 幕顶一格加一条原版泡沫亮带：整格 step、淡蓝白，不做渐变、不抢色相。
    float crest = 1.0 - step(0.03, vFlow.y);
    vec3 col = tint * body * shade + crest * vec3(0.06, 0.09, 0.14);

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

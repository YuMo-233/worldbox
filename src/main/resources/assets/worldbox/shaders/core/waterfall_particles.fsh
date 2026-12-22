#version 150

// Item 426 返工：水花不再是自己搓的「球形高斯模糊」，改成原版水精灵贴图 + 最近邻 + 硬边：
// Sampler0 = 原版 particle/splash_0..3（2x2 拼图），Sampler1 = 原版 block/water_still 纹素。

in vec4 vColor;
in vec2 vUV;
in float vSeed;
in vec3 vWorld;

uniform sampler2D Sampler0;
uniform sampler2D Sampler1;
uniform float Time;

out vec4 fragColor;

void main() {
    float type = floor(vSeed);
    float rnd = vSeed - type;
    vec2 uv = clamp(vUV, 0.0, 1.0);
    vec4 sprite;

    if (type > 3.5) {
        // 水幕块：直接取原版水纹素，按 8x8 像素格铺开并向下滚落。
        float gx = floor(uv.x * 8.0);
        float gy = mod(floor(uv.y * 8.0) + floor(Time * 8.0), 16.0);
        sprite = vec4(texture(Sampler1, (vec2(gx, gy) + 0.5) / 16.0).rgb, 1.0);
    } else {
        // 水花 / 水雾 / 水束 / 白沫：原版四帧水花精灵轮播，8x8 像素、硬 alpha。
        float f = mod(type + floor(Time * 12.0 + rnd * 4.0), 4.0);
        vec2 cell = vec2(mod(f, 2.0), floor(f / 2.0));
        vec2 texel = vec2(floor(uv.x * 8.0), floor(uv.y * 8.0));
        sprite = texture(Sampler0, (cell * 8.0 + texel + 0.5) / 16.0);
    }

    // 原版水贴图本身是灰的（水色来自群系 tint）。直接用和海面同族的亮水色，明暗由精灵贴图调制；
    // 第一版直接乘 vColor.rgb（远域深蓝）把水花压成深蓝墙，真图整幅亮度只有海面的 0.62。
    vec3 tint = vec3(0.52, 0.66, 0.95);

    // 水花 / 水幕块同样抬到近不透明：alpha 太低时背景把亮度吃掉，整幅会比海面暗。
    float a = sprite.a * clamp(vColor.a * 5.0, 0.0, 1.0);
    // 硬剪裁：低 alpha 整块丢掉，像素硬边、不会在边缘糊出一圈黑。
    if (a < 0.30) {
        discard;
    }

    // 色阶同样按「比海面亮、不过曝」定：目标 (95,150,215) 一档。
    fragColor = vec4(tint * (0.75 + 0.35 * sprite.r), a);
}

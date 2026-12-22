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

    // 色相/饱和度优先：水花/水幕块用与幕面同族的饱和水蓝（稍亮一档作泡沫感）。
    // body 按 1/tint.b 封顶，蓝通道不裁到 1.0，避免被裁成灰白。
    vec3 tint = vec3(0.36, 0.56, 0.80);

    // 水花 / 水幕块同样抬到近不透明：alpha 太低时背景把亮度吃掉，整幅会比海面暗。
    float a = sprite.a * clamp(vColor.a * 5.0, 0.0, 1.0);
    // 硬剪裁：低 alpha 整块丢掉，像素硬边、不会在边缘糊出一圈黑。
    if (a < 0.30) {
        discard;
    }

    // body 封顶防裁蓝；sprite.r 调制明暗，保留像素颗粒。
    fragColor = vec4(tint * min(1.10 + 0.35 * sprite.r, 1.0 / tint.b), a);
}

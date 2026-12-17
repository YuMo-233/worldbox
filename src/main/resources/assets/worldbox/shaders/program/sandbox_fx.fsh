#version 150

// Item 372 P4 全屏后期：暗角 + 轻微对比度/暖沙色调 + 亮部泛光 + 交战冲击闪白。
// 单 pass 完成（泛光在 shader 里做 9 抽亮部提取 + 模糊），不需要额外 target/aux。
uniform sampler2D DiffuseSampler;

uniform vec2 InSize;
uniform vec2 OutSize;
uniform float Shock;

in vec2 texCoord;

out vec4 fragColor;

float luma(vec3 c) {
    return dot(c, vec3(0.299, 0.587, 0.114));
}

void main() {
    vec3 base = texture(DiffuseSampler, texCoord).rgb;

    // 泛光：亮部阈值 0.75 提取，9 个方向模糊叠加
    vec3 bloom = vec3(0.0);
    float radius = 7.0;
    for (int i = 0; i < 9; i++) {
        float ang = 0.6981317 * float(i);
        vec2 off = vec2(cos(ang), sin(ang)) * (radius / InSize);
        vec3 s = texture(DiffuseSampler, texCoord + off).rgb;
        float l = clamp((luma(s) - 0.75) / 0.25, 0.0, 1.0);
        bloom += s * l;
    }
    bloom /= 9.0;
    vec3 c = base + bloom * 0.55;

    // 轻微对比度 + 暖沙色调分级
    c = (c - 0.5) * 1.08 + 0.5;
    c *= vec3(1.04, 1.0, 0.94);

    // 暗角：四角压到中心约 55%
    vec2 d = (texCoord - 0.5) / 0.5;
    float r = length(d);
    float vig = clamp(1.0 - 0.45 * pow(r, 2.2), 0.0, 1.0);
    c *= mix(0.62, 1.0, vig);

    // 交战冲击：强度 1→0 的闪白
    c = mix(c, vec3(1.0), clamp(Shock * 0.85, 0.0, 1.0));
    c += vec3(0.15) * Shock;

    fragColor = vec4(clamp(c, 0.0, 1.0), 1.0);
}

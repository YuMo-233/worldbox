#version 150

in vec4 vColor;
in vec2 vUV;
in float vSeed;
in vec3 vWorld;

uniform float Time;
uniform vec3 CameraPos;

out vec4 fragColor;

void main() {
    vec2 c = vUV - 0.5;
    float type = floor(vSeed);
    float rnd = vSeed - type;
    float a;
    vec3 col = vColor.rgb;

    if (type < 0.5) {
        // 水花：亮核心、快速衰减，带闪烁水点。
        float d = length(c) * 2.0;
        a = smoothstep(1.0, 0.0, d);
        a *= a;
        a *= 0.75 + 0.25 * sin(Time * 24.0 + rnd * 43.0);
    } else if (type < 1.5) {
        // 水雾：大面积软雾，边缘极轻，带缓慢的浓淡呼吸。
        float d = length(c) * 2.0;
        a = smoothstep(1.0, 0.05, d) * 0.7;
        a *= 0.8 + 0.2 * sin(Time * 2.0 + rnd * 21.0);
    } else if (type < 2.5) {
        // 水束：细长水丝，中间亮、两端渐隐。
        float across = 1.0 - smoothstep(0.0, 0.5, abs(c.x));
        float along = 1.0 - smoothstep(0.25, 0.5, abs(c.y));
        a = across * (0.35 + 0.65 * along);
    } else if (type < 3.5) {
        // Item 426：海洋边缘翻腾白沫——比水花更亮更实的白色核心，快速闪烁。
        float d = length(c) * 2.0;
        a = smoothstep(1.0, 0.1, d);
        a *= a;
        a *= 0.8 + 0.2 * sin(Time * 30.0 + rnd * 57.0);
    } else {
        // Item 426 返工：多层翻滚水幕块——像风滚草一样翻滚的立体水团：圆头（v 负端）+ 拖尾（v 正端）+ 低频团块。
        // 内部起伏最多 1 个周期（低频），绝不画细条纹，避免又出高频摩尔纹。
        float head = length((c - vec2(0.0, -0.14)) * vec2(1.0, 1.25)) * 2.0;
        float body = smoothstep(1.0, 0.18, head);
        float lumps = 0.82 + 0.18 * sin(c.x * 7.0 + rnd * 6.2831) * sin(c.y * 5.0 - rnd * 4.0);
        a = body * body * lumps;
        float tail = (1.0 - smoothstep(0.02, 0.42, abs(c.x))) * smoothstep(0.5, -0.05, c.y);
        a = clamp(a + tail * 0.45, 0.0, 1.0);
        a *= 0.84 + 0.16 * sin(Time * 3.0 + rnd * 21.0);
    }

    // 视角斜掠时的高光（低成本 Fresnel），水花与水雾更明显。
    vec3 V = normalize(CameraPos - vWorld);
    float rim = pow(1.0 - abs(V.y), 3.0);
    col += vec3(0.35, 0.42, 0.50) * rim * 0.35 * step(type, 1.5);

    fragColor = vec4(col, clamp(vColor.a, 0.0, 1.0) * clamp(a, 0.0, 1.0));
}

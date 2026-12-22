#version 150

in vec4 vColor;
in vec3 vWorld;
in vec3 vNormal;
in vec2 vFlow;
in float vHash;

uniform vec3 CameraPos;
uniform float BoardSize;
uniform float ShoulderRadius;
uniform float DropDepth;
uniform float Time;
uniform float LayerFan;
uniform float LayerSpeed;

out vec4 fragColor;

float hash21(vec2 p) {
    p = fract(p * vec2(234.34, 435.345));
    p += dot(p, p + 34.23);
    return fract(p.x * p.y);
}

float vnoise(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    f = f * f * (3.0 - 2.0 * f);
    float a = hash21(i);
    float b = hash21(i + vec2(1.0, 0.0));
    float c = hash21(i + vec2(0.0, 1.0));
    float d = hash21(i + vec2(1.0, 1.0));
    return mix(mix(a, b, f.x), mix(c, d, f.x), f.y);
}

void main() {
    vec3 N = normalize(vNormal);
    vec3 color = vColor.rgb;
    float u = vFlow.x;
    float t = vFlow.y;
    float fall = Time * LayerSpeed;

    // Item 426 返工（2026-12-22 打回「整片贴图条纹摩尔纹」）：水幕不再画竖丝纹理——
    // 瀑布的体积交给 WaterfallParticles 的多层翻滚水幕块（TYPE_SHEET），这里只留一层
    // 柔和的半透明水体底幕（兜底 alpha 与水下渐变）。所有纹理只允许低频：
    // u 方向 cell 25 格、t 方向 cell 11 格——英雄机位（≈4.9px/格）也是 120×54 px 的起伏。
    float und = vnoise(vec2(u * 0.040 + vHash * 5.0, t * 0.090 - fall * 0.02));
    float swell = vnoise(vec2(u * 0.022 + vHash * 9.0, t * 0.060 - fall * 0.012));
    color = mix(color, vec3(0.58, 0.76, 0.96), 0.20 + 0.16 * und);
    color = mix(color, vec3(0.74, 0.86, 0.99), 0.16 * swell);

    // 肩口翻腾白沫（低频）：只在 t 小的翻越段出现。
    float foamNoise = vnoise(vec2(u * 0.060 + vHash * 3.0, t * 0.100 - fall * 0.05));
    float foam = smoothstep(0.58, 0.86, foamNoise + 0.18 * swell);
    foam *= smoothstep(0.34, 0.05, t);
    color = mix(color, vec3(1.0), foam * 0.55);

    // 柔和高光与菲涅尔：全部连续，不用 step 量化（旧 step(0.04, spec) 会造硬边高频）。
    vec3 V = normalize(CameraPos - vWorld);
    float ndv = clamp(dot(N, V), 0.0, 1.0);
    vec3 R = reflect(-V, N);
    vec3 sky = mix(vec3(0.58, 0.74, 0.97), vec3(0.24, 0.48, 0.88), clamp(R.y * 0.5 + 0.5, 0.0, 1.0));
    float fres = 0.06 + 0.94 * pow(1.0 - ndv, 2.5);
    color = mix(color, sky, clamp(fres * 0.75, 0.0, 0.45));
    vec3 L = normalize(vec3(0.18, 0.95, 0.12));
    vec3 H = normalize(L + V);
    float spec = pow(max(dot(N, H), 0.0), 20.0);
    color += vec3(1.0, 0.96, 0.82) * spec * 0.45;

    // 底部薄雾：越接近落点越白。
    float mist = smoothstep(0.55, 1.0, t);
    color = mix(color, vec3(0.80, 0.88, 0.97), mist * 0.42);
    color = mix(color, vec3(0.88, 0.94, 1.0), 0.20);

    // 底幕 alpha：沿用 425 的落差曲线（vColor.a，门禁守卫）+ 低频厚度起伏（0.30~0.62）兜住非黑。
    float ragged = 1.0 - smoothstep(0.55, 1.0, t) * 0.55 * (0.35 + 0.65 * vnoise(vec2(u * 0.05 + vHash * 7.0, t * 0.08 - fall * 0.02)));
    float curveAlpha = clamp(vColor.a, 0.0, 1.0) * ragged;
    float veilAlpha = (0.30 + 0.32 * und) * ragged * mix(0.85, 1.0, smoothstep(0.0, 0.4, t));

    fragColor = vec4(color, max(curveAlpha, veilAlpha));
}
